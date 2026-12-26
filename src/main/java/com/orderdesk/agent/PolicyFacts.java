package com.orderdesk.agent;

import com.orderdesk.orders.Order;
import com.orderdesk.orders.OrderStatus;
import com.orderdesk.policies.DamagedRefund;
import com.orderdesk.policies.PolicyRules;
import com.orderdesk.policies.PolicyVersion;
import com.orderdesk.policies.SaleItem;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * F10: the facts a reply may use, built in code from the policy version in force (structured
 * rules, plus the {@code Delivery:} line of its text) and the customer's own orders.
 */
public final class PolicyFacts {

  private static final Pattern DELIVERY_LINE = Pattern.compile("(?im)^\\s*-\\s*Delivery:\\s*(.+)$");
  private static final Pattern DHAKA =
      Pattern.compile("(?i)(\\d+)\\s*-\\s*(\\d+)\\s*days?\\s+in\\s+Dhaka.*?(\\d+)\\s*-\\s*(\\d+)\\s*days?\\s+outside");
  private static final Pattern NUMBER = Pattern.compile("\\d+");

  /** Topic → the fact keys it is about, and the words that raise it (three languages). */
  private static final Map<Pattern, Set<String>> TOPICS = new LinkedHashMap<>();

  static {
    TOPICS.put(
        p("\\breturn\\w*\\b|\\bexchange\\b|\\bferot\\b|\\bkoto din\\b|\\bhow (many days|long)\\b|ফেরত|কত দিন|কতদিন"),
        Set.of("returnWindow", "returnWindowGeneral", "foodReturns"));
    TOPICS.put(
        p("\\b(damaged?|broken|torn|cracked|defective|expired)\\b|\\bchhera\\b|\\bbhanga\\b|\\bnosto\\b|ছেঁড়া|ভাঙা|নষ্ট"),
        Set.of("damagedRefund"));
    TOPICS.put(p("\\bwarrant(y|ies)\\b|ওয়ারেন্টি"), Set.of("warranty"));
    TOPICS.put(
        p("\\bdeliver\\w*\\b|\\barriv\\w*\\b|\\bshipping\\b|\\bkobe\\b|\\bwhen\\b|কবে|আসবে|ডেলিভারি"),
        Set.of("delivery"));
    TOPICS.put(p("\\bcancel\\w*\\b|\\bbatil\\b|বাতিল"), Set.of("cancel"));
    TOPICS.put(p("\\baddress\\b|\\bthikana\\b|ঠিকানা"), Set.of("addressChange"));
  }

  private PolicyFacts() {}

