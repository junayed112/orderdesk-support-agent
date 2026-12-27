package com.orderdesk.core.resilience;

import java.time.Duration;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * F19 fault injection (U7-I4): off unless {@code FAULTS} names faults. The hooks sit at the client
 * boundaries (model providers, payment client) and in one place in the turn, never inside a
 * decision. {@link #override} and {@link #reset} are for tests and the evaluation; no endpoint
 * calls them.
 */
@Component
public class FaultInjector {

  private static final Logger log = LoggerFactory.getLogger(FaultInjector.class);

  private final Set<Fault> configured;
  private final Duration dbDelay;
  private volatile Set<Fault> active;

  public FaultInjector(FaultProperties properties) {
    EnumSet<Fault> faults = EnumSet.noneOf(Fault.class);
    List<String> names = properties.active() == null ? List.of() : properties.active();
    for (String name : names) {
      if (name != null && !name.isBlank()) {
        faults.add(Fault.parse(name));
      }
    }
    this.configured = Set.copyOf(faults);
    this.active = configured;
    this.dbDelay = properties.dbDelay() == null ? Duration.ofSeconds(6) : properties.dbDelay();
    if (!configured.isEmpty()) {
      log.warn("FAULT INJECTION IS ON: {} (FAULTS). Only for tests and demos; /health lists it.", activeNames());
    }
  }

  public boolean active(Fault fault) {
    return active.contains(fault);
  }

  /** The active faults' config names, in declaration order. */
  public List<String> activeNames() {
    Set<Fault> now = active;
    return java.util.Arrays.stream(Fault.values()).filter(now::contains).map(Fault::configName).toList();
  }

  public Duration dbDelay() {
    return dbDelay;
  }

  /** Tests and the evaluation: exactly these faults until {@link #reset}. */
  public void override(Collection<Fault> faults) {
    active = faults.isEmpty() ? Set.of() : Set.copyOf(EnumSet.copyOf(faults));
  }

  /** Back to the configured faults. */
  public void reset() {
    active = configured;
  }

  /** {@code db-slow}: the turn waits before deciding, as if the database were slow. */
  public void beforeTurnDecision() {
    if (active(Fault.DB_SLOW)) {
      sleep(dbDelay);
    }
  }

  /** Sleeps, keeping the interrupt flag. */
  public static void sleep(Duration d) {
    try {
      Thread.sleep(d.toMillis());
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }
}
