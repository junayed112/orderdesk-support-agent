package com.orderdesk.agent;

import java.util.List;

/** {@link ReplyGuard}'s verdict. Each failure is {@code CODE: detail}. */
public record GuardResult(boolean passed, List<String> failures) {

  public GuardResult {
    failures = failures == null ? List.of() : List.copyOf(failures);
  }
}
