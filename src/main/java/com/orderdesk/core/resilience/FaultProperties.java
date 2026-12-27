package com.orderdesk.core.resilience;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code orderdesk.faults.*}: {@code active} from env {@code FAULTS} (comma-separated, empty by
 * default: no fault), and how long {@code db-slow} delays a turn.
 */
@ConfigurationProperties("orderdesk.faults")
public record FaultProperties(List<String> active, @DefaultValue("6s") Duration dbDelay) {}
