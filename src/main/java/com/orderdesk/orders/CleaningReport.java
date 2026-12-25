package com.orderdesk.orders;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Writes the human-readable cleaning report after a successful import. */
@Component
public class CleaningReport {

  private static final Logger log = LoggerFactory.getLogger(CleaningReport.class);

  /** Renders the report as markdown; issue lines use {@link ImportIssue#reportLine()}'s format. */
  public static String markdown(ImportSummary s) {
    CleaningCounts c = s.counts();
    StringBuilder md = new StringBuilder();
    md.append("# Order import cleaning report\n\n");
    md.append("- Import: `").append(s.importId()).append("`\n");
    md.append("- Source: `")
        .append(s.source())
        .append("` (sha256 `")
        .append(s.sha256())
        .append("`)\n");
    md.append("- Started: ").append(s.startedAt()).append("\n");
    md.append("- Status: ").append(s.status()).append("\n\n");
    md.append("| Rows | Imported | Clean | Fixed | Undecided | Rejected | Duplicates dropped |\n");
    md.append("|---:|---:|---:|---:|---:|---:|---:|\n");
    md.append("| ")
        .append(c.rows())
        .append(" | ")
        .append(c.imported())
        .append(" | ")
        .append(c.clean())
        .append(" | ")
        .append(c.fixed())
        .append(" | ")
        .append(c.undecided())
        .append(" | ")
        .append(c.rejected())
        .append(" | ")
        .append(c.duplicatesDropped())
        .append(" |\n\n");
    md.append(
        "FIXED: reformatted without changing meaning. UNDECIDED: imported, but no automatic action is"
            + " taken on the order until a person checks it. REJECTED: not imported.\n\n");
    md.append("## Issues (").append(s.issues().size()).append(")\n\n");
    for (ImportSummary.Issue i : s.issues()) {
      md.append("- ")
          .append(
              new ImportIssue(i.line(), i.tenant(), i.orderId(), "", i.outcome(), i.reason())
                  .reportLine())
          .append('\n');
    }
    return md.toString();
  }

  /** Best effort: the data is already committed, so a write failure is only logged. */
  void write(Path path, ImportSummary summary) {
    try {
      Path absolute = path.toAbsolutePath();
      Files.createDirectories(absolute.getParent());
      Path tmp = absolute.resolveSibling(absolute.getFileName() + ".tmp");
      Files.writeString(tmp, markdown(summary), StandardCharsets.UTF_8);
      Files.move(tmp, absolute, StandardCopyOption.REPLACE_EXISTING);
    } catch (IOException | RuntimeException e) {
      log.warn("Could not write the cleaning report to {}: {}", path, e.toString());
    }
  }
}
