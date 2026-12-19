package com.cookietx.ebaysync;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.JsonNode;

@Repository
public class ListingRepository {
    private final JdbcTemplate jdbc;

    public ListingRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void upsert(String id, ListingStatus status, JsonNode listing) {
        JsonNode product = listing.path("sellerProduct");
        String title = nullableText(product.path("title"));
        if (title == null) {
            title = nullableText(product.path("ebayGeneratedTitle"));
        }
        jdbc.update("""
                INSERT INTO ebay_listing (listing_id, search_status, marketplace, title, data, synced_at)
                VALUES (?, ?, ?, ?, CAST(? AS jsonb), now())
                ON CONFLICT (listing_id) DO UPDATE SET
                    search_status = EXCLUDED.search_status, marketplace = EXCLUDED.marketplace,
                    title = EXCLUDED.title, data = EXCLUDED.data, synced_at = EXCLUDED.synced_at
                """, id, status.name(), nullableText(listing.path("marketplace")), title, listing.toString());
    }

    private static String nullableText(JsonNode node) {
        return node.isTextual() ? node.asString() : null;
    }
}
