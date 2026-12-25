package com.orderdesk.orders;

/** The file's structure is wrong (header or field count); nothing from it may be imported. */
public class MalformedCsvException extends RuntimeException {

  private final int line;

  public MalformedCsvException(int line, String problem) {
    super("line " + line + ": " + problem);
    this.line = line;
  }

  public int line() {
    return line;
  }
}
