package com.orderdesk.orders;

/** Row counts of one cleaning run; {@code rows} = imported + rejected + duplicatesDropped. */
public record CleaningCounts(
    int rows,
    int imported,
    int clean,
    int fixed,
    int undecided,
    int rejected,
    int duplicatesDropped) {}
