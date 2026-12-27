package com.orderdesk.release;

import static com.orderdesk.release.ReleaseFiles.list;
import static com.orderdesk.release.ReleaseFiles.map;
import static com.orderdesk.release.ReleaseFiles.on;
import static com.orderdesk.release.ReleaseFiles.text;
import static com.orderdesk.release.ReleaseFiles.yaml;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * F23: the GitHub Actions workflows. U8-I3 nothing is deployed unless test and the eval gate passed
 * for that commit; a failing smoke test rolls back; one deploy at a time; no AWS keys in GitHub.
 */
class F23WorkflowTest {

  private static final String RELEASE = ".github/workflows/release.yml";
  private static final String CI = ".github/workflows/ci.yml";
  private static final String ROLLBACK = ".github/workflows/rollback.yml";

  private static Map<String, Object> jobs(String file) {
    return map(yaml(file).get("jobs"), file + " jobs");
  }

  private static Map<String, Object> job(String file, String name) {
    return map(jobs(file).get(name), file + " job " + name);
  }

  private static void assertProductionConcurrency(String file) {
    Map<String, Object> concurrency = map(yaml(file).get("concurrency"), file + " concurrency");
    assertThat(concurrency.get("group")).isEqualTo("production");
    assertThat(concurrency.get("cancel-in-progress")).isEqualTo(false);
  }

  @Test
  void releaseRunsOnlyOnPushToMain() {
    Map<String, Object> push = map(on(yaml(RELEASE)).get("push"), "on.push");
    assertThat(list(push.get("branches"))).containsExactly("main");
  }

  @Test
  void releaseChainsTestEvalImageDeploySmokeAndRollback() {
    assertThat(jobs(RELEASE)).containsKeys("test", "eval", "image", "deploy", "smoke", "rollback");
    assertThat(list(job(RELEASE, "eval").get("needs"))).contains("test");
    assertThat(list(job(RELEASE, "image").get("needs"))).contains("eval");
    assertThat(list(job(RELEASE, "deploy").get("needs"))).contains("image");
    assertThat(list(job(RELEASE, "smoke").get("needs"))).contains("deploy");
    assertThat(list(job(RELEASE, "rollback").get("needs"))).contains("smoke");
    assertThat(String.valueOf(job(RELEASE, "rollback").get("if"))).contains("failure()");
  }

  @Test
  void releaseRunsTheRealTestsAndTheEvalGate() {
    assertThat(String.valueOf(job(RELEASE, "test"))).contains("./mvnw -B test");
    assertThat(String.valueOf(job(RELEASE, "eval"))).contains("./mvnw -B verify -Peval");
  }

  @Test
  void releaseDeploysThroughOidcIntoTheProductionEnvironmentOneAtATime() {
    assertProductionConcurrency(RELEASE);
    Object env = job(RELEASE, "deploy").get("environment");
    assertThat(env instanceof Map<?, ?> m ? m.get("name") : env).isEqualTo("production");
    String deploy = String.valueOf(job(RELEASE, "deploy"));
    assertThat(deploy).contains("id-token=write").contains("role-to-assume").contains("scripts/deploy.sh");
    assertThat(String.valueOf(job(RELEASE, "smoke"))).contains("scripts/smoke.sh");
    assertThat(String.valueOf(job(RELEASE, "rollback"))).contains("scripts/deploy.sh").contains("scripts/smoke.sh");
  }

  @Test
  void releasePushesTheImagesByCommitAndTheMockByItsChecksum() {
    String image = String.valueOf(job(RELEASE, "image"));
    assertThat(image).contains("packages=write").contains("orderdesk-app").contains("orderdesk-payments")
        .contains("github.sha");
    assertThat(text(RELEASE)).contains("sha256sum data/mock_payments.py").contains("latest-good");
  }

  @Test
  void noWorkflowHoldsAwsKeys() {
    for (String f : new String[] {RELEASE, CI, ROLLBACK}) {
      assertThat(text(f)).doesNotContain("aws-secret-access-key").doesNotContain("aws-access-key-id")
          .doesNotContainPattern("AKIA[0-9A-Z]{16}");
    }
  }

  @Test
  void ciRunsOnBranchesAndPullRequestsWithTheGateAndTheInfraChecks() {
    Map<String, Object> on = on(yaml(CI));
    assertThat(on).containsKey("pull_request");
    assertThat(list(map(on.get("push"), "on.push").get("branches-ignore"))).containsExactly("main");
    assertThat(jobs(CI)).containsKeys("test", "eval", "infra");
    assertThat(list(job(CI, "eval").get("needs"))).contains("test");
    String eval = String.valueOf(job(CI, "eval"));
    assertThat(eval).contains("./mvnw -B verify -Peval").contains("actions/upload-artifact").contains("reports/eval-report");
    String infra = String.valueOf(job(CI, "infra"));
    assertThat(infra).contains("terraform fmt -check").contains("terraform validate")
        .contains("docker compose -f infra/compose/docker-compose.prod.yml config").contains("shellcheck")
        .contains("--self-test");
  }

  @Test
  void rollbackTakesARequiredTagChecksItThenDeploysAndSmokes() {
    Map<String, Object> dispatch = map(on(yaml(ROLLBACK)).get("workflow_dispatch"), "workflow_dispatch");
    Map<String, Object> tag = map(map(dispatch.get("inputs"), "inputs").get("tag"), "inputs.tag");
    assertThat(tag.get("required")).isEqualTo(true);
    assertProductionConcurrency(ROLLBACK);
    assertThat(jobs(ROLLBACK)).containsKeys("check", "deploy", "smoke");
    assertThat(String.valueOf(job(ROLLBACK, "check"))).contains("manifest inspect");
    assertThat(list(job(ROLLBACK, "deploy").get("needs"))).contains("check");
    assertThat(list(job(ROLLBACK, "smoke").get("needs"))).contains("deploy");
  }

  @Test
  void theGuardWorkflowIsUnchanged() {
    assertThat(text(".github/workflows/guard.yml")).contains("scripts/verify-data.sh").contains("gitleaks");
  }
}
