package com.orderdesk.agent;

import java.util.List;
import java.util.Map;

/**
 * One thing a reply may say, from code (policy in force or the customer's orders). {@code params}
 * fill the templates in each language; {@code numbers} are the only day counts a reply may state.
 */
public record Fact(String key, Map<String, String> params, List<Integer> numbers) {

  public Fact {
    params = params == null ? Map.of() : Map.copyOf(params);
    numbers = numbers == null ? List.of() : List.copyOf(numbers);
  }
}
