package in.buddyai.assistant.core.memory;

import static org.assertj.core.api.Assertions.assertThat;

import ai.djl.huggingface.tokenizers.HuggingFaceTokenizer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;

/**
 * CP-P1-03: the DJL tokenizers native library loads on this runner and tokenizes with the pinned
 * {@code tokenizer.json}. The file must already be in the cache (run {@code scripts/fetch-model.sh});
 * tests never download, and the hash is checked first. Override the cache with
 * {@code -Dbuddyai.model.cache=<dir>}.
 */
class TokenizerLoadTest {

  private static final String REVISION = "614241f622f53c4eeff9890bdc4f31cfecc418b3";

  @Test
  void loadsThePinnedTokenizerAndEncodesHindiAndEnglish() throws Exception {
    String override = System.getProperty("buddyai.model.cache");
    Path cache =
        override != null && !override.isBlank()
            ? Path.of(override)
            : Path.of(System.getProperty("user.home"), ".cache", "buddyai-test", "embedding-model", REVISION);
    Path tokenizerJson = cache.resolve("tokenizer.json");
    assertThat(tokenizerJson)
        .as("tokenizer.json in the model cache; run scripts/fetch-model.sh once")
        .isRegularFile();

    String expected = pinned("tokenizer.json");
    String actual =
        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(tokenizerJson)));
    assertThat(actual).as("pinned sha256 of tokenizer.json").isEqualTo(expected);

    // Review item 2: never download natives and never write to ~/.djl.ai during tests.
    assertThat(System.getProperty("ai.djl.offline")).isEqualTo("true");
    Path engineCache = Path.of(System.getProperty("ENGINE_CACHE_DIR"));
    assertThat(engineCache.toAbsolutePath().toString()).contains("target");
    assertThat(engineCache).isNotEqualTo(Path.of(System.getProperty("user.home"), ".djl.ai"));

    try (HuggingFaceTokenizer tokenizer = HuggingFaceTokenizer.newInstance(tokenizerJson)) {
      long[] english = tokenizer.encode("query: hello world").getIds();
      long[] hindi = tokenizer.encode("passage: नमस्ते दुनिया").getIds();
      // XLM-R vocabulary: <s> = 0 first, </s> = 2 last.
      assertThat(english[0]).isZero();
      assertThat(english[english.length - 1]).isEqualTo(2L);
      assertThat(hindi.length).isGreaterThan(4);
      assertThat(hindi[0]).isZero();
      assertThat(engineCache.resolve("tokenizers")).as("natives extracted under the build dir").isDirectory();
    }
  }

  private static String pinned(String file) throws Exception {
    Path sums = Path.of(System.getProperty("basedir", "."), "embedding-model.sha256");
    for (String line : Files.readAllLines(sums)) {
      String t = line.trim();
      if (!t.isEmpty() && !t.startsWith("#") && t.endsWith(" " + file)) {
        return t.split("\\s+")[0];
      }
    }
    throw new IllegalStateException("no pin for " + file + " in " + sums);
  }
}
