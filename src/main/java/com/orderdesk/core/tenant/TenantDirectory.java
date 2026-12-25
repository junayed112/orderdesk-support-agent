package com.orderdesk.core.tenant;

import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Read access to the {@code tenant} table. */
@Component
public class TenantDirectory {

  private final JdbcClient jdbc;

  public TenantDirectory(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  public boolean exists(String id) {
    return id != null
        && jdbc.sql("select exists(select 1 from tenant where id = :id)")
            .param("id", id)
            .query(Boolean.class)
            .single();
  }

  /** All tenant ids. */
  public Set<String> ids() {
    return Set.copyOf(jdbc.sql("select id from tenant").query(String.class).list());
  }

  public int count() {
    return jdbc.sql("select count(*) from tenant").query(Integer.class).single();
  }
}
