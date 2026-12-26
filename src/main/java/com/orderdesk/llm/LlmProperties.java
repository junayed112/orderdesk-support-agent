package com.orderdesk.llm;

import com.orderdesk.core.config.SecretValues;
import java.math.BigDecimal;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** {@code orderdesk.llm.*}: the two providers, the per-call timeout and the per-message budget. */
@ConfigurationProperties("orderdesk.llm")
public record LlmProperties(
    @DefaultValue("6s") Duration callTimeout,
    @DefaultValue("12s") Duration messageBudget,
    @DefaultValue Provider primary,
    @DefaultValue Provider secondary) {

  /** One provider. A blank base URL means the provider's default. Keys are never printed. */
  public record Provider(
      @DefaultValue("") String apiKey,
      @DefaultValue("") String baseUrl,
      @DefaultValue("") String model,
      @DefaultValue("0") BigDecimal inputUsdPerMtok,
      @DefaultValue("0") BigDecimal outputUsdPerMtok) {

    public ModelPrices prices() {
      return new ModelPrices(inputUsdPerMtok, outputUsdPerMtok);
    }

    @Override
    public String toString() {
      return "Provider[apiKey="
          + (SecretValues.configured(apiKey) ? "***" : "<unset>")
          + ", baseUrl="
          + baseUrl
          + ", model="
          + model
          + "]";
    }
  }
}
