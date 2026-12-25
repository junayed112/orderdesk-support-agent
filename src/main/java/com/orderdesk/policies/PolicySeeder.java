package com.orderdesk.policies;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * Seeds the first policy versions at startup for tenants that have none. Rules come from {@code
 * policies/seed-rules.json} (the accepted reading of the client's files); texts from {@code
 * <seed-dir>/<tenant>.md}. A version with {@code textBefore} uses the file text up to that heading
 * (aurora v1 is the policy before its November notice). Dates are midnight in the business zone. A
 * problem is logged and the app still starts.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public class PolicySeeder implements ApplicationRunner {

  private static final Logger log = LoggerFactory.getLogger(PolicySeeder.class);
  private static final String SEED_RULES = "policies/seed-rules.json";

  private final PolicyService policies;
  private final PoliciesProperties properties;
  private final ZoneId businessZone;

  public PolicySeeder(PolicyService policies, PoliciesProperties properties, ZoneId businessZone) {
    this.policies = policies;
    this.properties = properties;
    this.businessZone = businessZone;
  }

  @Override
  public void run(ApplicationArguments args) {
    JsonNode seeds;
    try (InputStream in = new ClassPathResource(SEED_RULES).getInputStream()) {
      seeds = PolicyRulesJson.STRICT.readTree(in);
    } catch (IOException e) {
      log.error("Cannot read {}; no policy seeded: {}", SEED_RULES, e.toString());
      return;
    }
    for (Iterator<Map.Entry<String, JsonNode>> it = seeds.fields(); it.hasNext(); ) {
      Map.Entry<String, JsonNode> tenant = it.next();
      try {
        List<PolicyVersion> created =
            policies.seed(tenant.getKey(), drafts(tenant.getKey(), tenant.getValue()));
        created.forEach(
            v -> log.info("Seeded policy {} in force from {}", v.label(), v.effectiveFrom()));
      } catch (RuntimeException | IOException e) {
        log.error(
            "Policy seed for {} failed; the tenant has no policy until one is published: {}",
            tenant.getKey(),
            e.toString());
      }
    }
  }

  private List<PolicyService.Draft> drafts(String tenant, JsonNode versions) throws IOException {
    Path file = properties.seedDir().resolve(tenant + ".md");
    String fullText = Files.readString(file, StandardCharsets.UTF_8).replace("\r\n", "\n");
    List<PolicyService.Draft> drafts = new ArrayList<>();
    for (JsonNode v : versions) {
      Instant from =
          LocalDate.parse(v.path("effectiveFrom").asText()).atStartOfDay(businessZone).toInstant();
      String text = fullText;
      if (v.hasNonNull("textBefore")) {
        int cut = fullText.indexOf(v.get("textBefore").asText());
        if (cut < 0) {
          throw new IllegalStateException(file + " has no heading " + v.get("textBefore").asText());
        }
        text = fullText.substring(0, cut);
      }
      drafts.add(
          new PolicyService.Draft(
              from, text.strip() + "\n", PolicyRulesJson.parse(v.get("rules"))));
    }
    return drafts;
  }
}
