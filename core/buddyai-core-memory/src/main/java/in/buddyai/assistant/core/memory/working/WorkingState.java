package in.buddyai.assistant.core.memory.working;

import static in.buddyai.assistant.core.memory.db.Tables.WORKING_STATE;

import in.buddyai.assistant.common.hash.Sha256;
import in.buddyai.assistant.common.hash.Sha256Digest;
import in.buddyai.assistant.common.json.CanonicalJson;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;

/**
 * Short-lived scratch state per subject with a TTL. All times come from the injected {@link Clock}:
 * a caller supplies only a {@link Duration}, never an instant, so it cannot extend a value's life.
 * An entry is live only while {@code now < expires_at}; reads hide expired rows before the {@link
 * Sweeper} deletes them. Works on the {@link DSLContext} it is given (the caller owns the
 * transaction; on SQLite that is the writer-queue unit of work).
 */
public final class WorkingState {

  /**
   * Maximum length of the canonical JSON value in UTF-16 code units ({@code String.length()}), not
   * bytes. The table CHECK counts code points, so Java is at least as strict as the database.
   */
  public static final int MAX_VALUE_CHARS = 65536;

  /** A live entry. {@code valueHash} is SHA-256 of the canonical JSON (RFC 8785). */
  public record Entry(
      CanonicalJson value,
      Sha256Digest valueHash,
      Instant expiresAt,
      Instant createdAt,
      Instant updatedAt) {}

  private final DSLContext dsl;
  private final Clock clock;

  public WorkingState(DSLContext dsl, Clock clock) {
    this.dsl = Objects.requireNonNull(dsl, "dsl");
    this.clock = Objects.requireNonNull(clock, "clock");
  }

  /** Stores or overwrites a value that lives for {@code ttl} from now; ttl must be positive. */
  public void put(String subjectId, String key, CanonicalJson value, Duration ttl) {
    Objects.requireNonNull(subjectId, "subjectId");
    Objects.requireNonNull(key, "key");
    Objects.requireNonNull(value, "value");
    Objects.requireNonNull(ttl, "ttl");
    if (ttl.isZero() || ttl.isNegative()) {
      throw new IllegalArgumentException("ttl must be positive");
    }
    if (value.value().length() > MAX_VALUE_CHARS) {
      throw new IllegalArgumentException("value exceeds " + MAX_VALUE_CHARS + " characters");
    }
    long now = clock.millis();
    long expires = Math.addExact(now, ttl.toMillis());
    if (expires <= now) {
      throw new IllegalArgumentException("ttl must be at least one millisecond");
    }
    String hash = Sha256.ofCanonical(value).toString();
    // Overwrite is an UPDATE (an expired but unswept row is revived and gets a fresh created_at);
    // a missing row is an INSERT. On SQLite both run inside the single-writer unit of work. On
    // PostgreSQL two writers can race on a new key: the loser's INSERT does nothing (ON CONFLICT,
    // no aborted transaction) and the UPDATE is retried once against the winner's committed row.
    if (update(subjectId, key, value, hash, expires, now) == 0) {
      boolean postgres = dsl.dialect().family() == SQLDialect.POSTGRES;
      var insert =
          dsl.insertInto(WORKING_STATE)
              .set(WORKING_STATE.SUBJECT_ID, subjectId)
              .set(WORKING_STATE.STATE_KEY, key)
              .set(WORKING_STATE.VALUE_JSON, value.value())
              .set(WORKING_STATE.VALUE_HASH, hash)
              .set(WORKING_STATE.EXPIRES_AT, expires)
              .set(WORKING_STATE.CREATED_AT, now)
              .set(WORKING_STATE.UPDATED_AT, now);
      if (postgres) {
        if (insert.onConflictDoNothing().execute() == 0
            && update(subjectId, key, value, hash, expires, now) == 0) {
          throw new IllegalStateException("working_state put lost a race and the row vanished");
        }
      } else {
        insert.execute();
      }
    }
  }

  private int update(
      String subjectId, String key, CanonicalJson value, String hash, Long expires, Long now) {
    // An expired row is a revival: restart created_at. A live row keeps it.
    return dsl.update(WORKING_STATE)
        .set(WORKING_STATE.VALUE_JSON, value.value())
        .set(WORKING_STATE.VALUE_HASH, hash)
        .set(
            WORKING_STATE.CREATED_AT,
            DSL.when(WORKING_STATE.EXPIRES_AT.le(now), DSL.val(now))
                .otherwise(WORKING_STATE.CREATED_AT))
        .set(WORKING_STATE.EXPIRES_AT, expires)
        .set(WORKING_STATE.UPDATED_AT, now)
        .where(WORKING_STATE.SUBJECT_ID.eq(subjectId))
        .and(WORKING_STATE.STATE_KEY.eq(key))
        .execute();
  }

  /** The live entry, or empty when absent or expired ({@code expires_at <= now}). */
  public Optional<Entry> get(String subjectId, String key) {
    Objects.requireNonNull(subjectId, "subjectId");
    Objects.requireNonNull(key, "key");
    Record r =
        dsl.select()
            .from(WORKING_STATE)
            .where(WORKING_STATE.SUBJECT_ID.eq(subjectId))
            .and(WORKING_STATE.STATE_KEY.eq(key))
            .and(WORKING_STATE.EXPIRES_AT.gt(clock.millis()))
            .fetchOne();
    if (r == null) {
      return Optional.empty();
    }
    // Strict: the stored text must already be canonical, and must hash to the stored value_hash.
    CanonicalJson value = new CanonicalJson(r.get(WORKING_STATE.VALUE_JSON));
    Sha256Digest stored = Sha256Digest.parse(r.get(WORKING_STATE.VALUE_HASH).trim());
    if (!Sha256.ofCanonical(value).equals(stored)) {
      throw new IllegalStateException("working_state value_hash mismatch for key " + key);
    }
    return Optional.of(
        new Entry(
            value,
            stored,
            Instant.ofEpochMilli(r.get(WORKING_STATE.EXPIRES_AT)),
            Instant.ofEpochMilli(r.get(WORKING_STATE.CREATED_AT)),
            Instant.ofEpochMilli(r.get(WORKING_STATE.UPDATED_AT))));
  }

  /** Deletes a live entry; false when absent or already expired. */
  public boolean remove(String subjectId, String key) {
    Objects.requireNonNull(subjectId, "subjectId");
    Objects.requireNonNull(key, "key");
    return dsl.deleteFrom(WORKING_STATE)
            .where(WORKING_STATE.SUBJECT_ID.eq(subjectId))
            .and(WORKING_STATE.STATE_KEY.eq(key))
            .and(WORKING_STATE.EXPIRES_AT.gt(clock.millis()))
            .execute()
        == 1;
  }

  /** Deletes every expired entry (all subjects); returns the count. */
  public int sweep() {
    return new Sweeper(dsl, clock).sweep(Sweeper.Target.WORKING_STATE);
  }
}
