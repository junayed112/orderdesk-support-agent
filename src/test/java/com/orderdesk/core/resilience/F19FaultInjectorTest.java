package com.orderdesk.core.resilience;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** F19 / U7-I4: fault injection is off unless FAULTS names faults; an unknown name stops start-up. */
class F19FaultInjectorTest {

  private static FaultInjector injector(List<String> active) {
    return new FaultInjector(new FaultProperties(active, Duration.ofSeconds(6)));
  }

  @Test
  void noFaultIsActiveByDefault() {
    FaultInjector faults = injector(List.of());

    for (Fault f : Fault.values()) {
      assertThat(faults.active(f)).as(f.name()).isFalse();
    }
    assertThat(faults.activeNames()).isEmpty();
    assertThat(injector(null).activeNames()).isEmpty();
  }

  @Test
  void theConfiguredNamesAreReadCaseAndSpaceInsensitive() {
    FaultInjector faults = injector(List.of("llm-timeout", " PAYMENTS-DOWN "));

    assertThat(faults.active(Fault.LLM_TIMEOUT)).isTrue();
    assertThat(faults.active(Fault.PAYMENTS_DOWN)).isTrue();
    assertThat(faults.active(Fault.LLM_GARBAGE)).isFalse();
    assertThat(faults.activeNames()).containsExactly("llm-timeout", "payments-down");
    assertThat(faults.dbDelay()).isEqualTo(Duration.ofSeconds(6));
  }

  @Test
  void everyFaultHasTheConfigNameFromThePlan() {
    assertThat(Fault.LLM_TIMEOUT.configName()).isEqualTo("llm-timeout");
    assertThat(Fault.LLM_GARBAGE.configName()).isEqualTo("llm-garbage");
    assertThat(Fault.PAYMENTS_DOWN.configName()).isEqualTo("payments-down");
    assertThat(Fault.DB_SLOW.configName()).isEqualTo("db-slow");
    assertThat(Fault.parse("db-slow")).isEqualTo(Fault.DB_SLOW);
  }

  @Test
  void anUnknownFaultNameStopsStartUp() {
    assertThatThrownBy(() -> injector(List.of("llm-slow")))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("llm-slow")
        .hasMessageContaining("llm-timeout");
  }

  @Test
  void testsAndTheEvalCanOverrideTheFaultsAndResetThem() {
    FaultInjector faults = injector(List.of("llm-garbage"));

    faults.override(Set.of(Fault.PAYMENTS_DOWN));
    assertThat(faults.active(Fault.PAYMENTS_DOWN)).isTrue();
    assertThat(faults.active(Fault.LLM_GARBAGE)).isFalse();

    faults.reset();
    assertThat(faults.activeNames()).containsExactly("llm-garbage");
  }
}
