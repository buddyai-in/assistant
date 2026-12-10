package in.buddyai.assistant.core.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** CP-P1-13: the loader verifies the pinned sha256 of the model and tokenizer at load and fails closed. */
class EmbeddingModelLoaderTest {

  @TempDir Path dir;

  private static String sha(byte[] b) throws Exception {
    return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));
  }

  private ModelPins write(byte[] model, byte[] tokenizer) throws Exception {
    Files.createDirectories(dir.resolve("onnx"));
    Files.write(dir.resolve("onnx/model.onnx"), model);
    Files.write(dir.resolve("tokenizer.json"), tokenizer);
    return new ModelPins("rev", Map.of("onnx/model.onnx", sha(model), "tokenizer.json", sha(tokenizer)));
  }

  @Test
  void correctHashLoads() throws Exception {
    ModelPins pins = write("model-bytes".getBytes(StandardCharsets.UTF_8), "{}".getBytes(StandardCharsets.UTF_8));
    VerifiedEmbeddingModel m = EmbeddingModelLoader.load(dir, pins);
    assertThat(m.modelBuffer().isDirect()).isTrue();
    assertThat(m.modelBuffer().isReadOnly()).isTrue();
    assertThat(bytesOf(m.modelBuffer())).isEqualTo("model-bytes".getBytes(StandardCharsets.UTF_8));
    assertThat(m.tokenizerStream().readAllBytes()).isEqualTo("{}".getBytes(StandardCharsets.UTF_8));
  }

  @Test
  void fileChangedOnDiskAfterLoadHasNoEffectOnLoadedBytes() throws Exception {
    ModelPins pins = write("model-bytes".getBytes(StandardCharsets.UTF_8), "{}".getBytes(StandardCharsets.UTF_8));
    VerifiedEmbeddingModel m = EmbeddingModelLoader.load(dir, pins);
    Files.write(dir.resolve("onnx/model.onnx"), "evil-bytes!".getBytes(StandardCharsets.UTF_8));
    Files.write(dir.resolve("tokenizer.json"), "{\"x\":1}".getBytes(StandardCharsets.UTF_8));
    assertThat(bytesOf(m.modelBuffer())).isEqualTo("model-bytes".getBytes(StandardCharsets.UTF_8));
    assertThat(m.tokenizerStream().readAllBytes()).isEqualTo("{}".getBytes(StandardCharsets.UTF_8));
  }

  @Test
  void eachModelBufferCallIsIndependent() throws Exception {
    ModelPins pins = write("model-bytes".getBytes(StandardCharsets.UTF_8), "{}".getBytes(StandardCharsets.UTF_8));
    VerifiedEmbeddingModel m = EmbeddingModelLoader.load(dir, pins);
    java.nio.ByteBuffer first = m.modelBuffer();
    first.position(first.limit());
    assertThat(m.modelBuffer().remaining()).isEqualTo("model-bytes".length());
  }

  private static byte[] bytesOf(java.nio.ByteBuffer b) {
    byte[] out = new byte[b.remaining()];
    b.get(out);
    return out;
  }

  @Test
  void oneFlippedByteInModelFailsClosed() throws Exception {
    byte[] model = "model-bytes".getBytes(StandardCharsets.UTF_8);
    ModelPins pins = write(model, "{}".getBytes(StandardCharsets.UTF_8));
    model[3] ^= 0x01;
    Files.write(dir.resolve("onnx/model.onnx"), model);
    assertThatThrownBy(() -> EmbeddingModelLoader.load(dir, pins))
        .isInstanceOf(ModelIntegrityException.class)
        .hasMessageContaining("onnx/model.onnx");
  }

  @Test
  void oneFlippedByteInTokenizerFailsClosed() throws Exception {
    byte[] tok = "{\"a\":1}".getBytes(StandardCharsets.UTF_8);
    ModelPins pins = write("m".getBytes(StandardCharsets.UTF_8), tok);
    tok[2] ^= 0x01;
    Files.write(dir.resolve("tokenizer.json"), tok);
    assertThatThrownBy(() -> EmbeddingModelLoader.load(dir, pins))
        .isInstanceOf(ModelIntegrityException.class)
        .hasMessageContaining("tokenizer.json");
  }

  @Test
  void missingModelGivesClearErrorAndNeverDownloads() throws Exception {
    ModelPins pins = write("m".getBytes(StandardCharsets.UTF_8), "{}".getBytes(StandardCharsets.UTF_8));
    Files.delete(dir.resolve("onnx/model.onnx"));
    assertThatThrownBy(() -> EmbeddingModelLoader.load(dir, pins))
        .isInstanceOf(ModelNotFoundException.class)
        .hasMessageContaining("onnx/model.onnx")
        .hasMessageContaining("fetch-model");
    assertThat(dir.resolve("onnx/model.onnx")).doesNotExist();
  }

  @Test
  void missingDirectoryGivesClearError() {
    ModelPins pins = new ModelPins("rev", Map.of("onnx/model.onnx", "00", "tokenizer.json", "00"));
    assertThatThrownBy(() -> EmbeddingModelLoader.load(dir.resolve("nope"), pins))
        .isInstanceOf(ModelNotFoundException.class);
  }

  @Test
  void bundledPinsMatchTheCommittedPinFile() throws IOException {
    ModelPins bundled = ModelPins.bundled();
    assertThat(bundled.sha256("onnx/model.onnx"))
        .isEqualTo("ca456c06b3a9505ddfd9131408916dd79290368331e7d76bb621f1cba6bc8665");
    assertThat(bundled.sha256("tokenizer.json"))
        .isEqualTo("0b44a9d7b51c3c62626640cda0e2c2f70fdacdc25bbbd68038369d14ebdf4c39");
    assertThat(bundled.revision()).isEqualTo("614241f622f53c4eeff9890bdc4f31cfecc418b3");
  }

  @Test
  void defaultDirectoryIsUnderBuddyaiHome() {
    Path home = Path.of("/h/.buddyai");
    assertThat(EmbeddingModelLoader.defaultModelDir(home, "abc"))
        .isEqualTo(home.resolve("models/multilingual-e5-small/abc"));
  }

  @Test
  void djlRuntimeIsOfflineWithCacheUnderBuddyaiHome() {
    String oldOffline = System.getProperty("ai.djl.offline");
    String oldCache = System.getProperty("ENGINE_CACHE_DIR");
    try {
      Path home = Path.of("/h/.buddyai");
      EmbeddingModelLoader.configureDjlOffline(home);
      assertThat(System.getProperty("ai.djl.offline")).isEqualTo("true");
      assertThat(System.getProperty("ENGINE_CACHE_DIR")).isEqualTo(home.resolve("cache/djl").toString());
    } finally {
      restore("ai.djl.offline", oldOffline);
      restore("ENGINE_CACHE_DIR", oldCache);
    }
  }

  private static void restore(String k, String v) {
    if (v == null) {
      System.clearProperty(k);
    } else {
      System.setProperty(k, v);
    }
  }

  /** Real cached model (run scripts/fetch-model.sh once): the pinned files verify. */
  @Test
  void realCachedModelVerifies() throws Exception {
    ModelPins pins = ModelPins.bundled();
    String override = System.getProperty("buddyai.model.cache");
    Path cache =
        override != null && !override.isBlank()
            ? Path.of(override)
            : Path.of(System.getProperty("user.home"), ".cache", "buddyai-test", "embedding-model", pins.revision());
    VerifiedEmbeddingModel m = EmbeddingModelLoader.load(cache, pins);
    assertThat(m.modelBuffer().remaining()).isGreaterThan(100_000_000);
    assertThat(m.tokenizerStream().readAllBytes()).isNotEmpty();
  }
}
