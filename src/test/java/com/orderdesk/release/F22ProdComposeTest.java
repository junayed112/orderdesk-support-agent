package com.orderdesk.release;

import static com.orderdesk.release.ReleaseFiles.list;
import static com.orderdesk.release.ReleaseFiles.map;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * F22: the production compose file (infra/compose/docker-compose.prod.yml). U8-I1 only Caddy is
 * public; U8-I2 no secret literal; U8-I7 images by tag; U8-I8 no faults in production.
 */
class F22ProdComposeTest {

  private static final String FILE = "infra/compose/docker-compose.prod.yml";
  private static final Pattern SECRET_KEY = Pattern.compile("(?i).*(PASSWORD|TOKEN|SECRET|API_KEY|APPROVERS).*");

  private static Map<String, Object> services() {
    return map(ReleaseFiles.yaml(FILE).get("services"), "services");
  }

  private static Map<String, Object> service(String name) {
    return map(services().get(name), "service " + name);
  }

  private static Map<String, Object> environment(String name) {
    Object env = service(name).get("environment");
    return env == null ? Map.of() : map(env, name + ".environment (map form)");
  }

  @Test
  void hasTheFiveServices() {
    assertThat(services()).containsKeys("caddy", "app", "payments", "db", "db-setup");
  }

  @Test
  void onlyCaddyPublishesPortsAndOnlyEightyAndFourFortyThree() {
    assertThat(list(service("caddy").get("ports"))).containsExactlyInAnyOrder("80:80", "443:443");
    for (String name : List.of("app", "db", "db-setup")) {
      assertThat(service(name).get("ports")).as(name + " must publish no port").isNull();
    }
  }

  @Test
  void thePaymentMockIsAtMostOnLoopbackForTheSshTunnel() {
    List<String> ports = list(service("payments").get("ports"));
    assertThat(ports).allSatisfy(p -> assertThat(p).startsWith("127.0.0.1:"));
    assertThat(ports).noneMatch(p -> p.startsWith("0.0.0.0") || p.matches("^\\d+:\\d+$"));
  }

  @Test
  void imagesComeFromTheRegistryByTag() {
    assertThat(service("app").get("image")).isEqualTo("${IMAGE_REPO}/orderdesk-app:${APP_TAG}");
    assertThat(service("payments").get("image")).isEqualTo("${IMAGE_REPO}/orderdesk-payments:${PAYMENTS_TAG}");
    assertThat(service("app")).doesNotContainKey("build");
    assertThat(String.valueOf(service("db").get("image"))).isEqualTo("postgres:16");
    assertThat(String.valueOf(service("db-setup").get("image"))).isEqualTo("postgres:16");
    assertThat(String.valueOf(service("caddy").get("image"))).startsWith("caddy:2");
  }

  @Test
  void theAppIsSmallAndHasNoFaults() {
    Map<String, Object> env = environment("app");
    assertThat(String.valueOf(env.get("JAVA_TOOL_OPTIONS"))).contains("-Xmx512m").contains("-XX:+ExitOnOutOfMemoryError");
    assertThat(env).containsKey("FAULTS");
    assertThat(env.get("FAULTS")).as("FAULTS is forced empty in production").isIn("", null);
  }

  @Test
  void theAppWaitsForTheDatabaseAndTheRoleSetup() {
    Map<String, Object> dependsOn = map(service("app").get("depends_on"), "app.depends_on");
    assertThat(map(dependsOn.get("db"), "db").get("condition")).isEqualTo("service_healthy");
    assertThat(map(dependsOn.get("db-setup"), "db-setup").get("condition"))
        .isEqualTo("service_completed_successfully");
    assertThat(String.valueOf(service("db-setup").get("command")) + service("db-setup").get("entrypoint"))
        .contains("db-setup.sh");
  }

  @Test
  void secretsComeFromTheEnvFileNeverAsLiterals() {
    assertThat(list(service("app").get("env_file"))).isNotEmpty().allMatch(f -> f.endsWith(".env"));
    for (String name : services().keySet()) {
      environment(name).forEach((key, value) -> {
        if (SECRET_KEY.matcher(key).matches()) {
          assertThat(String.valueOf(value)).as(name + "." + key + " must be a ${...} reference")
              .startsWith("${");
        }
      });
    }
    assertThat(ReleaseFiles.text(FILE)).doesNotContain("REPLACE_ME").doesNotContainPattern("sk-ant-[A-Za-z0-9]");
  }

  @Test
  void longRunningServicesRestartAndKeepTheirData() {
    for (String name : List.of("caddy", "app", "payments", "db")) {
      assertThat(service(name).get("restart")).as(name).isEqualTo("unless-stopped");
    }
    assertThat(map(ReleaseFiles.yaml(FILE).get("volumes"), "volumes")).containsKeys("pgdata", "reports", "caddy_data");
  }

  @Test
  void caddyProxiesOnlyTheApp() {
    String caddyfile = ReleaseFiles.text("infra/compose/Caddyfile");
    assertThat(caddyfile).contains("{$SITE_HOST}").contains("reverse_proxy app:8080");
    assertThat(caddyfile).doesNotContain("payments").doesNotContain("9000").doesNotContain("5432");
  }

  @Test
  void theRoleSetupScriptCreatesTheAppRoleWithoutALiteralPassword() {
    String script = ReleaseFiles.text("infra/compose/db-setup.sh");
    assertThat(script).contains("orderdesk_app").containsIgnoringCase("alter default privileges")
        .contains("DB_APP_PASSWORD");
    assertThat(script).doesNotContainPattern("(?i)password\\s+'[^'$:]+'");
  }

  /**
   * Code review U8 #8: only production sets a separate Flyway user, under Spring's own names. An
   * empty FLYWAY_USER (as a copied .env.example had) must not reach application.yml and stop startup.
   */
  @Test
  void onlyProductionSetsTheFlywayOwnerUnderSpringsNames() {
    Map<String, Object> env = environment("app");
    assertThat(env).containsEntry("SPRING_FLYWAY_USER", "orderdesk").containsKey("SPRING_FLYWAY_PASSWORD")
        .doesNotContainKeys("FLYWAY_USER", "FLYWAY_PASSWORD");
    assertThat(ReleaseFiles.text("src/main/resources/application.yml")).doesNotContain("${FLYWAY_USER")
        .doesNotContainPattern("(?m)^\\s+user: \\$\\{FLYWAY");
  }
}
