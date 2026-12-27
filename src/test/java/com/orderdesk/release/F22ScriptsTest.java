package com.orderdesk.release;

import static org.assertj.core.api.Assertions.assertThat;

import com.orderdesk.support.Bash;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * F22 / F23 scripts that need AWS run here in their offline modes. U8-I4 a deploy that cannot prove
 * health leaves the previous tag running; U8-I2 put-secrets never prints a secret value.
 */
class F22ScriptsTest {

  @Test
  void deployOnHostRestoresThePreviousTagWhenTheNewOneIsUnhealthy() {
    Bash.Result r = Bash.run("infra/server/deploy-on-host.sh", "--self-test");
    assertThat(r.exitCode()).as(r.output()).isZero();
    assertThat(r.output()).contains("ok   unhealthy tag rolled back to the previous tag")
        .contains("ok   healthy tag becomes the current tag")
        // Code review U8 #10: a refused secret leaves no half-written file of secrets behind.
        .contains("ok   a refused secret leaves no temporary file").doesNotContain("FAIL");
  }

  @Test
  void deployShipsTheHostScriptAndComposeThroughSsmWithTheTag() {
    Bash.Result r = Bash.run(Map.of("INSTANCE_ID", "i-0123456789abcdef0", "AWS_REGION", "ap-south-1"),
        "scripts/deploy.sh", "--dry-run", "abc1234");
    assertThat(r.exitCode()).as(r.output()).isZero();
    assertThat(r.output()).contains("ssm send-command").contains("i-0123456789abcdef0")
        .contains("AWS-RunShellScript").contains("abc1234").contains("ap-south-1");
  }

  @Test
  void deployRefusesWithoutATag() {
    Bash.Result r = Bash.run(Map.of("INSTANCE_ID", "i-0123456789abcdef0", "AWS_REGION", "ap-south-1"),
        "scripts/deploy.sh", "--dry-run");
    assertThat(r.exitCode()).isNotZero();
  }

  @Test
  void putSecretsNamesEveryParameterAndNeverPrintsAGivenValue() {
    Bash.Result r = Bash.run(Map.of("DB_PASSWORD", "f22-not-printed-1", "ADMIN_TOKEN", "f22-not-printed-2"),
        "scripts/put-secrets.sh", "--dry-run");
    assertThat(r.exitCode()).as(r.output()).isZero();
    for (String name : new String[] {"DB_PASSWORD", "DB_APP_PASSWORD", "ADMIN_TOKEN", "WEBHOOK_SECRET",
        "APPROVERS_JSON", "ANTHROPIC_API_KEY", "SECONDARY_API_KEY", "SECONDARY_BASE_URL", "SECONDARY_MODEL"}) {
      assertThat(r.output()).contains("/orderdesk/prod/" + name);
    }
    assertThat(r.output()).doesNotContain("f22-not-printed-1").doesNotContain("f22-not-printed-2");
  }
}
