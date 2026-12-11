package in.buddyai.assistant.tests.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
import java.time.Instant;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.random.RandomGenerator;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** CP-P1-18: proposal promotion (ADR-002 T2). Only an owner confirmation promotes, once. */
abstract class FactPromotionConformanceTest {

  static final String ENTITY = "01HZX0000000000000000000E1";
  static final Instant T0 = Instant.ofEpochMilli(4_102_444_800_000L);
  static final Provenance OWNER =
      new Provenance("surface:chat", TrustLevel.TRUSTED_USER, PrivacyClass.CLOUD_OK, null, T0);

  abstract StorageRuntime runtime();

  abstract SQLDialect jooqDialect();

  final FactWriteGateConformanceTest.TestClock clock =
      new FactWriteGateConformanceTest.TestClock();

  <T> T with(FactWriteGateConformanceTest.Body<T> f) throws Exception {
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

  String scalar(String sql) throws SQLException {
    try (Connection c = runtime().writeDataSource().getConnection();
        PreparedStatement ps = c.prepareStatement(sql);
        ResultSet rs = ps.executeQuery()) {
      rs.next();
      return rs.getString(1);
    }
  }

  long count(String table) throws SQLException {
    return Long.parseLong(scalar("SELECT COUNT(*) FROM " + table));
  }

  static Provenance prov(String source, TrustLevel trust) {
    return new Provenance(source, trust, PrivacyClass.CLOUD_OK, null, T0);
  }

  WriteResult.Proposed propose(String value) throws Exception {
    return (WriteResult.Proposed)
        with(
            s ->
                s.write(
                    "owner",
                    ENTITY,
                    "birthday",
                    value,
                    Taint.of(prov("connector:mail", TrustLevel.UNTRUSTED_EXTERNAL))));
  }

  WriteResult.Canonical writeTrusted(String value, Provenance who) throws Exception {
    return (WriteResult.Canonical)
        with(s -> s.write("owner", ENTITY, "birthday", value, Taint.of(who)));
  }

  DecisionResult decide(String subject, String id, Provenance who, boolean accept)
      throws Exception {
    return with(s -> s.decide(subject, id, who, accept));
  }

  /**
   * The route production writers take. SQLite has one writer, so units go through the writer queue;
   * PostgreSQL runs them on independent pooled connections.
   */
  DecisionResult decideAsWriter(String subject, String id, Provenance who, boolean accept)
      throws Exception {
    return decide(subject, id, who, accept);
  }

  static Stream<Provenance> nonOwners() {
    return Stream.of(
        prov("core:sync", TrustLevel.VERIFIED_SYSTEM),
        prov("surface:chat", TrustLevel.VERIFIED_SYSTEM),
        prov("llm:planner", TrustLevel.TRUSTED_USER),
        prov("llm:planner", TrustLevel.VERIFIED_SYSTEM));
  }

  @ParameterizedTest
  @MethodSource("nonOwners")
  void promotionByNonOwnerProvenanceIsRefused(Provenance who) throws Exception {
    entity();
    WriteResult.Proposed p = propose("v");
    assertThatThrownBy(() -> decide("owner", p.proposalId(), who, true))
        .isInstanceOf(FactDeniedException.class);
    assertThat(count("fact_versions")).isZero();
    assertThat(scalar("SELECT status FROM fact_proposals")).isEqualTo("PENDING");
  }

  @Test
  void ownerConfirmationCreatesAVersionReferencingTheProposal() throws Exception {
    entity();
    WriteResult.Proposed p = propose("2000-05-05");
    DecisionResult r = decide("owner", p.proposalId(), OWNER, true);
    WriteResult.Canonical c = ((DecisionResult.Accepted) r).canonical();
    FactVersion v = with(s -> s.current(c.factId())).orElseThrow();
    assertThat(v.trust()).isEqualTo(TrustLevel.TRUSTED_USER);
    assertThat(v.source()).isEqualTo("surface:chat");
    assertThat(v.proposalId()).contains(p.proposalId());
    assertThat(scalar("SELECT status FROM fact_proposals")).isEqualTo("CONFIRMED");
  }

  @Test
  void acceptanceAppendsAVersionEvenWhenTheValueIsUnchanged() throws Exception {
    entity();
    WriteResult.Canonical a = writeTrusted("same", prov("core:sync", TrustLevel.VERIFIED_SYSTEM));
    WriteResult.Proposed p = propose("same");
    clock.advance(10);
    DecisionResult.Accepted r =
        (DecisionResult.Accepted) decide("owner", p.proposalId(), OWNER, true);
    assertThat(r.canonical().factId()).isEqualTo(a.factId());
    assertThat(r.canonical().version()).isEqualTo(2);
    List<FactVersion> h = with(s -> s.history(a.factId()));
    assertThat(h).hasSize(2);
    assertThat(h.get(1).value()).isEqualTo("same");
    assertThat(h.get(1).trust()).isEqualTo(TrustLevel.TRUSTED_USER);
    assertThat(h.get(1).proposalId()).contains(p.proposalId());
    assertThat(h.get(0).proposalId()).isEmpty();
  }

  @Test
  void promotingTwiceAffectsZeroRows() throws Exception {
    entity();
    WriteResult.Proposed p = propose("v");
    decide("owner", p.proposalId(), OWNER, true);
    String decidedAt = scalar("SELECT decided_at FROM fact_proposals");
    clock.advance(5000);
    assertThat(decide("owner", p.proposalId(), OWNER, true))
        .isInstanceOf(DecisionResult.AlreadyDecided.class);
    assertThat(decide("owner", p.proposalId(), OWNER, false))
        .isInstanceOf(DecisionResult.AlreadyDecided.class);
    assertThat(count("fact_versions")).isEqualTo(1);
    assertThat(scalar("SELECT decided_at FROM fact_proposals")).isEqualTo(decidedAt);
    assertThat(scalar("SELECT status FROM fact_proposals")).isEqualTo("CONFIRMED");
  }

  @Test
  void rejectionIsTerminalAndCreatesNothing() throws Exception {
    entity();
    WriteResult.Proposed p = propose("v");
    assertThat(decide("owner", p.proposalId(), OWNER, false))
        .isInstanceOf(DecisionResult.Rejected.class);
    assertThat(decide("owner", p.proposalId(), OWNER, true))
        .isInstanceOf(DecisionResult.AlreadyDecided.class);
    assertThat(count("facts")).isZero();
    assertThat(count("fact_versions")).isZero();
    assertThat(scalar("SELECT status FROM fact_proposals")).isEqualTo("REJECTED");
  }

  @Test
  void unknownProposalOrOtherSubjectIsNotFound() throws Exception {
    entity();
    WriteResult.Proposed p = propose("v");
    assertThat(decide("owner", "01HZX0000000000000000000P9", OWNER, true))
        .isInstanceOf(DecisionResult.NotFound.class);
    assertThat(decide("someone-else", p.proposalId(), OWNER, true))
        .isInstanceOf(DecisionResult.NotFound.class);
    assertThat(scalar("SELECT status FROM fact_proposals")).isEqualTo("PENDING");
  }

  @Test
  void concurrentAcceptancePromotesExactlyOnce() throws Exception {
    entity();
    WriteResult.Proposed p = propose("v");
    int n = 4;
    CountDownLatch go = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(n);
    try {
      List<Future<DecisionResult>> fs =
          IntStream.range(0, n)
              .<Future<DecisionResult>>mapToObj(
                  i ->
                      pool.submit(
                          (Callable<DecisionResult>)
                              () -> {
                                go.await();
                                return decideAsWriter("owner", p.proposalId(), OWNER, true);
                              }))
              .toList();
      go.countDown();
      int accepted = 0;
      int already = 0;
      for (Future<DecisionResult> f : fs) {
        DecisionResult r = f.get();
        if (r instanceof DecisionResult.Accepted) {
          accepted++;
        } else if (r instanceof DecisionResult.AlreadyDecided) {
          already++;
        }
      }
      assertThat(accepted).isEqualTo(1);
      assertThat(already).isEqualTo(n - 1);
    } finally {
      pool.shutdownNow();
    }
    assertThat(count("fact_versions")).isEqualTo(1);
  }

  @Test
  void versionProposalLinkMustReferenceARealProposal() throws Exception {
    entity();
    WriteResult.Canonical a = writeTrusted("v", OWNER);
    String falseLit = jooqDialect() == SQLDialect.POSTGRES ? "FALSE" : "0";
    assertThatThrownBy(
            () ->
                exec(
                    "INSERT INTO fact_versions (fact_id, version, value, trust_level, source, "
                        + "valid_from, retracted, created_at, proposal_id) VALUES (?, 2, 'x', "
                        + "'TRUSTED_USER', 'surface:chat', 9, "
                        + falseLit
                        + ", 9, '01HZX0000000000000000000P8')",
                    a.factId()))
        .isInstanceOf(SQLException.class);
    assertThat(count("fact_versions")).isEqualTo(1);
  }

  /** True when e is the engine's unique-constraint violation (and nothing else). */
  static boolean isUniqueViolation(SQLException e) {
    if (e instanceof org.sqlite.SQLiteException se) {
      return se.getResultCode() == org.sqlite.SQLiteErrorCode.SQLITE_CONSTRAINT_UNIQUE;
    }
    return "23505".equals(e.getSQLState());
  }

  /** One transaction: a fact row plus its version 1, so the deferred pointer FK is satisfied. */
  void insertFactWithVersion(String factId, String predicate) throws SQLException {
    String falseLit = jooqDialect() == SQLDialect.POSTGRES ? "FALSE" : "0";
    try (Connection c = runtime().writeDataSource().getConnection()) {
      c.setAutoCommit(false);
      try {
        try (PreparedStatement ps =
            c.prepareStatement(
                "INSERT INTO facts (id, subject_id, entity_id, predicate, current_version, "
                    + "created_at) VALUES (?, 'owner', ?, ?, 1, 1)")) {
          ps.setString(1, factId);
          ps.setString(2, ENTITY);
          ps.setString(3, predicate);
          ps.executeUpdate();
        }
        try (PreparedStatement ps =
            c.prepareStatement(
                "INSERT INTO fact_versions (fact_id, version, value, trust_level, source, "
                    + "valid_from, retracted, created_at) VALUES (?, 1, 'x', 'TRUSTED_USER', "
                    + "'surface:chat', 1, "
                    + falseLit
                    + ", 1)")) {
          ps.setString(1, factId);
          ps.executeUpdate();
        }
        c.commit();
      } catch (SQLException e) {
        c.rollback();
        throw e;
      }
    }
  }

  @Test
  void factKeyIsUnique() throws Exception {
    entity();
    writeTrusted("v", OWNER);
    // The same shape with a different predicate succeeds, so only the key can reject the next one.
    insertFactWithVersion("01HZX0000000000000000000F1", "other");
    assertThatThrownBy(() -> insertFactWithVersion("01HZX0000000000000000000F2", "birthday"))
        .isInstanceOfSatisfying(
            SQLException.class,
            e -> assertThat(isUniqueViolation(e)).as("unique violation: %s", e).isTrue());
    assertThat(count("facts")).isEqualTo(2);
  }

  // ---- predicate cap: 256 Unicode code points ---------------------------------------------------

  /** 256 code points, 259 UTF-16 units: 250 two-byte chars, 3 astral chars, 3 ASCII. */
  static String predicate256() {
    String p = "\u00e9".repeat(250) + "\uD83D\uDE00".repeat(3) + "abc";
    assertThat(p.codePointCount(0, p.length())).isEqualTo(256);
    return p;
  }

  static String predicate257() {
    return predicate256() + "z";
  }

  @Test
  void predicateOf256CodePointsIsAcceptedAndRoundTrips() throws Exception {
    entity();
    String pred = predicate256();
    WriteResult.Canonical c =
        (WriteResult.Canonical)
            with(s -> s.write("owner", ENTITY, pred, "v", Taint.of(OWNER)));
    assertThat(scalar("SELECT predicate FROM facts WHERE id = '" + c.factId() + "'"))
        .isEqualTo(pred);
    with(
        s ->
            s.write(
                "owner",
                ENTITY,
                pred,
                "w",
                Taint.of(prov("connector:mail", TrustLevel.UNTRUSTED_EXTERNAL))));
    assertThat(count("fact_proposals")).isEqualTo(1);
  }

  @Test
  void predicateOf257CodePointsIsRejectedBeforeAnythingIsStored() throws Exception {
    entity();
    String pred = predicate257();
    assertThatThrownBy(
            () -> with(s -> s.write("owner", ENTITY, pred, "v", Taint.of(OWNER))))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                with(
                    s ->
                        s.write(
                            "owner",
                            ENTITY,
                            pred,
                            "v",
                            Taint.of(prov("connector:mail", TrustLevel.UNTRUSTED_EXTERNAL)))))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(count("facts")).isZero();
    assertThat(count("fact_proposals")).isZero();
  }

