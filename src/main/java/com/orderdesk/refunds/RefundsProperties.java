package com.orderdesk.refunds;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * F15: refunds up to this amount may be approved by rule; strictly more needs a person (invariant 5).
 * Code review U8 #6: the invariant cannot be configured away, so a limit above BDT 2,000 (or below
 * zero) stops the application at startup.
 */
@ConfigurationProperties("orderdesk.refunds")
public record RefundsProperties(@DefaultValue("2000") long autoApproveMaxBdt) {

  /** Invariant 5 in CLAUDE.md: strictly more than this always needs a person. */
  public static final long HARD_MAX_BDT = 2000;

  public RefundsProperties {
    if (autoApproveMaxBdt < 0 || autoApproveMaxBdt > HARD_MAX_BDT) {
      throw new IllegalArgumentException("orderdesk.refunds.auto-approve-max-bdt must be between 0 and "
          + HARD_MAX_BDT + " (refunds above BDT 2000 always need a person), was " + autoApproveMaxBdt);
    }
  }
}
