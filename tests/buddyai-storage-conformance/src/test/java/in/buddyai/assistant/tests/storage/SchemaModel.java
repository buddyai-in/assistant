package in.buddyai.assistant.tests.storage;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Engine-neutral view of a migrated schema, used by MigrationParityTest (XQ-P0-08).
 *
 * <p>Compared: tables, columns (normalized type, NOT NULL, primary key) and b-tree indexes
 * (columns, uniqueness). Engine-specific search structures are compared by kind only: a SQLite FTS5
 * virtual table pairs with a PostgreSQL {@code tsvector} column, a {@code vec0} virtual table with a
 * {@code vector(n)} column. Flyway bookkeeping, FTS5/vec0 shadow tables and the paired tsvector
 * column are not part of the logical schema.
 */
final class SchemaModel {

  record Column(String type, boolean notNull, boolean primaryKey) {
    @Override
    public String toString() {
      return type + (notNull ? " not null" : "") + (primaryKey ? " pk" : "");
    }
  }

  private final Map<String, Map<String, Column>> tables = new TreeMap<>();
  private final Set<String> indexes = new TreeSet<>();
  private final Set<String> searchStructures = new TreeSet<>();

  static SchemaModel ofSqlite(Connection c) throws SQLException {
    SchemaModel m = new SchemaModel();
    List<String[]> master = new ArrayList<>(); // name, sql
    try (Statement st = c.createStatement();
        ResultSet rs =
            st.executeQuery("SELECT name, sql FROM sqlite_master WHERE type = 'table' ORDER BY name")) {
      while (rs.next()) {
        master.add(new String[] {rs.getString(1), rs.getString(2)});
      }
    }
    // Virtual tables and the shadow tables derived from them.
    Set<String> virtual = new TreeSet<>();
    for (String[] t : master) {
      if (t[1] != null && t[1].toUpperCase(Locale.ROOT).startsWith("CREATE VIRTUAL TABLE")) {
        virtual.add(t[0]);
      }
    }
    for (String[] t : master) {
      String name = t[0];
      String sql = t[1] == null ? "" : t[1];
      boolean isVirtual = virtual.contains(name);
      boolean shadow = virtual.stream().anyMatch(v -> name.startsWith(v + "_"));
      if (name.startsWith("sqlite_") || name.equals("flyway_schema_history") || name.startsWith("flyway_history_") || shadow) {
        continue;
      }
      if (isVirtual && sql.toLowerCase(Locale.ROOT).contains("using fts5")) {
        m.searchStructures.add(ftsBaseTable(name) + ": fulltext");
        continue;
      }
      Map<String, Column> cols = new TreeMap<>();
      if (isVirtual && sql.toLowerCase(Locale.ROOT).contains("using vec0")) {
        m.searchStructures.add(name + ": vector");
        parseVec0Columns(sql, cols);
      } else {
        try (Statement st = c.createStatement();
            ResultSet rs = st.executeQuery("PRAGMA table_info('" + name + "')")) {
          while (rs.next()) {
            boolean pk = rs.getInt("pk") > 0;
            cols.put(
                rs.getString("name"),
                new Column(
                    normalizeType(rs.getString("type")), pk || rs.getInt("notnull") == 1, pk));
          }
        }
        sqliteIndexes(c, name, m.indexes);
      }
      m.tables.put(name, cols);
    }
    return m;
  }

  static SchemaModel ofPostgres(Connection c) throws SQLException {
    SchemaModel m = new SchemaModel();
    try (Statement st = c.createStatement();
        ResultSet rs =
            st.executeQuery(
                "SELECT cl.relname, a.attname, format_type(a.atttypid, a.atttypmod), a.attnotnull, "
                    + "COALESCE((SELECT i.indisprimary FROM pg_index i WHERE i.indrelid = cl.oid "
                    + "AND i.indisprimary AND a.attnum = ANY (i.indkey)), false) "
                    + "FROM pg_class cl JOIN pg_namespace n ON n.oid = cl.relnamespace "
                    + "JOIN pg_attribute a ON a.attrelid = cl.oid AND a.attnum > 0 AND NOT a.attisdropped "
                    + "WHERE n.nspname = 'public' AND cl.relkind = 'r' "
                    + "AND cl.relname <> 'flyway_schema_history' AND cl.relname NOT LIKE 'flyway\\_history\\_%' ORDER BY 1, a.attnum")) {
      while (rs.next()) {
        String table = rs.getString(1);
        String type = rs.getString(3);
        if (type.equals("tsvector")) {
          m.searchStructures.add(table + ": fulltext");
          continue;
        }
        if (type.startsWith("vector(")) {
          m.searchStructures.add(table + ": vector");
        }
        m.tables
            .computeIfAbsent(table, k -> new TreeMap<>())
            .put(
                rs.getString(2),
                new Column(normalizeType(type), rs.getBoolean(4) || rs.getBoolean(5), rs.getBoolean(5)));
      }
    }
    try (Statement st = c.createStatement();
        ResultSet rs =
            st.executeQuery(
                "SELECT t.relname, i.indisunique, i.indisprimary, am.amname, "
                    + "(SELECT string_agg(a.attname, ',' ORDER BY k.ord) FROM unnest(i.indkey) "
                    + "WITH ORDINALITY AS k(attnum, ord) JOIN pg_attribute a "
                    + "ON a.attrelid = t.oid AND a.attnum = k.attnum) "
                    + "FROM pg_index i JOIN pg_class t ON t.oid = i.indrelid "
                    + "JOIN pg_class ic ON ic.oid = i.indexrelid JOIN pg_am am ON am.oid = ic.relam "
                    + "JOIN pg_namespace n ON n.oid = t.relnamespace "
                    + "WHERE n.nspname = 'public' AND t.relname <> 'flyway_schema_history' AND t.relname NOT LIKE 'flyway\\_history\\_%'")) {
      while (rs.next()) {
        if (rs.getBoolean(3) || !rs.getString(4).equals("btree")) {
          continue; // primary keys are compared as column flags; gin/hnsw pair with search kinds
        }
        m.indexes.add(indexKey(rs.getString(1), rs.getString(5), rs.getBoolean(2)));
      }
    }
    return m;
  }

