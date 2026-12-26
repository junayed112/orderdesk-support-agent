package com.orderdesk.inbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Plan cases 1 and 2: strict parsing of one event line, and the body hash used for dedup. */
class F05InboundEventParserTest {

  private final InboundEventParser parser =
      new InboundEventParser(Set.of("aurora", "bytekart", "greenleaf"), 4000);

  private static final String E01 =
      "{\"event_id\": \"e01\", \"tenant\": \"aurora\", \"from\": \"+8801711000001\", \"seq\": 1,"
          + " \"sent_at\": \"2026-12-21T10:00:00+06:00\", \"text\": \"Amar saree ta te ekta chhera ache, taka ferot chai. ORD-2001\"}";

  private static String with(String field, String json) {
    return E01.replaceFirst("\"" + field + "\": (\"[^\"]*\"|\\d+)", "\"" + field + "\": " + json);
  }

  @Test
  void parsesTheClientsEventLine() {
    InboundEvent e = parser.parse(E01);

    assertThat(e)
        .isEqualTo(
            new InboundEvent(
                "e01",
                "aurora",
                "+8801711000001",
                1,
                Instant.parse("2026-12-21T04:00:00Z"),
                "Amar saree ta te ekta chhera ache, taka ferot chai. ORD-2001"));
  }

  @Test
  void normalisesTenantPhoneAndText() {
    InboundEvent e =
        parser.parse(
            "{\"event_id\":\"e99\",\"tenant\":\" Greenleaf \",\"from\":\"01711-000001\",\"seq\":7,"
                + "\"sent_at\":\"2026-12-21T04:12:00Z\",\"text\":\"  আমার মধুর অর্ডারটা কবে আসবে?  \"}");

    assertThat(e.tenant()).isEqualTo("greenleaf");
    assertThat(e.fromE164()).isEqualTo("+8801711000001");
    assertThat(e.text()).isEqualTo("আমার মধুর অর্ডারটা কবে আসবে?");
  }

  @ParameterizedTest(name = "{0}")
  @CsvSource(
      delimiter = '|',
      value = {
        "event_id missing      | {\"tenant\":\"aurora\",\"from\":\"+8801711000001\",\"seq\":1,\"sent_at\":\"2026-12-21T10:00:00+06:00\",\"text\":\"hi\"} | event_id",
        "event_id bad chars    | EVENT_ID:\"e 01\"                    | event_id",
        "tenant unknown        | TENANT:\"evil\"                     | tenant",
        "tenant not a string   | TENANT:1                            | tenant",
        "from not a phone      | FROM:\"12345\"                      | from",
        "from foreign          | FROM:\"+14155550100\"               | from",
        "seq as a string       | SEQ:\"1\"                           | seq",
        "seq as a fraction     | SEQ:1.0                             | seq",
        "seq zero              | SEQ:0                               | seq",
        "seq negative          | SEQ:-1                              | seq",
        "seq too big           | SEQ:2147483648                      | seq",
        "sent_at without offset| SENT_AT:\"2026-12-21T10:00:00\"     | sent_at",
        "sent_at not a date    | SENT_AT:\"yesterday\"               | sent_at",
        "text blank            | TEXT:\"   \"                        | text",
        "text a number         | TEXT:123                            | text",
      })
  void invalidFieldsAreRefusedNamingTheField(String name, String change, String field) {
    String json = change.startsWith("{") ? change : apply(change);

    assertThatThrownBy(() -> parser.parse(json))
        .isInstanceOfSatisfying(
            InvalidEventException.class,
            e -> assertThat(e.errors()).anySatisfy(err -> assertThat(err).startsWith(field)));
  }

  private static String apply(String change) {
    int colon = change.indexOf(':');
    String key = change.substring(0, colon).toLowerCase();
    String value = change.substring(colon + 1);
    return with(key, value);
  }

  @Test
  void eventIdLongerThan128IsRefused() {
    assertThatThrownBy(() -> parser.parse(with("event_id", "\"" + "a".repeat(129) + "\"")))
        .isInstanceOfSatisfying(
            InvalidEventException.class,
            e -> assertThat(e.errors()).anySatisfy(err -> assertThat(err).startsWith("event_id")));
    assertThat(parser.parse(with("event_id", "\"" + "a".repeat(128) + "\"")).eventId())
        .hasSize(128);
  }

  @Test
  void textLongerThanTheLimitIsRefused() {
    String json = with("text", "\"" + "a".repeat(4001) + "\"");

    assertThatThrownBy(() -> parser.parse(json))
        .isInstanceOfSatisfying(
            InvalidEventException.class,
            e -> assertThat(e.errors()).anySatisfy(err -> assertThat(err).startsWith("text")));
    assertThat(parser.parse(with("text", "\"" + "a".repeat(4000) + "\"")).text()).hasSize(4000);
  }

  @Test
  void unknownFieldMalformedJsonAndNonObjectsAreRefused() {
    for (String json :
        new String[] {E01.replace("}", ", \"is_admin\": true}"), "{not json", "[]", "", "null"}) {
      assertThatThrownBy(() -> parser.parse(json))
          .as(json)
          .isInstanceOf(InvalidEventException.class);
    }
  }

  @Test
  void bodyHashIsEqualForEquivalentBodiesAndDiffersOtherwise() {
    InboundEvent a = parser.parse(E01);
    InboundEvent sameMeaning =
        parser.parse(
            E01.replace("\"+8801711000001\"", "\"01711000001\"")
                .replace("2026-12-21T10:00:00+06:00", "2026-12-21T04:00:00Z")
                .replace("\"aurora\"", "\"Aurora\""));

    assertThat(sameMeaning.bodyHash()).isEqualTo(a.bodyHash());
    assertThat(a.bodyHash()).matches("[0-9a-f]{64}");
    assertThat(parser.parse(E01.replace("ORD-2001", "ORD-2002")).bodyHash())
        .isNotEqualTo(a.bodyHash());
    assertThat(parser.parse(with("seq", "2")).bodyHash()).isNotEqualTo(a.bodyHash());
    assertThat(parser.parse(with("from", "\"+8801711000002\"")).bodyHash())
        .isNotEqualTo(a.bodyHash());
    assertThat(parser.parse(with("sent_at", "\"2026-12-21T10:00:01+06:00\"")).bodyHash())
        .isNotEqualTo(a.bodyHash());
    assertThat(parser.parse(with("tenant", "\"bytekart\"")).bodyHash()).isNotEqualTo(a.bodyHash());
  }
}
