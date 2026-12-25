package com.orderdesk.orders;

import java.time.LocalDate;

/** A parsed order date; {@code assumedDayMonth} when a slash date could also be read as MM/dd. */
public record ParsedDate(LocalDate date, boolean assumedDayMonth) {}
