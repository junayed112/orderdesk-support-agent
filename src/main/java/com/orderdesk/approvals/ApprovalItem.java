package com.orderdesk.approvals;

import com.orderdesk.inbox.InboxRepository;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** A pending refund with everything an approver needs to decide it (F16). */
public record ApprovalItem(
    UUID refundId,
    String tenant,
    String orderId,
    String item,
    long amountBdt,
    String reason,
    String evidence,
    String forcedReason,
    String policyVersion,
    String requestedEventId,
    List<InboxRepository.Message> conversation,
    Instant createdAt) {}
