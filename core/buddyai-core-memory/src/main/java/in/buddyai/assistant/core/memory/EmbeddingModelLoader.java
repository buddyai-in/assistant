package in.buddyai.assistant.core.memory;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * Locates the embedding model and tokenizer in a local directory and verifies each file against its pinned
 * sha256 at load (CP-P1-13, ADR-006 section 5). Fails closed: a mismatch throws {@link ModelIntegrityException},
 * a missing file throws {@link ModelNotFoundException}. Never downloads and never falls back to another model.
 * Stateless and thread-safe. Callers must open the returned paths promptly and keep the directory
 * owner-writable only; the hash covers the bytes read here, not later modification of the files.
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
   * under {@code <buddyaiHome>/cache/djl} instead of {@code ~/.djl.ai}. Call before the first tokenizer is built.
   */
  public static void configureDjlOffline(Path buddyaiHome) {
    System.setProperty("ai.djl.offline", "true");
    System.setProperty("ENGINE_CACHE_DIR", buddyaiHome.resolve("cache").resolve("djl").toString());
  }

  public static EmbeddingModelFiles load(Path modelDir, ModelPins pins) {
    Path model = verified(modelDir, MODEL_FILE, pins);
    Path tokenizer = verified(modelDir, TOKENIZER_FILE, pins);
    return new EmbeddingModelFiles(model, tokenizer);
  }

  private static Path verified(Path dir, String file, ModelPins pins) {
    String expected = pins.sha256(file);
    Path path = dir.resolve(file);
    if (!Files.isRegularFile(path)) {
      throw new ModelNotFoundException(file, dir);
    }
    String actual = sha256Of(path);
    if (!MessageDigest.isEqual(
        expected.getBytes(StandardCharsets.UTF_8), actual.getBytes(StandardCharsets.UTF_8))) {
      throw new ModelIntegrityException(file, expected, actual);
    }
    return path;
  }

  private static String sha256Of(Path path) {
    try (InputStream in = Files.newInputStream(path)) {
      MessageDigest md = MessageDigest.getInstance("SHA-256");
      byte[] buf = new byte[1 << 20];
      int n;
      while ((n = in.read(buf)) > 0) {
        md.update(buf, 0, n);
      }
      return HexFormat.of().formatHex(md.digest());
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }
}
