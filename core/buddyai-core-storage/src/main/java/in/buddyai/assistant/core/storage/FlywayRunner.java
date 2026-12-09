package in.buddyai.assistant.core.storage;

import java.util.List;
import java.util.Objects;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;

/**
 * Runs the per-module Flyway migrations (ADR-006 section 3).
 *
 * <p>Locations are {@code <root>/<module>/<dialect>/}, each module has its own history table
 * {@code flyway_history_<module>}, and modules run in the fixed order audit, memory. Flyway
 * validation stays on, so an edited, already-applied migration (checksum mismatch) throws a
 * {@link org.flywaydb.core.api.FlywayException} and startup fails. Both modules share one
 * database, so every module after the first finds a non-empty schema without its own history
 * table; {@code baselineOnMigrate} at version 0 lets it start cleanly. Baseline 0 is below every
 * real {@code V1}, so no module migration is ever skipped. Clean is disabled and out-of-order is
 * off, explicitly, so a library default change cannot enable either.
 */
public final class FlywayRunner {

  /** Migration modules in run order. Audit comes first because memory depends on it. */
  public static final List<String> MODULES = List.of("audit", "memory");

  /** Default classpath root of the module migrations. */
  public static final String DEFAULT_ROOT = "classpath:db/migration";

  /** SQL dialect; the folder name is the last segment of the migration location. */
  public enum Dialect {
    SQLITE("sqlite"),
    POSTGRESQL("postgresql");

    private final String folder;

    Dialect(String folder) {
      this.folder = folder;
    }

    public String folder() {
      return folder;
    }
  }

  private final DataSource dataSource;
  private final Dialect dialect;
  private final String root;

  public FlywayRunner(DataSource dataSource, Dialect dialect) {
    this(dataSource, dialect, DEFAULT_ROOT);
  }

  /** {@code root} is a Flyway location prefix; a non-default root is for tests and tooling. */
  public FlywayRunner(DataSource dataSource, Dialect dialect, String root) {
    this.dataSource = Objects.requireNonNull(dataSource, "dataSource");
    this.dialect = Objects.requireNonNull(dialect, "dialect");
    this.root = Objects.requireNonNull(root, "root");
  }

  /** Flyway location of one module and dialect. */
  public static String location(String root, String module, Dialect dialect) {
    return root + "/" + module + "/" + dialect.folder();
  }

  /** History table of one module. */
  public static String historyTable(String module) {
    return "flyway_history_" + module;
  }

  /**
   * Migrates all modules in order and returns how many migrations were applied (0 on a repeat
   * run).
   *
   * @throws org.flywaydb.core.api.FlywayException on a checksum mismatch or a failed migration
   */
  public int migrate() {
    int applied = 0;
    for (String module : MODULES) {
      applied +=
          Flyway.configure()
              .dataSource(dataSource)
              .locations(location(root, module, dialect))
              .table(historyTable(module))
              .baselineOnMigrate(true)
              .baselineVersion("0")
              .validateOnMigrate(true)
              .outOfOrder(false)
              .cleanDisabled(true)
              .load()
              .migrate()
              .migrationsExecuted;
    }
    return applied;
  }
}
