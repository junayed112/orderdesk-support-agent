package com.orderdesk.policies;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.LocalDate;

/** An item sold on sale between two calendar dates (inclusive; either may be open). */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record SaleItem(String item, LocalDate from, LocalDate to) {}
