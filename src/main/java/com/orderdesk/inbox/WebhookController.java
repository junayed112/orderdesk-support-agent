package com.orderdesk.inbox;

import com.fasterxml.jackson.databind.JsonNode;
import com.orderdesk.core.tenant.TenantDirectory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** {@code POST /webhook} (F05). The secret is checked by {@code WebhookSecretFilter}. */
@RestController
public class WebhookController {

  private final InboxService inbox;
  private final TenantDirectory tenants;
  private final WebhookProperties properties;

  public WebhookController(
      InboxService inbox, TenantDirectory tenants, WebhookProperties properties) {
    this.inbox = inbox;
    this.tenants = tenants;
    this.properties = properties;
  }

  /** The body is read as text so that every body error is a 422 naming the field. */
  @PostMapping(path = "/webhook", produces = MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<JsonNode> receive(@RequestBody(required = false) String body) {
    InboundEvent event =
        new InboundEventParser(tenants.ids(), properties.maxTextLength()).parse(body);
    InboxService.Outcome outcome = inbox.receive(event);
    return ResponseEntity.status(outcome.status())
        .contentType(MediaType.APPLICATION_JSON)
        .body(outcome.body());
  }

  @ExceptionHandler(InvalidEventException.class)
  ResponseEntity<ProblemDetail> invalid(InvalidEventException e) {
    ProblemDetail problem =
        ProblemDetail.forStatusAndDetail(
            HttpStatus.UNPROCESSABLE_ENTITY,
            "The event cannot be accepted: " + String.join("; ", e.errors()));
    problem.setProperty("errors", e.errors());
    return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
        .body(problem);
  }
}
