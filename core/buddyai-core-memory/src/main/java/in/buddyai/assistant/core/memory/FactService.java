package in.buddyai.assistant.core.memory;

import static in.buddyai.assistant.core.memory.db.Tables.ENTITIES;
import static in.buddyai.assistant.core.memory.db.Tables.FACTS;
import static in.buddyai.assistant.core.memory.db.Tables.FACT_PROPOSALS;
import static in.buddyai.assistant.core.memory.db.Tables.FACT_VERSIONS;

import in.buddyai.assistant.common.id.Ulid;
import in.buddyai.assistant.contracts.trust.Provenance;
import in.buddyai.assistant.contracts.trust.Taint;
import in.buddyai.assistant.contracts.trust.TrustLevel;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.random.RandomGenerator;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;

/**
 * Canonical facts with the ADR-002 write gate. Only a {@link Taint} whose minimum trust is
 * {@code TRUSTED_USER} or {@code VERIFIED_SYSTEM} may create a version; anything else creates a
 * {@code fact_proposals} row that only an owner decision can accept or reject.
 *
 * <p>{@code fact_versions} rows are never updated. A version is in force until the next version's
 * {@code valid_from}; retraction is a tombstone version. Every public write runs in
 * {@code dsl.transaction} (a savepoint inside the caller's unit, e.g. a writer-queue unit on
 * SQLite), so a fact and its first version, or a version and its pointer move, commit together.
 */
public final class FactService {

  /** Outcome of {@link #write}. */
  public sealed interface WriteResult {
    /** A canonical version exists (new, or the unchanged current one). */
    record Canonical(String factId, long version) implements WriteResult {}

    /** The write was non-canonical and recorded as a proposal. */
    record Proposed(String proposalId) implements WriteResult {}
  }

  /** Longest predicate, in Unicode code points. Mirrors the V6 CHECK / trigger on both engines. */
  public static final int MAX_PREDICATE_CODE_POINTS = 256;

  private final DSLContext dsl;
  private final InstantSource clock;
  private final RandomGenerator rng;
  private final boolean postgres;

  public FactService(DSLContext dsl, InstantSource clock, RandomGenerator rng) {
    this.dsl = Objects.requireNonNull(dsl, "dsl");
    this.clock = Objects.requireNonNull(clock, "clock");
    this.rng = Objects.requireNonNull(rng, "rng");
    SQLDialect family = dsl.dialect().family();
    if (family == SQLDialect.POSTGRES) {
      postgres = true;
    } else if (family == SQLDialect.SQLITE) {
      postgres = false;
    } else {
      throw new IllegalArgumentException("Unsupported dialect " + dsl.dialect());
    }
  }

  // ---- writes --------------------------------------------------------------------------------

  /**
   * Applies the write gate. Trusted taint: new version (a no-op when the value is already the
   * current, non-retracted one). Otherwise: exactly one proposal and no canonical row.
   */
  public WriteResult write(
      String subjectId, String entityId, String predicate, String value, Taint taint) {
    Objects.requireNonNull(subjectId, "subjectId");
    Objects.requireNonNull(entityId, "entityId");
    Objects.requireNonNull(predicate, "predicate");
    Objects.requireNonNull(value, "value");
    Objects.requireNonNull(taint, "taint");
    int codePoints = predicate.codePointCount(0, predicate.length());
    if (codePoints > MAX_PREDICATE_CODE_POINTS) {
      throw new IllegalArgumentException(
          "predicate is " + codePoints + " code points; the limit is " + MAX_PREDICATE_CODE_POINTS);
    }
    TrustLevel min = taint.minTrust();
    Provenance basis = basis(taint, min);
    return dsl.transactionResult(
        cfg -> {
          DSLContext tx = cfg.dsl();
          requireEntity(tx, subjectId, entityId);
          if (min == TrustLevel.UNTRUSTED_EXTERNAL) {
            return propose(tx, subjectId, entityId, predicate, value, min, basis);
          }
          return writeCanonical(tx, subjectId, entityId, predicate, value, min, basis, null);
        });
  }

