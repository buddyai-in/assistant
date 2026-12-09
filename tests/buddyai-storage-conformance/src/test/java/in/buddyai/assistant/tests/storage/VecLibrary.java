package in.buddyai.assistant.tests.storage;

import in.buddyai.assistant.core.storage.SqliteVecLocator;
import in.buddyai.assistant.core.storage.VerifiedVecLibrary;
import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Test-side lookup of the sqlite-vec library: pre-fetched archive in the test cache (never a download).
 * Production gets the path from the distribution; the cache location override below exists only in tests;
 * there is no override for the library path itself.
 */
final class VecLibrary {

  private VecLibrary() {}

  static VerifiedVecLibrary locate() throws IOException {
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
