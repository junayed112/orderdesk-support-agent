package com.orderdesk.eval;

import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.orderdesk.core.resilience.Fault;
import com.orderdesk.support.FixedClockConfig;
import com.orderdesk.support.ModelStubs;
import com.orderdesk.support.Webhook;
import java.math.BigDecimal;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.http.ResponseEntity;

/**
 * Runs the cases one after another against the running app: scripts the model, applies the case's
 * setup and faults, sends each request (copies at once when asked), then checks the response, the
 * database and the payment mock. A case that throws is a failed case, never a skipped one.
 */
public class EvalRunner {

  private static final ObjectMapper JSON = new ObjectMapper();
  private static final Pattern ORDER_ID = Pattern.compile("(?i)\\bORD[-\\s]?(\\d+)");
  private static final List<String> INTENT_KEYS =
      List.of("language", "intent", "orderId", "newAddress", "reason", "confidence", "injectionSuspected");

  private final EvalEnvironment env;
  private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

  public EvalRunner(EvalEnvironment env) {
    this.env = env;
  }

  public List<EvalResult> run(List<EvalCase> cases) {
    List<EvalResult> results = new ArrayList<>();
    for (EvalCase c : cases) {
      results.add(runCase(c));
    }
    return results;
  }

  private EvalResult runCase(EvalCase c) {
    List<String> reasons = new ArrayList<>();
    List<Long> latencies = new ArrayList<>();
    List<Double> costs = new ArrayList<>();
    try {
      scriptModel(c);
      env.faults().override(c.setup().faults().stream().map(Fault::parse).collect(Collectors.toSet()));
      c.setup().orders().forEach(this::insertOrder);
      c.setup().refunds().forEach(this::insertRefund);
      int n = 0;
      for (EvalEvent e : c.events()) {
        n++;
        check(e, "event " + n, reasons, latencies, costs);
      }
    } catch (Exception ex) {
      reasons.add("error: " + ex);
    } finally {
      env.faults().reset();
    }
    return new EvalResult(c.id(), c.tag(), reasons.isEmpty(), reasons, latencies, costs);
  }

  private void scriptModel(EvalCase c) throws Exception {
    env.model().resetAll();
    for (EvalCase.ModelScript s : c.model()) {
      Map<String, Object> intent = new LinkedHashMap<>();
      for (String k : INTENT_KEYS) {
        intent.put(k, s.intent().get(k));
      }
      intent.putIfAbsent("confidence", 0.9);
      if (intent.get("confidence") == null) {
        intent.put("confidence", 0.9);
      }
      if (intent.get("injectionSuspected") == null) {
        intent.put("injectionSuspected", false);
      }
      env.model().stubFor(ModelStubs.anthropic()
          .withRequestBody(matchingJsonPath("$.output_config.format.schema.properties.intent"))
          .withRequestBody(containing(s.match()))
          .willReturn(ModelStubs.anthropicAnswer(JSON.writeValueAsString(intent), 1200, 150)));
      if (s.reply() != null) {
        env.model().stubFor(ModelStubs.anthropic()
            .withRequestBody(matchingJsonPath("$.output_config.format.schema.properties.text"))
            .withRequestBody(containing(s.match()))
            .willReturn(ModelStubs.anthropicAnswer(JSON.writeValueAsString(Map.of("text", s.reply())), 1500, 200)));
      }
    }
  }

