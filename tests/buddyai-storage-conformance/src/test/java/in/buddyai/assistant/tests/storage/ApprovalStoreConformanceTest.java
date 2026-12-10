package in.buddyai.assistant.tests.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import in.buddyai.assistant.common.hash.Sha256Digest;
import in.buddyai.assistant.common.id.Ulid;
import in.buddyai.assistant.common.json.CanonicalJson;
import in.buddyai.assistant.contracts.approval.ApprovalBinding;
import in.buddyai.assistant.contracts.approval.ApprovalRequest;
import in.buddyai.assistant.contracts.approval.ApprovalState;
import in.buddyai.assistant.contracts.approval.ApproverFactor;
import in.buddyai.assistant.contracts.approval.ApproverPolicy;
import in.buddyai.assistant.contracts.capability.CapabilityId;
import in.buddyai.assistant.contracts.risk.RiskTier;
import in.buddyai.assistant.contracts.tool.ToolName;
import in.buddyai.assistant.contracts.trust.PrivacyClass;
import in.buddyai.assistant.contracts.trust.Provenance;
import in.buddyai.assistant.contracts.trust.Taint;
import in.buddyai.assistant.contracts.trust.TrustLevel;
import in.buddyai.assistant.core.memory.approval.ApprovalStore;
import in.buddyai.assistant.core.memory.approval.ApprovalStore.ConsumeOutcome;
import in.buddyai.assistant.core.memory.approval.ApprovalStore.StoredApproval;
import in.buddyai.assistant.core.storage.LockdownSwitch;
import in.buddyai.assistant.core.storage.StorageRuntime;
import in.buddyai.assistant.core.storage.WriterQueue;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Clock;
import java.time.ZoneOffset;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** CP-P1-20: approvals and the atomic single-use consume of ADR-003 rule 2, on both engines. */
abstract class ApprovalStoreConformanceTest {

  static final Instant T0 = Instant.parse("2026-12-09T10:00:00Z");
  static final Instant EXPIRES = T0.plus(Duration.ofMinutes(5));
  private static final SecureRandom RANDOM = new SecureRandom();

  /** Migrated (through FlywayRunner) runtime of the engine under test. */
  abstract StorageRuntime runtime();

  abstract SQLDialect jooqDialect();

  private WriterQueue queue;

  // Opened lazily: the engine subclass migrates the runtime in its own @BeforeEach, which runs after ours.
  private synchronized WriterQueue queue() {
    if (queue == null) {
      queue = WriterQueue.open(runtime(), new LockdownSwitch());
    }
    return queue;
  }

  @AfterEach
  void closeQueue() {
    if (queue != null) {
      queue.close();
    }
  }

  static ApprovalRequest request() {
    byte[] nonce = new byte[32];
    RANDOM.nextBytes(nonce);
    Ulid id = Ulid.next(Clock.systemUTC(), RANDOM);
    ApprovalBinding b =
        new ApprovalBinding(
            ToolName.parse("buddyai-connector-email/send_message"),
            CanonicalJson.of("{\"to\":[\"alice@example.com\"],\"subject\":\"Lunch\"}"),
            Sha256Digest.parse("sha256:" + "ab".repeat(32)),
            id,
            Base64.getUrlEncoder().withoutPadding().encodeToString(nonce),
            EXPIRES,
            new ApproverPolicy("owner-strong", List.of(ApproverFactor.WEBAUTHN_PASSKEY), false));
    return new ApprovalRequest(
        id,
        Ulid.next(Clock.systemUTC(), RANDOM),
        CapabilityId.MESSAGING_SEND,
        RiskTier.TIER_2_EXTERNAL_OR_PHYSICAL,
        b,
        b.hash(),
        "Send email to Alice",
        Taint.of(
            new Provenance("surface:web", TrustLevel.TRUSTED_USER, PrivacyClass.CLOUD_OK, null, T0)),
        T0);
  }

  /** The server clock under test; tests move it, the store only reads it (ADR-003 rule 5). */
  private final AtomicReference<Instant> now = new AtomicReference<>(T0);

  private final Clock clock =
      new Clock() {
        @Override
        public ZoneOffset getZone() {
          return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
          return this;
        }

        @Override
        public Instant instant() {
          return now.get();
        }
      };

