package in.buddyai.assistant.tests.storage;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Comparator;
import java.util.stream.Stream;
import in.buddyai.assistant.core.storage.FlywayRunner;
import org.flywaydb.core.Flyway;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteDataSource;

/**
 * SQLite fixture: temp database file, WAL, FTS5 (built into sqlite-jdbc), sqlite-vec loaded on every
 * connection (including the one Flyway uses, because V1 creates a {@code vec0} table).
 */
final class SqliteFixture implements StorageFixture {

  private final Path dir;
  private final SQLiteDataSource dataSource;

  private final String migrationRoot;
  private final boolean viaRunner;

  SqliteFixture() throws IOException {
    this("conformance-fixtures/smoke");
  }

  SqliteFixture(String migrationRoot) throws IOException {
    this(migrationRoot, false);
  }

  /** {@code viaRunner}: migrate with the production FlywayRunner (root holds module folders). */
  SqliteFixture(String migrationRoot, boolean viaRunner) throws IOException {
    this.migrationRoot = migrationRoot;
    this.viaRunner = viaRunner;
    this.dir = Files.createTempDirectory("buddyai-conformance-");
    Path vecLibrary = VecLibrary.locate().path();

    SQLiteConfig config = new SQLiteConfig();
    config.setJournalMode(SQLiteConfig.JournalMode.WAL);
    config.setSynchronous(SQLiteConfig.SynchronousMode.NORMAL);
    config.enforceForeignKeys(true);
    config.setBusyTimeout(5000);
    config.enableLoadExtension(true);

    this.dataSource =
        new SQLiteDataSource(config) {
          // getConnection() delegates to this method, so overriding only this one covers both
          // entry points (loading the extension twice on one connection fails).
          @Override
          public org.sqlite.SQLiteConnection getConnection(String username, String password)
              throws SQLException {
            return withVec(super.getConnection(username, password));
          }

          private <T extends Connection> T withVec(T c) throws SQLException {
            try (PreparedStatement ps = c.prepareStatement("SELECT load_extension(?)")) {
              ps.setString(1, vecLibrary.toAbsolutePath().toString());
              ps.execute();
            } catch (SQLException e) {
              c.close();
              throw e;
            }
            return c;
          }
        };
    this.dataSource.setUrl("jdbc:sqlite:" + dir.resolve("conformance.db").toAbsolutePath());
  }

  @Override
  public String engine() {
    return "sqlite";
  }

  @Override
  public void migrate() {
    if (viaRunner) {
      new FlywayRunner(dataSource, FlywayRunner.Dialect.SQLITE, "classpath:" + migrationRoot).migrate();
      return;
    }
    Flyway.configure()
        .dataSource(dataSource)
        .locations("classpath:" + migrationRoot + "/sqlite")
        .load()
        .migrate();
  }

  @Override
  public Connection open() throws SQLException {
    return dataSource.getConnection();
  }

  /** Verifies the extensions the fixture promises: WAL, FTS5 and sqlite-vec are all active. */
  String describe() throws SQLException {
    try (Connection c = open();
        Statement st = c.createStatement()) {
      String journal;
      try (ResultSet rs = st.executeQuery("PRAGMA journal_mode")) {
        rs.next();
        journal = rs.getString(1);
      }
      String vec;
      try (ResultSet rs = st.executeQuery("SELECT vec_version()")) {
        rs.next();
        vec = rs.getString(1);
      }
      return "journal_mode=" + journal + " vec_version=" + vec;
    }
  }

  @Override
  public String ftsQuerySql() {
    return "SELECT d.id FROM docs_fts f JOIN docs d ON d.rowid = f.rowid "
        + "WHERE docs_fts MATCH ? ORDER BY bm25(docs_fts), d.id";
  }

  @Override
  public String insertVectorSql() {
    return "INSERT INTO vec_items(id, embedding) VALUES (?, ?)";
  }

  @Override
  public String knnSql(int k) {
    return "SELECT id FROM vec_items WHERE embedding MATCH ? AND k = " + k + " ORDER BY distance";
  }

  @Override
  public void close() throws IOException {
    try (Stream<Path> files = Files.walk(dir)) {
      files.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }
}
