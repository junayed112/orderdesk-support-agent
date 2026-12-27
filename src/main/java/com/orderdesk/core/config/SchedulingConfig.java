package com.orderdesk.core.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * U6: the payment outbox worker and the recovery sweep run on a schedule; each checks its own
 * {@code enabled} flag, so tests switch them off and drive them by hand.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
public class SchedulingConfig {}
