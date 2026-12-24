package com.orderdesk.core.health;

import static org.assertj.core.api.Assertions.assertThat;

import com.orderdesk.core.tenant.TenantDirectory;
import com.orderdesk.support.IntegrationTest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Plan case 6: V1 seeds exactly the three tenants. */
class F01BaselineMigrationIT extends IntegrationTest {

  @Autowired private JdbcClient jdbc;
  @Autowired private TenantDirectory tenants;

  @Test
  void seedsExactlyTheThreeTenants() {
    List<Map<String, Object>> rows =
        jdbc.sql("select id, display_name from tenant order by id").query().listOfRows();

    assertThat(rows)
        .extracting(r -> r.get("id"), r -> r.get("display_name"))
        .containsExactly(
            org.assertj.core.groups.Tuple.tuple("aurora", "Aurora"),
            org.assertj.core.groups.Tuple.tuple("bytekart", "ByteKart"),
            org.assertj.core.groups.Tuple.tuple("greenleaf", "GreenLeaf"));
  }

  @Test
  void tenantDirectoryKnowsTheSeededTenants() {
    assertThat(tenants.count()).isEqualTo(3);
    assertThat(tenants.exists("aurora")).isTrue();
    assertThat(tenants.exists("bytekart")).isTrue();
    assertThat(tenants.exists("greenleaf")).isTrue();
    assertThat(tenants.exists("evil")).isFalse();
    assertThat(tenants.exists("AURORA")).as("tenant ids are lower-case, exact").isFalse();
  }

  @Test
  void tenantIdFormatIsEnforcedByTheDatabase() {
    org.assertj.core.api.Assertions.assertThatThrownBy(
            () ->
                jdbc.sql("insert into tenant(id, display_name) values ('Bad Id', 'x')").update())
        .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
  }
}
