package com.orderdesk.inbox;

import com.orderdesk.agent.AgentHandler;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * Test-only {@link EventHandler}: records every context, counts calls, can be slowed down or made
 * to throw, and tracks how many events run at the same time (overall and per conversation). It
 * delegates the reply to the real {@link AgentHandler}. State is static: call {@link
 * #reset()} in {@code @BeforeEach}.
 */
public class ControllableEventHandler implements EventHandler {

  public static final AtomicInteger CALLS = new AtomicInteger();
  public static final Map<String, IntakeContext> CONTEXTS = new ConcurrentHashMap<>();
  public static volatile long delayMillis = 0;
  public static volatile boolean fail = false;

  /** When set, the handler throws this (for example a database error). */
  public static volatile RuntimeException failWith = null;

  private static final AtomicInteger ACTIVE = new AtomicInteger();
  public static final AtomicInteger MAX_ACTIVE = new AtomicInteger();
  private static final Map<String, AtomicInteger> ACTIVE_PER_CONVERSATION =
      new ConcurrentHashMap<>();
  public static final AtomicInteger MAX_PER_CONVERSATION = new AtomicInteger();

  private final AgentHandler delegate;

  public ControllableEventHandler(AgentHandler delegate) {
    this.delegate = delegate;
  }

  public static void reset() {
    CALLS.set(0);
    CONTEXTS.clear();
    delayMillis = 0;
    fail = false;
    failWith = null;
    ACTIVE.set(0);
    MAX_ACTIVE.set(0);
    ACTIVE_PER_CONVERSATION.clear();
    MAX_PER_CONVERSATION.set(0);
  }

  @Override
  public HandlerResult handle(IntakeContext context) {
    CALLS.incrementAndGet();
    CONTEXTS.put(context.event().tenant() + "/" + context.event().eventId(), context);
    String conversation = context.event().tenant() + "/" + context.event().fromE164();
    AtomicInteger inConversation =
        ACTIVE_PER_CONVERSATION.computeIfAbsent(conversation, k -> new AtomicInteger());
    MAX_ACTIVE.accumulateAndGet(ACTIVE.incrementAndGet(), Math::max);
    MAX_PER_CONVERSATION.accumulateAndGet(inConversation.incrementAndGet(), Math::max);
    try {
      if (delayMillis > 0) {
        Thread.sleep(delayMillis);
      }
      if (failWith != null) {
        throw failWith;
      }
      if (fail) {
        throw new IllegalStateException("test handler failure");
      }
      return delegate.handle(context);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    } finally {
      inConversation.decrementAndGet();
      ACTIVE.decrementAndGet();
    }
  }

  /** Import into a test to replace the production handler. */
  @TestConfiguration(proxyBeanMethods = false)
  public static class Config {
    @Bean
    @Primary
    EventHandler controllableEventHandler(AgentHandler delegate) {
      return new ControllableEventHandler(delegate);
    }
  }
}
