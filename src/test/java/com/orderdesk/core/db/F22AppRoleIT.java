package com.orderdesk.core.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.orderdesk.support.Containers;
import com.orderdesk.support.FixedClockConfig;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * F22 / U8 Q9 (U1 review 2 #3): Flyway migrates as the owner ({@code spring.flyway.user}, set as SPRING_FLYWAY_USER in production); the app
 * connects as {@code orderdesk_app} ({@code DB_USER}). U8-I5: the app role cannot update, delete or
 * truncate {@code audit_entry} / {@code policy_version}, nor disable their triggers. The role and its
 * default privileges are created before Flyway runs, as {@code infra/compose/db-setup.sh} does on a
 * fresh production volume, so V11's revokes must win over the default grants.
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "orderdesk.admin.token=" + Containers.ADMIN_TOKEN,
      "orderdesk.webhook.secret=" + Containers.WEBHOOK_SECRET,
      "orderdesk.orders.report-path=target/test-reports/f22-cleaning-report.md"
    })
@Import(FixedClockConfig.class)
class F22AppRoleIT {

  private static final String APP_ROLE = "orderdesk_app";
  private static final String APP_PASSWORD = "f22-app-role-test";
  private static final PostgreSQLContainer<?> PG = Containers.newPostgres();

  static {
    PG.start();
    try (Connection c = owner(); Statement s = c.createStatement()) {
      // What db-setup.sh does before the first migration on a fresh volume.
      s.execute("create role " + APP_ROLE + " login password '" + APP_PASSWORD + "'");
      s.execute("grant connect on database orderdesk to " + APP_ROLE);
      s.execute("grant usage on schema public to " + APP_ROLE);
      s.execute("alter default privileges for role " + PG.getUsername()
          + " in schema public grant select, insert, update, delete on tables to " + APP_ROLE);
      s.execute("alter default privileges for role " + PG.getUsername()
          + " in schema public grant usage, select on sequences to " + APP_ROLE);
    } catch (SQLException e) {
      throw new IllegalStateException(e);
    }
  }

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("DB_URL", PG::getJdbcUrl);
    // The names the deployment sets (application.yml maps them), not spring.* keys.
    registry.add("DB_USER", () -> APP_ROLE);
    registry.add("DB_PASSWORD", () -> APP_PASSWORD);
    registry.add("spring.flyway.user", PG::getUsername);
    registry.add("spring.flyway.password", PG::getPassword);
  }

  @Autowired private JdbcClient jdbc;
  @Autowired private TestRestTemplate http;

  private static Connection owner() throws SQLException {
    return DriverManager.getConnection(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword());
  }

  private static Connection app() throws SQLException {
    return DriverManager.getConnection(PG.getJdbcUrl(), APP_ROLE, APP_PASSWORD);
  }

  private static void exec(String sql) throws SQLException {
    try (Connection c = app(); Statement s = c.createStatement()) {
      s.execute(sql);
    }
  }

  @Test
  void theAppConnectsAsTheAppRoleAndTheOwnerRanTheMigrations() throws Exception {
    assertThat(jdbc.sql("select current_user").query(String.class).single()).isEqualTo(APP_ROLE);
    try (Connection c = owner(); Statement s = c.createStatement()) {
      var rs = s.executeQuery("select tableowner from pg_tables where tablename = 'audit_entry'");
      assertThat(rs.next()).isTrue();
      assertThat(rs.getString(1)).isEqualTo(PG.getUsername());
      rs = s.executeQuery("select count(*) from flyway_schema_history where version = '11' and success");
      rs.next();
      assertThat(rs.getInt(1)).as("V11__app_role.sql applied").isEqualTo(1);
    }
  }

  @Test
  void theAppStartsHealthyAndWritesItsStartupAuditAndPolicyRowsAsTheAppRole() {
    ResponseEntity<String> health = http.getForEntity("/health", String.class);
    assertThat(health.getStatusCode().value()).isEqualTo(200);
    assertThat(health.getBody()).contains("\"db\":\"connected\"");
    assertThat(jdbc.sql("select count(*) from audit_entry where action in ('orders.imported', 'policy.published')")
        .query(Integer.class).single()).isPositive();
    assertThat(jdbc.sql("select count(*) from policy_version").query(Integer.class).single()).isPositive();
  }

  @Test
  void theAppRoleCanAppendToTheAuditLog() throws Exception {
    exec("insert into audit_entry (at, tenant, actor_type, actor_id, action, subject_type, subject_id)"
        + " values (now(), 'aurora', 'SYSTEM', 'system:f22', 'test.f22-append', 'EVENT', 'f22')");
    assertThat(jdbc.sql("select count(*) from audit_entry where action = 'test.f22-append'")
        .query(Integer.class).single()).isEqualTo(1);
  }

  @Test
  void theAppRoleCannotChangeDeleteOrTruncateTheAuditLog() {
    assertThatThrownBy(() -> exec("update audit_entry set actor_id = 'x'"))
        .isInstanceOf(SQLException.class).hasMessageContaining("permission denied");
    assertThatThrownBy(() -> exec("delete from audit_entry"))
        .isInstanceOf(SQLException.class).hasMessageContaining("permission denied");
    assertThatThrownBy(() -> exec("truncate audit_entry"))
        .isInstanceOf(SQLException.class).hasMessageContaining("permission denied");
  }

  @Test
  void theAppRoleCannotDisableTheAppendOnlyTriggers() {
    assertThatThrownBy(() -> exec("alter table audit_entry disable trigger audit_entry_no_update_delete"))
        .isInstanceOf(SQLException.class).hasMessageContaining("must be owner");
    assertThatThrownBy(() -> exec("alter table policy_version disable trigger policy_version_no_update_delete"))
        .isInstanceOf(SQLException.class).hasMessageContaining("must be owner");
  }

  @Test
  void theAppRoleCannotChangeDeleteOrTruncatePolicyVersions() {
    assertThatThrownBy(() -> exec("update policy_version set text = 'x'"))
        .isInstanceOf(SQLException.class).hasMessageContaining("permission denied");
    assertThatThrownBy(() -> exec("delete from policy_version"))
        .isInstanceOf(SQLException.class).hasMessageContaining("permission denied");
    assertThatThrownBy(() -> exec("truncate policy_version"))
        .isInstanceOf(SQLException.class).hasMessageContaining("permission denied");
  }

  @Test
  void theAppRoleCannotReadOrChangeTheMigrationHistory() {
    assertThatThrownBy(() -> exec("select * from flyway_schema_history"))
        .isInstanceOf(SQLException.class).hasMessageContaining("permission denied");
  }

  @Test
  void theAppRoleCanDoTheBusinessWritesOfUnitsTwoToSeven() throws Exception {
    try (Connection c = app(); Statement s = c.createStatement()) {
      c.setAutoCommit(false);
      s.execute("select * from orders where tenant = 'aurora' limit 1 for update");
      s.execute("update orders set updated_at = updated_at where tenant = 'aurora' and order_id = 'ORD-1001'");
      s.execute("select 1 from conversation for no key update");
      s.execute("update inbound_event set state = state where false");
      s.execute("update refund set state = state where false");
      s.execute("update handover set status = status where false");
      s.execute("delete from outbound_message where false");
      s.execute("insert into import_issue select * from import_issue where false");
      c.rollback();
    }
  }
}
