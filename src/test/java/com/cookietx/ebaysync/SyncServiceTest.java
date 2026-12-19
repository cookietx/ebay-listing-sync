package com.cookietx.ebaysync;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class SyncServiceTest {
    private final EbayClient ebay = mock(EbayClient.class);
    private final ListingRepository repository = mock(ListingRepository.class);
    private final SyncService service = new SyncService(ebay, repository);
    private final JsonMapper json = JsonMapper.builder().build();
    private final Instant from = Instant.parse("2026-05-01T00:00:00Z");
    private final Instant to = Instant.parse("2026-07-29T00:00:00Z");

    @Test
    void processesEveryPageAndStatus() {
        JsonNode listing = json.readTree("{\"listingId\":\"1\"}");
        when(ebay.search(ListingStatus.ACTIVE, from, to, null, null))
                .thenReturn(json.readTree("{\"listings\":[{\"listingId\":\"1\"}],\"pagination\":{\"nextCursor\":\"1\"}}"));
        when(ebay.search(ListingStatus.ACTIVE, from, to, "1", 1))
                .thenReturn(json.readTree("{\"listings\":[],\"pagination\":{\"nextCursor\":null}}"));
        when(ebay.search(ListingStatus.ENDED, from, to, null, null))
                .thenReturn(json.readTree("{\"listings\":[],\"pagination\":null}"));
        when(ebay.search(ListingStatus.SCHEDULED, from, to, null, null))
                .thenReturn(json.readTree("{\"listings\":[],\"pagination\":null}"));
        when(ebay.details("1")).thenReturn(listing);

        assertEquals(1, service.sync(from, to));
        verify(repository).upsert("1", ListingStatus.ACTIVE, listing);
        verify(ebay).search(ListingStatus.ACTIVE, from, to, "1", 1);
        verify(ebay).search(ListingStatus.ENDED, from, to, null, null);
        verify(ebay).search(ListingStatus.SCHEDULED, from, to, null, null);
    }

    @Test
    void rejectsRepeatedCursorAndAllowsRetryAfterFailure() {
        JsonNode page = json.readTree("{\"listings\":[],\"pagination\":{\"nextCursor\":\"1\"}}");
        when(ebay.search(eq(ListingStatus.ACTIVE), eq(from), eq(to), any(), any())).thenReturn(page);
        when(ebay.search(ListingStatus.ACTIVE, from, to, null, null)).thenReturn(page);
        when(ebay.search(ListingStatus.ACTIVE, from, to, "1", 1)).thenReturn(page);

        assertThrows(EbayException.class, () -> service.sync(from, to));
        assertThrows(EbayException.class, () -> service.sync(from, to));
    }

    @Test
    void rejectsInvalidRangeBeforeCallingEbay() {
        assertThrows(IllegalArgumentException.class, () -> service.sync(to, from));
    }
}
