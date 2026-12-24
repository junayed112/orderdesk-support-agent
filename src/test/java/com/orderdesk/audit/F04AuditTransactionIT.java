package com.orderdesk.audit;

import static com.orderdesk.audit.AuditTestData.orderDecision;
import static com.orderdesk.audit.AuditTestData.uniqueAction;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.orderdesk.support.IntegrationTest;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

/** Plan cases 12 and 13 (U1-I2): nothing happens unaudited. */
class F04AuditTransactionIT extends IntegrationTest {

  @Autowired private AuditService audit;
  @Autowired private TransactionTemplate tx;
  @Autowired private JdbcClient jdbc;

  /** Stands in for a business table of a later unit. */
  @BeforeEach
  void createBusinessTable() {
    jdbc.sql("create table if not exists u1_business_change (id text primary key)").update();
  }

  private int businessRows(String id) {
    return jdbc.sql("select count(*) from u1_business_change where id = :id")
        .param("id", id)
        .query(Integer.class)
        .single();
  }

  private int auditRows(String action) {
    return jdbc.sql("select count(*) from audit_entry where action = :action")
        .param("action", action)
        .query(Integer.class)
        .single();
  }

  @Test
  void businessChangeAndAuditCommitTogether() {
    String id = UUID.randomUUID().toString();
    String action = uniqueAction("order.cancelled");

    tx.executeWithoutResult(
        status -> {
          jdbc.sql("insert into u1_business_change(id) values (:id)").param("id", id).update();
          audit.record(orderDecision("aurora", "ORD-2002", "e03", action));
        });

    assertThat(businessRows(id)).isEqualTo(1);
    assertThat(auditRows(action)).isEqualTo(1);
  }

  @Test
  void failedAuditWriteRollsBackTheBusinessChange() {
    String id = UUID.randomUUID().toString();
    String action = uniqueAction("order.cancelled");

    // "nosuch" is not in the tenant table: the audit insert fails on the FK (Q3).
    assertThatThrownBy(
            () ->
                tx.executeWithoutResult(
                    status -> {
                      jdbc.sql("insert into u1_business_change(id) values (:id)")
                          .param("id", id)
                          .update();
                      audit.record(orderDecision("nosuch", "ORD-2002", "e03", action));
                    }))
        .isInstanceOf(DataAccessException.class);

    assertThat(businessRows(id)).as("business change must roll back").isZero();
    assertThat(auditRows(action)).isZero();
  }

  @Test
  void recordOutsideATransactionIsRefused() {
    String action = uniqueAction("order.cancelled");

    assertThatThrownBy(() -> audit.record(orderDecision("aurora", "ORD-2002", "e03", action)))
        .isInstanceOf(IllegalTransactionStateException.class);

    assertThat(auditRows(action)).isZero();
  }
}
