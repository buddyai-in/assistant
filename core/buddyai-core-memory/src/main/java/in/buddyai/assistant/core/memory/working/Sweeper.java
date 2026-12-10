package in.buddyai.assistant.core.memory.working;

import java.time.Clock;
import java.util.Objects;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;
import in.buddyai.assistant.core.memory.db.Tables;

/**
 * Deletes rows whose expiry has passed, from a closed allowlist of tables ({@link Target}); a caller
 * cannot name an arbitrary table or column. Each allowlisted table has a BIGINT epoch-millis expiry
 * column; "expired" means {@code expires_at <= now}, the same boundary reads use to hide the row. The
 * time comes from the injected {@link Clock}, never from a caller. Physical erasure on SQLite relies
 * on {@code secure_delete}.
 */
public final class Sweeper {

  private final DSLContext dsl;
  private final Clock clock;

  /** Tables the sweeper may delete from; a closed allowlist so it cannot be aimed at e.g. approvals. */
  public enum Target {
    WORKING_STATE
  }

  public Sweeper(DSLContext dsl, Clock clock) {
    this.dsl = Objects.requireNonNull(dsl, "dsl");
    this.clock = Objects.requireNonNull(clock, "clock");
  }

  /** Deletes every expired row of the allowlisted {@code target}; returns the count. */
  public int sweep(Target target) {
    Objects.requireNonNull(target, "target");
    return switch (target) {
      case WORKING_STATE ->
          sweep(Tables.WORKING_STATE,
              Tables.WORKING_STATE.EXPIRES_AT);
    };
  }

  private int sweep(Table<?> table, Field<Long> expiresAt) {
    Objects.requireNonNull(table, "table");
    Objects.requireNonNull(expiresAt, "expiresAt");
    return dsl.deleteFrom(table).where(expiresAt.le(clock.millis())).execute();
  }
}
