package com.orderdesk.core.security;

import java.util.Set;

/** A person at a brand who may approve or reject refunds for the listed tenants (F16). */
public record Approver(String username, String passwordHash, Set<String> tenants) {

  public Approver {
    tenants = Set.copyOf(tenants);
  }

  @Override
  public String toString() {
    return "Approver[username=" + username + ", tenants=" + tenants + "]";
  }
}
