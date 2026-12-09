package in.buddyai.assistant.tests.storage;

import in.buddyai.assistant.core.storage.SqliteVecLocator;
import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Test-side lookup of the sqlite-vec library: pre-fetched archive in the test cache (never a download).
 * Production gets the path from the distribution; the property overrides below exist only in tests.
 */
final class VecLibrary {

  private VecLibrary() {}

  static Path locate() throws IOException {
    String override = System.getProperty("buddyai.sqlitevec.path");
    if (override != null && !override.isBlank()) {
      return Paths.get(override);
    }
    String cacheOverride = System.getProperty("buddyai.sqlitevec.cache");
    Path cacheDir =
        cacheOverride != null && !cacheOverride.isBlank()
            ? Paths.get(cacheOverride)
            : Paths.get(
                System.getProperty("user.home"),
                ".cache",
                "buddyai-test",
                "sqlite-vec",
                SqliteVecLocator.VERSION);
    return SqliteVecLocator.locate(
        Paths.get(System.getProperty("basedir", "."), "sqlite-vec.sha256"), cacheDir);
  }
}
