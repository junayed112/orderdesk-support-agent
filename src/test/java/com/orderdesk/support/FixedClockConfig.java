package com.orderdesk.support;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** Replaces the application's {@link Clock} with a fixed one: 2026-12-21T04:00:00Z (10:00 Dhaka). */
@TestConfiguration(proxyBeanMethods = false)
public class FixedClockConfig {

  public static final Instant NOW = Instant.parse("2026-12-21T04:00:00Z");

  @Bean
  @Primary
  Clock fixedClock() {
    return Clock.fixed(NOW, ZoneOffset.UTC);
  }
}
