package in.buddyai.assistant.core.memory.approval;

import static in.buddyai.assistant.core.memory.db.Tables.APPROVALS;

import in.buddyai.assistant.common.hash.Sha256Digest;
import in.buddyai.assistant.common.id.Ulid;
import in.buddyai.assistant.contracts.approval.ApprovalRequest;
import in.buddyai.assistant.contracts.approval.ApprovalState;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import org.jooq.DSLContext;
import org.jooq.Record;

/**
 * Hash-bound, single-use approvals (ADR-003). Every transition is one conditional UPDATE, so the
 * outcome does not depend on a read; it reads the injected server {@link Clock}. It works on the {@link DSLContext} it is given: the caller decides the transaction (on
 * SQLite the writer-queue unit of work, on PostgreSQL a pooled transaction), and the same statement
 * shape is correct on both. Requests are never mutated: an edited proposal is a new approval.
 */
public final class ApprovalStore {

  /** Result of {@link #consume}. Only {@link #CONSUMED} permits execution. */
  public enum ConsumeOutcome {
    /** Exactly one row moved GRANTED to CONSUMED. */
    CONSUMED,
    /** The presented hash differs from the granted one. Nothing changed; audit APPROVAL_HASH_MISMATCH. */
    HASH_MISMATCH,
    /** Unknown id, or not GRANTED, or expired (strictly: {@code expires_at <= now}). Nothing changed. */
    NOT_CONSUMABLE
  }

  /** A stored approval row. */
  public record StoredApproval(
      Ulid approvalId,
      Ulid proposalId,
      String bindingJson,
      Sha256Digest bindingHash,
      ApprovalState state,
      Instant expiresAt,
      Instant createdAt,
      Instant decidedAt,
      Instant consumedAt) {}

  private final DSLContext dsl;
  private final Clock clock;

  /**
   * @param clock the server clock (ADR-003 rule 5). Expiry is always judged against it, never against
   *     a time a caller supplies, so a caller cannot extend an approval's life.
   */
  public ApprovalStore(DSLContext dsl, Clock clock) {
    this.dsl = Objects.requireNonNull(dsl, "dsl");
    this.clock = Objects.requireNonNull(clock, "clock");
  }

  /** Stores a new PENDING approval; a duplicate id fails with a {@code DataAccessException}. */
  public void create(ApprovalRequest request) {
    Objects.requireNonNull(request, "request");
    dsl.insertInto(APPROVALS)
        .set(APPROVALS.APPROVAL_ID, request.approvalId().value())
        .set(APPROVALS.PROPOSAL_ID, request.proposalId().value())
        .set(APPROVALS.BINDING_JSON, request.binding().canonicalJson().value())
        .set(APPROVALS.BINDING_HASH, request.bindingHash().toString())
        .set(APPROVALS.STATE, ApprovalState.PENDING.name())
        .set(APPROVALS.EXPIRES_AT, request.binding().expiresAt().toEpochMilli())
        .set(APPROVALS.CREATED_AT, request.createdAt().toEpochMilli())
        .execute();
  }

  /** PENDING to GRANTED while not expired ({@code expires_at > now}). True if a row moved. */
  public boolean grant(Ulid approvalId) {
    Objects.requireNonNull(approvalId, "approvalId");
    long t = clock.millis();
    return dsl.update(APPROVALS)
            .set(APPROVALS.STATE, ApprovalState.GRANTED.name())
            .set(APPROVALS.DECIDED_AT, t)
            .where(APPROVALS.APPROVAL_ID.eq(approvalId.value()))
            .and(APPROVALS.STATE.eq(ApprovalState.PENDING.name()))
            .and(APPROVALS.EXPIRES_AT.gt(t))
            .execute()
        == 1;
  }

  /** PENDING to DENIED (terminal). */
  public boolean deny(Ulid approvalId) {
    return close(approvalId, ApprovalState.DENIED, ApprovalState.PENDING);
  }

  /** PENDING or GRANTED to WITHDRAWN (terminal): a granted approval can be taken back before use. */
  public boolean withdraw(Ulid approvalId) {
    return close(approvalId, ApprovalState.WITHDRAWN, ApprovalState.PENDING, ApprovalState.GRANTED);
  }

