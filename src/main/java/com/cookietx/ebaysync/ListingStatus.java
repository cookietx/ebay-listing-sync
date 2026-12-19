package com.cookietx.ebaysync;

public enum ListingStatus {
    ACTIVE("activeListings", "SellerActiveListingSearchInput"),
    ENDED("endedListings", "SellerEndedListingSearchInput"),
    SCHEDULED("scheduledListings", "SellerScheduledListingSearchInput");

    final String field;
    final String inputType;

    ListingStatus(String field, String inputType) {
        this.field = field;
        this.inputType = inputType;
    }
}
