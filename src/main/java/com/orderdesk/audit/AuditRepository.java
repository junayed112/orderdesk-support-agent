package com.orderdesk.audit;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** SQL for {@code audit_entry}. Insert only; every read is filtered by tenant. */
@Repository
public class AuditRepository {

  private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {};

  private final JdbcClient jdbc;
  private final ObjectMapper json;

  /** Sum of {@code cost_usd} on the {@code llm.call} rows of one event (0 when none). */
  public java.math.BigDecimal modelCost(String tenant, String eventId) {
    return jdbc.sql(
            "select coalesce(sum(cost_usd), 0) from audit_entry where tenant = :tenant"
                + " and action = 'llm.call' and subject_type = 'EVENT' and subject_id = :eventId")
        .param("tenant", tenant)
        .param("eventId", eventId)
        .query(java.math.BigDecimal.class)
        .single();
  }

  public AuditRepository(JdbcClient jdbc, ObjectMapper json) {
    this.jdbc = jdbc;
    this.json = json;
  }

  public void insert(AuditEntry e) {
    jdbc.sql(
            """
            insert into audit_entry (id, at, tenant, actor_type, actor_id, action, subject_type,
                subject_id, inputs, output, policy_version, model, cost_usd, latency_ms, trace_id)
            values (:id, :at, :tenant, :actorType, :actorId, :action, :subjectType,
                :subjectId, cast(:inputs as jsonb), cast(:output as jsonb), :policyVersion, :model,
                :costUsd, :latencyMs, :traceId)
            """)
        .param("id", e.id())
        .param("at", OffsetDateTime.ofInstant(e.at(), ZoneOffset.UTC))
        .param("tenant", e.tenant())
        .param("actorType", e.actorType().name())
        .param("actorId", e.actorId())
        .param("action", e.action())
        .param("subjectType", e.subjectType().name())
        .param("subjectId", e.subjectId())
        .param("inputs", toJson(e.inputs()))
        .param("output", toJson(e.output()))
        .param("policyVersion", e.policyVersion())
        .param("model", e.model())
        .param("costUsd", e.costUsd())
        .param("latencyMs", e.latencyMs())
        .param("traceId", e.traceId())
        .update();
  }

  public List<AuditEntry> find(AuditQuery q) {
    StringBuilder sql = new StringBuilder("select * from audit_entry where tenant = :tenant");
    Map<String, Object> params = new LinkedHashMap<>();
    params.put("tenant", q.tenant());
    matchId(sql, params, q.eventId(), SubjectType.EVENT, "eventIds", "event");
    matchId(sql, params, q.orderId(), SubjectType.ORDER, "orderIds", "order");
    matchId(sql, params, q.refundId(), SubjectType.REFUND, "refundIds", "refund");
    if (q.from() != null) {
      sql.append(" and at >= :from");
      params.put("from", OffsetDateTime.ofInstant(q.from(), ZoneOffset.UTC));
    }
    if (q.to() != null) {
      sql.append(" and at < :to");
      params.put("to", OffsetDateTime.ofInstant(q.to(), ZoneOffset.UTC));
    }
    sql.append(" order by at desc, id limit :limit");
    params.put("limit", q.limit());
    return jdbc.sql(sql.toString()).params(params).query(this::map).list();
  }

  /** Matches rows whose subject is this id, or whose inputs list it under {@code inputsKey}. */
  private void matchId(
      StringBuilder sql, Map<String, Object> params, String id, SubjectType type,
      String inputsKey, String name) {
    if (id == null) {
      return;
    }
    sql.append(" and ((subject_type = :")
        .append(name).append("Type and subject_id = :").append(name)
        .append("Id) or inputs @> cast(:").append(name).append("Inputs as jsonb))");
    params.put(name + "Type", type.name());
    params.put(name + "Id", id);
    params.put(name + "Inputs", toJson(Map.of(inputsKey, List.of(id))));
  }

  private AuditEntry map(ResultSet rs, int row) throws SQLException {
    int latency = rs.getInt("latency_ms");
    Integer latencyMs = rs.wasNull() ? null : latency;
    return new AuditEntry(
        rs.getObject("id", UUID.class),
        rs.getObject("at", OffsetDateTime.class).toInstant(),
        rs.getString("tenant"),
        ActorType.valueOf(rs.getString("actor_type")),
        rs.getString("actor_id"),
        rs.getString("action"),
        SubjectType.valueOf(rs.getString("subject_type")),
        rs.getString("subject_id"),
        fromJson(rs.getString("inputs")),
        fromJson(rs.getString("output")),
        rs.getString("policy_version"),
        rs.getString("model"),
        rs.getBigDecimal("cost_usd"),
        latencyMs,
        rs.getString("trace_id"));
  }

  private String toJson(Map<String, Object> value) {
    try {
      return json.writeValueAsString(value);
    } catch (JsonProcessingException e) {
      throw new IllegalArgumentException("audit data is not serialisable as JSON", e);
    }
  }

  private Map<String, Object> fromJson(String value) {
    try {
      return json.readValue(value, MAP);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("audit_entry holds invalid JSON", e);
    }
  }
}
