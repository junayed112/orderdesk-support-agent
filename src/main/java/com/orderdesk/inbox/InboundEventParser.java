package com.orderdesk.inbox;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.orderdesk.orders.PhoneNormalizer;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Strict parsing of one {@code events.jsonl} line. Types are checked on the JSON tree (no "1" for
 * 1, no 1.0), unknown fields are refused, and every problem is reported with its field name.
 */
public class InboundEventParser {

  private static final Set<String> FIELDS =
      Set.of("event_id", "tenant", "from", "seq", "sent_at", "text");
  private static final Pattern EVENT_ID = Pattern.compile("^[A-Za-z0-9._:-]{1,128}$");
  private static final ObjectMapper JSON =
      JsonMapper.builder().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION).build();

  private final Set<String> knownTenants;
  private final int maxTextLength;

  public InboundEventParser(Set<String> knownTenants, int maxTextLength) {
    this.knownTenants = Set.copyOf(knownTenants);
    this.maxTextLength = maxTextLength;
  }

  public InboundEvent parse(String json) {
    JsonNode root;
    try {
      root = json == null || json.isBlank() ? null : JSON.readTree(json);
    } catch (JsonProcessingException e) {
      throw new InvalidEventException(List.of("body: not valid JSON"));
    }
    if (root == null || !root.isObject()) {
      throw new InvalidEventException(List.of("body: must be a JSON object"));
    }
    List<String> errors = new ArrayList<>();
    for (Iterator<String> it = root.fieldNames(); it.hasNext(); ) {
      String name = it.next();
      if (!FIELDS.contains(name)) {
        errors.add(name + ": unknown field");
      }
    }

    String eventId =
        text(root, "event_id", errors)
            .filter(v ->
                check(
                    EVENT_ID.matcher(v).matches(),
                    "event_id: 1 to 128 characters of A-Z a-z 0-9 . _ : -",
                    errors))
            .orElse(null);
    String tenant =
        text(root, "tenant", errors)
            .map(v -> v.strip().toLowerCase(Locale.ROOT))
            .filter(v -> check(knownTenants.contains(v), "tenant: unknown tenant", errors))
            .orElse(null);
    String from =
        text(root, "from", errors)
            .flatMap(v -> {
              Optional<String> e164 = PhoneNormalizer.normalize(v);
              check(e164.isPresent(), "from: not a Bangladesh mobile number", errors);
              return e164;
            })
            .orElse(null);
    Integer seq = null;
    JsonNode seqNode = root.get("seq");
    if (seqNode == null || seqNode.isNull()) {
      errors.add("seq: is required");
    } else if (!seqNode.isIntegralNumber()
        || !seqNode.canConvertToInt()
        || seqNode.intValue() < 1) {
      errors.add("seq: must be a whole number from 1 to 2147483647");
    } else {
      seq = seqNode.intValue();
    }
    Instant sentAt =
        text(root, "sent_at", errors)
            .flatMap(v -> {
              try {
                return Optional.of(OffsetDateTime.parse(v).toInstant());
              } catch (DateTimeParseException e) {
                errors.add("sent_at: must be an ISO-8601 date-time with an offset");
                return Optional.empty();
              }
            })
            .orElse(null);
    String text =
        text(root, "text", errors)
            .map(String::strip)
            .filter(v -> check(!v.isEmpty(), "text: must not be blank", errors))
            .filter(v ->
                check(
                    v.length() <= maxTextLength,
                    "text: at most " + maxTextLength + " characters",
                    errors))
            .orElse(null);

    if (!errors.isEmpty()) {
      throw new InvalidEventException(errors);
    }
    return new InboundEvent(eventId, tenant, from, seq, sentAt, text);
  }

  private static Optional<String> text(JsonNode root, String field, List<String> errors) {
    JsonNode node = root.get(field);
    if (node == null || node.isNull()) {
      errors.add(field + ": is required");
      return Optional.empty();
    }
    if (!node.isTextual()) {
      errors.add(field + ": must be a string");
      return Optional.empty();
    }
    return Optional.of(node.textValue());
  }

  private static boolean check(boolean ok, String error, List<String> errors) {
    if (!ok) {
      errors.add(error);
    }
    return ok;
  }
}