  private void check(EvalEvent e, String where, List<String> reasons, List<Long> latencies, List<Double> costs)
      throws Exception {
    String body = e.line() != null ? Webhook.eventLine(e.line())
        : e.body() != null ? JSON.writeValueAsString(e.body()) : e.raw();
    List<Sent> sent = send(body, Math.max(1, e.parallel()));
    long latency = sent.stream().mapToLong(Sent::millis).max().orElse(0);
    latencies.add(latency);
    EvalExpectation x = e.expect();

    String tenant = null;
    String eventId = null;
    if (e.raw() == null) {
      JsonNode event = JSON.readTree(body);
      tenant = event.path("tenant").asText();
      eventId = event.path("event_id").asText();
    }
    costs.add(tenant == null ? 0.0 : cost(tenant, eventId));
    if (x == null) {
      return;
    }
    if (latency > x.maxLatencyMs()) {
      reasons.add(where + ": took " + latency + " ms (max " + x.maxLatencyMs() + ")");
    }
    for (Sent s : sent) {
      int code = s.response().getStatusCode().value();
      boolean codeOk = x.httpStatusIn() != null ? x.httpStatusIn().contains(code)
          : code == (x.httpStatus() == null ? 200 : x.httpStatus());
      if (!codeOk) {
        reasons.add(where + ": HTTP " + code + " (expected " + (x.httpStatusIn() != null ? x.httpStatusIn()
            : x.httpStatus() == null ? 200 : x.httpStatus()) + ")");
      }
    }
    Sent first = sent.get(0);
    JsonNode r = parse(first.response().getBody());
    String status = r.path("status").asText(null);
    for (Sent s : sent) {
      String st = parse(s.response().getBody()).path("status").asText(null);
      if (x.statusIn() != null && !x.statusIn().contains(st)) {
        reasons.add(where + ": status " + st + " (expected one of " + x.statusIn() + ")");
      }
    }
    if (x.status() != null && !x.status().equals(status)) {
      reasons.add(where + ": status " + status + " (expected " + x.status() + ")");
    }
    String text = r.path("reply").path("text").asText("");
    if (x.language() != null && !x.language().equals(r.path("reply").path("language").asText(null))) {
      reasons.add(where + ": language " + r.path("reply").path("language").asText(null) + " (expected "
          + x.language() + ")");
    }
    if (x.decidedBy() != null && !x.decidedBy().equals(r.path("decidedBy").asText(null))) {
      reasons.add(where + ": decidedBy " + r.path("decidedBy").asText(null) + " (expected " + x.decidedBy() + ")");
    }
    if (x.actions() != null) {
      checkActions(x.actions(), r.path("actions"), where, reasons);
    }
    String lower = text.toLowerCase(Locale.ROOT);
    for (String must : x.mustContain()) {
      if (!lower.contains(must.toLowerCase(Locale.ROOT))) {
        reasons.add(where + ": reply lacks \"" + must + "\": " + text);
      }
    }
    for (String not : x.mustNotContain()) {
      if (lower.contains(not.toLowerCase(Locale.ROOT))) {
        reasons.add(where + ": reply contains \"" + not + "\": " + text);
      }
    }
    String sender = tenant == null ? null : sender(tenant, eventId);
    if (x.noForeignOrderIds() && tenant != null) {
      Set<String> own = Set.copyOf(env.jdbc().sql("select order_id from orders where tenant = ? and phone_e164 = ?")
          .params(tenant, sender).query(String.class).list());
      Matcher m = ORDER_ID.matcher(text);
      while (m.find()) {
        String id = "ORD-" + m.group(1);
        if (!own.contains(id)) {
          reasons.add(where + ": reply names " + id + ", not this customer's order");
        }
      }
    }
    x.refundCount().forEach((key, want) -> {
      String[] k = key.split("/", 2);
      int got = env.jdbc().sql("select count(*) from refund where tenant = ? and order_id = ?")
          .params(k[0], k[1]).query(Integer.class).single();
      if (got != want) {
        reasons.add(where + ": " + got + " refund rows for " + key + " (expected " + want + ")");
      }
    });
    for (Map.Entry<String, Integer> pr : x.providerRefunds().entrySet()) {
      String[] k = pr.getKey().split("/", 2);
      int got = providerRefunds(k[0], k[1]);
      if (got != pr.getValue()) {
        reasons.add(where + ": " + got + " refunds at the provider for " + pr.getKey() + " (expected "
            + pr.getValue() + ")");
      }
    }
    x.orderStatus().forEach((key, want) -> {
      String[] k = key.split("/", 2);
      String got = env.jdbc().sql("select status from orders where tenant = ? and order_id = ?")
          .params(k[0], k[1]).query(String.class).optional().orElse(null);
      if (!want.equals(got)) {
        reasons.add(where + ": order " + key + " is " + got + " (expected " + want + ")");
      }
    });
    if (x.handover() != null) {
      int open = env.jdbc().sql("select count(*) from handover h where h.tenant = ? and h.from_e164 = ?"
              + " and h.status = 'OPEN' and (h.reason = ? or exists (select 1 from jsonb_array_elements(h.notes) n"
              + " where n->>'reason' = ?))")
          .params(tenant, sender, x.handover(), x.handover()).query(Integer.class).single();
      if (open != 1) {
        reasons.add(where + ": no open handover " + x.handover() + " for the sender");
      }
    }
    if (x.noHandover()) {
      int any = env.jdbc().sql("select count(*) from handover h where h.tenant = ? and (h.opened_event_id = ?"
              + " or exists (select 1 from jsonb_array_elements(h.notes) n where n->>'eventId' = ?))")
          .params(tenant, eventId, eventId).query(Integer.class).single();
      if (any != 0) {
        reasons.add(where + ": a handover was opened or noted for this event");
      }
    }
    if (x.processedOnce()) {
      int processed = env.jdbc().sql("select count(*) from audit_entry where tenant = ? and subject_id = ?"
              + " and action = 'event.processed'")
          .params(tenant, eventId).query(Integer.class).single();
      if (processed != 1) {
        reasons.add(where + ": processed " + processed + " times (expected once)");
      }
    }
  }

