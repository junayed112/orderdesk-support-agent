package com.orderdesk.policies;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.orderdesk.orders.OrderStatus;
import java.util.List;

/**
 * The structured part of a policy version, which code checks actions against. A null field means
 * the policy does not cover it: the agent hands over to a person instead of guessing.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record PolicyRules(
    List<OrderStatus> cancelAllowedStatuses,
    Boolean cancelRequiresCod,
    List<OrderStatus> addressChangeAllowedStatuses,
    Integer returnWindowDays,
    Integer saleItemReturnWindowDays,
    List<SaleItem> saleItems,
    DamagedRefund damagedRefund,
    Boolean mayStateWarrantyDuration,
    Boolean foodReturnsAllowed) {}
