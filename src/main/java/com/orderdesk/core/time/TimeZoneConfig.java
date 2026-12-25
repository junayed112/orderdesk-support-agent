package com.orderdesk.core.time;

import java.time.ZoneId;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The business time zone (Asia/Dhaka): policy effective dates and sale-item dates are calendar
 * dates in this zone. Instants are still stored in UTC.
 */
@Configuration(proxyBeanMethods = false)
public class TimeZoneConfig {

  @Bean
  ZoneId businessZone(@Value("${orderdesk.time-zone:Asia/Dhaka}") String zone) {
    return ZoneId.of(zone);
  }
}