  public static List<Fact> of(PolicyVersion policy, List<Order> orders) {
    List<Fact> facts = new ArrayList<>();
    if (policy == null || policy.rules() == null) {
      return facts;
    }
    PolicyRules r = policy.rules();
    if (r.returnWindowDays() != null) {
      for (Order o : orders) {
        int days = saleItem(r, o) && r.saleItemReturnWindowDays() != null ? r.saleItemReturnWindowDays() : r.returnWindowDays();
        facts.add(
            new Fact(
                "returnWindow",
                Map.of("orderId", o.orderId(), "item", o.item(), "days", String.valueOf(days)),
                List.of(days)));
      }
      Map<String, String> general = new LinkedHashMap<>();
      general.put("days", String.valueOf(r.returnWindowDays()));
      List<Integer> numbers = new ArrayList<>(List.of(r.returnWindowDays()));
      if (r.saleItemReturnWindowDays() != null) {
        general.put("saleDays", String.valueOf(r.saleItemReturnWindowDays()));
        numbers.add(r.saleItemReturnWindowDays());
      }
      facts.add(new Fact("returnWindowGeneral", general, numbers));
    }
    DamagedRefund damaged = r.damagedRefund();
    if (damaged != null && Boolean.TRUE.equals(damaged.allowed())) {
      Map<String, String> params = new LinkedHashMap<>();
      params.put("photoRequired", String.valueOf(Boolean.TRUE.equals(damaged.photoRequired())));
      if (damaged.reportWithinHours() != null) {
        params.put("hours", String.valueOf(damaged.reportWithinHours()));
      }
      facts.add(
          new Fact(
              "damagedRefund",
              params,
              damaged.reportWithinHours() == null ? List.of() : List.of(damaged.reportWithinHours())));
    }
    if (!mayStateWarrantyDuration(r)) {
      facts.add(new Fact("warranty", Map.of("asPrintedOnBox", "true"), List.of()));
    }
    if (r.cancelAllowedStatuses() != null) {
      facts.add(
          new Fact(
              "cancel",
              Map.of(
                  "statuses", statuses(r.cancelAllowedStatuses()),
                  "until", r.cancelAllowedStatuses().contains(OrderStatus.SHIPPED) ? "delivered" : "shipped",
                  "codOnly", String.valueOf(Boolean.TRUE.equals(r.cancelRequiresCod()))),
              List.of()));
    }
    if (r.addressChangeAllowedStatuses() != null) {
      facts.add(
          new Fact(
              "addressChange",
              Map.of(
                  "statuses", statuses(r.addressChangeAllowedStatuses()),
                  "until", r.addressChangeAllowedStatuses().contains(OrderStatus.SHIPPED) ? "delivered" : "shipped"),
              List.of()));
    }
    if (r.foodReturnsAllowed() != null) {
      facts.add(new Fact("foodReturns", Map.of("allowed", String.valueOf(r.foodReturnsAllowed())), List.of()));
    }
    Matcher delivery = DELIVERY_LINE.matcher(policy.text() == null ? "" : policy.text());
    if (delivery.find()) {
      String text = delivery.group(1).strip();
      Map<String, String> params = new LinkedHashMap<>();
      params.put("text", text);
      Matcher dhaka = DHAKA.matcher(text);
      if (dhaka.find()) {
        params.put("dhakaMin", dhaka.group(1));
        params.put("dhakaMax", dhaka.group(2));
        params.put("outsideMin", dhaka.group(3));
        params.put("outsideMax", dhaka.group(4));
      }
      List<Integer> numbers = new ArrayList<>();
      Matcher n = NUMBER.matcher(text);
      while (n.find()) {
        numbers.add(Integer.parseInt(n.group()));
      }
      facts.add(new Fact("delivery", params, numbers));
    }
    return facts;
  }

  /** Facts about the topics the text asks about; all facts when it names no topic. */
  public static List<Fact> relevantTo(String text, List<Fact> facts) {
    Set<String> keys = new LinkedHashSet<>();
    String t = text == null ? "" : text;
    TOPICS.forEach(
        (pattern, topicKeys) -> {
          if (pattern.matcher(t).find()) {
            keys.addAll(topicKeys);
          }
        });
    if (keys.isEmpty()) {
      return List.copyOf(facts);
    }
    return facts.stream().filter(f -> keys.contains(f.key())).toList();
  }

  /** False only when the policy says staff must not state a warranty duration. */
  public static boolean mayStateWarrantyDuration(PolicyRules rules) {
    return rules == null || !Boolean.FALSE.equals(rules.mayStateWarrantyDuration());
  }

  private static boolean saleItem(PolicyRules r, Order o) {
    if (r.saleItems() == null || o.item() == null) {
      return false;
    }
    for (SaleItem s : r.saleItems()) {
      boolean sameItem = s.item() != null && o.item().toLowerCase(Locale.ROOT).contains(s.item().toLowerCase(Locale.ROOT));
      boolean inPeriod =
          o.orderDate() != null
              && (s.from() == null || !o.orderDate().isBefore(s.from()))
              && (s.to() == null || !o.orderDate().isAfter(s.to()));
      if (sameItem && inPeriod) {
        return true;
      }
    }
    return false;
  }

  private static String statuses(List<OrderStatus> statuses) {
    return statuses.stream().map(Enum::name).collect(Collectors.joining(", "));
  }

  private static Pattern p(String regex) {
    return Pattern.compile(regex, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
  }
}