  <T> T write(Function<ApprovalStore, T> f) {
    return queue()
        .submit(tx -> f.apply(new ApprovalStore(DSL.using(tx.connection(), jooqDialect()), clock)));
  }

  /** Runs {@code f} with the clock set to {@code at}. Concurrent callers must use the same instant. */
  private <T> T writeAt(Instant at, Function<ApprovalStore, T> f) {
    now.set(at);
    return write(f);
  }

  private boolean flagAt(Instant at, Function<ApprovalStore, Boolean> f) {
    return writeAt(at, f);
  }

  private int countAt(Instant at, Function<ApprovalStore, Integer> f) {
    return writeAt(at, f);
  }

  private ConsumeOutcome outcomeAt(Instant at, Function<ApprovalStore, ConsumeOutcome> f) {
    return writeAt(at, f);
  }

  // Typed wrappers: a bare generic write(...) inside assertThat(...) is ambiguous for the compiler.
  private boolean flag(Function<ApprovalStore, Boolean> f) {
    return write(f);
  }

  private int count(Function<ApprovalStore, Integer> f) {
    return write(f);
  }

  private ConsumeOutcome outcome(Function<ApprovalStore, ConsumeOutcome> f) {
    return write(f);
  }

  private Optional<StoredApproval> find(Ulid id) {
    return write(s -> s.find(id));
  }

  private Instant consumedAt(ApprovalRequest r) {
    return find(r.approvalId()).orElseThrow().consumedAt();
  }

  private void create(ApprovalRequest r) {
    write(
        s -> {
          s.create(r);
          return null;
        });
  }

  private ApprovalRequest granted() {
    ApprovalRequest r = request();
    create(r);
    assertThat(flagAt(T0.plusSeconds(1), s -> s.grant(r.approvalId()))).isTrue();
    return r;
  }

  private ApprovalState state(ApprovalRequest r) {
    return write(s -> s.find(r.approvalId()).orElseThrow().state());
  }

  private ConsumeOutcome consume(ApprovalRequest r, Instant now) {
    return writeAt(now, s -> s.consume(r.approvalId(), r.bindingHash()));
  }

  @Test
  void createdRowRoundTripsBindingJsonAndHash() {
    ApprovalRequest r = request();
    create(r);
    StoredApproval a = write(s -> s.find(r.approvalId()).orElseThrow());
    assertThat(a.state()).isEqualTo(ApprovalState.PENDING);
    assertThat(a.bindingJson()).isEqualTo(r.binding().canonicalJson().value());
    assertThat(a.bindingHash()).isEqualTo(r.bindingHash());
    assertThat(a.proposalId()).isEqualTo(r.proposalId());
    assertThat(a.expiresAt()).isEqualTo(EXPIRES);
    assertThat(a.createdAt()).isEqualTo(T0);
    assertThat(a.consumedAt()).isNull();
    assertThat(find(Ulid.next(Clock.systemUTC(), RANDOM))).isEmpty();
  }

  @Test
  void duplicateCreateIsRejected() {
    ApprovalRequest r = request();
    create(r);
    assertThatThrownBy(() -> create(r)).isNotNull();
  }

  @Test
  void grantedConsumesOnceWithMatchingHash() {
    ApprovalRequest r = granted();
    Instant now = T0.plusSeconds(10);
    assertThat(consume(r, now)).isEqualTo(ConsumeOutcome.CONSUMED);
    assertThat(state(r)).isEqualTo(ApprovalState.CONSUMED);
    assertThat(consumedAt(r)).isEqualTo(now);
    assertThat(consume(r, now)).isEqualTo(ConsumeOutcome.NOT_CONSUMABLE);
  }

  @Test
  void hashMismatchFailsClosedAndDoesNotConsume() {
    ApprovalRequest r = granted();
    Sha256Digest other = Sha256Digest.parse("sha256:" + "00".repeat(32));
    assertThat(outcomeAt(T0.plusSeconds(10), s -> s.consume(r.approvalId(), other)))
        .isEqualTo(ConsumeOutcome.HASH_MISMATCH);
    assertThat(state(r)).isEqualTo(ApprovalState.GRANTED);
    assertThat(consume(r, T0.plusSeconds(10))).isEqualTo(ConsumeOutcome.CONSUMED);
  }

