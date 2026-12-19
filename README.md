# eBay Listing Sync

Local, single-seller MVP that searches the eBay Listing GraphQL API and upserts listing details into PostgreSQL. It uses Java 25 and Spring Boot 4. The service runs only when triggered; it does not edit eBay listings.

## Requirements

- Java 25, Maven 3.9+, and a local PostgreSQL database.
- An eBay **Production** application with access to `https://api.ebay.com/oauth/api_scope/sell.listing.read`, plus a seller-authorized OAuth **refresh token**. An existing Trading API token is not a refresh token. Follow [eBay's authorization guide](https://developer.ebay.com/develop/guides/authorization), including creating an OAuth-enabled Production RuName and exchanging the authorization code for tokens. Never commit or share the client secret or tokens. The app refreshes the access token itself.
- Listing API access for that application. If a scope is unavailable, contact eBay Developer Support.

This MVP uses Production URLs only; do not combine Production and Sandbox credentials.

## Configure and run

Create an empty database named `ebay_listings` and a user with permission to create and modify tables. Configure the following environment variables in your shell or a secure runtime secret store. Do not put actual values in this file:

```sh
export DATABASE_URL='jdbc:postgresql://localhost:5432/ebay_listings'
export DATABASE_USERNAME='ebay'
export DATABASE_PASSWORD='<database password>'
export EBAY_CLIENT_ID='<production app id>'
export EBAY_CLIENT_SECRET='<production cert id>'
export EBAY_REFRESH_TOKEN='<seller refresh token>'
export EBAY_MARKETPLACE='EBAY_US'
mvn spring-boot:run
```

The database URL, username, and marketplace have the defaults shown above. The password and eBay credentials have no usable defaults. `DATABASE_URL` is a JDBC URL, not a `postgres://` URL. The application creates the `ebay_listing` table on startup; its database user therefore needs schema creation permission.

The HTTP server binds to `127.0.0.1:8080` and has **no authentication**. Do not expose it to a network, proxy, or other untrusted users. Environment variables and shell history may expose secrets to other processes or users; use a secure secret manager for deployed systems.

## Sync

Request a start-time range; both endpoints are inclusive and UTC ISO-8601:

```sh
curl -X POST http://127.0.0.1:8080/api/sync \
  -H 'Content-Type: application/json' \
  -d '{"startAt":"2026-05-01T00:00:00Z","endAt":"2026-07-29T00:00:00Z"}'
```

The request is synchronous and may take a long time. Success looks like `{"processed":42,...}`; the count is the number of records processed, not necessarily distinct IDs. A concurrent sync in the same process returns HTTP 409. Invalid ranges return 400, and eBay errors return 502.

For each of active, ended, and scheduled search results, the service walks eBay pagination and requests each listing's details. It stores `listing_id`, the search status, marketplace, title, the selected details in `data` (JSONB), and `synced_at`. The JSON includes description, images, lifecycle, per-item SKU, fixed price, and quantities when eBay returns them. Example:

```sql
SELECT listing_id, title, search_status, marketplace, data
FROM ebay_listing ORDER BY synced_at DESC;
```

An existing ID is updated; records missing from a subsequent search are **not deleted** or automatically marked ended. A failure stops the sync and returns an error, but earlier upserts remain committed; retry the same range to resume safely. Narrow the date range if eBay's 200-page search limit is reached. The process does not checkpoint, reconcile deleted listings, refresh outside the requested range, or coordinate across multiple instances. A listing may change status while a sync is running, so results are not a transactional snapshot.

`sellerListings` is requested separately for each ID; eBay may restrict availability of older or on-hold listings. If details cannot be retrieved, the sync fails rather than silently storing incomplete data. Watch count is not included because a corresponding Listing API field has not been verified. Search status, date-range behavior, pagination, and detail availability should be checked against your actual seller account before production use.

## Tests

```sh
mvn test
```

The tests cover pagination, retry after failure, and range validation using mocked eBay responses; live eBay and PostgreSQL integration require separate testing.
