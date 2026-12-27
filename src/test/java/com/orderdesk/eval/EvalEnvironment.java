package com.orderdesk.eval;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.orderdesk.core.resilience.FaultInjector;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;

/** What the runner talks to: the running app, its database, its faults, the payment mock and the model stub. */
public record EvalEnvironment(
    TestRestTemplate http, JdbcClient jdbc, FaultInjector faults, String paymentsUrl, WireMockServer model) {}
