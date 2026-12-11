package in.buddyai.assistant.tests.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import in.buddyai.assistant.common.id.Ulid;
import in.buddyai.assistant.contracts.trust.PrivacyClass;
import in.buddyai.assistant.contracts.trust.Provenance;
import in.buddyai.assistant.contracts.trust.Taint;
import in.buddyai.assistant.contracts.trust.TrustLevel;
import in.buddyai.assistant.core.memory.DecisionResult;
import in.buddyai.assistant.core.memory.FactDeniedException;
import in.buddyai.assistant.core.memory.FactService;
import in.buddyai.assistant.core.memory.FactService.WriteResult;
import in.buddyai.assistant.core.memory.FactVersion;
import in.buddyai.assistant.core.storage.StorageRuntime;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.random.RandomGenerator;
import java.util.stream.Stream;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

/** CP-P1-17: FactService write gate, versions, as-of, retraction (ADR-002, ADR-006). */
abstract class FactWriteGateConformanceTest {

  static final String ENTITY = "01HZX0000000000000000000E1";
  static final Instant T0 = Instant.ofEpochMilli(4_102_444_800_000L); // beyond 32 bits

  abstract StorageRuntime runtime();

  abstract SQLDialect jooqDialect();

  /** Mutable test clock. */
  static final class TestClock implements java.time.InstantSource {
    Instant now = T0;

    @Override
    public Instant instant() {
      return now;
    }

    void advance(long millis) {
      now = now.plusMillis(millis);
    }
  }

  /** A body that runs against a FactService on a fresh connection. */
  @FunctionalInterface
  interface Body<T> {
    T apply(FactService s) throws Exception;
  }

  final TestClock clock = new TestClock();

  static Provenance prov(String source, TrustLevel trust) {
    return new Provenance(source, trust, PrivacyClass.CLOUD_OK, null, T0);
  }

  static Taint user() {
    return Taint.of(prov("surface:chat", TrustLevel.TRUSTED_USER));
  }

  static Taint system() {
    return Taint.of(prov("core:sync", TrustLevel.VERIFIED_SYSTEM));
  }

  static Taint untrusted() {
    return Taint.of(prov("connector:mail", TrustLevel.UNTRUSTED_EXTERNAL));
  }

  static Taint mixed() {
    return Taint.of(
        prov("surface:chat", TrustLevel.TRUSTED_USER),
        prov("connector:mail", TrustLevel.UNTRUSTED_EXTERNAL));
  }

  <T> T with(Body<T> f) throws Exception {
    try (Connection c = runtime().writeDataSource().getConnection()) {
      DSLContext dsl = DSL.using(c, jooqDialect());
      return f.apply(new FactService(dsl, clock, RandomGenerator.getDefault()));
    }
  }

  void entity() throws SQLException {
    exec(
        "INSERT INTO entities (id, subject_id, kind, name, created_at) VALUES (?, 'owner', 'person', 'Asha', 1)",
        ENTITY);
  }

  void exec(String sql, Object... args) throws SQLException {
    try (Connection c = runtime().writeDataSource().getConnection();
        PreparedStatement ps = c.prepareStatement(sql)) {
      for (int i = 0; i < args.length; i++) {
        ps.setObject(i + 1, args[i]);
      }
      ps.executeUpdate();
    }
  }

  long count(String table) throws SQLException {
    try (Connection c = runtime().writeDataSource().getConnection();
        PreparedStatement ps = c.prepareStatement("SELECT COUNT(*) FROM " + table);
        ResultSet rs = ps.executeQuery()) {
      rs.next();
      return rs.getLong(1);
    }
  }

  Optional<FactVersion> cur(String f) throws Exception {
    return with(s -> s.current(f));
  }

  Optional<String> curValue(String f) throws Exception {
    return with(s -> s.currentValue(f));
  }

  Optional<FactVersion> asOf(String f, Instant t) throws Exception {
    return with(s -> s.asOf(f, t));
  }

  List<FactVersion> hist(String f) throws Exception {
    return with(s -> s.history(f));
  }

  List<in.buddyai.assistant.core.memory.FactProposal> pending() throws Exception {
    return with(s -> s.pendingProposals("owner"));
  }

  DecisionResult decideP(String subject, String id, Provenance who, boolean accept)
      throws Exception {
    return with(s -> s.decide(subject, id, who, accept));
  }

