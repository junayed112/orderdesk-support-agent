package com.orderdesk.inbox;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;

/**
 * A validated event: tenant lower-case, phone in E.164, {@code sentAt} as an instant, text trimmed.
 */
public record InboundEvent(
    String eventId, String tenant, String fromE164, int seq, Instant sentAt, String text) {

  /**
   * SHA-256 of the normalised fields. Two deliveries of one {@code event_id} are the same event
   * exactly when their hashes are equal; otherwise the second is a 409.
   */
  public String bodyHash() {
    String canonical =
        String.join(
            "\u0000", eventId, tenant, fromE164, Integer.toString(seq), sentAt.toString(), text);
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256")
                  .digest(canonical.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }
}
