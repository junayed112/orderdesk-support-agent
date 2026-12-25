package com.orderdesk.policies;

import java.nio.file.Path;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code orderdesk.policies.*}: where the seed policy texts are ({@code <seed-dir>/<tenant>.md}).
 */
@ConfigurationProperties("orderdesk.policies")
public record PoliciesProperties(@DefaultValue("data/policies") Path seedDir) {}
