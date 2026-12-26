package com.orderdesk.agent;

import com.orderdesk.inbox.ReplyLanguage;
import java.util.List;

/** Everything a reply may say, decided in code; the model only chooses the wording. */
public record ReplyFacts(
    ReplyKind kind,
    ReplyLanguage language,
    String orderId,
    List<Fact> facts,
    boolean mayStateWarrantyDuration,
    String policyLabel) {

  public ReplyFacts {
    facts = facts == null ? List.of() : List.copyOf(facts);
  }
}