  /** Adds a tombstone version. Trusted taint only; retracting a retracted fact is a no-op. */
  public void retract(String subjectId, String factId, Taint taint) {
    Objects.requireNonNull(subjectId, "subjectId");
    Objects.requireNonNull(factId, "factId");
    Objects.requireNonNull(taint, "taint");
    TrustLevel min = taint.minTrust();
    if (min == TrustLevel.UNTRUSTED_EXTERNAL) {
      throw new FactDeniedException("retraction needs trusted provenance");
    }
    Provenance basis = basis(taint, min);
    dsl.transaction(
        cfg -> {
          DSLContext tx = cfg.dsl();
          Record fact =
              tx.select(FACTS.ENTITY_ID, FACTS.PREDICATE)
                  .from(FACTS)
                  .where(FACTS.ID.eq(factId).and(FACTS.SUBJECT_ID.eq(subjectId)))
                  .fetchOne();
          if (fact == null) {
            throw new FactDeniedException("unknown fact");
          }
          lock(tx, subjectId, fact.get(FACTS.ENTITY_ID).trim(), fact.get(FACTS.PREDICATE));
          FactVersion cur = current(tx, factId).orElseThrow();
          if (!cur.retracted()) {
            appendVersion(tx, factId, cur, cur.value(), min, basis, true, null);
          }
        });
  }

  /**
   * Owner decision on a proposal. Only a {@code TRUSTED_USER} provenance from an authenticated owner surface
   * ({@code surface:} source) may decide; anything else throws. Accepting <em>always</em> appends a
   * {@code TRUSTED_USER} version that references the proposal, even when the value is unchanged,
   * because the owner's confirmation is new provenance (ADR-002 T2). Deciding twice affects 0 rows.
   */
  public DecisionResult decide(
      String subjectId, String proposalId, Provenance owner, boolean accept) {
    Objects.requireNonNull(subjectId, "subjectId");
    Objects.requireNonNull(proposalId, "proposalId");
    Objects.requireNonNull(owner, "owner");
    if (owner.trust() != TrustLevel.TRUSTED_USER || !owner.source().startsWith("surface:")) {
      throw new FactDeniedException("only an owner decision can accept or reject a proposal");
    }
    long now = clock.instant().toEpochMilli();
    return dsl.transactionResult(
        cfg -> {
          DSLContext tx = cfg.dsl();
          Record p =
              tx.selectFrom(FACT_PROPOSALS)
                  .where(
                      FACT_PROPOSALS
                          .ID
                          .eq(proposalId)
                          .and(FACT_PROPOSALS.SUBJECT_ID.eq(subjectId)))
                  .fetchOne();
          if (p == null) {
            return new DecisionResult.NotFound();
          }
          int rows =
              tx.update(FACT_PROPOSALS)
                  .set(FACT_PROPOSALS.STATUS, accept ? "CONFIRMED" : "REJECTED")
                  .set(FACT_PROPOSALS.DECIDED_AT, now)
                  .where(
                      FACT_PROPOSALS
                          .ID
                          .eq(proposalId)
                          .and(FACT_PROPOSALS.STATUS.eq("PENDING")))
                  .execute();
          if (rows == 0) {
            return new DecisionResult.AlreadyDecided();
          }
          if (!accept) {
            return new DecisionResult.Rejected();
          }
          return new DecisionResult.Accepted(
              writeCanonical(
                  tx,
                  subjectId,
                  p.get(FACT_PROPOSALS.ENTITY_ID).trim(),
                  p.get(FACT_PROPOSALS.PREDICATE),
                  p.get(FACT_PROPOSALS.VALUE),
                  TrustLevel.TRUSTED_USER,
                  owner,
                  proposalId));
        });
  }

  // ---- reads ---------------------------------------------------------------------------------

  /** The newest version (possibly a tombstone). */
  public Optional<FactVersion> current(String factId) {
    return current(dsl, factId);
  }

  /** The current value, empty when the fact is unknown or retracted. */
  public Optional<String> currentValue(String factId) {
    return current(factId).filter(v -> !v.retracted()).map(FactVersion::value);
  }

  /** The version in force at {@code at} (valid_from inclusive), possibly a tombstone. */
  public Optional<FactVersion> asOf(String factId, Instant at) {
    Objects.requireNonNull(at, "at");
    return history(factId).stream().filter(v -> !v.validFrom().isAfter(at)).reduce((a, b) -> b);
  }

  /** All versions, oldest first; {@code validUntil} comes from LEAD(valid_from). */
  public List<FactVersion> history(String factId) {
    return history(dsl, factId);
  }

