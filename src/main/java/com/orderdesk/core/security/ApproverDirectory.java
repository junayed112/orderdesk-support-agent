package com.orderdesk.core.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;

/**
 * F16 approvers from configuration ({@code APPROVERS_JSON}, U6 Q2): username, BCrypt hash, tenants.
 * The app refuses to start on a plaintext or missing hash, an unknown tenant or no tenant; the
 * error never repeats the value.
 */
public final class ApproverDirectory {

  static final String ROLE = "APPROVER";
  private static final Pattern BCRYPT = Pattern.compile("^\\$2[aby]?\\$\\d{2}\\$[./A-Za-z0-9]{53}$");

  private final Map<String, Approver> approvers;

  private ApproverDirectory(Map<String, Approver> approvers) {
    this.approvers = Map.copyOf(approvers);
  }

  public static ApproverDirectory parse(String json, Set<String> knownTenants) {
    if (json == null || json.isBlank()) {
      return new ApproverDirectory(Map.of());
    }
    JsonNode root;
    try {
      root = new ObjectMapper().readTree(json);
    } catch (Exception e) {
      throw new IllegalStateException("orderdesk.approvers (APPROVERS_JSON) is not valid JSON");
    }
    if (!root.isArray()) {
      throw new IllegalStateException("orderdesk.approvers (APPROVERS_JSON) must be a JSON array");
    }
    Map<String, Approver> byName = new LinkedHashMap<>();
    for (JsonNode a : root) {
      String username = a.path("username").asText("").strip();
      if (username.isEmpty()) {
        throw new IllegalStateException("an approver has no username");
      }
      String hash = a.path("passwordHash").asText("");
      if (!BCRYPT.matcher(hash).matches()) {
        throw new IllegalStateException(
            "approver " + username + ": passwordHash must be a BCrypt hash (use scripts/bcrypt-hash)");
      }
      Set<String> tenants = new LinkedHashSet<>();
      for (JsonNode t : a.path("tenants")) {
        String tenant = t.asText();
        if (!knownTenants.contains(tenant)) {
          throw new IllegalStateException("approver " + username + ": unknown tenant " + tenant);
        }
        tenants.add(tenant);
      }
      if (tenants.isEmpty()) {
        throw new IllegalStateException("approver " + username + ": no tenants");
      }
      if (byName.put(username, new Approver(username, hash, tenants)) != null) {
        throw new IllegalStateException("approver " + username + " is listed twice");
      }
    }
    return new ApproverDirectory(byName);
  }

  public Optional<Approver> find(String username) {
    return Optional.ofNullable(username == null ? null : approvers.get(username));
  }

  public boolean mayApprove(String username, String tenant) {
    return find(username).map(a -> a.tenants().contains(tenant)).orElse(false);
  }

  /** For HTTP Basic: the stored BCrypt hash, read by Spring's delegating encoder. */
  UserDetailsService userDetailsService() {
    return username -> find(username)
        .map(a -> User.withUsername(a.username()).password("{bcrypt}" + a.passwordHash()).roles(ROLE).build())
        .orElseThrow(() -> new UsernameNotFoundException("unknown approver"));
  }
}
