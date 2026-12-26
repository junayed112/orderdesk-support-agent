package com.orderdesk.agent;

import com.orderdesk.scope.CustomerScope;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

/**
 * Builds the prompt parts from versioned files ({@code prompts/*.txt}) and the customer's scope
 * only (U4-I1): order ids, items and statuses; never a phone, a total or another customer.
 */
final class Prompts {

  private static final Pattern TAG = Pattern.compile("(?i)</?\\s*customer_message\\s*>");

  private Prompts() {}

  static String load(String name) {
    try (InputStream in = Prompts.class.getResourceAsStream("/prompts/" + name)) {
      if (in == null) {
        throw new IllegalStateException("prompt " + name + " is missing");
      }
      return new String(in.readAllBytes(), StandardCharsets.UTF_8).strip();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** The customer's own orders: id, item, status. */
  static String orders(CustomerScope scope) {
    if (scope.orders().isEmpty()) {
      return "(no orders on this phone number)";
    }
    StringBuilder out = new StringBuilder();
    scope.orders().forEach(o ->
        out.append("- ").append(o.orderId()).append(" | ").append(o.item()).append(" | ")
            .append(o.status().name()).append('\n'));
    return out.toString().strip();
  }

  /** The customer text inside its delimiters, with any delimiter in the text neutralised. */
  static String customerMessage(String text) {
    String safe = TAG.matcher(text == null ? "" : text).replaceAll("[tag removed]");
    return "<customer_message>\n" + safe + "\n</customer_message>";
  }
}
