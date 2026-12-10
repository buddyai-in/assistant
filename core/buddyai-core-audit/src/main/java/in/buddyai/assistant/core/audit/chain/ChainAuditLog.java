package in.buddyai.assistant.core.audit.chain;

import static in.buddyai.assistant.core.audit.db.Tables.AUDIT_CHAIN_HEAD;
import static in.buddyai.assistant.core.audit.db.Tables.AUDIT_EVENTS;

import in.buddyai.assistant.common.hash.Sha256;
import in.buddyai.assistant.common.hash.Sha256Digest;
import in.buddyai.assistant.common.id.Ulid;
import in.buddyai.assistant.core.audit.api.AuditEntry;
import in.buddyai.assistant.core.audit.api.AuditLog;
import in.buddyai.assistant.core.audit.api.AuditReceipt;
import in.buddyai.assistant.core.audit.crypto.PayloadAad;
import in.buddyai.assistant.core.audit.crypto.PayloadCipher;
import in.buddyai.assistant.core.audit.keys.DataKey;
import in.buddyai.assistant.core.audit.keys.KeyUnwrapException;
import in.buddyai.assistant.core.audit.keys.SubjectKeyStore;
import in.buddyai.assistant.core.audit.spi.KeyEncryptionKeyProvider;
import in.buddyai.assistant.core.storage.Durability;
import in.buddyai.assistant.core.storage.LockdownSwitch;
import in.buddyai.assistant.core.storage.StorageLockedDownException;
import in.buddyai.assistant.core.storage.StorageRuntime;
import in.buddyai.assistant.core.storage.Tx;
import in.buddyai.assistant.core.storage.WriterQueue;
import java.security.SecureRandom;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.InstantSource;
import java.util.Arrays;
import java.util.Objects;
import org.jooq.DSLContext;
import org.jooq.Record2;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;

/**
 * The single audit chain (ADR-007 sections 1-3). Each append reserves a data key, encrypts the
 * payload, hashes the header over the ciphertext digest, inserts the record and advances the chain
 * head, all on the caller's transaction: they commit or roll back together with the change recorded.
 *
 * <p>SQLite: the writer queue is the only writer, and the unit must be {@link Durability#FULL}.
 * PostgreSQL: {@code SELECT ... FOR UPDATE} on the head row serialises concurrent appends. A head
 * that does not match the last record sets the {@link LockdownSwitch} and refuses (HEAD_MISMATCH).
 */
public final class ChainAuditLog implements AuditLog {

  private final StorageRuntime runtime;
  private final WriterQueue queue;
  private final LockdownSwitch lockdown;
  private final KeyEncryptionKeyProvider kek;
  private final SecureRandom random;
  private final InstantSource clock;
  private final PayloadCipher cipher;
  private final SQLDialect dialect;

  public ChainAuditLog(
      StorageRuntime runtime,
      WriterQueue queue,
      LockdownSwitch lockdown,
      KeyEncryptionKeyProvider kek,
      SecureRandom random,
      InstantSource clock) {
    this.runtime = Objects.requireNonNull(runtime, "runtime");
    this.queue = Objects.requireNonNull(queue, "queue");
    this.lockdown = Objects.requireNonNull(lockdown, "lockdown");
    this.kek = Objects.requireNonNull(kek, "kek");
    this.random = Objects.requireNonNull(random, "random");
    this.clock = Objects.requireNonNull(clock, "clock");
    this.cipher = new PayloadCipher(random);
    this.dialect =
        runtime.engine() == StorageRuntime.Engine.SQLITE ? SQLDialect.SQLITE : SQLDialect.POSTGRES;
  }

  @Override
  public AuditReceipt append(AuditEntry entry) {
    Objects.requireNonNull(entry, "entry");
    return queue.submit(Durability.FULL, tx -> append(tx, entry));
  }

