package com.orderdesk.refunds;

import com.orderdesk.agent.ReplyTemplates;
import com.orderdesk.inbox.OutboundMessageRepository;
import com.orderdesk.inbox.ReplyLanguage;
import java.time.Instant;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Tells the customer what happened to their refund later (paid, rejected, delayed), from the
 * refund row only. Written once per (refund, cause); the caller's transaction decides when.
 */
@Component
public class RefundNotifications {

  public static final String PAID = "REFUND_PAID";
  public static final String REJECTED = "REFUND_REJECTED";
  public static final String DELAYED = "REFUND_DELAYED";

  private final RefundRepository refunds;
  private final OutboundMessageRepository messages;
  private final ReplyTemplates templates;

  public RefundNotifications(RefundRepository refunds, OutboundMessageRepository messages, ReplyTemplates templates) {
    this.refunds = refunds;
    this.messages = messages;
    this.templates = templates;
  }

  public void send(Refund r, String cause, Instant now) {
    RefundRepository.Customer c = refunds.customer(r);
    ReplyLanguage language = language(c.language());
    String text = templates.outbound(cause, language,
        Map.of("orderId", r.orderId(), "amount", String.format("%,d", r.amountBdt())));
    messages.insertOnce(r.tenant(), c.phoneE164(), text, language, cause, r.id(), now);
  }

  private static ReplyLanguage language(String name) {
    try {
      return ReplyLanguage.valueOf(name);
    } catch (IllegalArgumentException | NullPointerException e) {
      return ReplyLanguage.EN;
    }
  }
}
