package com.orderdesk.inbox;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Plan case 11 (Q2): only a seq greater than last_seq is in order; last_seq never goes down. */
class F06ArrivalTest {

  @ParameterizedTest(name = "seq {0} after last_seq {1} -> {2}, last_seq {3}")
  @CsvSource({
    "1, 0, IN_ORDER, 1", // first message of a conversation
    "2, 1, IN_ORDER, 2",
    "5, 2, IN_ORDER, 5", // gap: no waiting
    "1, 2, STALE,     2", // e04 after e05
    "1, 1, STALE,     1", // e09 after e07: same seq, new event id
    "3, 3, STALE,     3",
  })
  void arrivalAndNextLastSeq(int seq, int lastSeq, Arrival arrival, int nextLastSeq) {
    assertThat(Arrival.of(seq, lastSeq)).isEqualTo(arrival);
    assertThat(Arrival.nextLastSeq(seq, lastSeq)).isEqualTo(nextLastSeq);
  }
}