  @Override
  public AuditReceipt append(Tx tx, AuditEntry entry) {
    Objects.requireNonNull(tx, "tx");
    Objects.requireNonNull(entry, "entry");
    if (lockdown.isLockedDown()) {
      throw new StorageLockedDownException();
    }
    requireFullDurability(tx);
    if (!entry.payload().isObject()) {
      throw new IllegalArgumentException("audit payload must be a JSON object");
    }
    if (entry.payload().toTree().has("correlationId")) {
      throw new IllegalArgumentException("payload must not contain a top-level correlationId member");
    }
    DSLContext dsl = DSL.using(tx.connection(), dialect);

    // 1. Lock and read the head (PostgreSQL: row lock; SQLite: the writer queue is the lock).
    var headQuery = dsl.select(AUDIT_CHAIN_HEAD.SEQ, AUDIT_CHAIN_HEAD.HASH).from(AUDIT_CHAIN_HEAD)
        .where(AUDIT_CHAIN_HEAD.ID.eq(1));
    Record2<Long, String> head =
        (dialect == SQLDialect.POSTGRES ? headQuery.forUpdate() : headQuery).fetchOne();
    if (head == null) {
      throw mismatch("chain head row missing");
    }
    // PostgreSQL may have waited on the row lock: lockdown can have been set meanwhile.
    if (lockdown.isLockedDown()) {
      throw new StorageLockedDownException();
    }
    long headSeq = head.value1();
    String headHash = head.value2();
    checkHeadMatchesLastRecord(dsl, headSeq, headHash);

    // 2. Key, encrypt, hash.
    long seq = headSeq + 1;
    Ulid eventId = Ulid.next(clock, random);
    DataKey key;
    try {
      key = new SubjectKeyStore(dsl, kek, random, clock).reserveForAppend(entry.subject().id());
    } catch (KeyUnwrapException e) {
      lockdown.lockdown();
      throw new AuditIntegrityException("UNWRAP_TAG_FAILURE", "a stored data key failed to unwrap", e);
    }
    byte[] stored;
    byte[] dek = null;
    try {
      dek = key.dek();
      PayloadAad aad = new PayloadAad(eventId, entry.type().code(), key.keyId(), seq);
      stored =
          cipher.encrypt(dek, aad, entry.payload(), entry.neverLogPointers(), entry.correlationId());
    } finally {
      if (dek != null) {
        Arrays.fill(dek, (byte) 0);
      }
      key.destroy();
    }
    Sha256Digest payloadDigest = Sha256.of(stored);
    Sha256Digest prev = Sha256Digest.parse(headHash);
    AuditHeader header =
        new AuditHeader(
            seq,
            eventId,
            entry.type().code(),
            clock.instant().toEpochMilli(),
            entry.observedAt().toEpochMilli(),
            key.keyId(),
            payloadDigest,
            seq == 1 ? AuditRecordHasher.GENESIS_PREV_HASH : prev);
    Sha256Digest hash = AuditRecordHasher.hash(header);

    // 3. Insert the record and move the head, guarded by the seq we read.
    dsl.insertInto(AUDIT_EVENTS)
        .set(AUDIT_EVENTS.SEQ, seq)
        .set(AUDIT_EVENTS.EVENT_ID, eventId.value())
        .set(AUDIT_EVENTS.EVENT_TYPE, header.eventType())
        .set(AUDIT_EVENTS.RECORDED_AT, header.recordedAt())
        .set(AUDIT_EVENTS.OBSERVED_AT, header.observedAt())
        .set(AUDIT_EVENTS.KEY_ID, key.keyId().value())
        .set(AUDIT_EVENTS.PAYLOAD, stored)
        .set(AUDIT_EVENTS.PAYLOAD_DIGEST, payloadDigest.toString())
        .set(AUDIT_EVENTS.PREV_HASH, header.prevHash().toString())
        .set(AUDIT_EVENTS.HASH, hash.toString())
        .execute();
    int moved =
        dsl.update(AUDIT_CHAIN_HEAD)
            .set(AUDIT_CHAIN_HEAD.SEQ, seq)
            .set(AUDIT_CHAIN_HEAD.HASH, hash.toString())
            .where(AUDIT_CHAIN_HEAD.ID.eq(1))
            .and(AUDIT_CHAIN_HEAD.SEQ.eq(headSeq))
            .execute();
    if (moved != 1) {
      throw mismatch("chain head moved during append");
    }
    return new AuditReceipt(seq, eventId, hash);
  }

  private void checkHeadMatchesLastRecord(DSLContext dsl, long headSeq, String headHash) {
    if (headSeq == 0) {
      boolean empty = dsl.fetchCount(AUDIT_EVENTS) == 0;
      if (!empty || !headHash.equals(AuditRecordHasher.GENESIS_PREV_HASH.toString())) {
        throw mismatch("head is at genesis but records exist");
      }
      return;
    }
    String lastHash =
        dsl.select(AUDIT_EVENTS.HASH).from(AUDIT_EVENTS).where(AUDIT_EVENTS.SEQ.eq(headSeq))
            .fetchOne(AUDIT_EVENTS.HASH);
    boolean noneAfter =
        dsl.fetchCount(AUDIT_EVENTS, AUDIT_EVENTS.SEQ.gt(headSeq)) == 0;
    if (lastHash == null || !lastHash.equals(headHash) || !noneAfter) {
      throw mismatch("head does not match the last record");
    }
  }

  private AuditIntegrityException mismatch(String detail) {
    lockdown.lockdown();
    return new AuditIntegrityException("HEAD_MISMATCH", detail);
  }

  /** SQLite only: an audit append in a NORMAL unit could lose the record on power loss (ADR-006). */
  private void requireFullDurability(Tx tx) {
    if (runtime.engine() != StorageRuntime.Engine.SQLITE) {
      return;
    }
    try (Statement st = tx.connection().createStatement();
        var rs = st.executeQuery("PRAGMA synchronous")) {
      if (!rs.next() || rs.getInt(1) < 2) {
        throw new IllegalStateException("audit append requires a Durability.FULL unit of work");
      }
    } catch (SQLException e) {
      throw new IllegalStateException("could not read PRAGMA synchronous", e);
    }
  }
}
