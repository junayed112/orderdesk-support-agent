package com.orderdesk.core.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Gives every request a server-generated trace id, in MDC and in the {@code X-Trace-Id} response
 * header. The audit log stores this id, so a caller can never choose it (or reuse another
 * request's id). A well-formed {@code X-Trace-Id} sent by the client is kept only as
 * {@code clientTraceId} in MDC, for log correlation.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class TraceIdFilter extends OncePerRequestFilter {

  public static final String HEADER = "X-Trace-Id";
  public static final String MDC_KEY = "traceId";
  public static final String CLIENT_MDC_KEY = "clientTraceId";

  private static final Pattern SAFE = Pattern.compile("[A-Za-z0-9-]{1,64}");

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String traceId = UUID.randomUUID().toString();
    String client = request.getHeader(HEADER);
    MDC.put(MDC_KEY, traceId);
    if (client != null && SAFE.matcher(client).matches()) {
      MDC.put(CLIENT_MDC_KEY, client);
    }
    response.setHeader(HEADER, traceId);
    try {
      chain.doFilter(request, response);
    } finally {
      MDC.remove(MDC_KEY);
      MDC.remove(CLIENT_MDC_KEY);
    }
  }
}
