package in.buddyai.assistant.core.audit.chain;

import in.buddyai.assistant.common.id.Ulid;
import in.buddyai.assistant.common.json.BuddyJson;
import in.buddyai.assistant.common.json.CanonicalJson;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.SecureRandom;
import java.time.InstantSource;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.node.ObjectNode;

/**
 * Appends incident lines to {@code integrity/incidents.jsonl}, outside the database (ADR-007 section
 * 5, audit-spec section 5). One JCS line per incident, appended and fsynced. Reading and closing
 * incidents belong to the integrity guard (CP-P1-34).
 */
public final class IncidentLog {

  private final Path file;
  private final InstantSource clock;
  private final SecureRandom random;

  public IncidentLog(Path file, InstantSource clock, SecureRandom random) {
    this.file = Objects.requireNonNull(file, "file");
    this.clock = Objects.requireNonNull(clock, "clock");
    this.random = Objects.requireNonNull(random, "random");
  }

  public Path file() {
    return file;
  }

  /** Appends and fsyncs one incident line; returns its incident id. {@code detail} holds no personal data. */
  public synchronized Ulid append(String kind, @Nullable Long firstBadSeq, String detail) {
    Objects.requireNonNull(kind, "kind");
    Objects.requireNonNull(detail, "detail");
    Ulid id = Ulid.next(clock, random);
    ObjectNode n = BuddyJson.mapper().createObjectNode();
    n.put("v", 1);
    n.put("incidentId", id.value());
    n.put("detectedAt", clock.instant().toEpochMilli());
    n.put("kind", kind);
    if (firstBadSeq != null) {
      n.put("firstBadSeq", firstBadSeq.longValue());
    }
    n.put("detail", detail);
    byte[] line = (CanonicalJson.of(n).value() + "\n").getBytes(StandardCharsets.UTF_8);
    try {
      Path parent = file.toAbsolutePath().getParent();
      if (parent != null) {
        Files.createDirectories(parent);
      }
      boolean created = !Files.exists(file);
      try (FileChannel ch =
          FileChannel.open(
              file, StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.APPEND)) {
        // A crash can leave a torn last line; end it so this incident keeps its own line.
        if (!created && needsLineBreak()) {
          ch.write(ByteBuffer.wrap(new byte[] {'\n'}));
        }
        ByteBuffer buf = ByteBuffer.wrap(line);
        while (buf.hasRemaining()) {
          ch.write(buf);
        }
        ch.force(true);
      }
      if (created && parent != null) {
        fsyncDirectory(parent);
      }
    } catch (IOException e) {
      throw new UncheckedIOException("could not append the incident line", e);
    }
    return id;
  }

  private boolean needsLineBreak() throws IOException {
    try (FileChannel in = FileChannel.open(file, StandardOpenOption.READ)) {
      long size = in.size();
      if (size == 0) {
        return false;
      }
      ByteBuffer last = ByteBuffer.allocate(1);
      in.read(last, size - 1);
      return last.get(0) != '\n';
    }
  }

  private static void fsyncDirectory(Path dir) throws IOException {
    try (FileChannel ch = FileChannel.open(dir, StandardOpenOption.READ)) {
      ch.force(true);
    } catch (IOException | UnsupportedOperationException e) {
      // Some platforms cannot open or sync a directory; the file itself is already fsynced.
    }
  }
}
