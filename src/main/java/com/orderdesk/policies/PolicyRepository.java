package com.orderdesk.policies;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** {@code policy_version}: insert and read only (the table rejects updates and deletes). */
@Repository
public class PolicyRepository {

  private static final String COLUMNS =
      "id, tenant, version, effective_from, text, rules::text as rules, created_by, created_at";

  private final JdbcClient jdbc;

  public PolicyRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  /** Serialises version numbering for one tenant until the transaction ends. */
  public void lockTenant(String tenant) {
    jdbc.sql("select pg_advisory_xact_lock(hashtext('policy:' || :tenant))")
        .param("tenant", tenant)
        .query()
        .singleRow();
  }

  public boolean hasSeedVersions(String tenant) {
    return jdbc.sql(
            "select exists (select 1 from policy_version where tenant = :tenant and created_by = 'seed')")
        .param("tenant", tenant)
        .query(Boolean.class)
        .single();
  }

  public int maxVersion(String tenant) {
    return jdbc.sql("select coalesce(max(version), 0) from policy_version where tenant = :tenant")
        .param("tenant", tenant)
        .query(Integer.class)
        .single();
  }

  public PolicyVersion insert(
      String tenant,
      int version,
      Instant effectiveFrom,
      String text,
      PolicyRules rules,
      String createdBy,
      Instant createdAt) {
    long id =
        jdbc.sql(
                """
                insert into policy_version (tenant, version, effective_from, text, rules, created_by, created_at)
                values (:tenant, :version, :effectiveFrom, :text, cast(:rules as jsonb), :createdBy, :createdAt)
                returning id
                """)
            .param("tenant", tenant)
            .param("version", version)
            .param("effectiveFrom", utc(effectiveFrom))
            .param("text", text)
            .param("rules", PolicyRulesJson.write(rules))
            .param("createdBy", createdBy)
            .param("createdAt", utc(createdAt))
            .query(Long.class)
            .single();
    return new PolicyVersion(id, tenant, version, effectiveFrom, text, rules, createdBy, createdAt);
  }

  /** Oldest first. */
  public List<PolicyVersion> list(String tenant) {
    return jdbc.sql(
            "select " + COLUMNS + " from policy_version where tenant = :tenant order by version")
        .param("tenant", tenant)
        .query(PolicyRepository::map)
        .list();
  }

  /** The latest {@code effective_from <= at}; on equal dates the higher version. */
  public Optional<PolicyVersion> inForce(String tenant, Instant at) {
    return jdbc.sql(
            "select "
                + COLUMNS
                + " from policy_version where tenant = :tenant and effective_from <= :at"
                + " order by effective_from desc, version desc limit 1")
        .param("tenant", tenant)
        .param("at", utc(at))
        .query(PolicyRepository::map)
        .optional();
  }

  private static PolicyVersion map(ResultSet rs, int row) throws SQLException {
    return new PolicyVersion(
        rs.getLong("id"),
        rs.getString("tenant"),
        rs.getInt("version"),
        rs.getObject("effective_from", OffsetDateTime.class).toInstant(),
        rs.getString("text"),
        PolicyRulesJson.parse(rs.getString("rules")),
        rs.getString("created_by"),
        rs.getObject("created_at", OffsetDateTime.class).toInstant());
  }

  private static OffsetDateTime utc(Instant at) {
    return OffsetDateTime.ofInstant(at, ZoneOffset.UTC);
  }
}
