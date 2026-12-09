package in.buddyai.assistant.core.audit.schema;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.postgresql.ds.PGSimpleDataSource;
import org.sqlite.SQLiteDataSource;

/**
 * CP-P1-25: the SQLite and PostgreSQL audit migrations define the same logical schema (same
 * file names, tables, columns with portable types, nullability, primary keys, unique indexes, and
 * the same set of append-only triggers). Mirrors tests/storage-conformance MigrationParityTest for
 * this module's real migrations.
 */
class AuditMigrationParityTest {

  @TempDir Path dir;

  @Test
  void migrationFileNamesMatchInBothDialectFolders() throws Exception {
    assertThat(names("sqlite")).isNotEmpty().isEqualTo(names("postgresql"));
  }

  @Test
  void migratedSchemasAreEquivalent() throws Exception {
    PostgresContainerHolder.startOrSkip();
    SQLiteDataSource sqlite = new SQLiteDataSource();
    sqlite.setUrl("jdbc:sqlite:" + dir.resolve("parity.db").toAbsolutePath());
    PGSimpleDataSource pg = new PGSimpleDataSource();
    pg.setUrl(PostgresContainerHolder.createDatabase());
    pg.setUser(PostgresContainerHolder.username());
    pg.setPassword(PostgresContainerHolder.password());
    migrate(sqlite, "sqlite");
    migrate(pg, "postgresql");

    Set<String> left = model(sqlite, true);
    Set<String> right = model(pg, false);
    assertThat(left).isNotEmpty().isEqualTo(right);
    assertThat(left).anyMatch(s -> s.startsWith("column audit_events.seq integer"));
  }

  private static void migrate(DataSource ds, String dialect) {
    Flyway.configure()
        .dataSource(ds)
        .locations("classpath:db/migration/audit/" + dialect)
        .table("flyway_history_audit")
        .load()
        .migrate();
  }

  /** Engine-neutral description lines, sorted. */
  private static Set<String> model(DataSource ds, boolean sqlite) throws SQLException {
    Set<String> out = new TreeSet<>();
    try (Connection c = ds.getConnection()) {
      DatabaseMetaData md = c.getMetaData();
      Set<String> tables = new TreeSet<>();
      try (ResultSet rs = md.getTables(null, sqlite ? null : "public", "%", new String[] {"TABLE"})) {
        while (rs.next()) {
          String t = rs.getString("TABLE_NAME");
          if (!t.startsWith("flyway_") && !t.startsWith("sqlite_")) {
            tables.add(t);
          }
        }
      }
      for (String t : tables) {
        out.add("table " + t);
        Set<String> pk = new TreeSet<>();
        try (ResultSet rs = md.getPrimaryKeys(null, sqlite ? null : "public", t)) {
          while (rs.next()) {
            pk.add(rs.getString("COLUMN_NAME"));
          }
        }
        try (ResultSet rs = md.getColumns(null, sqlite ? null : "public", t, "%")) {
          while (rs.next()) {
            String col = rs.getString("COLUMN_NAME");
            boolean notNull = rs.getInt("NULLABLE") == DatabaseMetaData.columnNoNulls || pk.contains(col);
            out.add(
                "column " + t + "." + col + " " + normalize(rs.getString("TYPE_NAME"))
                    + (notNull ? " not null" : "") + (pk.contains(col) ? " pk" : ""));
          }
        }
        Map<String, Set<String>> indexes = new TreeMap<>();
        Set<String> uniqueIdx = new TreeSet<>();
        try (ResultSet rs = md.getIndexInfo(null, sqlite ? null : "public", t, false, false)) {
          while (rs.next()) {
            String idx = rs.getString("INDEX_NAME");
            String col = rs.getString("COLUMN_NAME");
            if (idx != null && col != null && !pk.equals(Set.of(col))) {
              indexes.computeIfAbsent(idx, k -> new TreeSet<>()).add(col);
              if (!rs.getBoolean("NON_UNIQUE")) {
                uniqueIdx.add(idx);
              }
            }
          }
        }
        indexes.forEach(
            (idx, cols) ->
                out.add(
                    (uniqueIdx.contains(idx) ? "unique " : "index ") + t + "(" + String.join(",", cols) + ")"));
        out.addAll(triggers(c, sqlite, t));
      }
    }
    return out;
  }

  private static Set<String> triggers(Connection c, boolean sqlite, String table) throws SQLException {
    Set<String> out = new TreeSet<>();
    String sql =
        sqlite
            ? "SELECT name FROM sqlite_master WHERE type = 'trigger' AND tbl_name = ?"
            : "SELECT tgname FROM pg_trigger WHERE tgrelid = ('public.' || ?)::regclass AND NOT tgisinternal";
    try (var ps = c.prepareStatement(sql)) {
      ps.setString(1, table);
      try (ResultSet rs = ps.executeQuery()) {
        while (rs.next()) {
          String name = rs.getString(1);
          if (!name.endsWith("_no_truncate")) { // PostgreSQL only: SQLite has no TRUNCATE
            out.add("trigger " + name);
          }
        }
      }
    }
    return out;
  }

  private static String normalize(String raw) {
    String t = raw.toLowerCase(Locale.ROOT);
    if (t.equals("text") || t.startsWith("char") || t.startsWith("varchar") || t.startsWith("bpchar")) {
      return "text";
    }
    if (t.equals("integer") || t.equals("int") || t.equals("int4") || t.equals("int8")
        || t.equals("bigint") || t.equals("smallint") || t.equals("int2")) {
      return "integer";
    }
    if (t.equals("blob") || t.equals("bytea")) {
      return "blob";
    }
    return t;
  }

  private static Set<String> names(String dialect) throws IOException, URISyntaxException {
    var url = AuditMigrationParityTest.class.getClassLoader().getResource("db/migration/audit/" + dialect);
    assertThat(url).as("migration folder for " + dialect).isNotNull();
    try (Stream<Path> files = Files.list(Paths.get(url.toURI()))) {
      Set<String> names = new TreeSet<>();
      files.map(p -> p.getFileName().toString()).filter(n -> n.endsWith(".sql")).forEach(names::add);
      return names;
    }
  }
}