  private boolean close(Ulid approvalId, ApprovalState target, ApprovalState... from) {
    Objects.requireNonNull(approvalId, "approvalId");
    long t = clock.millis();
    return dsl.update(APPROVALS)
            .set(APPROVALS.STATE, target.name())
            .set(APPROVALS.DECIDED_AT, t)
            .where(APPROVALS.APPROVAL_ID.eq(approvalId.value()))
            .and(APPROVALS.STATE.in(java.util.Arrays.stream(from).map(Enum::name).toList()))
            .execute()
        == 1;
  }

  /** Moves every PENDING or GRANTED approval with {@code expires_at <= now} to EXPIRED; returns the count. */
  public int expireDue() {
    long t = clock.millis();
    return dsl.update(APPROVALS)
        .set(APPROVALS.STATE, ApprovalState.EXPIRED.name())
        .where(APPROVALS.STATE.in(ApprovalState.PENDING.name(), ApprovalState.GRANTED.name()))
        .and(APPROVALS.EXPIRES_AT.le(t))
        .execute();
  }

  /**
   * ADR-003 rule 2 and 3. The presented hash (the executor's recomputed binding hash) is compared in
   * constant time with the granted one first; a mismatch fails closed and consumes nothing. Then one
   * conditional update ({@code state = 'GRANTED' AND expires_at > now}, and the hash again so a
   * concurrent change cannot slip in) decides: exactly one concurrent caller gets {@link
   * ConsumeOutcome#CONSUMED}.
   */
  public ConsumeOutcome consume(Ulid approvalId, Sha256Digest presentedHash) {
    Objects.requireNonNull(approvalId, "approvalId");
    Objects.requireNonNull(presentedHash, "presentedHash");
    long t = clock.millis();
    String stored =
        dsl.select(APPROVALS.BINDING_HASH)
            .from(APPROVALS)
            .where(APPROVALS.APPROVAL_ID.eq(approvalId.value()))
            .fetchOne(APPROVALS.BINDING_HASH);
    if (stored == null) {
      return ConsumeOutcome.NOT_CONSUMABLE;
    }
    if (!presentedHash.constantTimeEquals(Sha256Digest.parse(stored.trim()))) {
      return ConsumeOutcome.HASH_MISMATCH;
    }
    int rows =
        dsl.update(APPROVALS)
            .set(APPROVALS.STATE, ApprovalState.CONSUMED.name())
            .set(APPROVALS.CONSUMED_AT, t)
            .where(APPROVALS.APPROVAL_ID.eq(approvalId.value()))
            .and(APPROVALS.STATE.eq(ApprovalState.GRANTED.name()))
            .and(APPROVALS.EXPIRES_AT.gt(t))
            .and(APPROVALS.BINDING_HASH.eq(stored))
            .execute();
    return rows == 1 ? ConsumeOutcome.CONSUMED : ConsumeOutcome.NOT_CONSUMABLE;
  }

  public Optional<StoredApproval> find(Ulid approvalId) {
    Objects.requireNonNull(approvalId, "approvalId");
    return dsl.selectFrom(APPROVALS)
        .where(APPROVALS.APPROVAL_ID.eq(approvalId.value()))
        .fetchOptional()
        .map(ApprovalStore::toStored);
  }

  private static StoredApproval toStored(Record r) {
    return new StoredApproval(
        Ulid.parse(r.get(APPROVALS.APPROVAL_ID).trim()),
        Ulid.parse(r.get(APPROVALS.PROPOSAL_ID).trim()),
        r.get(APPROVALS.BINDING_JSON),
        Sha256Digest.parse(r.get(APPROVALS.BINDING_HASH).trim()),
        ApprovalState.valueOf(r.get(APPROVALS.STATE)),
        Instant.ofEpochMilli(r.get(APPROVALS.EXPIRES_AT)),
        Instant.ofEpochMilli(r.get(APPROVALS.CREATED_AT)),
        instantOrNull(r.get(APPROVALS.DECIDED_AT)),
        instantOrNull(r.get(APPROVALS.CONSUMED_AT)));
  }

  private static Instant instantOrNull(Long millis) {
    return millis == null ? null : Instant.ofEpochMilli(millis);
  }
}
