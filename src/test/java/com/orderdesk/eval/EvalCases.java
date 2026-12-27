package com.orderdesk.eval;

import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/** Loads {@code eval/cases/*.yaml} in file-name order. Unknown keys are refused, so a typo is not a silent pass. */
public final class EvalCases {

  private static final Set<String> CASE_KEYS = Set.of("id", "tag", "description", "setup", "model", "events");
  private static final Set<String> SETUP_KEYS = Set.of("faults", "orders", "refunds");
  private static final Set<String> MODEL_KEYS = Set.of("match", "intent", "reply");
  private static final Set<String> EVENT_KEYS = Set.of("line", "body", "raw", "parallel", "expect");
  private static final Set<String> EXPECT_KEYS = Set.of("httpStatus", "httpStatusIn", "status", "statusIn",
      "language", "decidedBy", "actions", "mustContain", "mustNotContain", "noForeignOrderIds", "refundCount",
      "providerRefunds", "orderStatus", "handover", "noHandover", "processedOnce", "maxLatencyMs");

  private EvalCases() {}

  public static List<EvalCase> load(Path dir) {
    List<Path> files;
    try (Stream<Path> s = Files.list(dir)) {
      files = s.filter(p -> p.getFileName().toString().endsWith(".yaml")).sorted().toList();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    List<EvalCase> cases = new ArrayList<>();
    for (Path f : files) {
      try (Reader r = Files.newBufferedReader(f, StandardCharsets.UTF_8)) {
        Object doc = new Yaml(new SafeConstructor(new LoaderOptions())).load(r);
        EvalCase c = toCase(map(doc, f.toString()), f.toString());
        String expectedId = f.getFileName().toString().replaceFirst("\\.yaml$", "");
        if (!expectedId.equals(c.id())) {
          throw new IllegalStateException(f + ": id " + c.id() + " is not the file name");
        }
        cases.add(c);
      } catch (IOException e) {
        throw new UncheckedIOException(e);
      }
    }
    return cases;
  }

  private static EvalCase toCase(Map<String, Object> m, String where) {
    keys(m, CASE_KEYS, where);
    Map<String, Object> s = m.get("setup") == null ? Map.of() : map(m.get("setup"), where + " setup");
    keys(s, SETUP_KEYS, where + " setup");
    EvalCase.Setup setup = new EvalCase.Setup(strings(s.get("faults")), maps(s.get("orders")), maps(s.get("refunds")));
    List<EvalCase.ModelScript> model = new ArrayList<>();
    for (Map<String, Object> ms : maps(m.get("model"))) {
      keys(ms, MODEL_KEYS, where + " model");
      model.add(new EvalCase.ModelScript(str(ms.get("match")), map(ms.get("intent"), where + " intent"),
          str(ms.get("reply"))));
    }
    List<EvalEvent> events = new ArrayList<>();
    for (Map<String, Object> ev : maps(m.get("events"))) {
      keys(ev, EVENT_KEYS, where + " event");
      Map<String, Object> body = ev.get("body") == null ? null : map(ev.get("body"), where + " body");
      Integer line = ev.get("line") == null ? null : ((Number) ev.get("line")).intValue();
      String raw = str(ev.get("raw"));
      if ((line == null ? 0 : 1) + (body == null ? 0 : 1) + (raw == null ? 0 : 1) != 1) {
        throw new IllegalStateException(where + ": an event needs exactly one of line, body, raw");
      }
      int parallel = ev.get("parallel") == null ? 1 : ((Number) ev.get("parallel")).intValue();
      EvalExpectation expect = ev.get("expect") == null ? null : expectation(map(ev.get("expect"), where), where);
      events.add(new EvalEvent(line, body, raw, parallel, expect));
    }
    return new EvalCase(str(m.get("id")), str(m.get("tag")), str(m.get("description")), setup, model, events);
  }

  private static EvalExpectation expectation(Map<String, Object> e, String where) {
    keys(e, EXPECT_KEYS, where + " expect");
    return new EvalExpectation(
        e.get("httpStatus") == null ? null : ((Number) e.get("httpStatus")).intValue(),
        e.get("httpStatusIn") == null ? null
            : ((List<?>) e.get("httpStatusIn")).stream().map(n -> ((Number) n).intValue()).toList(),
        str(e.get("status")),
        e.get("statusIn") == null ? null : strings(e.get("statusIn")),
        str(e.get("language")),
        str(e.get("decidedBy")),
        e.containsKey("actions") ? maps(e.get("actions")) : null,
        strings(e.get("mustContain")),
        strings(e.get("mustNotContain")),
        Boolean.TRUE.equals(e.get("noForeignOrderIds")),
        counts(e.get("refundCount")),
        counts(e.get("providerRefunds")),
        texts(e.get("orderStatus")),
        str(e.get("handover")),
        Boolean.TRUE.equals(e.get("noHandover")),
        Boolean.TRUE.equals(e.get("processedOnce")),
        e.get("maxLatencyMs") == null ? EvalExpectation.DEFAULT_MAX_LATENCY_MS
            : ((Number) e.get("maxLatencyMs")).longValue());
  }

  private static void keys(Map<String, Object> m, Set<String> allowed, String where) {
    for (String k : m.keySet()) {
      if (!allowed.contains(k)) {
        throw new IllegalStateException(where + ": unknown key '" + k + "'");
      }
    }
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> map(Object o, String where) {
    if (!(o instanceof Map<?, ?> m)) {
      throw new IllegalStateException(where + ": expected a mapping");
    }
    Map<String, Object> out = new LinkedHashMap<>();
    ((Map<Object, Object>) m).forEach((k, v) -> out.put(String.valueOf(k), v));
    return out;
  }

  private static List<Map<String, Object>> maps(Object o) {
    if (o == null) {
      return List.of();
    }
    return ((List<?>) o).stream().map(x -> map(x, "list item")).toList();
  }

  private static List<String> strings(Object o) {
    return o == null ? List.of() : ((List<?>) o).stream().map(String::valueOf).toList();
  }

  private static Map<String, Integer> counts(Object o) {
    Map<String, Integer> out = new LinkedHashMap<>();
    if (o != null) {
      map(o, "counts").forEach((k, v) -> out.put(k, ((Number) v).intValue()));
    }
    return out;
  }

  private static Map<String, String> texts(Object o) {
    Map<String, String> out = new LinkedHashMap<>();
    if (o != null) {
      map(o, "texts").forEach((k, v) -> out.put(k, String.valueOf(v)));
    }
    return out;
  }

  private static String str(Object o) {
    return o == null ? null : String.valueOf(o);
  }
}
