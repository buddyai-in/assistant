package in.buddyai.assistant.core.audit.keys;

import static in.buddyai.assistant.core.audit.db.Tables.SUBJECT_KEYS;

import in.buddyai.assistant.common.id.Ulid;
import in.buddyai.assistant.common.json.BuddyJson;
import in.buddyai.assistant.common.json.CanonicalJson;
import in.buddyai.assistant.core.audit.spi.KeyEncryptionKeyProvider;
import java.security.SecureRandom;
import java.time.InstantSource;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import org.jooq.DSLContext;
import org.jooq.Record;
import tools.jackson.databind.node.ObjectNode;

/**
 * Per-subject AES-256 data keys in {@code subject_keys} (ADR-007 section 2, ADR-008). Each DEK is
 * random and stored only wrapped by the {@link KeyEncryptionKeyProvider}; the wrap AAD is JCS
 * {@code {"keyId","subjectId","v":1}}, so a row cannot be re-labelled. It works on the {@link
 * DSLContext} it is given, so the caller decides the transaction (the forget unit also appends
 * {@code subject.forgotten}). Keys are never logged or returned in a {@code toString}.
 *
 * <p>Destroy deletes the rows. On SQLite every connection runs with {@code secure_delete = ON}
 * (DataSourceFactory), so the freed page content is zeroed; the WAL keeps the old page until the
 * next checkpoint. On PostgreSQL the dead tuple remains until VACUUM. Backups keep the row for the
 * ADR-008 retention window.
 */
public final class SubjectKeyStore {

  /** A subject gets a new keyId after this many records under one DEK (GCM random-nonce margin). */
  public static final long MAX_RECORDS_PER_KEY = 1L << 31;

  public static final String OWNER = "owner";
  public static final String SYSTEM = "system";

  private final DSLContext dsl;
  private final KeyEncryptionKeyProvider kek;
  private final SecureRandom random;
  private final InstantSource clock;
  private final long maxRecordsPerKey;

  public SubjectKeyStore(
      DSLContext dsl, KeyEncryptionKeyProvider kek, SecureRandom random, InstantSource clock) {
    this(dsl, kek, random, clock, MAX_RECORDS_PER_KEY);
  }

  /** The limit is a parameter so tests can reach the rollover without 2^31 records. */
  public SubjectKeyStore(
      DSLContext dsl,
      KeyEncryptionKeyProvider kek,
      SecureRandom random,
      InstantSource clock,
      long maxRecordsPerKey) {
    this.dsl = Objects.requireNonNull(dsl, "dsl");
    this.kek = Objects.requireNonNull(kek, "kek");
    this.random = Objects.requireNonNull(random, "random");
    this.clock = Objects.requireNonNull(clock, "clock");
    if (maxRecordsPerKey < 1 || maxRecordsPerKey > MAX_RECORDS_PER_KEY) {
      throw new IllegalArgumentException("maxRecordsPerKey must be in [1, 2^31]");
    }
    this.maxRecordsPerKey = maxRecordsPerKey;
  }

  /**
   * Counts one record against the subject's newest key that still has room and returns it. Creates
   * a key when the subject has none, or when its keys are used up.
   */
  public DataKey reserveForAppend(String subjectId) {
    requireSubject(subjectId);
    for (int attempt = 0; attempt < 5; attempt++) {
      Record current =
          dsl.select(SUBJECT_KEYS.KEY_ID)
              .from(SUBJECT_KEYS)
              .where(SUBJECT_KEYS.SUBJECT_ID.eq(subjectId))
              .and(SUBJECT_KEYS.RECORD_COUNT.lt(maxRecordsPerKey))
              .orderBy(SUBJECT_KEYS.CREATED_AT.desc(), SUBJECT_KEYS.KEY_ID.desc())
              .limit(1)
              .fetchOne();
      if (current == null) {
        return issue(subjectId);
      }
      String keyId = current.get(SUBJECT_KEYS.KEY_ID);
      int updated =
          dsl.update(SUBJECT_KEYS)
              .set(SUBJECT_KEYS.RECORD_COUNT, SUBJECT_KEYS.RECORD_COUNT.plus(1L))
              .where(SUBJECT_KEYS.KEY_ID.eq(keyId))
              .and(SUBJECT_KEYS.RECORD_COUNT.lt(maxRecordsPerKey))
              .execute();
      if (updated == 1) {
        Ulid id = Ulid.parse(keyId);
        byte[] dek = unwrap(id);
        try {
          return new DataKey(id, dek);
        } finally {
          Arrays.fill(dek, (byte) 0);
        }
      }
    }
    throw new IllegalStateException("could not reserve a data key for the subject");
  }

