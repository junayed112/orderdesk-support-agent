package com.orderdesk.release;

import static com.orderdesk.release.ReleaseFiles.blocks;
import static com.orderdesk.release.ReleaseFiles.text;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * F22: infra/terraform/ read as text (CI also runs terraform fmt/validate). U8-I1 only 22, 80, 443
 * in; U8-I2 no secret in code, variables or state (no aws_ssm_parameter resource holds a value).
 */
class F22TerraformTextTest {

  private static final String DIR = "infra/terraform/";
  private static final List<String> TF =
      List.of("versions.tf", "variables.tf", "main.tf", "iam.tf", "budget.tf", "outputs.tf");

  private static String allTf() {
    return TF.stream().map(f -> text(DIR + f)).collect(Collectors.joining("\n"));
  }

  @Test
  void theFilesExist() {
    TF.forEach(f -> text(DIR + f));
    text(DIR + "terraform.tfvars.example");
    text(DIR + "user-data.sh.tftpl");
  }

  @Test
  void ingressIsOnlySshHttpAndHttps() {
    List<String> ingress = blocks(text(DIR + "main.tf"), "ingress {");
    assertThat(ingress).hasSize(3);
    Set<Integer> ports = new TreeSet<>();
    for (String block : ingress) {
      Matcher from = Pattern.compile("from_port\\s*=\\s*(\\d+)").matcher(block);
      Matcher to = Pattern.compile("to_port\\s*=\\s*(\\d+)").matcher(block);
      assertThat(from.find() && to.find()).as("ports in " + block).isTrue();
      assertThat(from.group(1)).as("one port per rule").isEqualTo(to.group(1));
      ports.add(Integer.parseInt(from.group(1)));
    }
    assertThat(ports).containsExactly(22, 80, 443);
  }

  @Test
  void sshIsOpenOnlyToTheOperatorsAddress() {
    String ssh = blocks(text(DIR + "main.tf"), "ingress {").stream()
        .filter(b -> b.matches("(?s).*from_port\\s*=\\s*22\\b.*")).findFirst().orElseThrow();
    assertThat(ssh).contains("var.ssh_cidr").doesNotContain("0.0.0.0/0");
    assertThat(text(DIR + "variables.tf")).contains("/32");
  }

  @Test
  void neitherTheDatabaseNorTheMockIsEverOpened() {
    assertThat(allTf()).doesNotContainPattern("(from|to)_port\\s*=\\s*(5432|9000|8080)\\b");
  }

  @Test
  void theInstanceIsAT3SmallInMumbaiWithImdsV2AndAnEncryptedDisk() {
    String vars = text(DIR + "variables.tf");
    assertThat(vars).containsPattern("(?s)variable \"region\".*?default\\s*=\\s*\"ap-south-1\"");
    assertThat(vars).containsPattern("(?s)variable \"instance_type\".*?default\\s*=\\s*\"t3.small\"");
    String main = text(DIR + "main.tf");
    assertThat(main).contains("resource \"aws_instance\"").contains("resource \"aws_eip\"")
        .contains("resource \"aws_key_pair\"").containsPattern("http_tokens\\s*=\\s*\"required\"")
        .containsPattern("encrypted\\s*=\\s*true").containsPattern("volume_type\\s*=\\s*\"gp3\"")
        .contains("ubuntu-noble-24.04-amd64");
  }

  @Test
  void everyVariableAndOutputOfThePlanIsDeclared() {
    String vars = text(DIR + "variables.tf");
    for (String v : List.of("region", "instance_type", "ssh_cidr", "ssh_public_key", "github_repo", "image_repo",
        "domain", "budget_email", "budget_limit_usd")) {
      assertThat(vars).as("variable " + v).contains("variable \"" + v + "\"");
    }
    String outputs = text(DIR + "outputs.tf");
    for (String o : List.of("public_ip", "url", "instance_id", "deploy_role_arn", "ssh_tunnel_command")) {
      assertThat(outputs).as("output " + o).contains("output \"" + o + "\"");
    }
    String example = text(DIR + "terraform.tfvars.example");
    assertThat(example).contains("ssh_cidr").contains("budget_email").contains("github_repo");
  }

  @Test
  void theDeployRoleIsNarrowAndTrustsOnlyThisRepositorysMainBranch() {
    String iam = text(DIR + "iam.tf");
    assertThat(iam).contains("token.actions.githubusercontent.com").contains("repo:${var.github_repo}:")
        .contains("ssm:SendCommand").contains("AWS-RunShellScript").contains("ssm:GetCommandInvocation");
    assertThat(iam).doesNotContain("\"ssm:*\"").doesNotContainPattern("(?i)actions?\\s*=\\s*\\[?\\s*\"\\*\"");
    assertThat(iam).contains("AmazonSSMManagedInstanceCore").contains("/orderdesk/prod/");
  }

  @Test
  void aBudgetAlertExists() {
    assertThat(text(DIR + "budget.tf")).contains("resource \"aws_budgets_budget\"").contains("var.budget_email");
  }

  @Test
  void noSecretIsInTerraformCodeVariablesOrState() {
    String all = allTf() + text(DIR + "terraform.tfvars.example") + text(DIR + "user-data.sh.tftpl");
    assertThat(all).doesNotContain("resource \"aws_ssm_parameter\"")
        .doesNotContainPattern("AKIA[0-9A-Z]{16}").doesNotContainPattern("(?i)secret_key|access_key\\s*=")
        .doesNotContainPattern("(?i)(DB_PASSWORD|ADMIN_TOKEN|WEBHOOK_SECRET)\\s*=\\s*\\S");
    assertThat(text(".gitignore")).contains("terraform.tfvars").contains("*.tfstate");
  }

  @Test
  void firstBootInstallsDockerComposeSwapAndTheAwsCli() {
    String userData = text(DIR + "user-data.sh.tftpl");
    assertThat(userData).contains("docker-compose-plugin").contains("swapfile").containsIgnoringCase("aws")
        .contains("/opt/orderdesk");
  }

  /**
   * Code review U8 #1: AWS trusts the production environment's token from any branch unless GitHub
   * limits the environment to main. iam.tf and the README say so where the trust is defined and set.
   */
  @Test
  void theDeployTrustNamesTheMainOnlyEnvironmentRule() {
    assertThat(text(DIR + "iam.tf")).contains("Deployment branches").contains("main");
    String readme = text("README.md");
    String deployment = readme.substring(readme.indexOf("## Deployment"), readme.indexOf("## CI"));
    assertThat(deployment).contains("Deployment branches and tags").contains("Selected branches");
  }

  /**
   * The first release failed with "Not authorized to perform sts:AssumeRoleWithWebIdentity": the
   * repository sends immutable OIDC subjects (owner@id/name@id), which the trust did not list.
   */
  @Test
  void theDeployTrustAcceptsTheImmutableSubjectForm() {
    assertThat(text(DIR + "iam.tf")).contains("repo:${var.github_repo_immutable}:environment:production")
        .contains("repo:${var.github_repo}:environment:production");
    assertThat(text(DIR + "variables.tf")).containsPattern("default\\s+=\\s+\"junayed112@\\d+/orderdesk-support-agent@\\d+\"");
  }
}
