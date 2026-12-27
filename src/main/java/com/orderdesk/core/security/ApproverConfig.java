package com.orderdesk.core.security;

import com.orderdesk.core.tenant.TenantDirectory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The approvers bean, checked once at start-up (U6 Q2). */
@Configuration(proxyBeanMethods = false)
public class ApproverConfig {

  @Bean
  ApproverDirectory approverDirectory(@Value("${orderdesk.approvers:[]}") String json, TenantDirectory tenants) {
    return ApproverDirectory.parse(json, tenants.ids());
  }
}
