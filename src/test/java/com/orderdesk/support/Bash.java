package com.orderdesk.support;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * U8: runs a repository shell script with bash from the project root. On Windows this is Git Bash
 * (never WSL's {@code System32\bash.exe}); {@code BASH_BIN} overrides. A machine without bash skips
 * the test (CI on Linux always has it).
 */
public final class Bash {

  private Bash() {}

  public record Result(int exitCode, String output) {}

  public static Result run(Map<String, String> env, String... args) {
    String bash = find();
    assumeTrue(bash != null, "bash not found; set BASH_BIN");
    List<String> command = new ArrayList<>();
    command.add(bash);
    command.addAll(List.of(args));
    ProcessBuilder pb = new ProcessBuilder(command).directory(Path.of("").toAbsolutePath().toFile())
        .redirectErrorStream(true);
    pb.environment().putAll(env);
    try {
      Process p = pb.start();
      p.getOutputStream().close();
      byte[] out = p.getInputStream().readAllBytes();
      if (!p.waitFor(180, TimeUnit.SECONDS)) {
        p.destroyForcibly();
        throw new AssertionError("timed out: " + command);
      }
      return new Result(p.exitValue(), new String(out, StandardCharsets.UTF_8));
    } catch (IOException e) {
      throw new AssertionError("could not run " + command + ": " + e, e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new AssertionError("interrupted", e);
    }
  }

  public static Result run(String... args) {
    return run(Map.of(), args);
  }

  private static String find() {
    String configured = System.getenv("BASH_BIN");
    if (configured != null && !configured.isBlank()) {
      return configured;
    }
    if (System.getProperty("os.name").toLowerCase().contains("win")) {
      for (String p : List.of("C:\\Program Files\\Git\\bin\\bash.exe", "C:\\Program Files (x86)\\Git\\bin\\bash.exe")) {
        if (Files.isExecutable(Path.of(p))) {
          return p;
        }
      }
      return null;
    }
    return Files.isExecutable(Path.of("/bin/bash")) ? "/bin/bash" : "bash";
  }
}
