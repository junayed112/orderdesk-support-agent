package com.orderdesk.handover;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** {@code handover} rows. Every query names the tenant (invariant 1). */
@Repository
public class HandoverRepository {

  private static final String COLUMNS =
      "id, tenant, from_e164, reason, notes::text as notes, status, opened_event_id, created_at,"
          + " closed_at, closed_by";
  private static final TypeReference<List<HandoverNote>> NOTES = new TypeReference<>() {};

  private final JdbcClient jdbc;
  private final ObjectMapper json;

  public HandoverRepository(JdbcClient jdbc, ObjectMapper json) {
    this.jdbc = jdbc;
    this.json = json;
  }

  public Optional<Handover> findOpen(String tenant, String fromE164) {
    return jdbc.sql("select " + COLUMNS + " from handover where tenant = :tenant and from_e164 = :from"
            + " and status = 'OPEN'")
        .param("tenant", tenant)
        .param("from", fromE164)
        .query(this::map)
        .optional();
  }

  public Optional<Handover> find(String tenant, UUID id) {
    return jdbc.sql("select " + COLUMNS + " from handover where tenant = :tenant and id = :id")
        .param("tenant", tenant)
        .param("id", id)
        .query(this::map)
        .optional();
  }

  /**
   * Opens a handover unless one is already open for the conversation. A concurrent insert waits
   * for the other transaction and then does nothing (the partial unique index decides).
   */
  public boolean insertIfNoneOpen(UUID id, String tenant, String fromE164, HandoverReason reason,
      HandoverNote first, Instant now) {
    return jdbc.sql(
            """
            insert into handover (id, tenant, from_e164, reason, notes, status, opened_event_id, created_at)
            values (:id, :tenant, :from, :reason, cast(:notes as jsonb), 'OPEN', :eventId, :now)
            on conflict (tenant, from_e164) where status = 'OPEN' do nothing
            """)
        .param("id", id)
        .param("tenant", tenant)
        .param("from", fromE164)
        .param("reason", reason.name())
        .param("notes", write(List.of(first)))
        .param("eventId", first.eventId())
        .param("now", utc(now))
        .update() == 1;
  }

  /** Appends a note to the conversation's open handover; empty if none is open. */
  public Optional<UUID> addNote(String tenant, String fromE164, HandoverNote note) {
    return jdbc.sql(
            """
            update handover set notes = notes || cast(:note as jsonb)
            where tenant = :tenant and from_e164 = :from and status = 'OPEN'
            returning id
            """)
        .param("tenant", tenant)
        .param("from", fromE164)
        .param("note", write(List.of(note)))
        .query(UUID.class)
        .optional();
  }

  /** Closes an open handover; false when it is not open (or does not exist). */
  public boolean close(String tenant, UUID id, String closedBy, HandoverNote note, Instant now) {
    return jdbc.sql(
            """
            update handover set status = 'CLOSED', closed_at = :now, closed_by = :by,
                                notes = notes || cast(:note as jsonb)
            where tenant = :tenant and id = :id and status = 'OPEN'
            """)
        .param("tenant", tenant)
        .param("id", id)
        .param("by", closedBy)
        .param("note", write(List.of(note)))
        .param("now", utc(now))
        .update() == 1;
  }

  public List<Handover> list(String tenant, HandoverStatus status, int limit) {
    return jdbc.sql("select " + COLUMNS + " from handover where tenant = :tenant"
            + (status == null ? "" : " and status = :status")
            + " order by created_at desc, id limit :limit")
        .param("tenant", tenant)
        .param("status", status == null ? null : status.name())
        .param("limit", limit)
        .query(this::map)
        .list();
  }

  private Handover map(ResultSet rs, int row) throws SQLException {
    OffsetDateTime closed = rs.getObject("closed_at", OffsetDateTime.class);
    return new Handover(
        rs.getObject("id", UUID.class),
        rs.getString("tenant"),
        rs.getString("from_e164"),
        HandoverReason.valueOf(rs.getString("reason")),
        read(rs.getString("notes")),
        HandoverStatus.valueOf(rs.getString("status")),
        rs.getString("opened_event_id"),
        rs.getObject("created_at", OffsetDateTime.class).toInstant(),
        closed == null ? null : closed.toInstant(),
        rs.getString("closed_by"));
  }

  private String write(List<HandoverNote> notes) {
    try {
      return json.writeValueAsString(notes);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException(e);
    }
  }

  private List<HandoverNote> read(String notes) {
    try {
      return json.readValue(notes, NOTES);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("unreadable handover notes", e);
    }
  }

  private static OffsetDateTime utc(Instant at) {
    return OffsetDateTime.ofInstant(at, ZoneOffset.UTC);
  }
}
