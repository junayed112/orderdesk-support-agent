package com.orderdesk.audit;

import static com.orderdesk.audit.AuditTestData.orderDecision;
import static com.orderdesk.audit.AuditTestData.uniqueAction;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.orderdesk.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/** Plan case 11 (U1-I1): no client can change or remove an audit row. */
class F04AuditAppendOnlyIT extends IntegrationTest {

  @Autowired private AuditService audit;
  @Autowired private TransactionTemplate tx;
  @Autowired private JdbcClient jdbc;

  private AuditEntry recordOne() {
    String action = uniqueAction("refund.approved");
    return tx.execute(status -> audit.record(orderDecision("aurora", "ORD-2001", "e01", action)));
  }

  private int rowsWithId(AuditEntry entry) {
    return jdbc.sql("select count(*) from audit_entry where id = :id")
        .param("id", entry.id())
        .query(Integer.class)
        .single();
  }

  @Test
  void updateIsRejected() {
    AuditEntry entry = recordOne();

    assertThatThrownBy(
            () ->
                jdbc.sql("update audit_entry set action = 'tampered' where id = :id")
                    .param("id", entry.id())
                    .update())
        .hasMessageContaining("append-only");

    String action =
        jdbc.sql("select action from audit_entry where id = :id")
            .param("id", entry.id())
            .query(String.class)
            .single();
    assertThat(action).isEqualTo(entry.action());
  }

  @Test
  void deleteIsRejected() {
    AuditEntry entry = recordOne();

    assertThatThrownBy(
            () -> jdbc.sql("delete from audit_entry where id = :id").param("id", entry.id()).update())
        .hasMessageContaining("append-only");

    assertThat(rowsWithId(entry)).isEqualTo(1);
  }

  @Test
  void truncateIsRejected() {
    AuditEntry entry = recordOne();

    assertThatThrownBy(() -> jdbc.sql("truncate audit_entry").update())
        .hasMessageContaining("append-only");

    assertThat(rowsWithId(entry)).isEqualTo(1);
  }
}
