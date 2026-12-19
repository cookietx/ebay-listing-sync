package com.cookietx.ebaysync;

import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

@Service
public class SyncService {
    private final EbayClient ebay;
    private final ListingRepository repository;
    private final AtomicBoolean running = new AtomicBoolean();

    public SyncService(EbayClient ebay, ListingRepository repository) {
        this.ebay = ebay;
        this.repository = repository;
    }

    public int sync(Instant from, Instant to) {
        if (from == null || to == null || from.isAfter(to)) {
            throw new IllegalArgumentException("startAt and endAt are required and startAt must not follow endAt");
        }
        if (!running.compareAndSet(false, true)) {
            throw new IllegalStateException("A sync is already running");
        }
        try {
            int count = 0;
            for (ListingStatus status : ListingStatus.values()) {
                String cursor = null;
                Integer pageIndex = null;
                Set<String> seenCursors = new HashSet<>();
                do {
                    JsonNode page = ebay.search(status, from, to, cursor, pageIndex);
                    for (JsonNode reference : page.path("listings")) {
                        String id = reference.path("listingId").asString("");
                        if (id.isBlank()) {
                            throw new EbayException("eBay returned a listing without an ID");
                        }
                        repository.upsert(id, status, ebay.details(id));
                        count++;
                    }
                    JsonNode next = page.path("pagination").path("nextCursor");
                    cursor = next.isNull() || next.isMissingNode() ? null : next.asString("");
                    if (cursor != null) {
                        if (!seenCursors.add(cursor)) {
                            throw new EbayException("eBay returned a repeated pagination cursor");
                        }
                        try {
                            pageIndex = Integer.valueOf(cursor);
                        } catch (NumberFormatException ex) {
                            throw new EbayException("eBay returned an invalid pagination cursor");
                        }
                        if (pageIndex < 1 || pageIndex >= 200) {
                            throw new EbayException("eBay pagination limit reached; narrow the date range");
                        }
                    }
                } while (cursor != null);
            }
            return count;
        } finally {
            running.set(false);
        }
    }
}