  @Test
  void unknownApprovalIsNotConsumable() {
    assertThat(
            outcomeAt(T0, s -> s.consume(Ulid.next(Clock.systemUTC(), RANDOM), request().bindingHash())))
        .isEqualTo(ConsumeOutcome.NOT_CONSUMABLE);
  }

  @Test
  void expiryIsStrict() {
    ApprovalRequest atBoundary = granted();
    assertThat(consume(atBoundary, EXPIRES)).as("expires_at == now").isEqualTo(ConsumeOutcome.NOT_CONSUMABLE);
    assertThat(consume(atBoundary, EXPIRES.plusMillis(1))).isEqualTo(ConsumeOutcome.NOT_CONSUMABLE);
    assertThat(state(atBoundary)).isEqualTo(ApprovalState.GRANTED);

    ApprovalRequest justBefore = granted();
    assertThat(consume(justBefore, EXPIRES.minusMillis(1))).isEqualTo(ConsumeOutcome.CONSUMED);
  }

  @Test
  void grantAtOrAfterExpiryIsRefused() {
    ApprovalRequest r = request();
    create(r);
    assertThat(flagAt(EXPIRES, s -> s.grant(r.approvalId()))).isFalse();
    assertThat(state(r)).isEqualTo(ApprovalState.PENDING);
  }

  @Test
  void pendingDeniedWithdrawnAndExpiredCannotBeConsumed() {
    ApprovalRequest pending = request();
    ApprovalRequest denied = request();
    ApprovalRequest withdrawn = request();
    ApprovalRequest expired = granted();
    create(pending);
    create(denied);
    create(withdrawn);
    assertThat(flagAt(T0.plusSeconds(1), s -> s.deny(denied.approvalId()))).isTrue();
    assertThat(flagAt(T0.plusSeconds(1), s -> s.withdraw(withdrawn.approvalId()))).isTrue();
    assertThat(countAt(EXPIRES, s -> s.expireDue())).isGreaterThanOrEqualTo(1);
    assertThat(state(expired)).isEqualTo(ApprovalState.EXPIRED);

    // `pending` is overdue too and was expired above; use a fresh row to cover PENDING itself.
    ApprovalRequest freshPending = request();
    create(freshPending);
    Instant now = T0.plusSeconds(2);
    for (ApprovalRequest r : List.of(freshPending, denied, withdrawn, expired, pending)) {
      ApprovalState before = state(r);
      assertThat(consume(r, now)).as(before.name()).isEqualTo(ConsumeOutcome.NOT_CONSUMABLE);
      assertThat(state(r)).isEqualTo(before);
      assertThat(consumedAt(r)).isNull();
    }
    assertThat(state(freshPending)).isEqualTo(ApprovalState.PENDING);
    assertThat(state(denied)).isEqualTo(ApprovalState.DENIED);
    assertThat(state(withdrawn)).isEqualTo(ApprovalState.WITHDRAWN);
  }

  @Test
  void grantedApprovalCanBeWithdrawnAndThenCannotBeConsumed() {
    ApprovalRequest r = granted();
    assertThat(flagAt(T0.plusSeconds(2), s -> s.withdraw(r.approvalId()))).isTrue();
    assertThat(state(r)).isEqualTo(ApprovalState.WITHDRAWN);
    assertThat(consume(r, T0.plusSeconds(3))).isEqualTo(ConsumeOutcome.NOT_CONSUMABLE);
    assertThat(consumedAt(r)).isNull();
    assertThat(flagAt(T0.plusSeconds(4), s -> s.withdraw(r.approvalId()))).isFalse();
  }

  @Test
  void databaseAllowsGrantedToWithdrawnButNotBackToPending() throws Exception {
    ApprovalRequest r = granted();
    assertThatThrownBy(() -> rawUpdate("state = 'PENDING'", r)).isInstanceOf(SQLException.class);
    rawUpdate("state = 'WITHDRAWN'", r);
    assertThat(state(r)).isEqualTo(ApprovalState.WITHDRAWN);
  }

