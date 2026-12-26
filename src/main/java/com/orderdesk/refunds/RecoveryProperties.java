package com.orderdesk.refunds;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** F18: the start-up and periodic sweep for refunds and events left behind by a crash. */
@ConfigurationProperties("orderdesk.recovery")
public record RecoveryProperties(
    @DefaultValue("true") boolean enabled,
    @DefaultValue("30s") Duration sweepInterval,
    @DefaultValue("20") int batchSize) {}
