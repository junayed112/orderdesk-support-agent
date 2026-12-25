package com.orderdesk.orders;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** {@code import_run} and {@code import_issue}: the history of imports and what each reported. */
@Repository
public class ImportRunRepository {

  private final JdbcClient jdbc;
  private final NamedParameterJdbcTemplate named;
  private final ObjectMapper json;

  public ImportRunRepository(JdbcClient jdbc, NamedParameterJdbcTemplate named, ObjectMapper json) {
    this.jdbc = jdbc;
    this.named = named;
    this.json = json;
  }

  public void insertRun(
      UUID id,
      Instant startedAt,
      Instant finishedAt,
      String source,
      String sha256,
      ImportStatus status,
      String error,
      CleaningCounts counts,
      String actor) {
    jdbc.sql(
            """
            insert into import_run (id, started_at, finished_at, source, sha256, status, error, counts, actor)
            values (:id, :startedAt, :finishedAt, :source, :sha256, :status, :error, cast(:counts as jsonb), :actor)
            """)
        .param("id", id)
        .param("startedAt", utc(startedAt))
        .param("finishedAt", utc(finishedAt))
        .param("source", source)
        .param("sha256", sha256)
        .param("status", status.name())
        .param("error", error)
        .param("counts", toJson(counts))
        .param("actor", actor)
        .update();
  }

  public void insertIssues(UUID importId, List<ImportIssue> issues) {
    MapSqlParameterSource[] batch =
        issues.stream()
            .map(i ->
                new MapSqlParameterSource()
                    .addValue("importId", importId)
                    .addValue("line", i.line())
                    .addValue("tenant", i.tenant())
                    .addValue("orderId", i.orderId())
                    .addValue("raw", i.raw())
                    .addValue("outcome", i.outcome().name())
                    .addValue("reason", i.reason()))
            .toArray(MapSqlParameterSource[]::new);
    named.batchUpdate(
        "insert into import_issue (import_id, source_line, tenant, order_id, raw, outcome, reason)"
            + " values (:importId, :line, :tenant, :orderId, :raw, :outcome, :reason)",
        batch);
  }

  /** The most recent run (any status), with its issues in line order. */
  /**
   * The report to show: the latest SUCCEEDED run (the data in the table came from it), or, when no
   * import has succeeded yet, the latest FAILED run so its error is visible.
   */
  public Optional<ImportSummary> latest() {
    return summary("order by (status = 'SUCCEEDED') desc, ordinal desc limit 1", null);
  }

  /** One run by id. */
  public ImportSummary find(UUID importId) {
    return summary("where id = :id", importId).orElseThrow();
  }

  private Optional<ImportSummary> summary(String clause, UUID id) {
    var spec =
        jdbc.sql(
            "select id, source, sha256, started_at, status, error, counts::text as counts from import_run "
                + clause);
    if (id != null) {
      spec = spec.param("id", id);
    }
    return spec.query((rs, n) ->
            new ImportSummary(
                rs.getObject("id", UUID.class),
                rs.getString("source"),
                rs.getString("sha256"),
                rs.getObject("started_at", OffsetDateTime.class).toInstant(),
                ImportStatus.valueOf(rs.getString("status")),
                rs.getString("error"),
                fromJson(rs.getString("counts")),
                List.of()))
        .optional()
        .map(s ->
            new ImportSummary(
                s.importId(),
                s.source(),
                s.sha256(),
                s.startedAt(),
                s.status(),
                s.error(),
                s.counts(),
                issues(s.importId())));
  }

  private List<ImportSummary.Issue> issues(UUID importId) {
    return jdbc.sql(
            "select source_line, tenant, order_id, outcome, reason from import_issue"
                + " where import_id = :id order by source_line, id")
        .param("id", importId)
        .query((rs, n) ->
            new ImportSummary.Issue(
                rs.getInt("source_line"),
                rs.getString("tenant"),
                rs.getString("order_id"),
                IssueOutcome.valueOf(rs.getString("outcome")),
                rs.getString("reason")))
        .list();
  }

  private static OffsetDateTime utc(Instant at) {
    return at == null ? null : OffsetDateTime.ofInstant(at, ZoneOffset.UTC);
  }

  private String toJson(CleaningCounts counts) {
    try {
      return json.writeValueAsString(
          counts == null ? new CleaningCounts(0, 0, 0, 0, 0, 0, 0) : counts);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException(e);
    }
  }

  private CleaningCounts fromJson(String text) {
    try {
      return json.readValue(text, CleaningCounts.class);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException(e);
    }
  }
}
