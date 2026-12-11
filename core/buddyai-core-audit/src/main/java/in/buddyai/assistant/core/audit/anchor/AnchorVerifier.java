package in.buddyai.assistant.core.audit.anchor;

import static in.buddyai.assistant.core.audit.db.Tables.AUDIT_EVENTS;

import in.buddyai.assistant.common.hash.Sha256Digest;
import in.buddyai.assistant.common.id.Ulid;
import in.buddyai.assistant.core.audit.chain.IncidentLog;
import in.buddyai.assistant.core.audit.spi.AnchorSink;
import in.buddyai.assistant.core.audit.spi.AnchorSinkUnavailableException;
import in.buddyai.assistant.core.audit.spi.MalformedAnchorException;
import in.buddyai.assistant.core.storage.LockdownSwitch;
import in.buddyai.assistant.core.storage.StorageRuntime;
import java.security.PublicKey;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Objects;
import java.util.Optional;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;

/**
 * Checks the local chain against the newest anchor in the sink (ADR-007 section 4, audit-spec
 * section 4). The anchor must carry a valid signature under the pinned key, the local install id
 * and the pinned {@code signerKeyId}; otherwise it is {@code ANCHOR_FORGED}. The local record at
 * {@code anchor.seq} must then exist with the same hash. A chain whose last record is before
 * {@code anchor.seq} is {@code ANCHOR_ROLLBACK} (truncation, or an older copy restored); a missing
 * record or a different hash with the head at or after the anchor is {@code ANCHOR_MISMATCH}.
 *
 * <p>An invalid newest anchor is never skipped in favour of an older valid one: that would let a
 * junk file hide a rollback. On failure the verifier sets the {@link LockdownSwitch} and writes the
 * incident, like the chain verifier. A newest anchor that cannot be decoded or whose
 * name and seq disagree ({@link MalformedAnchorException}) is {@code ANCHOR_FORGED}. An unreachable sink, an empty sink and a database read error
 * are not failures: the first two are reported as such, a read error throws
 * {@link IllegalStateException} (inconclusive: no lockdown, no incident, the caller retries).
 *
 * <p>The head used for the rollback check is the highest record in {@code audit_events}, not the
 * {@code audit_chain_head} row: a truncated table with an untouched head row is still a rollback.
 */
public final class AnchorVerifier {

  private final StorageRuntime runtime;
  private final LockdownSwitch lockdown;
  private final IncidentLog incidents;
  private final Ulid installId;
  private final PublicKey pinnedKey;
  private final Ulid pinnedKeyId;
  private final AnchorSink sink;
  private final SQLDialect dialect;

  public AnchorVerifier(
      StorageRuntime runtime,
      LockdownSwitch lockdown,
      IncidentLog incidents,
      Ulid installId,
      PublicKey pinnedKey,
      Ulid pinnedKeyId,
      AnchorSink sink) {
    this.runtime = Objects.requireNonNull(runtime, "runtime");
    this.lockdown = Objects.requireNonNull(lockdown, "lockdown");
    this.incidents = Objects.requireNonNull(incidents, "incidents");
    this.installId = Objects.requireNonNull(installId, "installId");
    this.pinnedKey = Objects.requireNonNull(pinnedKey, "pinnedKey");
    this.pinnedKeyId = Objects.requireNonNull(pinnedKeyId, "pinnedKeyId");
    this.sink = Objects.requireNonNull(sink, "sink");
    this.dialect =
        runtime.engine() == StorageRuntime.Engine.SQLITE ? SQLDialect.SQLITE : SQLDialect.POSTGRES;
  }

  public AnchorVerification verify() {
    Optional<SignedAnchor> latest;
    try {
      latest = sink.latest();
    } catch (AnchorSinkUnavailableException e) {
      return new AnchorVerification(
          AnchorVerification.Status.SINK_UNAVAILABLE, null, null, null, null,
          "anchor sink unavailable: " + e.getMessage(), null);
    } catch (MalformedAnchorException e) {
      return fail("ANCHOR_FORGED", null, null, null,
          "newest anchor in the sink is unreadable or inconsistent: " + e.getMessage());
    }
    if (latest.isEmpty()) {
      return new AnchorVerification(
          AnchorVerification.Status.NO_ANCHOR, null, null, null, null,
          "the sink holds no anchor for this install", null);
    }
    SignedAnchor anchor = latest.get();
    if (!anchor.verify(pinnedKey)) {
      return fail("ANCHOR_FORGED", null, null, null, "newest anchor has no valid signature under the pinned key");
    }
    AnchorStatement st;
    try {
      st = anchor.parsed();
    } catch (IllegalArgumentException e) {
      return fail("ANCHOR_FORGED", null, null, null, "signed anchor statement is malformed");
    }
    if (!st.installId().equals(installId)) {
      return fail("ANCHOR_FORGED", null, st.seq(), st.hash(),
          "anchor belongs to install " + st.installId().value());
    }
    if (!st.signerKeyId().equals(pinnedKeyId)) {
      return fail("ANCHOR_FORGED", null, st.seq(), st.hash(),
          "anchor was signed under key " + st.signerKeyId().value() + ", not the pinned key");
    }

    long lastSeq;
    String hashAtAnchor;
    try (Connection c = runtime.readDataSource().getConnection()) {
      DSLContext dsl = DSL.using(c, dialect);
      Long max = dsl.select(DSL.max(AUDIT_EVENTS.SEQ)).from(AUDIT_EVENTS).fetchOne(0, Long.class);
      lastSeq = max == null ? 0 : max;
      hashAtAnchor =
          dsl.select(AUDIT_EVENTS.HASH).from(AUDIT_EVENTS)
              .where(AUDIT_EVENTS.SEQ.eq(st.seq())).fetchOne(AUDIT_EVENTS.HASH);
    } catch (SQLException | org.jooq.exception.DataAccessException e) {
      throw new IllegalStateException("could not read the audit chain for the anchor check", e);
    }
    if (lastSeq < st.seq()) {
      return fail("ANCHOR_ROLLBACK", lastSeq + 1, st.seq(), st.hash(),
          "chain ends at seq " + lastSeq + " but an anchor vouches for seq " + st.seq());
    }
    if (hashAtAnchor == null) {
      return fail("ANCHOR_MISMATCH", st.seq(), st.seq(), st.hash(),
          "no record at anchored seq " + st.seq() + " although the chain reaches seq " + lastSeq);
    }
    if (!hashAtAnchor.equals(st.hash().toString())) {
      return fail("ANCHOR_MISMATCH", st.seq(), st.seq(), st.hash(),
          "record at seq " + st.seq() + " differs from the anchored hash");
    }
    return new AnchorVerification(
        AnchorVerification.Status.VERIFIED, null, st.seq(), st.hash(), null,
        "chain agrees with the anchor at seq " + st.seq(), null);
  }

  private AnchorVerification fail(
      String kind, Long firstBadSeq, Long anchorSeq, Sha256Digest anchorHash, String detail) {
    lockdown.lockdown();
    Ulid id = incidents.append(kind, firstBadSeq, detail);
    return new AnchorVerification(
        AnchorVerification.Status.FAILED, kind, anchorSeq, anchorHash, firstBadSeq, detail, id.value());
  }
}
