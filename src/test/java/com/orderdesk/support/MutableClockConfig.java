package com.orderdesk.support;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** A clock that starts at {@link FixedClockConfig#NOW} and moves only when a test advances it. */
@TestConfiguration(proxyBeanMethods = false)
public class MutableClockConfig {

  public static final MutableClock CLOCK = new MutableClock();

  @Bean
  @Primary
  Clock mutableClock() {
    return CLOCK;
  }

  public static final class MutableClock extends Clock {
    private volatile Instant now = FixedClockConfig.NOW;

    public void advance(Duration d) {
      now = now.plus(d);
    }

    @Override
    public Instant instant() {
      return now;
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }
  }
}
