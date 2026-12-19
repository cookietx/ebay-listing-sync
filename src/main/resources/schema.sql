CREATE TABLE IF NOT EXISTS ebay_listing (
    listing_id text PRIMARY KEY,
    search_status text NOT NULL,
    marketplace text,
    title text,
    data jsonb NOT NULL,
    synced_at timestamptz NOT NULL DEFAULT now()
);
