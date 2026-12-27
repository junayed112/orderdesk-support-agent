package com.orderdesk.release;

import static com.orderdesk.release.ReleaseFiles.map;
import static com.orderdesk.release.ReleaseFiles.text;
import static com.orderdesk.release.ReleaseFiles.yaml;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * F24: the README runs the project in under 10 minutes (Q11 prebuilt image), links every report,
 * names the AI tools and where they were wrong, and lists the known limitations.
 */
class F24ReadmeTest {

  private static String readme() {
    return text("README.md");
  }

  @Test
  void itHasTheLiveUrlAndTheQuickStart() {
    assertThat(readme()).contains("## Live URL").containsPattern("https://[\\w.-]+")
        .contains("## Quick start").contains("cp .env.example .env").contains("docker compose up -d")
        .contains("scripts/replay-events.sh").contains("/approvals").contains("./mvnw test")
        .contains("./mvnw verify -Peval").contains("load/run.sh").contains("JDK 21");
  }

  @Test
  void itCoversDeploymentRollbackAndTheTunnelCheck() {
    assertThat(readme()).contains("## Deployment").contains("terraform apply").contains("scripts/put-secrets.sh")
        .contains("rollback.yml").contains("ssh -L 9000:localhost:9000").contains("scripts/check-provider-refunds.sh");
  }

  @Test
  void itLinksEveryReportAndTheTimedRun() throws IOException {
    String readme = readme();
    try (Stream<Path> reports = Files.list(Path.of("reports"))) {
      reports.map(p -> p.getFileName().toString()).filter(n -> n.endsWith(".md"))
          .forEach(n -> assertThat(readme).as("link to reports/" + n).contains("reports/" + n));
    }
    assertThat(text("reports/readme-run.md")).containsIgnoringCase("clean clone").containsPattern("\\d+ ?min");
  }

  @Test
  void itNamesTheAiToolsAndWhereTheyWereWrong() {
    assertThat(readme()).contains("## AI tools").contains("Claude Code").containsIgnoringCase("where they were wrong");
  }

  @Test
  void itListsTheKnownLimitations() {
    assertThat(readme()).contains("## Known limitations").contains("Gemini").containsIgnoringCase("invented data")
        .containsIgnoringCase("outbound messages");
  }

  @Test
  void itShowsTheSafetyInvariantsAndTheCiRuns() {
    assertThat(readme()).contains("## Safety").contains("## CI");
  }

  /**
   * Code review U8 #11: with both image and build in docker-compose.yml, "docker compose up -d" ran
   * the last release instead of the checkout. Now the local file only builds; the prebuilt image is
   * opt-in through docker-compose.release.yml, which always pulls (never a stale local tag).
   */
  @Test
  void theLocalComposeBuildsTheCheckoutAndTheReleaseFileOptsIntoThePrebuiltImage() {
    var app = map(map(yaml("docker-compose.yml").get("services"), "services").get("app"), "app");
    assertThat(app).containsKey("build").doesNotContainKey("image");
    assertThat(String.valueOf(app.get("ports"))).contains("127.0.0.1:");
    var release = map(map(yaml("docker-compose.release.yml").get("services"), "services").get("app"), "release app");
    assertThat(release.get("image")).isEqualTo("${APP_IMAGE:-ghcr.io/junayed112/orderdesk-app:latest-good}");
    assertThat(release.get("pull_policy")).isEqualTo("always");
    assertThat(readme()).contains("docker compose -f docker-compose.yml -f docker-compose.release.yml up -d");
  }

  @Test
  void theEnvExampleNamesTheNewKeysAsPlaceholdersOnly() {
    String example = text(".env.example");
    assertThat(example).contains("APP_IMAGE=");
    // Code review U8 #8: an empty FLYWAY_USER= copied into .env stopped the app; production sets the
    // Flyway owner in its compose file instead.
    assertThat(example).doesNotContain("FLYWAY_USER").doesNotContain("FLYWAY_PASSWORD");
  }
}
