package com.orderdesk.policies;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.orderdesk.core.errors.NotFoundException;
import com.orderdesk.core.errors.UnprocessableException;
import java.net.URI;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.List;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * F03 admin endpoints (admin token required by {@code SecurityConfig}). Versions can be added and
 * read, never edited or deleted: PUT, PATCH and DELETE get {@code 405} with {@code Allow: GET,
 * POST}.
 */
@RestController
@RequestMapping("/admin/policies")
public class PolicyAdminController {

  /**
   * Publish body; {@code effectiveFrom} must carry an offset, e.g. {@code
   * 2027-01-01T00:00:00+06:00}.
   */
  record PublishPolicyRequest(String effectiveFrom, String text, JsonNode rules) {}

  private final PolicyService policies;

  public PolicyAdminController(PolicyService policies) {
    this.policies = policies;
  }

  @GetMapping("/{tenant}")
  public List<PolicyVersion> list(@PathVariable String tenant) {
    return policies.list(tenant);
  }

  @GetMapping("/{tenant}/in-force")
  public PolicyVersion inForce(
      @PathVariable String tenant, @RequestParam(required = false) String at) {
    Instant instant;
    if (at == null || at.isBlank()) {
      return policies
          .inForceNow(tenant)
          .orElseThrow(() -> new NotFoundException("No policy version is in force."));
    }
    try {
      instant = OffsetDateTime.parse(at).toInstant();
    } catch (DateTimeParseException e) {
      throw new com.orderdesk.core.errors.BadRequestException(
          "at must be an ISO-8601 date-time with an offset.");
    }
    return policies
        .inForce(tenant, instant)
        .orElseThrow(
            () -> new NotFoundException("No policy version is in force at " + instant + "."));
  }

  /** The body is read as text so that every body error is a 422, not Spring's generic 400. */
  @PostMapping("/{tenant}")
  public ResponseEntity<PolicyVersion> publish(
      @PathVariable String tenant, @RequestBody(required = false) String body) {
    PublishPolicyRequest request = parse(body);
    if (request.text() == null || request.text().isBlank()) {
      throw new UnprocessableException("text is required.");
    }
    if (request.effectiveFrom() == null) {
      throw new UnprocessableException("effectiveFrom is required.");
    }
    if (request.rules() == null || request.rules().isNull()) {
      throw new UnprocessableException("rules is required.");
    }
    Instant effectiveFrom;
    try {
      effectiveFrom = OffsetDateTime.parse(request.effectiveFrom()).toInstant();
    } catch (DateTimeParseException e) {
      throw new UnprocessableException(
          "effectiveFrom must be an ISO-8601 date-time with an offset.");
    }
    PolicyRules rules;
    try {
      rules = PolicyRulesJson.parse(request.rules());
    } catch (InvalidPolicyRulesException e) {
      throw new UnprocessableException(e.getMessage());
    }
    PolicyVersion v =
        policies.publish(
            tenant, new PolicyService.Draft(effectiveFrom, request.text(), rules), "admin");
    URI location = URI.create("/admin/policies/" + tenant + "/in-force?at=" + v.effectiveFrom());
    return ResponseEntity.created(location).body(v);
  }

  @RequestMapping(
      path = {"/{tenant}", "/{tenant}/{version}"},
      method = {RequestMethod.PUT, RequestMethod.PATCH, RequestMethod.DELETE})
  public ResponseEntity<ProblemDetail> notAllowed() {
    return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED)
        .allow(HttpMethod.GET, HttpMethod.POST)
        .body(
            ProblemDetail.forStatusAndDetail(
                HttpStatus.METHOD_NOT_ALLOWED,
                "Policy versions cannot be changed or deleted; publish a new version instead."));
  }

  private static PublishPolicyRequest parse(String body) {
    if (body == null || body.isBlank()) {
      throw new UnprocessableException(
          "A JSON body with effectiveFrom, text and rules is required.");
    }
    try {
      return PolicyRulesJson.STRICT.readValue(body, PublishPolicyRequest.class);
    } catch (JsonProcessingException e) {
      throw new UnprocessableException("Invalid body: " + e.getOriginalMessage());
    }
  }
}
