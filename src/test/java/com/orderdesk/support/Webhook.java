package com.orderdesk.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/** Webhook helpers for integration tests: the client's events, sent as they are. */
public final class Webhook {

  private static final List<String> EVENTS = readEvents();

  private Webhook() {}

  /** Line {@code n} (1-based) of data/events.jsonl, exactly as in the file. */
  public static String eventLine(int n) {
    return EVENTS.get(n - 1);
  }

  public static ResponseEntity<String> post(TestRestTemplate http, String body) {
    return post(http, body, Containers.WEBHOOK_SECRET);
  }

  public static ResponseEntity<String> post(TestRestTemplate http, String body, String secret) {
    HttpHeaders headers = new HttpHeaders();
    headers.setContentType(MediaType.APPLICATION_JSON);
    if (secret != null) {
      headers.set("X-Webhook-Secret", secret);
    }
    return http.exchange("/webhook", HttpMethod.POST, new HttpEntity<>(body, headers), String.class);
  }

  private static List<String> readEvents() {
    try {
      return Files.readAllLines(Path.of("data/events.jsonl"), StandardCharsets.UTF_8).stream()
          .filter(l -> !l.isBlank())
          .toList();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
