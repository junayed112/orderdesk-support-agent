package com.orderdesk.policies;

import com.fasterxml.jackson.annotation.JsonInclude;

/** Damaged-item rule: whether refunds are allowed, whether a photo is needed, the report window. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record DamagedRefund(Boolean allowed, Boolean photoRequired, Integer reportWithinHours) {}
