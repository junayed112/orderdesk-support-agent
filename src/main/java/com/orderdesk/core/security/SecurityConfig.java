package com.orderdesk.core.security;

import com.orderdesk.core.config.OrderDeskProperties;
import jakarta.servlet.DispatcherType;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import com.orderdesk.inbox.WebhookProperties;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;

/**
 * {@code /health} is public, {@code /admin/**} needs the admin token, {@code POST /webhook} the
 * webhook secret; everything else is denied. U6 (Q11): the approval page and API have their own
 * chain with HTTP Basic for configured approvers; CSRF protects the page's form, not the
 * stateless API.
 */
@Configuration(proxyBeanMethods = false)
public class SecurityConfig {

  @Bean
  @Order(1)
  SecurityFilterChain approverSecurity(HttpSecurity http, ApproverDirectory approvers) throws Exception {
    http.securityMatcher("/approvals", "/approvals/**", "/api/approvals", "/api/approvals/**")
        .userDetailsService(approvers.userDetailsService())
        .httpBasic(b -> b.realmName("orderdesk-approvals"))
        .csrf(c -> c.csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse())
            .ignoringRequestMatchers("/api/approvals", "/api/approvals/**"))
        .formLogin(AbstractHttpConfigurer::disable)
        .logout(AbstractHttpConfigurer::disable)
        .requestCache(AbstractHttpConfigurer::disable)
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .authorizeHttpRequests(auth -> auth.anyRequest().hasRole(ApproverDirectory.ROLE));
    return http.build();
  }

  @Bean
  SecurityFilterChain apiSecurity(
      HttpSecurity http, OrderDeskProperties properties, WebhookProperties webhook)
      throws Exception {
    http.csrf(AbstractHttpConfigurer::disable)
        .httpBasic(AbstractHttpConfigurer::disable)
        .formLogin(AbstractHttpConfigurer::disable)
        .logout(AbstractHttpConfigurer::disable)
        .requestCache(AbstractHttpConfigurer::disable)
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .addFilterBefore(new AdminTokenFilter(properties), AuthorizationFilter.class)
        .addFilterBefore(new WebhookSecretFilter(webhook.secret()), AuthorizationFilter.class)
        .authorizeHttpRequests(
            auth ->
                auth.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                    .requestMatchers("/health").permitAll()
                    .requestMatchers("/admin/**").hasRole("ADMIN")
                    .requestMatchers(HttpMethod.POST, "/webhook").hasRole("WEBHOOK")
                    .anyRequest().denyAll())
        .exceptionHandling(e -> e.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)));
    return http.build();
  }
}
