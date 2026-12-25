package com.orderdesk.core.security;

import com.orderdesk.core.config.SecretValues;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Guards {@code /webhook} with the shared {@code WEBHOOK_SECRET} in the {@code X-Webhook-Secret}
 * header. Unset or placeholder secret → every call is 401 (fail closed). Not a Spring bean: it is
 * added only to the security filter chain (see {@link SecurityConfig}).
 */
public class WebhookSecretFilter extends OncePerRequestFilter {

  public static final String HEADER = "X-Webhook-Secret";
  private static final Logger log = LoggerFactory.getLogger(WebhookSecretFilter.class);
  private static final String UNAUTHORIZED_BODY =
      "{\"type\":\"about:blank\",\"title\":\"Unauthorized\",\"status\":401,"
          + "\"detail\":\"A valid webhook secret is required.\"}";

  private final byte[] expectedDigest;

  public WebhookSecretFilter(String configuredSecret) {
    this.expectedDigest =
        SecretValues.configured(configuredSecret) ? sha256(configuredSecret) : null;
    if (SecretValues.isPlaceholder(configuredSecret)) {
      log.warn(
          "WEBHOOK_SECRET is a placeholder value; it is ignored and every /webhook call gets 401.");
    } else if (expectedDigest == null) {
      log.warn("WEBHOOK_SECRET is not set; every /webhook call gets 401.");
    }
  }

  @Override
  protected boolean shouldNotFilter(HttpServletRequest request) {
    String path = request.getRequestURI().substring(request.getContextPath().length());
    return !path.equals("/webhook");
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String presented = request.getHeader(HEADER);
    // Digests have equal length, so the comparison takes the same time whatever was sent.
    boolean ok =
        expectedDigest != null
            && presented != null
            && !presented.isEmpty()
            && MessageDigest.isEqual(expectedDigest, sha256(presented));
    if (!ok) {
      response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
      response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
      response.getWriter().write(UNAUTHORIZED_BODY);
      return;
    }
    SecurityContextHolder.getContext()
        .setAuthentication(
            UsernamePasswordAuthenticationToken.authenticated(
                "webhook", null, List.of(new SimpleGrantedAuthority("ROLE_WEBHOOK"))));
    try {
      chain.doFilter(request, response);
    } finally {
      SecurityContextHolder.clearContext();
    }
  }

  private static byte[] sha256(String value) {
    try {
      return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }
}
