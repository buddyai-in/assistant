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

/**
 * Short-lived scratch state per subject with a TTL. All times come from the injected {@link Clock}:
 * a caller supplies only a {@link Duration}, never an instant, so it cannot extend a value's life.
 * An entry is live only while {@code now < expires_at}; reads hide expired rows before the {@link
 * Sweeper} deletes them. Works on the {@link DSLContext} it is given (the caller owns the
 * transaction; on SQLite that is the writer-queue unit of work).
 */
public final class WorkingState {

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
    long now = clock.millis();
    long expires = Math.addExact(now, ttl.toMillis());
    if (expires <= now) {
      throw new IllegalArgumentException("ttl must be at least one millisecond");
    }
    String hash = Sha256.ofCanonical(value).toString();
    // Overwrite is an UPDATE (an expired but unswept row is revived); a missing row is an INSERT.
    // Both run inside the caller's single-writer unit of work, so the pair cannot interleave.
    int updated =
        dsl.update(WORKING_STATE)
            .set(WORKING_STATE.VALUE_JSON, value.value())
            .set(WORKING_STATE.VALUE_HASH, hash)
            .set(WORKING_STATE.EXPIRES_AT, expires)
            .set(WORKING_STATE.UPDATED_AT, now)
            .where(WORKING_STATE.SUBJECT_ID.eq(subjectId))
            .and(WORKING_STATE.STATE_KEY.eq(key))
            .execute();
    if (updated == 0) {
      dsl.insertInto(WORKING_STATE)
          .set(WORKING_STATE.SUBJECT_ID, subjectId)
          .set(WORKING_STATE.STATE_KEY, key)
          .set(WORKING_STATE.VALUE_JSON, value.value())
          .set(WORKING_STATE.VALUE_HASH, hash)
          .set(WORKING_STATE.EXPIRES_AT, expires)
          .set(WORKING_STATE.CREATED_AT, now)
          .set(WORKING_STATE.UPDATED_AT, now)
          .execute();
    }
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
    return Optional.of(
        new Entry(
            CanonicalJson.of(r.get(WORKING_STATE.VALUE_JSON)),
            Sha256Digest.parse(r.get(WORKING_STATE.VALUE_HASH).trim()),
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
    return new Sweeper(dsl, clock).sweep(WORKING_STATE, WORKING_STATE.EXPIRES_AT);
  }
}
