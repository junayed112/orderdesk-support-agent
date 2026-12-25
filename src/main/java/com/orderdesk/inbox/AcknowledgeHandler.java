package com.orderdesk.inbox;

import java.util.List;
import org.springframework.stereotype.Component;

/** U3's handler: a fixed acknowledgement, no actions (F05: understanding comes in U4). */
@Component
public class AcknowledgeHandler implements EventHandler {

  public static final String DECIDED_BY = "rules:intake-ack";

  private final WebhookProperties properties;

  public AcknowledgeHandler(WebhookProperties properties) {
    this.properties = properties;
  }

  @Override
  public HandlerResult handle(IntakeContext context) {
    return new HandlerResult(
        new Reply(ReplyLanguage.EN, properties.ackText()),
        List.of(),
        DECIDED_BY,
        EventStatus.PROCESSED);
  }
}