  /**
   * Unwraps the DEK. The caller should zero the returned array after use.
   *
   * @throws KeyDestroyedException if there is no row (forgotten subject, or unknown id)
   * @throws KeyUnwrapException if the KEK is wrong or the row was altered
   */
  public byte[] unwrap(Ulid keyId) {
    Objects.requireNonNull(keyId, "keyId");
    Record r =
        dsl.select(SUBJECT_KEYS.SUBJECT_ID, SUBJECT_KEYS.KEK_ID, SUBJECT_KEYS.WRAPPED_DEK)
            .from(SUBJECT_KEYS)
            .where(SUBJECT_KEYS.KEY_ID.eq(keyId.value()))
            .fetchOne();
    if (r == null) {
      throw new KeyDestroyedException(keyId.value());
    }
    try {
      byte[] dek =
          kek.unwrap(
              r.get(SUBJECT_KEYS.KEK_ID),
              r.get(SUBJECT_KEYS.WRAPPED_DEK),
              wrapAad(keyId, r.get(SUBJECT_KEYS.SUBJECT_ID)));
      if (dek == null || dek.length != 32) {
        throw new IllegalArgumentException("unwrapped key has the wrong length");
      }
      return dek;
    } catch (RuntimeException e) {
      throw new KeyUnwrapException(keyId.value(), e);
    }
  }

  /**
   * Deletes every key row of the subject and returns their ids (empty when already destroyed).
   * Idempotent.
   */
  public List<Ulid> destroy(String subjectId) {
    requireSubject(subjectId);
    List<Ulid> ids =
        dsl.select(SUBJECT_KEYS.KEY_ID)
            .from(SUBJECT_KEYS)
            .where(SUBJECT_KEYS.SUBJECT_ID.eq(subjectId))
            .orderBy(SUBJECT_KEYS.KEY_ID)
            .fetch(SUBJECT_KEYS.KEY_ID)
            .stream()
            .map(Ulid::parse)
            .toList();
    dsl.deleteFrom(SUBJECT_KEYS).where(SUBJECT_KEYS.SUBJECT_ID.eq(subjectId)).execute();
    return ids;
  }

  private DataKey issue(String subjectId) {
    byte[] dek = new byte[32];
    random.nextBytes(dek);
    try {
      Ulid keyId = Ulid.next(clock, random);
      String kekId = kek.currentKekId();
      byte[] wrapped = kek.wrap(kekId, dek, wrapAad(keyId, subjectId));
      dsl.insertInto(SUBJECT_KEYS)
          .set(SUBJECT_KEYS.KEY_ID, keyId.value())
          .set(SUBJECT_KEYS.SUBJECT_ID, subjectId)
          .set(SUBJECT_KEYS.KEK_ID, kekId)
          .set(SUBJECT_KEYS.WRAPPED_DEK, wrapped)
          .set(SUBJECT_KEYS.CREATED_AT, clock.instant().toEpochMilli())
          .set(SUBJECT_KEYS.RECORD_COUNT, 1L)
          .execute();
      return new DataKey(keyId, dek);
    } finally {
      Arrays.fill(dek, (byte) 0);
    }
  }

  static byte[] wrapAad(Ulid keyId, String subjectId) {
    ObjectNode n = BuddyJson.mapper().createObjectNode();
    n.put("keyId", keyId.value());
    n.put("subjectId", subjectId);
    n.put("v", 1);
    return CanonicalJson.of(n).utf8();
  }

  private static void requireSubject(String subjectId) {
    Objects.requireNonNull(subjectId, "subjectId");
    if (subjectId.equals(OWNER) || subjectId.equals(SYSTEM)) {
      return;
    }
    Ulid.parse(subjectId); // throws IllegalArgumentException if not a ULID
  }
}
