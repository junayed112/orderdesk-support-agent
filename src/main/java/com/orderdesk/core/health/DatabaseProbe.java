package com.orderdesk.core.health;

import com.orderdesk.core.config.OrderDeskProperties;
import java.util.Optional;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Proves the database answers by counting tenants, with a query timeout. */
@Component
public class DatabaseProbe {

  private static final Logger log = LoggerFactory.getLogger(DatabaseProbe.class);

  private final JdbcTemplate jdbc;

  public DatabaseProbe(DataSource dataSource, OrderDeskProperties properties) {
    this.jdbc = new JdbcTemplate(dataSource);
    this.jdbc.setQueryTimeout(
        (int) Math.max(1, properties.health().probeTimeout().toSeconds()));
  }

  /** The tenant count, or empty when the database cannot be reached. */
  public Optional<Integer> tenantCount() {
    try {
      return Optional.ofNullable(jdbc.queryForObject("select count(*) from tenant", Integer.class));
    } catch (RuntimeException e) {
      log.warn("health: database unreachable: {}", e.getMessage());
      return Optional.empty();
    }
  }
}
