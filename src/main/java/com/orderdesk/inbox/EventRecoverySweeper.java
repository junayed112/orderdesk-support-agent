package com.orderdesk.inbox;

import java.time.Clock;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * F18 for events (U6 Q9): finds events left PROCESSING past their lease and finishes each through
 * the U3 takeover path ({@link InboxService#recover}). Run by the recovery schedule.
 */
@Component
public class EventRecoverySweeper {

  private static final Logger log = LoggerFactory.getLogger(EventRecoverySweeper.class);
  private static final int BATCH = 20;

  private final InboxRepository inbox;
  private final InboxService service;
  private final Clock clock;

  public EventRecoverySweeper(InboxRepository inbox, InboxService service, Clock clock) {
    this.inbox = inbox;
    this.service = service;
    this.clock = clock;
  }

  /** Returns how many abandoned events this call took over and finished. */
  public int sweep() {
    List<InboundEvent> stuck = inbox.expiredProcessing(clock.instant(), BATCH);
    int recovered = 0;
    for (InboundEvent e : stuck) {
      try {
        if (service.recover(e)) {
          recovered++;
        }
      } catch (RuntimeException ex) {
        log.warn("could not recover event {}/{}: {}", e.tenant(), e.eventId(), ex.toString());
      }
    }
    return recovered;
  }
}
