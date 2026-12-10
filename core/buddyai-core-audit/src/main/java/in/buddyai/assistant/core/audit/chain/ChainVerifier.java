package in.buddyai.assistant.core.audit.chain;

import static in.buddyai.assistant.core.audit.db.Tables.AUDIT_CHAIN_HEAD;
import static in.buddyai.assistant.core.audit.db.Tables.AUDIT_EVENTS;

import in.buddyai.assistant.common.hash.Sha256;
import in.buddyai.assistant.common.hash.Sha256Digest;
import in.buddyai.assistant.common.id.Ulid;
import in.buddyai.assistant.core.storage.LockdownSwitch;
import in.buddyai.assistant.core.storage.StorageRuntime;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Objects;
import org.jooq.DSLContext;
import org.jooq.Record10;
import org.jooq.Result;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;

/**
 * Streams the audit chain and checks it (ADR-007 sections 1 and 5): {@code seq} continuity, each
 * header hash recomputed from the stored columns, the {@code prevHash} links, the payload digest
 * over the stored ciphertext, and the chain head against the last record. It reads in keyset pages,
 * so memory stays flat for any chain length.
 *
 * <p>Payloads are never decrypted, so a record whose data key was destroyed by a forget (ADR-008) is
 * verified like any other and is not reported. On the first failure the verifier sets the
 * {@link LockdownSwitch}, appends the incident line to the {@link IncidentLog} and returns the
 * failure; it does not throw for tampering. Lifting the lockdown is the integrity guard's business.
 */
public final class ChainVerifier {

  static final int PAGE_SIZE = 5_000;
  private static final int DEFAULT_MAX_PASSES = 100;

  private final StorageRuntime runtime;
  private final LockdownSwitch lockdown;
  private final IncidentLog incidents;
  private final SQLDialect dialect;
  private final int maxPasses;

  public ChainVerifier(StorageRuntime runtime, LockdownSwitch lockdown, IncidentLog incidents) {
    this(runtime, lockdown, incidents, DEFAULT_MAX_PASSES);
  }

  /** Test seam: the number of passes after which an unfinished verification gives up. */
  ChainVerifier(
      StorageRuntime runtime, LockdownSwitch lockdown, IncidentLog incidents, int maxPasses) {
    if (maxPasses < 1) {
      throw new IllegalArgumentException("maxPasses must be >= 1");
    }
    this.maxPasses = maxPasses;
    this.runtime = Objects.requireNonNull(runtime, "runtime");
    this.lockdown = Objects.requireNonNull(lockdown, "lockdown");
    this.incidents = Objects.requireNonNull(incidents, "incidents");
    this.dialect =
        runtime.engine() == StorageRuntime.Engine.SQLITE ? SQLDialect.SQLITE : SQLDialect.POSTGRES;
  }

  /** Verifies the whole chain from genesis. */
  public VerificationResult verifyFull() {
    return verifyAfter(0, AuditRecordHasher.GENESIS_PREV_HASH);
  }

  /**
   * Verifies the records after {@code trustedSeq}, whose hash the caller already trusts (for
   * example a signed anchor): the first checked record must have {@code seq = trustedSeq + 1} and
   * link to {@code trustedHash}. {@code trustedSeq = 0} means genesis.
   */
  public VerificationResult verifyAfter(long trustedSeq, Sha256Digest trustedHash) {
    Objects.requireNonNull(trustedHash, "trustedHash");
    if (trustedSeq < 0) {
      throw new IllegalArgumentException("trustedSeq must not be negative");
    }
    VerificationResult result;
    try (Connection c = runtime.readDataSource().getConnection()) {
      result = run(DSL.using(c, dialect), trustedSeq, trustedHash);
    } catch (SQLException e) {
      throw new IllegalStateException("could not read the audit chain", e);
    }
    if (!result.ok()) {
      lockdown.lockdown();
      var id = incidents.append(result.kind(), result.firstBadSeq(), result.detail());
      return new VerificationResult(
          false, result.recordsVerified(), result.headSeq(), result.kind(), result.firstBadSeq(),
          result.detail(), id.value());
    }
    return result;
  }

