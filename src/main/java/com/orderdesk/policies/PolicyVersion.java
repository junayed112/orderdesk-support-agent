package com.orderdesk.policies;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import java.time.Instant;

/** One immutable policy version of a tenant. Decisions cite it by {@link #label()}. */
@JsonPropertyOrder({
  "label",
  "tenant",
  "version",
  "effectiveFrom",
  "text",
  "rules",
  "createdBy",
  "createdAt"
})
public record PolicyVersion(
    long id,
    String tenant,
    int version,
    Instant effectiveFrom,
    String text,
    PolicyRules rules,
    String createdBy,
    Instant createdAt) {

  /** {@code aurora@v2} */
  @JsonProperty("label")
  public String label() {
    return tenant + "@v" + version;
  }
}
