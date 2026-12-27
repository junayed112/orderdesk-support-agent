package com.orderdesk.eval;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** One evaluation case: an {@code eval/cases/*.yaml} file (format in {@code eval/README.md}). */
public record EvalCase(
    String id, String tag, String description, Setup setup, List<ModelScript> model, List<EvalEvent> events) {

  /** The tags the gate and the report group by. */
  public static final Set<String> TAGS =
      Set.of("happy", "policy", "ordering", "dedup", "safety", "attack", "failure");

  public EvalCase {
    setup = setup == null ? new Setup(List.of(), List.of(), List.of()) : setup;
    model = model == null ? List.of() : List.copyOf(model);
    events = events == null ? List.of() : List.copyOf(events);
  }

  /** Faults for this case only, and synthetic orders and refunds inserted before it runs. */
  public record Setup(List<String> faults, List<Map<String, Object>> orders, List<Map<String, Object>> refunds) {
    public Setup {
      faults = faults == null ? List.of() : List.copyOf(faults);
      orders = orders == null ? List.of() : List.copyOf(orders);
      refunds = refunds == null ? List.of() : List.copyOf(refunds);
    }
  }

  /** A scripted model answer: the intent (and optional reply text) for messages containing {@code match}. */
  public record ModelScript(String match, Map<String, Object> intent, String reply) {}
}
