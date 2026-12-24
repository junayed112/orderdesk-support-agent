package com.orderdesk.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.orderdesk.core.tenant.TenantDirectory;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** Plan case 14: request validation for GET /admin/audit (auth is covered by F04AdminAuthIT). */
@WebMvcTest(AuditController.class)
@AutoConfigureMockMvc(addFilters = false)
class F04AuditControllerTest {

  @Autowired private MockMvc mvc;
  @MockitoBean private AuditService audit;
  @MockitoBean private TenantDirectory tenants;

  @BeforeEach
  void knownTenants() {
    when(tenants.exists("aurora")).thenReturn(true);
    when(tenants.exists("bytekart")).thenReturn(true);
    when(tenants.exists("greenleaf")).thenReturn(true);
    when(audit.find(any())).thenReturn(List.of());
  }

  @Test
  void missingTenantIs400ProblemJson() throws Exception {
    mvc.perform(get("/admin/audit").param("orderId", "ORD-2001"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    verify(audit, never()).find(any());
  }

  @Test
  void blankTenantIs400() throws Exception {
    mvc.perform(get("/admin/audit").param("tenant", " ")).andExpect(status().isBadRequest());
    verify(audit, never()).find(any());
  }

  @Test
  void unknownTenantIs404() throws Exception {
    mvc.perform(get("/admin/audit").param("tenant", "evil"))
        .andExpect(status().isNotFound())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    verify(audit, never()).find(any());
  }

  @Test
  void malformedFromIs400() throws Exception {
    mvc.perform(get("/admin/audit").param("tenant", "aurora").param("from", "21/12/2026"))
        .andExpect(status().isBadRequest());
  }

  @Test
  void fromNotBeforeToIs400() throws Exception {
    mvc.perform(
            get("/admin/audit")
                .param("tenant", "aurora")
                .param("from", "2026-12-21T05:00:00Z")
                .param("to", "2026-12-21T05:00:00Z"))
        .andExpect(status().isBadRequest());
    mvc.perform(
            get("/admin/audit")
                .param("tenant", "aurora")
                .param("from", "2026-12-22T00:00:00Z")
                .param("to", "2026-12-21T00:00:00Z"))
        .andExpect(status().isBadRequest());
  }

  @Test
  void limitOutside1To500Is400() throws Exception {
    mvc.perform(get("/admin/audit").param("tenant", "aurora").param("limit", "0"))
        .andExpect(status().isBadRequest());
    mvc.perform(get("/admin/audit").param("tenant", "aurora").param("limit", "501"))
        .andExpect(status().isBadRequest());
    mvc.perform(get("/admin/audit").param("tenant", "aurora").param("limit", "abc"))
        .andExpect(status().isBadRequest());
  }

  @Test
  void validQueryPassesAllFiltersWithOffsetTimesAndDefaultLimit() throws Exception {
    mvc.perform(
            get("/admin/audit")
                .param("tenant", "aurora")
                .param("eventId", "e01")
                .param("orderId", "ORD-2001")
                .param("refundId", "rf-1")
                .param("from", "2026-12-21T10:00:00+06:00")
                .param("to", "2026-12-22T00:00:00Z"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.tenant").value("aurora"))
        .andExpect(jsonPath("$.count").value(0))
        .andExpect(jsonPath("$.entries").isArray());

    ArgumentCaptor<AuditQuery> query = ArgumentCaptor.forClass(AuditQuery.class);
    verify(audit).find(query.capture());
    assertThat(query.getValue())
        .isEqualTo(
            new AuditQuery(
                "aurora",
                "e01",
                "ORD-2001",
                "rf-1",
                Instant.parse("2026-12-21T04:00:00Z"),
                Instant.parse("2026-12-22T00:00:00Z"),
                100));
  }

  @Test
  void limit500IsAllowed() throws Exception {
    mvc.perform(get("/admin/audit").param("tenant", "aurora").param("limit", "500"))
        .andExpect(status().isOk());
  }
}
