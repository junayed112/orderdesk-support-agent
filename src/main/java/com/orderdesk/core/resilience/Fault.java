package com.orderdesk.core.resilience;

import java.util.Arrays;
import java.util.Locale;
import java.util.stream.Collectors;

/** F19: a fault that can be injected for tests and the demo (env {@code FAULTS}). */
public enum Fault {
  /** Every model provider call fails as a timeout, after its call timeout. */
  LLM_TIMEOUT("llm-timeout"),
  /** Every model provider answers text that is not the expected JSON. */
  LLM_GARBAGE("llm-garbage"),
  /** Every call to the payment provider fails as a connection error. */
  PAYMENTS_DOWN("payments-down"),
  /** Each conversation turn waits {@code orderdesk.faults.db-delay} before deciding. */
  DB_SLOW("db-slow");

  private final String configName;

  Fault(String configName) {
    this.configName = configName;
  }

  public String configName() {
    return configName;
  }

  /** A configured name, case and surrounding spaces ignored; unknown names are refused. */
  public static Fault parse(String name) {
    String wanted = name == null ? "" : name.strip().toLowerCase(Locale.ROOT);
    for (Fault f : values()) {
      if (f.configName.equals(wanted)) {
        return f;
      }
    }
    throw new IllegalStateException("Unknown fault '" + (name == null ? "" : name.strip())
        + "' in orderdesk.faults.active (FAULTS); allowed: " + allowed());
  }

  static String allowed() {
    return Arrays.stream(values()).map(Fault::configName).collect(Collectors.joining(", "));
  }
}