  private VerificationResult run(DSLContext dsl, long startSeq, Sha256Digest startHash) {
    long lastSeq = startSeq;
    Sha256Digest lastHash = startHash;
    long verified = 0;
    // Head seen by the previous pass. -1 lets the first pass re-stream once.
    long previousHeadSeq = -1;
    Sha256Digest previousHeadHash = null;
    for (int pass = 0; pass < maxPasses; pass++) {
      // Stream every record after the last one verified.
      while (true) {
        Result<Record10<Long, String, String, Long, Long, String, byte[], String, String, String>> page =
            dsl.select(
                    AUDIT_EVENTS.SEQ, AUDIT_EVENTS.EVENT_ID, AUDIT_EVENTS.EVENT_TYPE,
                    AUDIT_EVENTS.RECORDED_AT, AUDIT_EVENTS.OBSERVED_AT, AUDIT_EVENTS.KEY_ID,
                    AUDIT_EVENTS.PAYLOAD, AUDIT_EVENTS.PAYLOAD_DIGEST, AUDIT_EVENTS.PREV_HASH,
                    AUDIT_EVENTS.HASH)
                .from(AUDIT_EVENTS)
                .where(AUDIT_EVENTS.SEQ.gt(lastSeq))
                .orderBy(AUDIT_EVENTS.SEQ)
                .limit(PAGE_SIZE)
                .fetch();
        if (page.isEmpty()) {
          break;
        }
        for (var r : page) {
          long seq = r.value1();
          long expected = lastSeq + 1;
          if (seq != expected) {
            return fail("SEQ_GAP", expected, verified, lastSeq,
                "expected seq " + expected + " but the next record is seq " + seq);
          }
          VerificationResult bad = checkRecord(r, lastHash, verified, lastSeq);
          if (bad != null) {
            return bad;
          }
          lastHash = Sha256Digest.parse(r.value10());
          if (seq == previousHeadSeq && previousHeadHash != null && !previousHeadHash.equals(lastHash)) {
            return fail("HEAD_MISMATCH", seq, verified + 1, seq,
                "head (seq " + seq + ") seen earlier does not match the record at that seq");
          }
          lastSeq = seq;
          verified++;
        }
      }
      // The chain head must equal the last record. A concurrent append may have moved both since
      // the stream ended: re-stream when the head is ahead and new records appeared.
      var head =
          dsl.select(AUDIT_CHAIN_HEAD.SEQ, AUDIT_CHAIN_HEAD.HASH).from(AUDIT_CHAIN_HEAD)
              .where(AUDIT_CHAIN_HEAD.ID.eq(1)).fetchOne();
      if (head == null) {
        return fail("HEAD_MISMATCH", lastSeq + 1, verified, lastSeq, "chain head row missing");
      }
      long headSeq = head.value1();
      boolean headMatches = headSeq == lastSeq && head.value2().equals(lastHash.toString());
      if (headMatches) {
        return VerificationResult.ok(verified, lastSeq);
      }
      // A head ahead of what was streamed is not tampering by itself: an append may have committed
      // after the last page was read. The head and its records commit in one transaction, so once a
      // pass has seen head H the next pass must stream up to at least H. If it streams less, the
      // records H vouched for are gone: a mismatch, however the head moves meanwhile.
      if (headSeq > lastSeq && previousHeadSeq <= lastSeq) {
        previousHeadSeq = headSeq;
        try {
          previousHeadHash = Sha256Digest.parse(head.value2());
        } catch (IllegalArgumentException e) {
          previousHeadHash = null; // a malformed head is reported as a mismatch at the end
        }
        continue;
      }
      if (headSeq < startSeq) {
        return fail("HEAD_MISMATCH", headSeq + 1, verified, lastSeq,
            "head seq " + headSeq + " is behind the trusted point " + startSeq);
      }
      // Same seq, different hash: the head disagrees with that record. Otherwise the first seq
      // that exists on only one side.
      long firstBad = headSeq == lastSeq ? lastSeq : Math.min(headSeq, lastSeq) + 1;
      return fail("HEAD_MISMATCH", firstBad, verified, lastSeq,
          "head (seq " + headSeq + ") does not match the last record (seq " + lastSeq + ")");
    }
    // Not evidence of tampering, so no lockdown and no incident: the caller may retry.
    throw new IllegalStateException(
        "audit chain kept growing for " + maxPasses + " passes; verification not concluded");
  }

  private static VerificationResult checkRecord(
      Record10<Long, String, String, Long, Long, String, byte[], String, String, String> r,
      Sha256Digest expectedPrev,
      long verified,
      long lastSeq) {
    long seq = r.value1();
    Sha256Digest digest;
    Sha256Digest prev;
    AuditHeader header;
    try {
      digest = Sha256Digest.parse(r.value8());
      prev = Sha256Digest.parse(r.value9());
      // Link first: it names a record whose own hash is intact. Header validity follows.
      if (!prev.equals(expectedPrev)) {
        return fail("LINK_BREAK", seq, verified, lastSeq,
            "prevHash of seq " + seq + " does not match the hash of seq " + (seq - 1));
      }
      header =
          new AuditHeader(seq, Ulid.parse(r.value2()), r.value3(), r.value4(), r.value5(),
              Ulid.parse(r.value6()), digest, prev);
    } catch (IllegalArgumentException e) {
      return fail("HASH_MISMATCH", seq, verified, lastSeq, "malformed record at seq " + seq);
    }
    if (!Sha256.of(r.value7()).equals(digest)) {
      return fail("PAYLOAD_DIGEST_MISMATCH", seq, verified, lastSeq,
          "stored payload does not match payloadDigest at seq " + seq);
    }
    if (!AuditRecordHasher.hash(header).toString().equals(r.value10())) {
      return fail("HASH_MISMATCH", seq, verified, lastSeq,
          "stored hash differs from recomputed hash at seq " + seq);
    }
    return null;
  }

  private static VerificationResult fail(
      String kind, long firstBadSeq, long verified, long lastGoodSeq, String detail) {
    return new VerificationResult(false, verified, lastGoodSeq, kind, firstBadSeq, detail, null);
  }
}