  /** Pending proposals of a subject, oldest first. */
  public List<FactProposal> pendingProposals(String subjectId) {
    Objects.requireNonNull(subjectId, "subjectId");
    return dsl.selectFrom(FACT_PROPOSALS)
        .where(
            FACT_PROPOSALS.SUBJECT_ID.eq(subjectId).and(FACT_PROPOSALS.STATUS.eq("PENDING")))
        .orderBy(FACT_PROPOSALS.CREATED_AT, FACT_PROPOSALS.ID)
        .fetch(
            r ->
                new FactProposal(
                    r.get(FACT_PROPOSALS.ID).trim(),
                    r.get(FACT_PROPOSALS.SUBJECT_ID),
                    r.get(FACT_PROPOSALS.ENTITY_ID).trim(),
                    r.get(FACT_PROPOSALS.PREDICATE),
                    r.get(FACT_PROPOSALS.VALUE),
                    TrustLevel.valueOf(r.get(FACT_PROPOSALS.TRUST_LEVEL)),
                    r.get(FACT_PROPOSALS.SOURCE),
                    Optional.ofNullable(r.get(FACT_PROPOSALS.ORIGIN_EVENT_ID)).map(String::trim),
                    Instant.ofEpochMilli(r.get(FACT_PROPOSALS.CREATED_AT))));
  }

  // ---- internals -----------------------------------------------------------------------------

  private WriteResult propose(
      DSLContext tx,
      String subjectId,
      String entityId,
      String predicate,
      String value,
      TrustLevel trust,
      Provenance basis) {
    String id = newId();
    tx.insertInto(FACT_PROPOSALS)
        .set(FACT_PROPOSALS.ID, id)
        .set(FACT_PROPOSALS.SUBJECT_ID, subjectId)
        .set(FACT_PROPOSALS.ENTITY_ID, entityId)
        .set(FACT_PROPOSALS.PREDICATE, predicate)
        .set(FACT_PROPOSALS.VALUE, value)
        .set(FACT_PROPOSALS.TRUST_LEVEL, trust.name())
        .set(FACT_PROPOSALS.SOURCE, basis.source())
        .set(FACT_PROPOSALS.ORIGIN_EVENT_ID, origin(basis))
        .set(FACT_PROPOSALS.STATUS, "PENDING")
        .set(FACT_PROPOSALS.CREATED_AT, clock.instant().toEpochMilli())
        .execute();
    return new WriteResult.Proposed(id);
  }

  private WriteResult.Canonical writeCanonical(
      DSLContext tx,
      String subjectId,
      String entityId,
      String predicate,
      String value,
      TrustLevel trust,
      Provenance basis,
      String proposalId) {
    requireEntity(tx, subjectId, entityId);
    lock(tx, subjectId, entityId, predicate);
    String factId =
        tx.select(FACTS.ID)
            .from(FACTS)
            .where(
                FACTS
                    .SUBJECT_ID
                    .eq(subjectId)
                    .and(FACTS.ENTITY_ID.eq(entityId))
                    .and(FACTS.PREDICATE.eq(predicate)))
            .orderBy(FACTS.CREATED_AT, FACTS.ID)
            .limit(1)
            .fetchOne(r -> r.get(FACTS.ID).trim());
    long now = clock.instant().toEpochMilli();
    if (factId == null) {
      factId = newId();
      // current_version is a deferred FK: the fact and version 1 go in this one transaction.
      tx.insertInto(FACTS)
          .set(FACTS.ID, factId)
          .set(FACTS.SUBJECT_ID, subjectId)
          .set(FACTS.ENTITY_ID, entityId)
          .set(FACTS.PREDICATE, predicate)
          .set(FACTS.CURRENT_VERSION, 1L)
          .set(FACTS.CREATED_AT, now)
          .execute();
      insertVersion(tx, factId, 1L, value, trust, basis, now, false, now, proposalId);
      return new WriteResult.Canonical(factId, 1L);
    }
    FactVersion cur = current(tx, factId).orElseThrow();
    if (proposalId == null && !cur.retracted() && cur.value().equals(value)) {
      return new WriteResult.Canonical(factId, cur.version());
    }
    long v = appendVersion(tx, factId, cur, value, trust, basis, false, proposalId);
    return new WriteResult.Canonical(factId, v);
  }

  /** Inserts version cur+1 (valid_from strictly after the previous one) and moves the pointer. */
  private long appendVersion(
      DSLContext tx,
      String factId,
      FactVersion cur,
      String value,
      TrustLevel trust,
      Provenance basis,
      boolean retracted,
      String proposalId) {
    long now = clock.instant().toEpochMilli();
    long validFrom = Math.max(now, cur.validFrom().toEpochMilli() + 1);
    long next = cur.version() + 1;
    insertVersion(tx, factId, next, value, trust, basis, validFrom, retracted, now, proposalId);
    int moved =
        tx.update(FACTS)
            .set(FACTS.CURRENT_VERSION, next)
            .where(FACTS.ID.eq(factId).and(FACTS.CURRENT_VERSION.eq(cur.version())))
            .execute();
    if (moved != 1) {
      throw new IllegalStateException("concurrent change of fact " + factId);
    }
    return next;
  }

