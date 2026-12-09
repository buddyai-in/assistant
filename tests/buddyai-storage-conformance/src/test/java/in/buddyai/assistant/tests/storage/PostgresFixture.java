package in.buddyai.assistant.tests.storage;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import org.flywaydb.core.Flyway;

/** PostgreSQL 17 + pgvector fixture. Databases are created by {@link PostgresContainerHolder}. */
final class PostgresFixture implements StorageFixture {

  private final String url;
  private final String user;
  private final String password;

  PostgresFixture(String url, String user, String password) {
    this.url = url;
    this.user = user;
    this.password = password;
  }

  @Override
  public String engine() {
    return "postgresql";
  }

  @Override
  public void migrate() {
    Flyway.configure()
        .dataSource(url, user, password)
        .locations("classpath:db/migration/postgresql")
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
