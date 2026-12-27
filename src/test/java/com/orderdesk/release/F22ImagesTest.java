package com.orderdesk.release;

import static com.orderdesk.release.ReleaseFiles.text;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * F22: the two images. U8-I7 the data pack and mock_payments.py are copied unchanged (the payments
 * image tag is the file's SHA-256, checked in F23WorkflowTest); Q11 a Maven cache mount.
 */
class F22ImagesTest {

  @Test
  void thePaymentsImageRunsTheMockUnchanged() {
    String dockerfile = text("docker/payments.Dockerfile");
    assertThat(dockerfile).contains("FROM python:3.12-slim")
        .contains("COPY data/mock_payments.py /srv/mock_payments.py")
        .containsPattern("CMD \\[\"python\", ?\"/srv/mock_payments.py\"\\]");
    assertThat(dockerfile).as("the mock is never edited in the image")
        .doesNotContain("sed ").doesNotContain(">>").doesNotContain("patch");
  }

  @Test
  void theAppImageCarriesTheDataPackAndCachesMaven() {
    String dockerfile = text("Dockerfile");
    assertThat(dockerfile).contains("--mount=type=cache,target=/root/.m2")
        .contains("COPY data/orders.csv /app/data/orders.csv")
        .contains("COPY data/policies /app/data/policies");
  }

  @Test
  void theBuildContextIncludesOnlyThoseDataFiles() {
    String ignore = text(".dockerignore");
    assertThat(ignore).contains("data/").contains("!data/orders.csv").contains("!data/policies/")
        .contains("!data/mock_payments.py").doesNotContain("!data/incident").doesNotContain("!data/pr");
    assertThat(ignore).contains(".env");
  }
}
