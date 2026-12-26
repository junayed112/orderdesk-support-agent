package com.orderdesk.payments;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * F17 worker settings. Retries are scheduled in the database ({@code next_attempt_at}), so they
 * survive a crash (U6 Q13); the lease is longer than a call plus its reconcile (U6 Q8).
 */
@ConfigurationProperties("orderdesk.outbox")
public record OutboxProperties(
    @DefaultValue("true") boolean enabled,
    @DefaultValue("1s") Duration pollInterval,
    @DefaultValue("10") int batchSize,
    @DefaultValue("4") int concurrency,
    @DefaultValue("45s") Duration lease,
    @DefaultValue("6") int maxAttempts,
    @DefaultValue("2s") Duration backoffInitial,
    @DefaultValue("2.0") double backoffMultiplier,
    @DefaultValue("60s") Duration backoffMax) {}