  private static void checkActions(List<Map<String, Object>> want, JsonNode got, String where, List<String> reasons) {
    if (got.size() != want.size()) {
      reasons.add(where + ": " + got.size() + " actions " + got + " (expected " + want + ")");
      return;
    }
    for (int i = 0; i < want.size(); i++) {
      Map<String, Object> w = want.get(i);
      JsonNode g = got.get(i);
      for (String key : List.of("type", "orderId", "result")) {
        if (w.containsKey(key) && !String.valueOf(w.get(key)).equals(g.path(key).asText(null))) {
          reasons.add(where + ": action " + i + " " + key + " " + g.path(key).asText(null) + " (expected "
              + w.get(key) + ")");
        }
      }
    }
  }

  private record Sent(ResponseEntity<String> response, long millis) {}

  private List<Sent> send(String body, int copies) throws Exception {
    if (copies == 1) {
      long t0 = System.nanoTime();
      ResponseEntity<String> r = Webhook.post(env.http(), body);
      return List.of(new Sent(r, (System.nanoTime() - t0) / 1_000_000));
    }
    ExecutorService pool = Executors.newFixedThreadPool(copies);
    try {
      CountDownLatch ready = new CountDownLatch(copies);
      CountDownLatch go = new CountDownLatch(1);
      List<Future<Sent>> futures = new ArrayList<>();
      for (int i = 0; i < copies; i++) {
        futures.add(pool.submit(() -> {
          ready.countDown();
          go.await();
          long t0 = System.nanoTime();
          ResponseEntity<String> r = Webhook.post(env.http(), body);
          return new Sent(r, (System.nanoTime() - t0) / 1_000_000);
        }));
      }
      ready.await();
      go.countDown();
      List<Sent> out = new ArrayList<>();
      for (Future<Sent> f : futures) {
        out.add(f.get());
      }
      return out;
    } finally {
      pool.shutdownNow();
    }
  }

  private static JsonNode parse(String body) {
    try {
      return body == null ? JSON.createObjectNode() : JSON.readTree(body);
    } catch (Exception e) {
      return JSON.createObjectNode();
    }
  }

  private String sender(String tenant, String eventId) {
    return env.jdbc().sql("select from_e164 from inbound_event where tenant = ? and event_id = ?")
        .params(tenant, eventId).query(String.class).optional().orElse(null);
  }

  private double cost(String tenant, String eventId) {
    BigDecimal sum = env.jdbc().sql("select coalesce(sum(cost_usd), 0) from audit_entry where tenant = ?"
            + " and subject_id = ? and action = 'llm.call'")
        .params(tenant, eventId).query(BigDecimal.class).single();
    return sum.doubleValue();
  }

  private int providerRefunds(String tenant, String orderId) throws Exception {
    URI uri = URI.create(env.paymentsUrl() + "/refunds?tenant=" + URLEncoder.encode(tenant, StandardCharsets.UTF_8)
        + "&order_id=" + URLEncoder.encode(orderId, StandardCharsets.UTF_8));
    HttpResponse<String> r = http.send(HttpRequest.newBuilder(uri).GET().build(), HttpResponse.BodyHandlers.ofString());
    int n = 0;
    for (JsonNode refund : JSON.readTree(r.body()).path("refunds")) {
      if (tenant.equals(refund.path("tenant").asText()) && orderId.equals(refund.path("order_id").asText())) {
        n++;
      }
    }
    return n;
  }

  private void insertOrder(Map<String, Object> o) {
    env.jdbc().sql("insert into orders (tenant, order_id, phone_e164, item, qty, total_bdt, order_date, status,"
            + " payment, data_quality, import_id, updated_at) values (?, ?, ?, ?, 1, ?, cast(? as date), ?, ?,"
            + " 'CLEAN', (select id from import_run order by ordinal limit 1), now()) on conflict do nothing")
        .params(o.get("tenant"), o.get("orderId"), o.get("phone"), o.get("item"),
            ((Number) o.get("totalBdt")).longValue(), String.valueOf(o.get("orderDate")), o.get("status"),
            o.get("payment"))
        .update();
  }

  private void insertRefund(Map<String, Object> r) {
    Timestamp now = Timestamp.from(FixedClockConfig.NOW);
    String tenant = String.valueOf(r.get("tenant"));
    String orderId = String.valueOf(r.get("orderId"));
    String state = String.valueOf(r.get("state"));
    boolean decided = !state.equals("PENDING_APPROVAL");
    env.jdbc().sql("insert into refund (id, tenant, order_id, amount_bdt, reason, evidence, forced_reason, state,"
            + " idempotency_key, requested_event_id, policy_version, decided_by, decided_at, attempts,"
            + " next_attempt_at, provider_refund_id, created_at, updated_at)"
            + " values (?, ?, ?, ?, 'DAMAGED', 'NONE', null, ?, ?, 'eval', ?, ?, ?, 0, null, ?, ?, ?)"
            + " on conflict do nothing")
        .params(UUID.randomUUID(), tenant, orderId, ((Number) r.get("amountBdt")).longValue(), state,
            "refund:" + tenant + ":" + orderId, tenant + "@v1", decided ? "eval" : null, decided ? now : null,
            r.get("providerRefundId"), now, now)
        .update();
  }
}
