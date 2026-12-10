package in.buddyai.assistant.core.memory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * Reads the embedding model and tokenizer from a local directory into memory and verifies each against its
 * pinned sha256 (CP-P1-13, ADR-006 section 5). The hash is computed over the bytes that are kept and handed to
 * the runtime, so there is no check-then-use gap (see {@link VerifiedEmbeddingModel}). Fails closed: a mismatch
 * throws {@link ModelIntegrityException}, a missing file throws {@link ModelNotFoundException}. Never downloads
 * and never falls back to another model. Stateless and thread-safe.
 */
public final class EmbeddingModelLoader {

  static final String MODEL_FILE = "onnx/model.onnx";
  static final String TOKENIZER_FILE = "tokenizer.json";

  private EmbeddingModelLoader() {}

  /** Distribution location: {@code <buddyaiHome>/models/multilingual-e5-small/<revision>}. */
  public static Path defaultModelDir(Path buddyaiHome, String revision) {
    return buddyaiHome.resolve("models").resolve("multilingual-e5-small").resolve(revision);
  }

  /**
   * Makes DJL tokenizers run offline for the whole process: no native or model download, and the engine cache
   * under {@code <buddyaiHome>/cache/djl} instead of {@code ~/.djl.ai}. core-app calls this once at startup,
   * before the first tokenizer is built. It overrides any existing {@code ENGINE_CACHE_DIR}.
   */
  public static void configureDjlOffline(Path buddyaiHome) {
    System.setProperty("ai.djl.offline", "true");
    System.setProperty("ENGINE_CACHE_DIR", buddyaiHome.resolve("cache").resolve("djl").toString());
  }

  public static VerifiedEmbeddingModel load(Path modelDir, ModelPins pins) {
    ByteBuffer model = readVerified(modelDir, MODEL_FILE, pins);
    ByteBuffer tokenizer = readVerified(modelDir, TOKENIZER_FILE, pins);
    byte[] tokenizerBytes = new byte[tokenizer.remaining()];
    tokenizer.get(tokenizerBytes);
    return new VerifiedEmbeddingModel(model, tokenizerBytes);
  }

  /** Reads the whole file into a direct buffer, then hashes that buffer. Returned buffer is flipped, ready to read. */
  private static ByteBuffer readVerified(Path dir, String file, ModelPins pins) {
    String expected = pins.sha256(file);
    Path path = dir.resolve(file);
    if (!Files.isRegularFile(path)) {
      throw new ModelNotFoundException(file, dir);
    }
    try (FileChannel ch = FileChannel.open(path, StandardOpenOption.READ)) {
      long size = ch.size();
      if (size > Integer.MAX_VALUE) {
        throw new ModelIntegrityException(file, expected, "file larger than 2 GiB");
      }
      ByteBuffer buf = ByteBuffer.allocateDirect((int) size);
      while (buf.hasRemaining()) {
        if (ch.read(buf) < 0) {
          break;
        }
      }
      buf.flip();
      MessageDigest md = MessageDigest.getInstance("SHA-256");
      md.update(buf.duplicate());
      String actual = HexFormat.of().formatHex(md.digest());
      if (!MessageDigest.isEqual(
          expected.getBytes(StandardCharsets.UTF_8), actual.getBytes(StandardCharsets.UTF_8))) {
        throw new ModelIntegrityException(file, expected, actual);
      }
      return buf;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }
}