  void retractP(String subject, String f, Taint t) throws Exception {
    with(
        s -> {
          s.retract(subject, f, t);
          return null;
        });
  }

  WriteResult write(Taint taint, String value) throws Exception {
    return with(s -> s.write("owner", ENTITY, "birthday", value, taint));
  }

  static Stream<Arguments> untrustedTaints() {
    return Stream.of(Arguments.of("untrusted", untrusted()), Arguments.of("mixed", mixed()));
  }

  @ParameterizedTest(name = "{0} taint creates exactly one proposal and no canonical rows")
  @MethodSource("untrustedTaints")
  void untrustedWriteOnlyProposes(String label, Taint taint) throws Exception {
    entity();
    WriteResult r = write(taint, "1990-01-02");
    assertThat(r).isInstanceOf(WriteResult.Proposed.class);
    assertThat(count("fact_proposals")).isEqualTo(1);
    assertThat(count("facts")).isZero();
    assertThat(count("fact_versions")).isZero();
    var proposals = pending();
    assertThat(proposals).hasSize(1);
    assertThat(proposals.get(0).trust()).isEqualTo(TrustLevel.UNTRUSTED_EXTERNAL);
  }

  @ParameterizedTest
  @EnumSource(
      value = TrustLevel.class,
      names = {"VERIFIED_SYSTEM", "TRUSTED_USER"})
  void trustedWriteCreatesVersionOne(TrustLevel level) throws Exception {
    entity();
    Taint taint = Taint.of(prov("surface:chat", level));
    WriteResult r = write(taint, "1990-01-02");
    assertThat(r).isInstanceOf(WriteResult.Canonical.class);
    WriteResult.Canonical c = (WriteResult.Canonical) r;
    assertThat(c.version()).isEqualTo(1);
    assertThat(count("fact_proposals")).isZero();
    FactVersion v = cur(c.factId()).orElseThrow();
    assertThat(v.value()).isEqualTo("1990-01-02");
    assertThat(v.trust()).isEqualTo(level);
    assertThat(v.validFrom()).isEqualTo(T0);
    assertThat(v.retracted()).isFalse();
  }

  @Test
  void newValueCreatesNewVersionAndMovesPointer() throws Exception {
    entity();
    WriteResult.Canonical a = (WriteResult.Canonical) write(user(), "1990-01-02");
    clock.advance(1000);
    WriteResult.Canonical b = (WriteResult.Canonical) write(system(), "1990-01-03");
    assertThat(b.factId()).isEqualTo(a.factId());
    assertThat(b.version()).isEqualTo(2);
    assertThat(count("facts")).isEqualTo(1);
    assertThat(count("fact_versions")).isEqualTo(2);
    assertThat(cur(a.factId()).orElseThrow().value()).isEqualTo("1990-01-03");
    assertThat(hist(a.factId()).get(0).value()).isEqualTo("1990-01-02");
  }

  @Test
  void sameValueAgainIsANoOp() throws Exception {
    entity();
    WriteResult.Canonical a = (WriteResult.Canonical) write(user(), "x");
    clock.advance(10);
    WriteResult.Canonical b = (WriteResult.Canonical) write(user(), "x");
    assertThat(b.version()).isEqualTo(a.version());
    assertThat(count("fact_versions")).isEqualTo(1);
  }

  @Test
  void untrustedProposalNeverChangesACanonicalFact() throws Exception {
    entity();
    WriteResult.Canonical a = (WriteResult.Canonical) write(user(), "1990-01-02");
    clock.advance(10);
    write(untrusted(), "2000-05-05");
    assertThat(count("fact_versions")).isEqualTo(1);
    assertThat(cur(a.factId()).orElseThrow().value()).isEqualTo("1990-01-02");
    assertThat(count("fact_proposals")).isEqualTo(1);
  }

  @Test
  void historyIsOrderedWithEndFromNextVersion() throws Exception {
    entity();
    WriteResult.Canonical a = (WriteResult.Canonical) write(user(), "v1");
    clock.advance(1000);
    write(user(), "v2");
    clock.advance(1000);
    write(user(), "v3");
    List<FactVersion> h = hist(a.factId());
    assertThat(h).extracting(FactVersion::version).containsExactly(1L, 2L, 3L);
    assertThat(h).extracting(FactVersion::value).containsExactly("v1", "v2", "v3");
    assertThat(h.get(0).validUntil()).isEqualTo(Optional.of(h.get(1).validFrom()));
    assertThat(h.get(1).validUntil()).isEqualTo(Optional.of(h.get(2).validFrom()));
    assertThat(h.get(2).validUntil()).isEmpty();
  }

