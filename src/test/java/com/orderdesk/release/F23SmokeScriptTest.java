package com.orderdesk.release;

import static org.assertj.core.api.Assertions.assertThat;

import com.orderdesk.support.Bash;
import org.junit.jupiter.api.Test;

/** F23: smoke.sh catches each bad reply (a foreign order id, a warranty duration, an action). */
class F23SmokeScriptTest {

  @Test
  void theSelfTestCatchesEveryPlantedBadReply() {
    Bash.Result r = Bash.run("scripts/smoke.sh", "--self-test");
    assertThat(r.exitCode()).as(r.output()).isZero();
    assertThat(r.output()).contains("ok   caught a foreign order id").contains("ok   caught a warranty duration")
        .contains("ok   caught an action").contains("ok   passed clean replies").doesNotContain("FAIL");
  }

  @Test
  void itRefusesWithoutABaseUrlOrSecret() {
    assertThat(Bash.run("scripts/smoke.sh").exitCode()).isNotZero();
  }

  /**
   * Code review U8 #2: the smoke test sends seq = Unix time, so it must never write to a real demo
   * customer's conversation, or every later message from that phone counts as late.
   */
  @Test
  void itOnlyUsesPhonesThatNoDemoCustomerHas() {
    String script = ReleaseFiles.text("scripts/smoke.sh");
    java.util.List<String> phones = java.util.regex.Pattern.compile("\\+?8801[0-9]{9}").matcher(script)
        .results().map(m -> m.group().substring(m.group().length() - 10)).distinct().toList();
    assertThat(phones).as("smoke.sh phones").isNotEmpty();
    String data = (ReleaseFiles.text("data/orders.csv") + ReleaseFiles.text("data/events.jsonl")).replaceAll("\\D", "");
    assertThat(phones).allSatisfy(p -> assertThat(data).as("a demo customer has " + p).doesNotContain(p));
  }
}
