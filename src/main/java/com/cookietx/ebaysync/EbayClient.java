package com.cookietx.ebaysync;

import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;

@Component
public class EbayClient {
    private static final String TOKEN_URL = "https://api.ebay.com/identity/v1/oauth2/token";
    private static final String GRAPHQL_URL = "https://graphqlapi.ebay.com/graphql";
    private static final String SEARCH_QUERY = """
        query Search($input: %s) {
          sellerListingSearch {
            %s(searchInput: $input) {
              __typename
              ... on SellerListings {
                listings { listingId }
                pagination { nextCursor totalElements totalPages }
              }
              ... on SellerListingSearchInvalidInput { errorCode errorMessage }
            }
          }
        }
        """;
    private static final String DETAILS_QUERY = """
        query SellerListings($input: SellerListingsInput!) {
          sellerListings(input: $input) {
            __typename
            ... on ListingsSuccess {
              listings {
                __typename
                ... on ListingSuccess {
                  listingId
                  listing {
                    ... on ListingV2 {
                      listingId marketplace
                      items {
                        itemId sku
                        itemTerms {
                          availability { quantityAvailable quantitySold }
                          pricingTerms { fixedPrice { original { value currency } } }
                        }
                      }
                      sellerProduct { title ebayGeneratedTitle description images { ebayImageUrl externalImageUrl order } }
                      listingTerms {
                        listingFormat totalQuantityAvailable
                        lifecycleTerms { createdAt startAt scheduledEndAt actualEndAt listingStatus }
                      }
                    }
                  }
                }
              }
            }
            ... on ListingIdsMaxLimitError { errorCode errorMessage }
          }
        }
        """;

    private final RestClient http;
    private final String clientId;
    private final String clientSecret;
    private final String refreshToken;
    private final String marketplace;
    private String accessToken;
    private Instant expiresAt = Instant.EPOCH;

    public EbayClient(@Value("${ebay.client-id}") String clientId,
                      @Value("${ebay.client-secret}") String clientSecret,
                      @Value("${ebay.refresh-token}") String refreshToken,
                      @Value("${ebay.marketplace}") String marketplace) {
        this.clientId = clientId;
        this.clientSecret = clientSecret;
        this.refreshToken = refreshToken;
        this.marketplace = marketplace;
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(10));
        factory.setReadTimeout(Duration.ofSeconds(45));
        this.http = RestClient.builder().requestFactory(factory).build();
    }

    public JsonNode search(ListingStatus status, Instant from, Instant to, String cursor, Integer pageIndex) {
        var pagination = cursor == null
                ? Map.<String, Object>of("maxPageSize", 200)
                : Map.<String, Object>of("pageCursor", cursor, "pageIndex", pageIndex);
        var input = Map.of("filters", Map.of("startAtRange", Map.of(
                "startAt", from.toString(), "endAt", to.toString())), "pagination", pagination);
        JsonNode data = graphql(SEARCH_QUERY.formatted(status.inputType, status.field), Map.of("input", input));
        JsonNode result = data.path("sellerListingSearch").path(status.field);
        if (!"SellerListings".equals(result.path("__typename").asString(""))) {
            throw new EbayException("eBay listing search failed for " + status + ": "
                    + result.path("errorCode").asString("unexpected response"));
        }
        if (!result.path("listings").isArray()) {
            throw new EbayException("eBay listing search returned no listings array for " + status);
        }
        return result;
    }

    public JsonNode details(String listingId) {
        var input = Map.of("listings", new Object[]{Map.of("listingId", listingId)});
        JsonNode result = graphql(DETAILS_QUERY, Map.of("input", input)).path("sellerListings");
        JsonNode listings = result.path("listings");
        if (!"ListingsSuccess".equals(result.path("__typename").asString(""))
                || !listings.isArray() || listings.size() != 1) {
            throw new EbayException("eBay could not retrieve listing " + listingId);
        }
        JsonNode entry = listings.get(0);
        JsonNode listing = entry.path("listing");
        if (!"ListingSuccess".equals(entry.path("__typename").asString(""))
                || !listingId.equals(entry.path("listingId").asString(""))
                || !listing.isObject() || !listingId.equals(listing.path("listingId").asString(""))) {
            throw new EbayException("eBay returned incomplete details for listing " + listingId);
        }
        return listing;
    }

    private JsonNode graphql(String query, Map<String, Object> variables) {
        try {
            JsonNode response = http.post().uri(GRAPHQL_URL)
                    .headers(headers -> headers.setBearerAuth(accessToken()))
                    .header("X-EBAY-C-MARKETPLACE-ID", marketplace)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("query", query, "variables", variables))
                    .retrieve().body(JsonNode.class);
            if (response == null || (response.has("errors") && !response.path("errors").isEmpty())
                    || !response.path("data").isObject()) {
                throw new EbayException("eBay returned a GraphQL error or an incomplete response");
            }
            return response.path("data");
        } catch (RestClientResponseException ex) {
            throw new EbayException("eBay GraphQL HTTP error " + ex.getStatusCode().value());
        } catch (RestClientException ex) {
            throw new EbayException("Could not communicate with eBay GraphQL");
        }
    }

    private synchronized String accessToken() {
        if (accessToken != null && Instant.now().isBefore(expiresAt)) {
            return accessToken;
        }
        if (clientId.isBlank() || clientSecret.isBlank() || refreshToken.isBlank()) {
            throw new EbayException("Set EBAY_CLIENT_ID, EBAY_CLIENT_SECRET and EBAY_REFRESH_TOKEN");
        }
        String basic = Base64.getEncoder().encodeToString((clientId + ":" + clientSecret)
                .getBytes(StandardCharsets.UTF_8));
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "refresh_token");
        form.add("refresh_token", refreshToken);
        try {
            JsonNode response = http.post().uri(TOKEN_URL)
                    .header("Authorization", "Basic " + basic)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form).retrieve().body(JsonNode.class);
            if (response == null || response.path("access_token").asString("").isBlank()
                    || response.path("expires_in").asLong(0) <= 0) {
                throw new EbayException("eBay returned an invalid OAuth token response");
            }
            accessToken = response.path("access_token").asString();
            expiresAt = Instant.now().plusSeconds(Math.max(0, response.path("expires_in").asLong() - 60));
            return accessToken;
        } catch (RestClientResponseException ex) {
            throw new EbayException("eBay OAuth HTTP error " + ex.getStatusCode().value());
        } catch (RestClientException ex) {
            throw new EbayException("Could not communicate with eBay OAuth");
        }
    }
}