  @Test
  void asOfBoundaries() throws Exception {
    entity();
    WriteResult.Canonical a = (WriteResult.Canonical) write(user(), "v1");
    clock.advance(1000);
    write(user(), "v2");
    Instant t2 = T0.plusMillis(1000);
    String f = a.factId();
    assertThat(asOf(f, T0.minusMillis(1))).isEmpty();
    assertThat(asOf(f, T0).orElseThrow().value()).isEqualTo("v1");
    assertThat(asOf(f, t2.minusMillis(1)).orElseThrow().value()).isEqualTo("v1");
    assertThat(asOf(f, t2).orElseThrow().value()).isEqualTo("v2");
    assertThat(asOf(f, t2.plus(Duration.ofDays(1))).orElseThrow().value())
        .isEqualTo("v2");
  }

  @Test
  void retractionIsATombstoneVersion() throws Exception {
    entity();
    WriteResult.Canonical a = (WriteResult.Canonical) write(user(), "v1");
    clock.advance(1000);
    String f = a.factId();
    retractP("owner", f, user());
    assertThat(count("fact_versions")).isEqualTo(2);
    FactVersion cur = cur(f).orElseThrow();
    assertThat(cur.retracted()).isTrue();
    assertThat(cur.version()).isEqualTo(2);
    assertThat(curValue(f)).isEmpty();
    assertThat(asOf(f, T0).orElseThrow().retracted()).isFalse();
    retractP("owner", f, user());
    assertThat(count("fact_versions")).isEqualTo(2);
    clock.advance(1000);
    WriteResult.Canonical c = (WriteResult.Canonical) write(user(), "v1");
    assertThat(c.version()).isEqualTo(3);
    assertThat(curValue(f)).contains("v1");
  }

  @Test
  void untrustedRetractionIsDenied() throws Exception {
    entity();
    WriteResult.Canonical a = (WriteResult.Canonical) write(user(), "v1");
    assertThatThrownBy(() -> retractP("owner", a.factId(), mixed()))
        .isInstanceOf(FactDeniedException.class);
    assertThat(count("fact_versions")).isEqualTo(1);
  }

  @Test
  void validFromStaysStrictlyIncreasingWhenTheClockStandsStill() throws Exception {
    entity();
    WriteResult.Canonical a = (WriteResult.Canonical) write(user(), "v1");
    write(user(), "v2");
    List<FactVersion> h = hist(a.factId());
    assertThat(h.get(1).validFrom()).isAfter(h.get(0).validFrom());
  }

  @Test
  void ownerConfirmationPromotesProposalOnce() throws Exception {
    entity();
    WriteResult.Proposed p = (WriteResult.Proposed) write(untrusted(), "2000-05-05");
    Provenance owner = prov("surface:chat", TrustLevel.TRUSTED_USER);
    DecisionResult r = decideP("owner", p.proposalId(), owner, true);
    assertThat(r).isInstanceOf(DecisionResult.Accepted.class);
    WriteResult.Canonical c = ((DecisionResult.Accepted) r).canonical();
    FactVersion v = cur(c.factId()).orElseThrow();
    assertThat(v.value()).isEqualTo("2000-05-05");
    assertThat(v.trust()).isEqualTo(TrustLevel.TRUSTED_USER);
    assertThat(pending()).isEmpty();
    assertThat(decideP("owner", p.proposalId(), owner, true))
        .isInstanceOf(DecisionResult.AlreadyDecided.class);
    assertThat(count("fact_versions")).isEqualTo(1);
  }

  @Test
  void ownerRejectionIsTerminal() throws Exception {
    entity();
    WriteResult.Proposed p = (WriteResult.Proposed) write(untrusted(), "v");
    Provenance owner = prov("surface:chat", TrustLevel.TRUSTED_USER);
    assertThat(decideP("owner", p.proposalId(), owner, false))
        .isInstanceOf(DecisionResult.Rejected.class);
    assertThat(decideP("owner", p.proposalId(), owner, true))
        .isInstanceOf(DecisionResult.AlreadyDecided.class);
    assertThat(count("facts")).isZero();
    assertThat(count("fact_versions")).isZero();
  }

