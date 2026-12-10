package in.buddyai.assistant.core.memory.working;

import java.time.Clock;
import java.util.Objects;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

/**
 * Deletes rows whose expiry has passed. Generic over any table with a BIGINT epoch-millis expiry
 * column; "expired" means {@code expires_at <= now}, the same boundary reads use to hide the row. The
 * time comes from the injected {@link Clock}, never from a caller. Physical erasure on SQLite relies
 * on {@code secure_delete}.
 */
public final class Sweeper {

  private final DSLContext dsl;
  private final Clock clock;

  public Sweeper(DSLContext dsl, Clock clock) {
    this.dsl = Objects.requireNonNull(dsl, "dsl");
    this.clock = Objects.requireNonNull(clock, "clock");
  }

  /** Deletes every row of {@code table} with {@code expiresAt <= now}; returns the count. */
  public int sweep(Table<?> table, Field<Long> expiresAt) {
    Objects.requireNonNull(table, "table");
    Objects.requireNonNull(expiresAt, "expiresAt");
    return dsl.deleteFrom(table).where(expiresAt.le(clock.millis())).execute();
  }
}