  @Test
  void rawFactWith257CodePointsIsRejectedByTheCheck() throws Exception {
    entity();
    insertFactWithVersion("01HZX0000000000000000000F3", predicate256());
    assertThatThrownBy(() -> insertFactWithVersion("01HZX0000000000000000000F4", predicate257()))
        .isInstanceOf(SQLException.class);
    assertThat(count("facts")).isEqualTo(1);
  }

  @Test
  void rawProposalWith257CodePointsIsRejectedByTheCheck() throws Exception {
    entity();
    String sql =
        "INSERT INTO fact_proposals (id, subject_id, entity_id, predicate, value, trust_level, "
            + "source, status, created_at) VALUES (?, 'owner', ?, ?, 'v', 'UNTRUSTED_EXTERNAL', "
            + "'connector:mail', 'PENDING', 1)";
    exec(sql, "01HZX0000000000000000000P1", ENTITY, predicate256());
    assertThatThrownBy(() -> exec(sql, "01HZX0000000000000000000P2", ENTITY, predicate257()))
        .isInstanceOf(SQLException.class);
    assertThat(count("fact_proposals")).isEqualTo(1);
  }

  @Test
  void updatingAPredicateBeyondTheCapIsRejected() throws Exception {
    entity();
    writeTrusted("v", OWNER);
    String longPred = predicate257();
    assertThatThrownBy(() -> exec("UPDATE facts SET predicate = ?", longPred))
        .isInstanceOf(SQLException.class);
    assertThat(scalar("SELECT predicate FROM facts")).isEqualTo("birthday");
  }
}
