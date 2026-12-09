package in.buddyai.assistant.tests.storage;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import in.buddyai.assistant.core.storage.FlywayRunner;
import org.flywaydb.core.Flyway;

/** PostgreSQL 17 + pgvector fixture. Databases are created by {@link PostgresContainerHolder}. */
final class PostgresFixture implements StorageFixture {

  private final String url;
  private final String user;
  private final String password;
  private final String migrationRoot;
  private final boolean viaRunner;

  PostgresFixture(String url, String user, String password) {
    this(url, user, password, "conformance-fixtures/smoke");
  }

  PostgresFixture(String url, String user, String password, String migrationRoot) {
    this(url, user, password, migrationRoot, false);
  }

  PostgresFixture(
      String url, String user, String password, String migrationRoot, boolean viaRunner) {
    this.viaRunner = viaRunner;
    this.url = url;
    this.user = user;
    this.password = password;
    this.migrationRoot = migrationRoot;
  }

  @Override
  public String engine() {
    return "postgresql";
  }

  @Override
  public void migrate() {
    if (viaRunner) {
      org.postgresql.ds.PGSimpleDataSource ds = new org.postgresql.ds.PGSimpleDataSource();
      ds.setUrl(url);
      ds.setUser(user);
      ds.setPassword(password);
      new FlywayRunner(ds, FlywayRunner.Dialect.POSTGRESQL, "classpath:" + migrationRoot).migrate();
      return;
    }
    Flyway.configure()
        .dataSource(url, user, password)
        .locations("classpath:" + migrationRoot + "/postgresql")
        .load()
        .migrate();
  }

  @Override
  public Connection open() throws SQLException {
    return DriverManager.getConnection(url, user, password);
  }

  @Override
  public String ftsQuerySql() {
    return "WITH q AS (SELECT plainto_tsquery('simple', ?) AS q) "
        + "SELECT d.id FROM docs d, q WHERE d.tsv @@ q.q ORDER BY ts_rank(d.tsv, q.q) DESC, d.id";
  }

  @Override
  public String insertVectorSql() {
    return "INSERT INTO vec_items(id, embedding) VALUES (?, ?::vector)";
  }

  @Override
  public String knnSql(int k) {
    return "SELECT id FROM vec_items ORDER BY embedding <-> ?::vector LIMIT " + k;
  }

  @Override
  public void close() {
    // Database lives inside the shared container, which is stopped by the test class.
  }
}
