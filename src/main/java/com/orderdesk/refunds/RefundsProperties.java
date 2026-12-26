package com.orderdesk.refunds;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** F15: refunds up to this amount may be approved by rule; strictly more needs a person (invariant 5). */
@ConfigurationProperties("orderdesk.refunds")
public record RefundsProperties(@DefaultValue("2000") long autoApproveMaxBdt) {}