  private void insertVersion(
      DSLContext tx,
      String factId,
      long version,
      String value,
      TrustLevel trust,
      Provenance basis,
      long validFrom,
      boolean retracted,
      long now,
      String proposalId) {
    tx.insertInto(FACT_VERSIONS)
        .set(FACT_VERSIONS.FACT_ID, factId)
        .set(FACT_VERSIONS.VERSION, version)
        .set(FACT_VERSIONS.VALUE, value)
        .set(FACT_VERSIONS.TRUST_LEVEL, trust.name())
        .set(FACT_VERSIONS.SOURCE, basis.source())
        .set(FACT_VERSIONS.ORIGIN_EVENT_ID, origin(basis))
        .set(FACT_VERSIONS.VALID_FROM, validFrom)
        .set(FACT_VERSIONS.RETRACTED, retracted)
        .set(FACT_VERSIONS.CREATED_AT, now)
        .set(FACT_VERSIONS.PROPOSAL_ID, proposalId)
        .execute();
  }

  private static Optional<FactVersion> current(DSLContext tx, String factId) {
    Objects.requireNonNull(factId, "factId");
    Long v =
        tx.select(FACTS.CURRENT_VERSION)
            .from(FACTS)
            .where(FACTS.ID.eq(factId))
            .fetchOne(FACTS.CURRENT_VERSION);
    if (v == null) {
      return Optional.empty();
    }
    return history(tx, factId).stream().filter(x -> x.version() == v).findFirst();
  }

  private static List<FactVersion> history(DSLContext tx, String factId) {
    Objects.requireNonNull(factId, "factId");
    Field<Long> next =
        DSL.lead(FACT_VERSIONS.VALID_FROM)
            .over(DSL.partitionBy(FACT_VERSIONS.FACT_ID).orderBy(FACT_VERSIONS.VERSION))
            .as("valid_until");
    return tx.select(FACT_VERSIONS.fields())
        .select(next)
        .from(FACT_VERSIONS)
        .where(FACT_VERSIONS.FACT_ID.eq(factId))
        .orderBy(FACT_VERSIONS.VERSION)
        .fetch(r -> toVersion(r, r.get(next)));
  }

  private static FactVersion toVersion(Record r, Long validUntil) {
    return new FactVersion(
        r.get(FACT_VERSIONS.FACT_ID).trim(),
        r.get(FACT_VERSIONS.VERSION),
        r.get(FACT_VERSIONS.VALUE),
        TrustLevel.valueOf(r.get(FACT_VERSIONS.TRUST_LEVEL)),
        r.get(FACT_VERSIONS.SOURCE),
        Optional.ofNullable(r.get(FACT_VERSIONS.ORIGIN_EVENT_ID)).map(String::trim),
        Instant.ofEpochMilli(r.get(FACT_VERSIONS.VALID_FROM)),
        Optional.ofNullable(validUntil).map(Instant::ofEpochMilli),
        Boolean.TRUE.equals(r.get(FACT_VERSIONS.RETRACTED)),
        Optional.ofNullable(r.get(FACT_VERSIONS.PROPOSAL_ID)).map(String::trim));
  }

  private static void requireEntity(DSLContext tx, String subjectId, String entityId) {
    boolean ok =
        tx.fetchExists(ENTITIES, ENTITIES.ID.eq(entityId).and(ENTITIES.SUBJECT_ID.eq(subjectId)));
    if (!ok) {
      throw new FactDeniedException("unknown entity for subject");
    }
  }

  /** Serialises writers of one (subject, entity, predicate) on PostgreSQL; SQLite has one writer. */
  private void lock(DSLContext tx, String subjectId, String entityId, String predicate) {
    if (postgres) {
      tx.fetch(
          "SELECT pg_advisory_xact_lock(hashtextextended(?, 0))",
          subjectId + '\u001f' + entityId + '\u001f' + predicate);
    }
  }

  /** The provenance that set the minimum trust; the first one in the canonical Taint order. */
  private static Provenance basis(Taint taint, TrustLevel min) {
    return taint.sources().stream().filter(p -> p.trust() == min).findFirst().orElseThrow();
  }

  private static String origin(Provenance p) {
    return p.originEventId() == null ? null : p.originEventId().value();
  }

  private String newId() {
    return Ulid.next(clock, rng).value();
  }
}
