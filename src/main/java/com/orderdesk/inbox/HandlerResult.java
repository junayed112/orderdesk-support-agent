package com.orderdesk.inbox;

import java.util.List;

/** What an {@link EventHandler} decided for one event. */
public record HandlerResult(
    Reply reply, List<ActionResult> actions, String decidedBy, EventStatus status) {

  public HandlerResult {
    actions = actions == null ? List.of() : List.copyOf(actions);
  }
}
