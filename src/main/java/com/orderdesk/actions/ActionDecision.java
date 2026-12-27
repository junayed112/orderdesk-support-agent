package com.orderdesk.actions;

import com.orderdesk.agent.Fact;
import com.orderdesk.agent.ReplyKind;
import com.orderdesk.handover.HandoverReason;
import com.orderdesk.inbox.ActionResult;
import com.orderdesk.inbox.EventStatus;
import java.util.List;

/**
 * What code decided for one event's request: the action reported in the response (null for a
 * superseded event), the reply kind and its facts, the handover reason if a person takes over, and
 * the event status.
 */
public record ActionDecision(
    ActionResult action, ReplyKind kind, List<Fact> facts, HandoverReason handover, EventStatus status) {

  public ActionDecision {
    facts = facts == null ? List.of() : List.copyOf(facts);
  }
}
