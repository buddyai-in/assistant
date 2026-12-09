package in.buddyai.assistant.core.storage;

import java.nio.file.Path;
import java.util.Objects;

/**
 * Where and how the one database of an install lives (ADR-006 section 2). Immutable. {@code lite} uses
 * {@link Sqlite}; {@code standard} and {@code full} use {@link PostgreSql}.
 */
public sealed interface StorageProfile permits StorageProfile.Sqlite, StorageProfile.PostgreSql {

  int DEFAULT_READ_POOL_SIZE = 4;

  /** SQLite file at {@code ~/.buddyai/data/buddyai.db}, sqlite-vec loaded from {@code vecLibrary}. */
  static Sqlite defaultSqlite(Path userHome, VerifiedVecLibrary vecLibrary) {
    return sqlite(userHome.resolve(".buddyai").resolve("data").resolve("buddyai.db"), vecLibrary);
  }

  static Sqlite sqlite(Path databaseFile, VerifiedVecLibrary vecLibrary) {
    return new Sqlite(databaseFile, vecLibrary, DEFAULT_READ_POOL_SIZE);
  }

  /**
   * @param vecLibrary the sqlite-vec library from the distribution (only {@link SqliteVecLocator} can produce one);
   *     never taken from configuration or the environment
   * @param readPoolSize number of read-only connections
   */
  record Sqlite(Path databaseFile, VerifiedVecLibrary vecLibrary, int readPoolSize) implements StorageProfile {
    public Sqlite {
      Objects.requireNonNull(databaseFile, "databaseFile");
      Objects.requireNonNull(vecLibrary, "vecLibrary");
      if (readPoolSize < 1) {
        throw new IllegalArgumentException("readPoolSize must be >= 1");
      }
    }
  }

  /** One PostgreSQL database, schema {@code public}; {@code poolSize} applies to each of the two pools. */
  record PostgreSql(String jdbcUrl, String username, String password, int poolSize)
      implements StorageProfile {
    public PostgreSql {
      Objects.requireNonNull(jdbcUrl, "jdbcUrl");
      Objects.requireNonNull(username, "username");
      Objects.requireNonNull(password, "password");
      if (poolSize < 1) {
        throw new IllegalArgumentException("poolSize must be >= 1");
      }
    }

    /** Never prints the password or the URL (it may carry credentials). */
    @Override
    public String toString() {
      return "PostgreSql[username=" + username + ", poolSize=" + poolSize + "]";
    }
  }
}
