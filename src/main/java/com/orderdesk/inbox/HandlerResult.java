package com.orderdesk.inbox;

import com.orderdesk.agent.ReplyFacts;
import java.util.List;

/**
 * What an {@link EventHandler} decided for one event: what the reply must say (its wording comes
 * later, outside the turn), the actions taken, who decided and the status.
 */
public record HandlerResult(
    ReplyFacts facts, List<ActionResult> actions, String decidedBy, EventStatus status) {

  public HandlerResult {
    actions = actions == null ? List.of() : List.copyOf(actions);
  }
}