  /** Human-readable differences, empty when the schemas are equivalent. */
  List<String> diff(SchemaModel other) {
    List<String> out = new ArrayList<>();
    Set<String> names = new TreeSet<>(tables.keySet());
    names.addAll(other.tables.keySet());
    for (String t : names) {
      Map<String, Column> a = tables.get(t);
      Map<String, Column> b = other.tables.get(t);
      if (a == null || b == null) {
        out.add("table " + t + " missing on " + (a == null ? "left" : "right"));
        continue;
      }
      Set<String> cols = new TreeSet<>(a.keySet());
      cols.addAll(b.keySet());
      for (String col : cols) {
        Column ca = a.get(col);
        Column cb = b.get(col);
        if (ca == null || cb == null) {
          out.add("column " + t + "." + col + " missing on " + (ca == null ? "left" : "right"));
        } else if (!ca.type().equals(cb.type())) {
          out.add("column " + t + "." + col + " type differs: " + ca.type() + " vs " + cb.type());
        } else if (ca.notNull() != cb.notNull() || ca.primaryKey() != cb.primaryKey()) {
          out.add("column " + t + "." + col + " constraints differ: " + ca + " vs " + cb);
        }
      }
    }
    for (String i : indexes) {
      if (!other.indexes.contains(i)) out.add("index " + i + " missing on right");
    }
    for (String i : other.indexes) {
      if (!indexes.contains(i)) out.add("index " + i + " missing on left");
    }
    for (String s : searchStructures) {
      if (!other.searchStructures.contains(s)) out.add("search structure '" + s + "' missing on right");
    }
    for (String s : other.searchStructures) {
      if (!searchStructures.contains(s)) out.add("search structure '" + s + "' missing on left");
    }
    return out;
  }

  private static void sqliteIndexes(Connection c, String table, Set<String> into) throws SQLException {
    List<String[]> idx = new ArrayList<>(); // name, unique, origin
    try (Statement st = c.createStatement();
        ResultSet rs = st.executeQuery("PRAGMA index_list('" + table + "')")) {
      while (rs.next()) {
        idx.add(new String[] {rs.getString("name"), rs.getString("unique"), rs.getString("origin")});
      }
    }
    for (String[] i : idx) {
      if (i[2].equals("pk")) {
        continue;
      }
      List<String> cols = new ArrayList<>();
      try (Statement st = c.createStatement();
          ResultSet rs = st.executeQuery("PRAGMA index_info('" + i[0] + "')")) {
        while (rs.next()) {
          cols.add(rs.getString("name"));
        }
      }
      into.add(indexKey(table, String.join(",", cols), i[1].equals("1")));
    }
  }

  private static String indexKey(String table, String columns, boolean unique) {
    return (unique ? "unique " : "") + table + "(" + columns + ")";
  }

  /** {@code docs_fts} is the FTS5 table for {@code docs}; PostgreSQL keeps tsvector on the table. */
  private static String ftsBaseTable(String ftsTable) {
    return ftsTable.endsWith("_fts") ? ftsTable.substring(0, ftsTable.length() - 4) : ftsTable;
  }

  private static final Pattern VEC_COLUMN =
      Pattern.compile("(\\w+)\\s+(float\\[(\\d+)\\]|text|integer)(\\s+primary\\s+key)?(\\s+distance_metric\\s*=\\s*\\w+)?", Pattern.CASE_INSENSITIVE);

  /** vec0 declares columns in its CREATE VIRTUAL TABLE arguments, e.g. {@code embedding float[3]}. */
  private static void parseVec0Columns(String sql, Map<String, Column> into) {
    String args = sql.substring(sql.indexOf('(') + 1, sql.lastIndexOf(')'));
    for (String part : args.split(",")) {
      Matcher m = VEC_COLUMN.matcher(part.trim());
      if (m.matches()) {
        boolean pk = m.group(4) != null;
        String type = m.group(3) != null ? "vector(" + m.group(3) + ")" : normalizeType(m.group(2));
        into.put(m.group(1), new Column(type, true, pk));
      }
    }
  }

  /** Maps engine type names onto a small portable vocabulary (ADR-004 portable types). */
  static String normalizeType(String raw) {
    String t = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
    if (t.startsWith("vector(")) return t;
    if (t.equals("text") || t.startsWith("char") || t.startsWith("varchar")
        || t.startsWith("character")) {
      return "text";
    }
    if (t.equals("integer") || t.equals("int") || t.equals("bigint") || t.equals("smallint")) {
      return "integer";
    }
    if (t.equals("real") || t.equals("double precision") || t.equals("float")) return "real";
    if (t.equals("blob") || t.equals("bytea")) return "blob";
    if (t.equals("boolean")) return "boolean";
    return t;
  }
}
