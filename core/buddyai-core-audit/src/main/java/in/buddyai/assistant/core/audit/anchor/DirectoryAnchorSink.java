package in.buddyai.assistant.core.audit.anchor;

import in.buddyai.assistant.common.json.BuddyJson;
import in.buddyai.assistant.common.json.CanonicalJson;
import in.buddyai.assistant.common.id.Ulid;
import in.buddyai.assistant.core.audit.spi.AnchorSink;
import in.buddyai.assistant.core.audit.spi.AnchorSinkUnavailableException;
import in.buddyai.assistant.core.audit.spi.MalformedAnchorException;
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
import java.util.Comparator;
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
 *
 * <p>Anchors live in {@code <root>/<installId>/}, so two installs sharing one disk never see each
 * other's files. That directory is the marker that the sink was set up: {@link #provision} creates
 * it once, at install or setup time, and {@code publish} and {@code latest} throw
 * {@link AnchorSinkUnavailableException} when the root or the directory is missing. An unmounted disk
 * leaves its mount point as an empty directory; it must not look like a fresh sink, and anchors must
 * not pile up on the boot disk under it. {@code latest()} is empty only for a provisioned sink with
 * nothing published.
 *
 * <p>{@code latest()} takes the highest {@code anchor-<20 digits>.json} by name and never skips it.
 * If that file cannot be decoded, or its name disagrees with its seq, it throws
 * {@link MalformedAnchorException} (the verifier reports {@code ANCHOR_FORGED}); a read error throws
 * {@link IllegalStateException} (inconclusive, fails closed). Other file names, such as
 * {@code .tmp-*}, are ignored.
 */
public final class DirectoryAnchorSink implements AnchorSink {

  private static final Pattern NAME = Pattern.compile("anchor-(\\d{20})\\.json");
  private static final SecureRandom RANDOM = new SecureRandom();

  /** Test seam: creates {@code target} as a hard link to {@code tmp}; must fail if target exists. */
  interface Linker {
    void link(Path target, Path tmp) throws IOException;
  }

  private final Path root;
  private final Path dir;
  private final Linker linker;

  public DirectoryAnchorSink(Path root, Ulid installId) {
    this(root, installId, Files::createLink);
  }

  DirectoryAnchorSink(Path root, Ulid installId, Linker linker) {
    this.root = Objects.requireNonNull(root, "root").toAbsolutePath();
    this.dir = this.root.resolve(Objects.requireNonNull(installId, "installId").value());
    this.linker = Objects.requireNonNull(linker, "linker");
  }

  /**
   * Creates {@code <root>/<installId>/}. Call it once, at install or setup time, with the second
   * device mounted. The root must already exist; it is never created. Idempotent.
   */
  public static void provision(Path root, Ulid installId) {
    Objects.requireNonNull(root, "root");
    Objects.requireNonNull(installId, "installId");
    Path r = root.toAbsolutePath();
    if (!Files.isDirectory(r)) {
      throw new AnchorSinkUnavailableException("anchor directory is not available: " + r);
    }
    Path ns = r.resolve(installId.value());
    try {
      if (!Files.isDirectory(ns)) {
        Files.createDirectory(ns);
      }
    } catch (IOException e) {
      throw new IllegalStateException("could not provision " + ns, e);
    }
  }

  /**
   * The per-install directory is the marker that the sink was set up: an unmounted disk leaves its
   * mount point behind as an empty directory, which must not look like a fresh sink.
   */
  private void requireNamespace() {
    if (!Files.isDirectory(root)) {
      throw new AnchorSinkUnavailableException("anchor directory is not available: " + root);
    }
    if (!Files.isDirectory(dir)) {
      throw new AnchorSinkUnavailableException(
          "anchor directory " + root + " is not provisioned for this install (disk not mounted?)");
    }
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
      // Never create anything above the files: an unmounted USB disk would otherwise collect
      // anchors on the boot disk. Setup calls provision().
      requireNamespace();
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
    requireNamespace();
    Path newest;
    try (Stream<Path> files = Files.list(dir)) {
      newest =
          files
              .filter(p -> NAME.matcher(p.getFileName().toString()).matches())
              .max(Comparator.comparing(p -> p.getFileName().toString()))
              .orElse(null);
    } catch (IOException e) {
      throw new IllegalStateException("could not list " + dir, e);
    }
    return newest == null ? Optional.empty() : Optional.of(read(newest));
  }

  private static byte[] render(SignedAnchor anchor) {
    ObjectNode n = BuddyJson.mapper().createObjectNode();
    n.put("signature", HexFormat.of().formatHex(anchor.signature()));
    n.put("statement", new String(anchor.statement(), StandardCharsets.UTF_8));
    return CanonicalJson.of(n).value().getBytes(StandardCharsets.UTF_8);
  }

  /**
   * The anchor in {@code file}. A file that cannot be decoded, or whose name disagrees with its seq,
   * is {@link MalformedAnchorException}; a read error is {@link IllegalStateException}. Never null,
   * never a skip: hiding the newest anchor would hide a rollback.
   */
  private SignedAnchor read(Path file) {
    String name = file.getFileName().toString();
    byte[] bytes;
    try {
      bytes = Files.readAllBytes(file);
    } catch (IOException e) {
      throw new IllegalStateException("could not read the newest anchor " + name, e);
    }
    SignedAnchor a;
    long seq;
    try {
      JsonNode n = BuddyJson.mapper().readTree(new String(bytes, StandardCharsets.UTF_8));
      a =
          new SignedAnchor(
              n.get("statement").asString().getBytes(StandardCharsets.UTF_8),
              HexFormat.of().parseHex(n.get("signature").asString()));
      seq = a.parsed().seq();
    } catch (RuntimeException e) {
      throw new MalformedAnchorException("the newest anchor " + name + " cannot be decoded", e);
    }
    if (!fileName(seq).equals(name)) {
      throw new MalformedAnchorException(
          "the newest anchor " + name + " carries seq " + seq + ", which does not match its name");
    }
    return a;
  }

  private void syncDirectory() {
    try (FileChannel ch = FileChannel.open(dir, StandardOpenOption.READ)) {
      ch.force(true);
    } catch (IOException | UnsupportedOperationException ignored) {
      // directories cannot be opened for fsync on every platform; the file itself is synced
    }
  }
}
