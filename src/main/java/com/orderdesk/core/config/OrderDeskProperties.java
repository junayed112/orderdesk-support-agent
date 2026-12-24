package com.orderdesk.core.config;

import java.net.URI;
import java.time.Duration;
import java.util.Locale;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Settings under {@code orderdesk.*}; every value can be overridden by an environment variable. */
@ConfigurationProperties("orderdesk")
public record OrderDeskProperties(
    @DefaultValue Payments payments, @DefaultValue Health health, @DefaultValue Admin admin) {

  /** The client's payment provider ({@code PAYMENTS_URL}). */
  public record Payments(@DefaultValue("http://localhost:9000") URI baseUrl) {}

  /** Health probe budget: each probe gives up after this long. */
  public record Health(@DefaultValue("2s") Duration probeTimeout) {}

  /** Shared admin bearer token ({@code ADMIN_TOKEN}); empty means every admin call is refused. */
  public record Admin(@DefaultValue("") String token) {

    /** Values from examples and templates that must never work as a real token. */
    private static final Set<String> PLACEHOLDERS =
        Set.of("replace_me", "replace-me", "replaceme", "changeme", "change_me", "change-me",
            "example", "placeholder", "secret", "token", "admin", "password", "xxx", "todo");

    /** True only for a real token: not blank, not a known placeholder, not a {@code <...>} hint. */
    public boolean configured() {
      return token != null && !token.isBlank() && !isPlaceholder();
    }

    /** True when a value is set but is a known placeholder (so it is treated as unset). */
    public boolean isPlaceholder() {
      if (token == null || token.isBlank()) {
        return false;
      }
      String t = token.trim();
      return PLACEHOLDERS.contains(t.toLowerCase(Locale.ROOT))
          || (t.startsWith("<") && t.endsWith(">"))
          || t.startsWith("${");
    }

    @Override
    public String toString() {
      return "Admin[token=" + (configured() ? "***" : "<unset>") + "]";
    }
  }
}
