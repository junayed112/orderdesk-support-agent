package com.orderdesk.release;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/** U8 test helpers: read the release files (compose, workflows, Terraform) as text or YAML. */
final class ReleaseFiles {

  private ReleaseFiles() {}

  static String text(String path) {
    Path p = Path.of(path);
    assertThat(p).as(path + " must exist").isRegularFile();
    try {
      return Files.readString(p, StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  @SuppressWarnings("unchecked")
  static Map<String, Object> yaml(String path) {
    Object doc = new Yaml(new SafeConstructor(new LoaderOptions())).load(text(path));
    assertThat(doc).as(path + " is a YAML map").isInstanceOf(Map.class);
    return (Map<String, Object>) doc;
  }

  @SuppressWarnings("unchecked")
  static Map<String, Object> map(Object o, String what) {
    assertThat(o).as(what + " is a map").isInstanceOf(Map.class);
    return (Map<String, Object>) o;
  }

  /** A string or a list of strings, as a list (for needs:, branches:, ports:). */
  static List<String> list(Object o) {
    List<String> out = new ArrayList<>();
    if (o instanceof String s) {
      out.add(s);
    } else if (o instanceof List<?> l) {
      l.forEach(x -> out.add(String.valueOf(x)));
    }
    return out;
  }

  /** GitHub's {@code on:} key: YAML 1.1 (SnakeYAML) reads a bare {@code on} as boolean true. */
  static Map<String, Object> on(Map<String, Object> workflow) {
    Object on = workflow.containsKey("on") ? workflow.get("on") : workflow.get(Boolean.TRUE);
    return map(on, "on:");
  }

  /** The text of each {@code <keyword> { ... }} block, braces matched (for Terraform). */
  static List<String> blocks(String text, String keyword) {
    List<String> out = new ArrayList<>();
    int from = 0;
    while (true) {
      int i = text.indexOf(keyword, from);
      if (i < 0) {
        return out;
      }
      int open = text.indexOf('{', i);
      if (open < 0) {
        return out;
      }
      int depth = 0;
      int j = open;
      for (; j < text.length(); j++) {
        char c = text.charAt(j);
        if (c == '{') {
          depth++;
        } else if (c == '}' && --depth == 0) {
          break;
        }
      }
      out.add(text.substring(i, Math.min(j + 1, text.length())));
      from = j + 1;
    }
  }
}
