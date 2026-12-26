package com.orderdesk.core.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

/** F16 / plan Q2: approvers come from {@code APPROVERS_JSON}, with BCrypt hashes only. */
class F16ApproverDirectoryTest {

  private static final String HASH = new BCryptPasswordEncoder().encode("test-only");

  @Test
  void approversWithBcryptHashesAndTenantsAreRead() {
    ApproverDirectory d = ApproverDirectory.parse(
        "[{\"username\":\"alice\",\"passwordHash\":\"" + HASH + "\",\"tenants\":[\"aurora\"]},"
            + "{\"username\":\"bob\",\"passwordHash\":\"" + HASH + "\",\"tenants\":[\"bytekart\",\"greenleaf\"]}]",
        Set.of("aurora", "bytekart", "greenleaf"));

    assertThat(d.find("alice")).hasValueSatisfying(a -> assertThat(a.tenants()).containsExactly("aurora"));
    assertThat(d.find("bob")).hasValueSatisfying(a -> assertThat(a.tenants())
        .containsExactlyInAnyOrder("bytekart", "greenleaf"));
    assertThat(d.find("mallory")).isEmpty();
    assertThat(d.mayApprove("alice", "aurora")).isTrue();
    assertThat(d.mayApprove("alice", "bytekart")).isFalse();
  }

  @Test
  void noApproversIsAllowedAndMeansNobodyCanApprove() {
    assertThat(ApproverDirectory.parse("[]", Set.of("aurora")).find("alice")).isEmpty();
    assertThat(ApproverDirectory.parse(null, Set.of("aurora")).find("alice")).isEmpty();
  }

  @Test
  void aPlaintextOrMissingPasswordStopsTheApp() {
    assertThatThrownBy(() -> ApproverDirectory.parse(
        "[{\"username\":\"alice\",\"passwordHash\":\"secret123\",\"tenants\":[\"aurora\"]}]", Set.of("aurora")))
        .isInstanceOf(IllegalStateException.class).hasMessageContaining("BCrypt")
        .hasMessageNotContaining("secret123");
    assertThatThrownBy(() -> ApproverDirectory.parse(
        "[{\"username\":\"alice\",\"tenants\":[\"aurora\"]}]", Set.of("aurora")))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void anUnknownTenantOrNoTenantStopsTheApp() {
    assertThatThrownBy(() -> ApproverDirectory.parse(
        "[{\"username\":\"alice\",\"passwordHash\":\"" + HASH + "\",\"tenants\":[\"acme\"]}]", Set.of("aurora")))
        .isInstanceOf(IllegalStateException.class).hasMessageContaining("acme");
    assertThatThrownBy(() -> ApproverDirectory.parse(
        "[{\"username\":\"alice\",\"passwordHash\":\"" + HASH + "\",\"tenants\":[]}]", Set.of("aurora")))
        .isInstanceOf(IllegalStateException.class);
  }
}
