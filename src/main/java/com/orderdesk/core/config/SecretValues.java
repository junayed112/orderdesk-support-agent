package com.orderdesk.core.config;

import java.util.Locale;
import java.util.Set;

/** Shared checks for secrets from the environment ({@code ADMIN_TOKEN}, {@code WEBHOOK_SECRET}). */
public final class SecretValues {

  /** Values from examples and templates that must never work as a real secret. */
  private static final Set<String> PLACEHOLDERS =
      Set.of(
          "replace_me",
          "replace-me",
          "replaceme",
          "changeme",
          "change_me",
          "change-me",
          "example",
          "placeholder",
          "secret",
          "token",
          "admin",
          "password",
          "xxx",
          "todo");

  private SecretValues() {}

  /** True when a value is set but is a known placeholder (so it is treated as unset). */
  public static boolean isPlaceholder(String value) {
    if (value == null || value.isBlank()) {
      return false;
    }
    String t = value.trim();
    return PLACEHOLDERS.contains(t.toLowerCase(Locale.ROOT))
        || (t.startsWith("<") && t.endsWith(">"))
        || t.startsWith("${");
  }

  /** True only for a real secret: not blank and not a placeholder. */
  public static boolean configured(String value) {
    return value != null && !value.isBlank() && !isPlaceholder(value);
  }
}
