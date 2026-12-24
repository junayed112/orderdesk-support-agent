package com.orderdesk.core.security;

import com.orderdesk.core.config.OrderDeskProperties;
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
 * Guards {@code /admin/**} with the shared {@code ADMIN_TOKEN}. Not a Spring bean on purpose: it is
 * added only to the security filter chain (see {@link SecurityConfig}).
 */
public class AdminTokenFilter extends OncePerRequestFilter {

  private static final Logger log = LoggerFactory.getLogger(AdminTokenFilter.class);
  private static final String BEARER = "Bearer ";
  private static final String UNAUTHORIZED_BODY =
      "{\"type\":\"about:blank\",\"title\":\"Unauthorized\",\"status\":401,"
          + "\"detail\":\"A valid admin token is required.\"}";

  private final byte[] expectedDigest;

  public AdminTokenFilter(OrderDeskProperties properties) {
    OrderDeskProperties.Admin admin = properties.admin();
    this.expectedDigest = admin.configured() ? sha256(admin.token()) : null;
    if (admin.isPlaceholder()) {
      log.warn("ADMIN_TOKEN is a placeholder value; it is ignored and every /admin call gets 401."
          + " Set a real token.");
    } else if (!admin.configured()) {
      log.warn("ADMIN_TOKEN is not set; every /admin call gets 401.");
    }
  }

  @Override
  protected boolean shouldNotFilter(HttpServletRequest request) {
    String path = request.getRequestURI().substring(request.getContextPath().length());
    return !(path.equals("/admin") || path.startsWith("/admin/"));
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    if (!authorized(request.getHeader("Authorization"))) {
      response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
      response.setHeader("WWW-Authenticate", "Bearer");
      response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
      response.getWriter().write(UNAUTHORIZED_BODY);
      return;
    }
    var authentication =
        UsernamePasswordAuthenticationToken.authenticated(
            "admin", null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
    SecurityContextHolder.getContext().setAuthentication(authentication);
    try {
      chain.doFilter(request, response);
    } finally {
      SecurityContextHolder.clearContext();
    }
  }

  private boolean authorized(String header) {
    if (expectedDigest == null || header == null || !header.regionMatches(true, 0, BEARER, 0, BEARER.length())) {
      return false;
    }
    String presented = header.substring(BEARER.length()).trim();
    if (presented.isEmpty()) {
      return false;
    }
    // Compare digests of equal length in constant time.
    return MessageDigest.isEqual(expectedDigest, sha256(presented));
  }

  private static byte[] sha256(String value) {
    try {
      return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }
}
