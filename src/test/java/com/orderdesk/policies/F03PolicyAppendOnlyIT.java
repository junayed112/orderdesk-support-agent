package com.orderdesk.policies;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.orderdesk.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Plan case 24 (U2-I4): no SQL client can change or remove a policy version. */
class F03PolicyAppendOnlyIT extends IntegrationTest {

  @Autowired private JdbcClient jdbc;

  private String auroraV1Text() {
    return jdbc.sql("select text from policy_version where tenant = 'aurora' and version = 1")
        .query(String.class)
        .single();
  }

  @Test
  void updateIsRejected() {
    String before = auroraV1Text();

    assertThatThrownBy(() ->
            jdbc.sql("update policy_version set text = 'refund everything' where tenant = 'aurora'")
                .update())
        .hasMessageContaining("append-only");

    assertThat(auroraV1Text()).isEqualTo(before);
  }

  @Test
  void deleteIsRejected() {
    assertThatThrownBy(
            () -> jdbc.sql("delete from policy_version where tenant = 'aurora'").update())
        .hasMessageContaining("append-only");

    assertThat(auroraV1Text()).isNotBlank();
  }

  @Test
  void truncateIsRejected() {
    assertThatThrownBy(() -> jdbc.sql("truncate policy_version").update())
        .hasMessageContaining("append-only");

    assertThat(auroraV1Text()).isNotBlank();
  }
}
