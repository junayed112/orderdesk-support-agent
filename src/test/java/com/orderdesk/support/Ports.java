package com.orderdesk.support;

import java.io.IOException;
import java.net.ServerSocket;

/** Port helpers with no container side effects (safe in plain unit tests). */
public final class Ports {

  private Ports() {}

  /** A localhost URL on a port nothing listens on. */
  public static String closedPortUrl() {
    try (ServerSocket socket = new ServerSocket(0)) {
      return "http://localhost:" + socket.getLocalPort();
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }
}
