package com.orderdesk.inbox;

import com.orderdesk.core.config.SecretValues;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** {@code orderdesk.webhook.*}. The secret comes only from {@code WEBHOOK_SECRET}. */
@ConfigurationProperties("orderdesk.webhook")
public record WebhookProperties(
    @DefaultValue("") String secret,
    @DefaultValue("10s") Duration duplicateWait,
    @DefaultValue("30s") Duration processingLease,
    @DefaultValue("4000") int maxTextLength,
    @DefaultValue("15s") Duration totalBudget,
    @DefaultValue("2s") Duration reserve,
    @DefaultValue("Sorry, something went wrong on our side. A person will reply to you here.")
        String safeFailureText) {

  @Override
  public String toString() {
    return "WebhookProperties[secret="
        + (SecretValues.configured(secret) ? "***" : "<unset>")
        + ", duplicateWait="
        + duplicateWait
        + ", processingLease="
        + processingLease
        + ", maxTextLength="
        + maxTextLength
        + ", totalBudget="
        + totalBudget
        + ", reserve="
        + reserve
        + "]";
  }
}
