package com.orderdesk.support;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * An integration test on the shared database with both model providers stubbed by {@link
 * ModelStubs}. Every subclass gets the same Spring context. Each test starts with no stubs and
 * closed circuit breakers.
 */
public abstract class ModelIntegrationTest extends IntegrationTest {

  @Autowired protected CircuitBreakerRegistry circuitBreakers;

  @DynamicPropertySource
  static void modelProperties(DynamicPropertyRegistry registry) {
    ModelStubs.bothProviders(registry);
  }

  @BeforeEach
  void resetModels() {
    ModelStubs.SERVER.resetAll();
    circuitBreakers.getAllCircuitBreakers().forEach(CircuitBreaker::reset);
  }
}
