package com.orderdesk.orders;

import java.nio.file.Path;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** {@code orderdesk.orders.*}: where the client's export is and where the report goes. */
@ConfigurationProperties("orderdesk.orders")
public record OrdersProperties(
    @DefaultValue("data/orders.csv") Path csvPath,
    @DefaultValue("true") boolean importOnStartup,
    @DefaultValue("reports/cleaning-report.md") Path reportPath) {}
