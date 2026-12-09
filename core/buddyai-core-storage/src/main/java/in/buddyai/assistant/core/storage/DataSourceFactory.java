package in.buddyai.assistant.core.storage;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import javax.sql.DataSource;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteConnection;
import org.sqlite.SQLiteDataSource;

/** Opens the one database of an install from a {@link StorageProfile} (CP-P1-05, ADR-006 section 2). */
public final class DataSourceFactory {

  private DataSourceFactory() {}

  public static StorageRuntime open(StorageProfile profile) {
    return switch (profile) {
      case StorageProfile.Sqlite s -> openSqlite(s);
      case StorageProfile.PostgreSql p -> openPostgres(p);
    };
  }

  // ---- SQLite -------------------------------------------------------------------------------

  private static StorageRuntime openSqlite(StorageProfile.Sqlite profile) {
    prepareDirectory(profile.databaseFile());
    String url = "jdbc:sqlite:" + profile.databaseFile().toAbsolutePath();
    SqliteSource write = new SqliteSource(url, profile.vecLibrary(), false);
    // Create the file and switch it to WAL (a persistent mode) before any read-only connection opens.
    try (Connection ignored = write.getConnection()) {
      // opening is the point
    } catch (SQLException e) {
      throw new StorageException("Cannot open SQLite database " + profile.databaseFile(), e);
    }
    HikariConfig hc = new HikariConfig();
    hc.setDataSource(new SqliteSource(url, profile.vecLibrary(), true));
    hc.setPoolName("buddyai-sqlite-read");
    hc.setMaximumPoolSize(profile.readPoolSize());
    hc.setMinimumIdle(1);
    hc.setReadOnly(true); // matches SQLiteConfig.setReadOnly; Hikari would otherwise call setReadOnly(false)
    return new Runtime(StorageRuntime.Engine.SQLITE, write, new HikariDataSource(hc), null);
  }

  private static void prepareDirectory(Path file) {
    try {
      Path dir = file.toAbsolutePath().getParent();
      if (dir != null && !Files.isDirectory(dir)) {
        try {
          Files.createDirectories(
              dir, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        } catch (UnsupportedOperationException notPosix) {
          Files.createDirectories(dir);
        }
      }
    } catch (IOException e) {
      throw new StorageException("Cannot create data directory for " + file, e);
    }
  }

  /** SQLite connections with the pragmas of ADR-006 section 2 and sqlite-vec loaded. */
  private static final class SqliteSource extends SQLiteDataSource {
    private final VerifiedVecLibrary vecLibrary;

    SqliteSource(String url, VerifiedVecLibrary vecLibrary, boolean readOnly) {
      super(config(readOnly));
      this.vecLibrary = vecLibrary;
      setUrl(url);
    }

    private static SQLiteConfig config(boolean readOnly) {
      SQLiteConfig c = new SQLiteConfig();
      if (readOnly) {
        c.setReadOnly(true); // WAL is persistent in the file; a read-only handle cannot set it
      } else {
        c.setJournalMode(SQLiteConfig.JournalMode.WAL);
      }
      c.setSynchronous(SQLiteConfig.SynchronousMode.NORMAL);
      c.enforceForeignKeys(true);
      c.setBusyTimeout(5000);
      c.enableLoadExtension(true); // switched off again right after sqlite-vec is loaded
      return c;
    }

    // getConnection() delegates here, so this one override covers both entry points.
    @Override
    public SQLiteConnection getConnection(String username, String password) throws SQLException {
      SQLiteConnection c = super.getConnection(username, password);
      try {
        try (Statement st = c.createStatement()) {
          st.execute("PRAGMA secure_delete = ON");
        }
        try (var ps = c.prepareStatement("SELECT load_extension(?)")) {
          ps.setString(1, vecLibrary.path().toAbsolutePath().toString());
          ps.execute();
        }
        // SQL (including injected SQL) must not load anything else.
        c.getDatabase().enable_load_extension(false);
      } catch (SQLException | RuntimeException e) {
        c.close();
        throw e;
      }
      return c;
    }
  }

  // ---- PostgreSQL ---------------------------------------------------------------------------

  private static StorageRuntime openPostgres(StorageProfile.PostgreSql p) {
    HikariDataSource write = pgPool(p, false);
    HikariDataSource read;
    try {
      read = pgPool(p, true);
    } catch (RuntimeException e) {
      write.close();
      throw e;
    }
    return new Runtime(StorageRuntime.Engine.POSTGRESQL, write, read, write);
  }

  private static HikariDataSource pgPool(StorageProfile.PostgreSql p, boolean readOnly) {
    HikariConfig hc = new HikariConfig();
    hc.setJdbcUrl(p.jdbcUrl());
    hc.setUsername(p.username());
    hc.setPassword(p.password());
    hc.setPoolName(readOnly ? "buddyai-pg-read" : "buddyai-pg-write");
    hc.setMaximumPoolSize(p.poolSize());
    hc.addDataSourceProperty("logServerErrorDetail", "false"); // no row values in error messages
    hc.setMinimumIdle(1); // Pi-friendly: do not hold a whole pool of server connections open
    hc.setReadOnly(readOnly);
    if (readOnly) {
      // Without this pgjdbc only enforces read-only inside explicit transactions, not in autocommit.
      hc.addDataSourceProperty("readOnlyMode", "always");
    }
    hc.setTransactionIsolation("TRANSACTION_READ_COMMITTED");
    return new HikariDataSource(hc);
  }

  // ---- Runtime ------------------------------------------------------------------------------

  private record Runtime(
      StorageRuntime.Engine engine, DataSource writeDataSource, HikariDataSource read, HikariDataSource writePool)
      implements StorageRuntime {

    @Override
    public DataSource readDataSource() {
      return read;
    }

    @Override
    public void close() {
      read.close();
      if (writePool != null) {
        writePool.close();
      }
    }
  }
}
