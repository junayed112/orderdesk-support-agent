package com.orderdesk.payments;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** The client's payment provider ({@code PAYMENTS_URL}) and the timeouts of every call to it. */
@ConfigurationProperties("orderdesk.payments")
public record PaymentsProperties(
    @DefaultValue("http://localhost:9000") URI baseUrl,
    @DefaultValue("2s") Duration connectTimeout,
    @DefaultValue("20s") Duration readTimeout) {}
