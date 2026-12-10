package in.buddyai.assistant.core.audit.anchor;

import in.buddyai.assistant.common.json.BuddyJson;
import in.buddyai.assistant.common.json.CanonicalJson;
import in.buddyai.assistant.core.audit.spi.AnchorSink;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * P1 stand-in for the second device (ADR-007 section 4): one file per anchor in a directory that
 * should live on another disk or USB drive. On the same disk it catches accidental rollback (an old
 * copy restored), not a local attacker.
 *
 * <p>Each file {@code anchor-<seq, 20 digits>.json} holds JCS {@code {"signature": <lowercase hex>,
 * "statement": <statement text>}}. It is written to a temp file in the same directory, fsynced and
 * hard-linked into place, so a reader sees a whole file or none. An existing anchor is never replaced.
 */
public final class DirectoryAnchorSink implements AnchorSink {

  private static final Pattern NAME = Pattern.compile("anchor-(\\d{20})\\.json");
  private static final SecureRandom RANDOM = new SecureRandom();

  /** Test seam: creates {@code target} as a hard link to {@code tmp}; must fail if target exists. */
  interface Linker {
    void link(Path target, Path tmp) throws IOException;
  }

  private final Path dir;
  private final Linker linker;

  public DirectoryAnchorSink(Path dir) {
    this(dir, Files::createLink);
  }

  DirectoryAnchorSink(Path dir, Linker linker) {
    this.dir = Objects.requireNonNull(dir, "dir").toAbsolutePath();
    this.linker = Objects.requireNonNull(linker, "linker");
  }

  static String fileName(long seq) {
    return String.format("anchor-%020d.json", seq);
  }

  @Override
  public synchronized void publish(SignedAnchor anchor) {
    Objects.requireNonNull(anchor, "anchor");
    long seq = anchor.parsed().seq();
    byte[] content = render(anchor);
    Path target = dir.resolve(fileName(seq));
    Path tmp = dir.resolve(".tmp-" + Long.toHexString(RANDOM.nextLong()));
    try {
      if (!Files.isDirectory(dir)) {
        // Never create the folder: an unmounted USB disk would otherwise put anchors on the boot disk.
        throw new IllegalStateException("anchor directory does not exist: " + dir);
      }
      if (Files.exists(target)) {
        checkSame(target, content, seq);
        return; // idempotent retry of the same anchor
      }
      try (FileChannel ch =
          FileChannel.open(tmp, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
        ByteBuffer buf = ByteBuffer.wrap(content);
        while (buf.hasRemaining()) {
          ch.write(buf);
        }
        ch.force(true);
      }
      try {
        // createLink fails if the target exists, so a file made by another process is never replaced
        // (rename(2) would replace it).
        linker.link(target, tmp);
      } catch (FileAlreadyExistsException e) {
        checkSame(target, content, seq);
        return;
      } catch (UnsupportedOperationException | FileSystemException e) {
        if (Files.exists(target)) {
          checkSame(target, content, seq);
          return;
        }
        // No hard links (exFAT/FAT): check-then-move, with a small window.
        Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE);
      }
      syncDirectory();
    } catch (IOException e) {
      throw new IllegalStateException("could not publish anchor " + seq + " to " + dir, e);
    } finally {
      try {
        Files.deleteIfExists(tmp);
      } catch (IOException ignored) {
        // best effort: a leftover .tmp file is ignored by latest()
      }
    }
  }

  private static void checkSame(Path target, byte[] content, long seq) throws IOException {
    if (!java.util.Arrays.equals(Files.readAllBytes(target), content)) {
      throw new IllegalStateException("an anchor for seq " + seq + " already exists and differs");
    }
  }

  @Override
  public Optional<SignedAnchor> latest() {
    if (!Files.isDirectory(dir)) {
      return Optional.empty();
    }
    try (Stream<Path> files = Files.list(dir)) {
      return files
          .filter(p -> NAME.matcher(p.getFileName().toString()).matches())
          .sorted((a, b) -> b.getFileName().toString().compareTo(a.getFileName().toString()))
          .map(this::readOrNull)
          .filter(Objects::nonNull)
          .findFirst();
    } catch (IOException e) {
      throw new IllegalStateException("could not list " + dir, e);
    }
  }

  private static byte[] render(SignedAnchor anchor) {
    ObjectNode n = BuddyJson.mapper().createObjectNode();
    n.put("signature", HexFormat.of().formatHex(anchor.signature()));
    n.put("statement", new String(anchor.statement(), StandardCharsets.UTF_8));
    return CanonicalJson.of(n).value().getBytes(StandardCharsets.UTF_8);
  }

  /** The anchor in {@code file}, or null if it is unreadable or its name does not match its seq. */
  private SignedAnchor readOrNull(Path file) {
    try {
      JsonNode n =
          BuddyJson.mapper().readTree(new String(Files.readAllBytes(file), StandardCharsets.UTF_8));
      SignedAnchor a =
          new SignedAnchor(
              n.get("statement").asString().getBytes(StandardCharsets.UTF_8),
              HexFormat.of().parseHex(n.get("signature").asString()));
      long seq = a.parsed().seq();
      return fileName(seq).equals(file.getFileName().toString()) ? a : null;
    } catch (IOException | RuntimeException e) {
      return null;
    }
  }

  private void syncDirectory() {
    try (FileChannel ch = FileChannel.open(dir, StandardOpenOption.READ)) {
      ch.force(true);
    } catch (IOException | UnsupportedOperationException ignored) {
      // directories cannot be opened for fsync on every platform; the file itself is synced
    }
  }
}