  @Test
  void expireDueMovesOnlyOpenOverdueRows() {
    ApprovalRequest consumed = granted();
    ApprovalRequest open = granted();
    assertThat(consume(consumed, T0.plusSeconds(5))).isEqualTo(ConsumeOutcome.CONSUMED);
    assertThat(countAt(EXPIRES.minusMillis(1), s -> s.expireDue())).isZero();
    assertThat(countAt(EXPIRES, s -> s.expireDue())).isGreaterThanOrEqualTo(1);
    assertThat(state(open)).isEqualTo(ApprovalState.EXPIRED);
    assertThat(state(consumed)).isEqualTo(ApprovalState.CONSUMED);
  }

  @Test
  void terminalStatesCannotTransition() {
    ApprovalRequest denied = request();
    create(denied);
    writeAt(T0.plusSeconds(1), s -> s.deny(denied.approvalId()));
    ApprovalRequest consumed = granted();
    assertThat(consume(consumed, T0.plusSeconds(2))).isEqualTo(ConsumeOutcome.CONSUMED);
    for (ApprovalRequest r : List.of(denied, consumed)) {
      ApprovalState before = state(r);
      assertThat(flagAt(T0.plusSeconds(3), s -> s.grant(r.approvalId()))).isFalse();
      assertThat(flagAt(T0.plusSeconds(3), s -> s.deny(r.approvalId()))).isFalse();
      assertThat(flagAt(T0.plusSeconds(3), s -> s.withdraw(r.approvalId()))).isFalse();
      assertThat(state(r)).isEqualTo(before);
    }
  }

  @Test
  void databaseRejectsLeavingATerminalStateAndMutatingTheBinding() {
    ApprovalRequest terminal = request();
    create(terminal);
    writeAt(T0.plusSeconds(1), s -> s.deny(terminal.approvalId()));
    assertThatThrownBy(() -> rawUpdate("state = 'GRANTED'", terminal)).isInstanceOf(SQLException.class);

    ApprovalRequest pending = request();
    create(pending);
    for (String set :
        List.of(
            "binding_hash = 'sha256:" + "00".repeat(32) + "'",
            "binding_json = '{}'",
            "expires_at = expires_at + 60000",
            "proposal_id = '" + "0".repeat(26) + "'",
            "state = 'BOGUS'",
            "consumed_at = 5")) {
      assertThatThrownBy(() -> rawUpdate(set, pending)).as(set).isInstanceOf(SQLException.class);
    }
    assertThat(state(pending)).isEqualTo(ApprovalState.PENDING);
  }

  private void rawUpdate(String set, ApprovalRequest r) throws SQLException {
    try (Connection c = runtime().writeDataSource().getConnection();
        PreparedStatement ps =
            c.prepareStatement("UPDATE approvals SET " + set + " WHERE approval_id = ?")) {
      ps.setString(1, r.approvalId().value());
      ps.executeUpdate();
    }
  }

  @Test
  void concurrentConsumeSucceedsExactlyOnce() throws Exception {
    for (int threads : new int[] {2, 16}) {
      for (int round = 0; round < 10; round++) {
        ApprovalRequest r = granted();
        List<ConsumeOutcome> outcomes = race(threads, r);
        String label = "threads=" + threads + " round=" + round;
        assertThat(outcomes.stream().filter(o -> o == ConsumeOutcome.CONSUMED).count())
            .as(label)
            .isEqualTo(1);
        assertThat(outcomes.stream().filter(o -> o == ConsumeOutcome.NOT_CONSUMABLE).count())
            .as(label)
            .isEqualTo(threads - 1);
        assertThat(state(r)).isEqualTo(ApprovalState.CONSUMED);
      }
    }
  }

  private List<ConsumeOutcome> race(int threads, ApprovalRequest r) throws Exception {
    ExecutorService pool = Executors.newFixedThreadPool(threads);
    try {
      CountDownLatch ready = new CountDownLatch(threads);
      CountDownLatch go = new CountDownLatch(1);
      List<Future<ConsumeOutcome>> futures = new ArrayList<>();
      for (int i = 0; i < threads; i++) {
        futures.add(
            pool.submit(
                () -> {
                  ready.countDown();
                  go.await();
                  return consume(r, T0.plusSeconds(10));
                }));
      }
      ready.await();
      go.countDown();
      List<ConsumeOutcome> out = new ArrayList<>();
      for (Future<ConsumeOutcome> f : futures) {
        out.add(f.get());
      }
      return out;
    } finally {
      pool.shutdownNow();
    }
  }
}
