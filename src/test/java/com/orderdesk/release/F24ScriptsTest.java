package com.orderdesk.release;

import static org.assertj.core.api.Assertions.assertThat;

import com.orderdesk.support.Bash;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * F24: replay-events.sh sends data/events.jsonl in file order (e05 before e04, e01 twice);
 * check-provider-refunds.sh fails on any (tenant, order_id) refunded more than once (Q13).
 */
class F24ScriptsTest {

  @Test
  void replayListsEveryEventLineInFileOrder() {
    Bash.Result r = Bash.run("scripts/replay-events.sh", "--dry-run");
    assertThat(r.exitCode()).as(r.output()).isZero();
    List<String> ids = r.output().lines().filter(l -> l.startsWith("would send ")).map(l -> l.split(" ")[2]).toList();
    assertThat(ids).containsExactly("e01", "e02", "e01", "e03", "e05", "e04", "e06", "e07", "e08", "e09", "e10", "e11");
  }

  @Test
  void theRefundCheckSelfTestCatchesAPlantedDoubleRefund() {
    Bash.Result r = Bash.run("scripts/check-provider-refunds.sh", "--self-test");
    assertThat(r.exitCode()).as(r.output()).isZero();
    assertThat(r.output()).contains("ok   caught a double refund").contains("ok   passed a clean list")
        .doesNotContain("FAIL");
  }

  @Test
  void theRefundCheckFailsOnADoubleRefundAndPassesOtherwise(@org.junit.jupiter.api.io.TempDir Path dir)
      throws Exception {
    // The same order id in two tenants is two orders, not a double refund (invariant 1).
    Path clean = dir.resolve("clean.json");
    Files.writeString(clean, """
        {"refunds": [
          {"refund_id": "r1", "tenant": "aurora", "order_id": "ORD-2001", "amount_bdt": 6800},
          {"refund_id": "r2", "tenant": "bytekart", "order_id": "ORD-2001", "amount_bdt": 900}
        ]}""");
    Path twice = dir.resolve("twice.json");
    Files.writeString(twice, """
        {"refunds": [
          {"refund_id": "r1", "tenant": "greenleaf", "order_id": "ORD-3004", "amount_bdt": 820},
          {"refund_id": "r2", "tenant": "greenleaf", "order_id": "ORD-3004", "amount_bdt": 820}
        ]}""");

    Bash.Result ok = Bash.run("scripts/check-provider-refunds.sh", "--file", clean.toString().replace('\\', '/'));
    assertThat(ok.exitCode()).as(ok.output()).isZero();
    assertThat(ok.output()).contains("ok: no order refunded twice (2 refunds)");

    Bash.Result bad = Bash.run("scripts/check-provider-refunds.sh", "--file", twice.toString().replace('\\', '/'));
    assertThat(bad.exitCode()).as(bad.output()).isEqualTo(1);
    assertThat(bad.output()).contains("FAIL").contains("greenleaf/ORD-3004");
  }

  @Test
  void thePowerShellTwinsExist() {
    for (String f : List.of("scripts/replay-events.ps1", "scripts/check-provider-refunds.ps1", "scripts/put-secrets.ps1")) {
      assertThat(Path.of(f)).as(f).isRegularFile();
    }
  }
}
