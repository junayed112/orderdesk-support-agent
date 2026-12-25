package com.orderdesk.support;

import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.MountableFile;

/** Test containers shared by the integration tests. */
public final class Containers {

  public static final String ADMIN_TOKEN = "test-admin-token";
  public static final String WEBHOOK_SECRET = "test-webhook-secret";

  /** Shared PostgreSQL 16, started once per test JVM. */
  public static final PostgreSQLContainer<?> POSTGRES = newPostgres();

  /** The client's payment mock, unchanged from data/, started on first use. */
  private static GenericContainer<?> payments;

  static {
    POSTGRES.start();
  }

  private Containers() {}

  public static PostgreSQLContainer<?> newPostgres() {
    return new PostgreSQLContainer<>("postgres:16")
        .withDatabaseName("orderdesk")
        .withUsername("orderdesk")
        .withPassword("orderdesk");
  }

  public static GenericContainer<?> newPaymentsMock() {
    return new GenericContainer<>("python:3.12-slim")
        .withCopyFileToContainer(
            MountableFile.forHostPath("data/mock_payments.py"), "/srv/mock_payments.py")
        .withCommand("python", "/srv/mock_payments.py")
        .withExposedPorts(9000)
        .waitingFor(Wait.forHttp("/refunds").forStatusCode(200));
  }

  public static synchronized String paymentsUrl() {
    if (payments == null) {
      payments = newPaymentsMock();
      payments.start();
    }
    return "http://" + payments.getHost() + ":" + payments.getMappedPort(9000);
  }

}
