---
name: add-endpoint
description: Procedure to add or change a REST endpoint in OrderDesk (Spring Boot) with validation, tenant isolation, audit and test coverage
---

# Add Endpoint Workflow

Follow this procedure when adding or modifying REST endpoints:

## Steps
1. **Analyze Existing Controllers**: Inspect controllers in `com.orderdesk.*` to follow the existing patterns: records for request and response, `@Valid` validation, the shared `@RestControllerAdvice` error format `{"error": "...", "details": [...]}`, and the HTTP codes used (`401`, `403`, `404`, `409`, `422`).
2. **Decide Who May Call It**: Webhook (`X-Webhook-Secret`), approver (HTTP Basic, tenant-scoped), or admin (`X-Admin-Token`). Configure it in `com.orderdesk.core.security`. An endpoint with no protection is a bug.
3. **Implement the Controller**: Keep the controller thin; put logic in a service in the feature package. Every repository call is filtered by `tenant`. Anything that changes state is idempotent or protected by a conditional update or unique constraint, and writes an audit row through `AuditService`.
4. **Add Tests**: Add tests under `src/test/java/com/orderdesk/...` using `MockMvc` or `RestAssured` and Testcontainers. Cover success, validation (`422`), auth (`401`/`403`), another tenant's data not being visible, and duplicate or concurrent calls (`409` or the same result).
5. **Validate**:
   - Run `./mvnw test` to verify all tests pass.
   - Run `./mvnw spotless:check` to verify formatting.
   - Call it for real with `curl` against `./mvnw spring-boot:run` and look at the response.
6. **Review Diff**: Ensure changes are clean, minimal, do not touch `data/` or `.env`, and add no secret to code or config.