  static Stream<Provenance> nonOwnerDeciders() {
    return Stream.of(
        prov("core:sync", TrustLevel.VERIFIED_SYSTEM),
        prov("connector:mail", TrustLevel.UNTRUSTED_EXTERNAL),
        prov("llm:planner", TrustLevel.TRUSTED_USER),
        prov("connector:mail", TrustLevel.TRUSTED_USER),
        prov("webhook:hook1", TrustLevel.TRUSTED_USER),
        prov("cron:daily", TrustLevel.TRUSTED_USER),
        prov("core:sync", TrustLevel.TRUSTED_USER),
        prov("plugin:x", TrustLevel.TRUSTED_USER));
  }

  @ParameterizedTest
  @MethodSource("nonOwnerDeciders")
  void onlyAnOwnerDecisionDecidesAProposal(Provenance decider) throws Exception {
    entity();
    WriteResult.Proposed p = (WriteResult.Proposed) write(untrusted(), "v");
    assertThatThrownBy(() -> decideP("owner", p.proposalId(), decider, true))
        .isInstanceOf(FactDeniedException.class);
    assertThatThrownBy(() -> decideP("owner", p.proposalId(), decider, false))
        .isInstanceOf(FactDeniedException.class);
    assertThat(count("fact_versions")).isZero();
    assertThat(pending()).hasSize(1);
  }

  @Test
  void aProposalOfAnotherSubjectIsNotFound() throws Exception {
    entity();
    WriteResult.Proposed p = (WriteResult.Proposed) write(untrusted(), "v");
    Provenance owner = prov("surface:chat", TrustLevel.TRUSTED_USER);
    assertThat(decideP("someone-else", p.proposalId(), owner, true))
        .isInstanceOf(DecisionResult.NotFound.class);
    assertThat(pending()).hasSize(1);
  }

  @Test
  void failureInsideTheCallersUnitRollsBackFactAndVersion() throws Exception {
    entity();
    try (Connection c = runtime().writeDataSource().getConnection()) {
      DSLContext dsl = DSL.using(c, jooqDialect());
      assertThatThrownBy(
              () ->
                  dsl.transaction(
                      cfg -> {
                        new FactService(cfg.dsl(), clock, RandomGenerator.getDefault())
                            .write("owner", ENTITY, "birthday", "v", user());
                        throw new IllegalStateException("boom");
                      }))
          .hasMessageContaining("boom");
    }
    assertThat(count("facts")).isZero();
    assertThat(count("fact_versions")).isZero();
  }

  @Test
  void unknownEntityOrSubjectMismatchIsRejectedWithoutRows() throws Exception {
    entity();
    assertThatThrownBy(
            () -> with(s -> s.write("owner", "01HZX0000000000000000000E9", "p", "v", user())))
        .isInstanceOf(FactDeniedException.class);
    assertThatThrownBy(() -> with(s -> s.write("intruder", ENTITY, "p", "v", user())))
        .isInstanceOf(FactDeniedException.class);
    assertThat(count("facts")).isZero();
    assertThat(count("fact_proposals")).isZero();
  }

  /** CP-P1-16 re-review follow-up: retracted = 2 must never be stored. */
  @Test
  void retractedValueOtherThanZeroOrOneIsRejectedByTheSchema() throws Exception {
    entity();
    WriteResult.Canonical a = (WriteResult.Canonical) write(user(), "v");
    assertThatThrownBy(
            () ->
                exec(
                    "INSERT INTO fact_versions (fact_id, version, value, trust_level, source, "
                        + "valid_from, retracted, created_at) VALUES (?, 2, 'x', 'TRUSTED_USER', "
                        + "'chat', 5, 2, 5)",
                    a.factId()))
        .isInstanceOf(SQLException.class);
    assertThat(count("fact_versions")).isEqualTo(1);
  }

  @Test
  void idsAreUlids() throws Exception {
    entity();
    WriteResult.Canonical a = (WriteResult.Canonical) write(user(), "v");
    assertThat(Ulid.parse(a.factId()).value()).isEqualTo(a.factId());
    WriteResult.Proposed p = (WriteResult.Proposed) write(untrusted(), "w");
    assertThat(Ulid.parse(p.proposalId()).value()).isEqualTo(p.proposalId());
  }
}
