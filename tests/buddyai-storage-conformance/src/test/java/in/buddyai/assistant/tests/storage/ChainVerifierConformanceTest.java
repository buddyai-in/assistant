package in.buddyai.assistant.tests.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import in.buddyai.assistant.common.hash.Sha256;
import in.buddyai.assistant.common.hash.Sha256Digest;
import in.buddyai.assistant.common.id.Ulid;
import in.buddyai.assistant.common.json.CanonicalJson;
import in.buddyai.assistant.common.json.Jcs;
import in.buddyai.assistant.core.audit.api.AuditEntry;
import in.buddyai.assistant.core.audit.api.AuditEventType;
import in.buddyai.assistant.core.audit.api.SubjectRef;
import in.buddyai.assistant.core.audit.chain.AuditHeader;
import in.buddyai.assistant.core.audit.chain.AuditRecordHasher;
import in.buddyai.assistant.core.audit.chain.ChainAuditLog;
import in.buddyai.assistant.core.audit.chain.ChainVerifier;
import in.buddyai.assistant.core.audit.chain.IncidentLog;
import in.buddyai.assistant.core.audit.chain.VerificationResult;
import in.buddyai.assistant.core.audit.keys.KeyDestroyedException;
import in.buddyai.assistant.core.audit.keys.SubjectKeyStore;
import in.buddyai.assistant.core.storage.Durability;
import in.buddyai.assistant.core.storage.LockdownSwitch;
import in.buddyai.assistant.core.storage.StorageLockedDownException;
import in.buddyai.assistant.core.storage.StorageRuntime;
import in.buddyai.assistant.core.storage.WriterQueue;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * CP-P1-31: the chain verifier on both engines. Tamper cases simulate an attacker with file access:
 * the append-only triggers are dropped (or disabled) inside the test, then history is edited.
 */
@Timeout(300)
abstract class ChainVerifierConformanceTest {

  static final String PERSON = "01HZX0000000000000000000AA";
  static final int N = 5;

  abstract StorageRuntime runtime();

  abstract SQLDialect jooqDialect();

  /** Test-only: removes the append-only protections, as an attacker with the file would. */
  abstract void dropAppendOnlyProtections(Connection c) throws Exception;

  final InMemoryKekProvider kek = new InMemoryKekProvider("test-kek-1");
  final LockdownSwitch lockdown = new LockdownSwitch();
  final InstantSource clock = InstantSource.fixed(Instant.parse("2026-12-10T10:00:00Z"));
  final SecureRandom random = new SecureRandom();
  Path incidentDir;
  WriterQueue queue;
  ChainAuditLog log;
  ChainVerifier verifier;

  /** Called by the subclass at the end of its setUp. */
  void openLog() throws Exception {
    incidentDir = Files.createTempDirectory("buddyai-incidents-");
    queue = WriterQueue.open(runtime(), lockdown);
    log = new ChainAuditLog(runtime(), queue, lockdown, kek, random, clock);
    verifier =
        new ChainVerifier(runtime(), lockdown, new IncidentLog(incidentFile(), clock, random));
  }

  @AfterEach
  void deleteIncidents() throws Exception {
    if (incidentDir != null) {
      try (Stream<Path> s = Files.walk(incidentDir)) {
        s.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  void closeQueue() {
    if (queue != null) {
      queue.close();
    }
  }

  Path incidentFile() {
    return incidentDir.resolve("integrity").resolve("incidents.jsonl");
  }

  void appendEvents(int n) {
    for (int i = 1; i <= n; i++) {
      SubjectRef subject = i % 2 == 0 ? SubjectRef.entity(Ulid.parse(PERSON)) : SubjectRef.owner();
      log.append(
          new AuditEntry(
              AuditEventType.FACT_WRITTEN,
              subject,
              Instant.parse("2026-12-10T09:59:59Z"),
              null,
              CanonicalJson.of("{\"n\":" + i + "}"),
              Set.of()));
    }
  }

  void tamper(String... sql) throws Exception {
    try (Connection c = runtime().writeDataSource().getConnection();
        Statement st = c.createStatement()) {
      dropAppendOnlyProtections(c);
      for (String s : sql) {
        st.execute(s);
      }
    }
  }

  VerificationResult expectFailure(String kind, long firstBadSeq) throws Exception {
    VerificationResult r = verifier.verifyFull();
    assertThat(r.ok()).isFalse();
    assertThat(r.kind()).isEqualTo(kind);
    assertThat(r.firstBadSeq()).isEqualTo(firstBadSeq);
    assertThat(lockdown.isLockedDown()).isTrue();
    assertThatThrownBy(() -> appendEvents(1)).isInstanceOf(StorageLockedDownException.class);
    List<String> lines = Files.readAllLines(incidentFile());
    assertThat(lines).hasSize(1);
    var line = CanonicalJson.of(lines.get(0)).toTree();
    assertThat(line.get("v").asInt()).isEqualTo(1);
    assertThat(line.get("kind").asString()).isEqualTo(kind);
    assertThat(line.get("firstBadSeq").asLong()).isEqualTo(firstBadSeq);
    assertThat(line.get("incidentId").asString()).isEqualTo(r.incidentId());
    assertThat(line.has("detectedAt")).isTrue();
    assertThat(line.get("detail").asString()).isNotBlank();
    assertThat(Jcs.canonicalize(lines.get(0))).isEqualTo(lines.get(0));
    return r;
  }

  @Test
  void aCleanChainVerifiesAndLeavesNoTrace() throws Exception {
    appendEvents(N);
    VerificationResult r = verifier.verifyFull();
    assertThat(r.ok()).isTrue();
    assertThat(r.recordsVerified()).isEqualTo(N);
    assertThat(r.headSeq()).isEqualTo(N);
    assertThat(lockdown.isLockedDown()).isFalse();
    assertThat(Files.exists(incidentFile())).isFalse();
    appendEvents(1);
  }

  @Test
  void anEmptyChainVerifies() throws Exception {
    VerificationResult r = verifier.verifyFull();
    assertThat(r.ok()).isTrue();
    assertThat(r.recordsVerified()).isZero();
  }

  @Test
  void aFlippedCiphertextByteIsDetectedAtItsSeq() throws Exception {
    appendEvents(N);
    // payload = nonce(12) || ciphertext || tag: flip the first ciphertext byte.
    byte[] p = payloadOf(3);
    p[12] ^= 0x01;
    try (Connection c = runtime().writeDataSource().getConnection()) {
      dropAppendOnlyProtections(c);
      try (PreparedStatement ps =
          c.prepareStatement("UPDATE audit_events SET payload = ? WHERE seq = 3")) {
        ps.setBytes(1, p);
        ps.executeUpdate();
      }
    }
    expectFailure("PAYLOAD_DIGEST_MISMATCH", 3);
  }

  @ParameterizedTest
  @ValueSource(strings = {"recorded_at", "observed_at", "event_type", "event_id", "key_id"})
  void anEditedHeaderFieldIsDetectedAtItsSeq(String column) throws Exception {
    appendEvents(N);
    String value =
        switch (column) {
          case "recorded_at", "observed_at" -> "1";
          case "event_type" -> "'memory.fact.rejected'";
          default -> "'01HZX0000000000000000000ZZ'";
        };
    tamper("UPDATE audit_events SET " + column + " = " + value + " WHERE seq = 3");
    expectFailure("HASH_MISMATCH", 3);
  }

  @Test
  void aBrokenPrevHashLinkIsDetectedAtItsSeq() throws Exception {
    appendEvents(N);
    tamper("UPDATE audit_events SET prev_hash = 'sha256:" + "a".repeat(64) + "' WHERE seq = 4");
    expectFailure("LINK_BREAK", 4);
  }

  @Test
  void aRewrittenHashIsDetectedAtItsSeq() throws Exception {
    appendEvents(N);
    tamper("UPDATE audit_events SET hash = 'sha256:" + "b".repeat(64) + "' WHERE seq = 2");
    expectFailure("HASH_MISMATCH", 2);
  }

  @Test
  void aDeletedMiddleRecordIsASeqGapAtTheMissingSeq() throws Exception {
    appendEvents(N);
    tamper("DELETE FROM audit_events WHERE seq = 3");
    expectFailure("SEQ_GAP", 3);
  }

  @Test
  void aDeletedFirstRecordIsASeqGap() throws Exception {
    appendEvents(N);
    tamper("DELETE FROM audit_events WHERE seq = 1");
    expectFailure("SEQ_GAP", 1);
  }

  @Test
  void aDeletedLastRecordIsAHeadMismatch() throws Exception {
    appendEvents(N);
    tamper("DELETE FROM audit_events WHERE seq = " + N);
    expectFailure("HEAD_MISMATCH", N);
  }

  @Test
  void swappedRecordsAreDetectedAtTheFirstSwappedSeq() throws Exception {
    appendEvents(N);
    tamper(
        "UPDATE audit_events SET seq = 100 WHERE seq = 2",
        "UPDATE audit_events SET seq = 2 WHERE seq = 3",
        "UPDATE audit_events SET seq = 3 WHERE seq = 100");
    expectFailure("LINK_BREAK", 2);
  }

  @Test
  void aForgedRecordPastTheHeadIsAHeadMismatch() throws Exception {
    appendEvents(N);
    String[] last = recordAt(N);
    byte[] payload = new byte[40];
    random.nextBytes(payload);
    AuditHeader h =
        new AuditHeader(
            N + 1,
            Ulid.next(clock, random),
            "memory.fact.written",
            1,
            1,
            Ulid.parse(last[1]),
            Sha256.of(payload),
            Sha256Digest.parse(last[0]));
    try (Connection c = runtime().writeDataSource().getConnection()) {
      dropAppendOnlyProtections(c);
      try (PreparedStatement ps = c.prepareStatement(INSERT)) {
        bind(ps, h, payload, AuditRecordHasher.hash(h));
        ps.executeUpdate();
      }
    }
    expectFailure("HEAD_MISMATCH", N + 1);
  }

  @Test
  void aHeadThatDisagreesWithTheLastRecordIsDetected() throws Exception {
    appendEvents(N);
    tamper("UPDATE audit_chain_head SET hash = 'sha256:" + "c".repeat(64) + "' WHERE id = 1");
    expectFailure("HEAD_MISMATCH", N);
  }

  @Test
  void aDestroyedKeyIsNotTampering() throws Exception {
    appendEvents(N);
    queue.submit(
        Durability.FULL,
        tx ->
            new SubjectKeyStore(DSL.using(tx.connection(), jooqDialect()), kek, random, clock)
                .destroy(PERSON));
    try (Connection c = runtime().readDataSource().getConnection()) {
      SubjectKeyStore reader =
          new SubjectKeyStore(DSL.using(c, jooqDialect()), kek, random, clock);
      Ulid key = Ulid.parse(recordAt(2)[1]);
      assertThatThrownBy(() -> reader.unwrap(key)).isInstanceOf(KeyDestroyedException.class);
    }

    VerificationResult r = verifier.verifyFull();
    assertThat(r.ok()).isTrue();
    assertThat(r.recordsVerified()).isEqualTo(N);
    assertThat(lockdown.isLockedDown()).isFalse();
    assertThat(Files.exists(incidentFile())).isFalse();
  }

  @Test
  void aTailVerifyChecksOnlyAfterTheTrustedPoint() throws Exception {
    appendEvents(N);
    String[] r2 = recordAt(2);
    tamper("UPDATE audit_events SET recorded_at = 1 WHERE seq = 1");
    VerificationResult tail = verifier.verifyAfter(2, Sha256Digest.parse(r2[0]));
    assertThat(tail.ok()).isTrue();
    assertThat(tail.recordsVerified()).isEqualTo(N - 2);
    assertThat(lockdown.isLockedDown()).isFalse();
    expectFailure("HASH_MISMATCH", 1);
  }

  @Test
  void aTailVerifyWithAWrongTrustedHashBreaksTheLinkAtTheNextSeq() throws Exception {
    appendEvents(N);
    VerificationResult tail =
        verifier.verifyAfter(2, Sha256Digest.parse("sha256:" + "d".repeat(64)));
    assertThat(tail.ok()).isFalse();
    assertThat(tail.kind()).isEqualTo("LINK_BREAK");
    assertThat(tail.firstBadSeq()).isEqualTo(3);
  }

  /** A 100k-record chain, bulk-inserted with valid hashes, streams through in well under 10 s. */
  @Test
  void aHundredThousandRecordsVerifyInUnderTenSeconds() throws Exception {
    int total = 100_000;
    Sha256Digest prev = AuditRecordHasher.GENESIS_PREV_HASH;
    Ulid keyId = Ulid.next(clock, random);
    byte[] payload = new byte[64];
    random.nextBytes(payload);
    Sha256Digest digest = Sha256.of(payload);
    try (Connection c = runtime().writeDataSource().getConnection()) {
      // Bulk fixture only: the per-row append-only triggers are not what is under test here.
      dropAppendOnlyProtections(c);
      c.setAutoCommit(false);
      try (PreparedStatement ps = c.prepareStatement(INSERT)) {
        for (int seq = 1; seq <= total; seq++) {
          AuditHeader h =
              new AuditHeader(
                  seq, Ulid.next(clock, random), "memory.fact.written", seq, seq, keyId, digest, prev);
          Sha256Digest hash = AuditRecordHasher.hash(h);
          bind(ps, h, payload, hash);
          ps.addBatch();
          if (seq % 5000 == 0) {
            ps.executeBatch();
          }
          prev = hash;
        }
        ps.executeBatch();
      }
      try (PreparedStatement ps =
          c.prepareStatement("UPDATE audit_chain_head SET seq = ?, hash = ? WHERE id = 1")) {
        ps.setLong(1, total);
        ps.setString(2, prev.toString());
        ps.executeUpdate();
      }
      c.commit();
    }
    long start = System.nanoTime();
    VerificationResult r = verifier.verifyFull();
    long ms = (System.nanoTime() - start) / 1_000_000;
    System.err.println("verified " + total + " records in " + ms + " ms");
    assertThat(r.ok()).isTrue();
    assertThat(r.recordsVerified()).isEqualTo(total);
    assertThat(ms).isLessThan(perfBudgetMs());
  }

  /**
   * The ADR budget (10 s) is enforced strictly in CI, where the runner is not shared. Local builds
   * often run several reactors and PostgreSQL containers at once, so they get a looser ceiling that
   * still catches a real regression. Override with -Dbuddyai.perf.chainBudgetMs=...
   */
  static long perfBudgetMs() {
    String override = System.getProperty("buddyai.perf.chainBudgetMs");
    if (override != null) {
      return Long.parseLong(override);
    }
    return System.getenv("CI") != null ? 10_000 : 30_000;
  }

  @Test
  void verifierNeverReleasesLockdown() throws Exception {
    appendEvents(N);
    lockdown.lockdown();
    assertThat(verifier.verifyFull().ok()).isTrue();
    assertThat(lockdown.isLockedDown()).isTrue();
  }

  @Test
  void consistentPayloadAndDigestRewriteIsAHashMismatch() throws Exception {
    appendEvents(N);
    byte[] p = payloadOf(3);
    p[12] ^= 0x01;
    try (Connection c = runtime().writeDataSource().getConnection()) {
      dropAppendOnlyProtections(c);
      try (PreparedStatement ps =
          c.prepareStatement("UPDATE audit_events SET payload = ?, payload_digest = ? WHERE seq = 3")) {
        ps.setBytes(1, p);
        ps.setString(2, Sha256.of(p).toString());
        ps.executeUpdate();
      }
    }
    expectFailure("HASH_MISMATCH", 3);
  }

  @Test
  @Timeout(120)
  void concurrentAppendsNeverCauseAnIncident() throws Exception {
    appendEvents(1);
    var stop = new java.util.concurrent.atomic.AtomicBoolean();
    Thread t = Thread.ofPlatform().start(() -> { while (!stop.get()) { appendEvents(1); } });
    try {
      for (int i = 0; i < 3000; i++) {
        long hs; String hh;
        try (Connection c = runtime().readDataSource().getConnection();
            Statement st = c.createStatement();
            ResultSet rs = st.executeQuery("SELECT seq, hash FROM audit_chain_head WHERE id = 1")) {
          rs.next(); hs = rs.getLong(1); hh = rs.getString(2);
        }
        VerificationResult r = verifier.verifyAfter(hs, Sha256Digest.parse(hh));
        assertThat(r.ok()).as("iteration " + i + ": " + r).isTrue();
      }
    } finally {
      stop.set(true);
      t.join();
    }
    assertThat(lockdown.isLockedDown()).isFalse();
    assertThat(incidentFile()).doesNotExist();
  }

  @Test
  @Timeout(240)
  void aDeletedTailIsReportedEvenWhileTheHeadKeepsMoving() throws Exception {
    appendEvents(N);
    tamper("DELETE FROM audit_events WHERE seq = " + N);
    var stop = new java.util.concurrent.atomic.AtomicBoolean();
    var failure = new java.util.concurrent.atomic.AtomicReference<Throwable>();
    Thread mover =
        Thread.ofPlatform()
            .start(
                () -> {
                  try (Connection c = runtime().writeDataSource().getConnection();
                      Statement st = c.createStatement()) {
                    while (!stop.get()) {
                      st.executeUpdate("UPDATE audit_chain_head SET seq = seq + 1 WHERE id = 1");
                    }
                  } catch (Throwable e) {
                    failure.set(e);
                  }
                });
    try {
      for (int i = 0; i < 20; i++) {
        VerificationResult r = verifier.verifyFull();
        assertThat(r.ok()).as("run " + i).isFalse();
        assertThat(r.kind()).as("run " + i).isEqualTo("HEAD_MISMATCH");
      }
    } finally {
      stop.set(true);
      mover.join();
    }
    assertThat(failure.get()).isNull();
    assertThat(lockdown.isLockedDown()).isTrue();
  }

  // ---- helpers ----

  private static final String INSERT =
      "INSERT INTO audit_events (seq, event_id, event_type, recorded_at, observed_at, key_id, payload,"
          + " payload_digest, prev_hash, hash) VALUES (?,?,?,?,?,?,?,?,?,?)";

  private static void bind(PreparedStatement ps, AuditHeader h, byte[] payload, Sha256Digest hash)
      throws Exception {
    ps.setLong(1, h.seq());
    ps.setString(2, h.eventId().value());
    ps.setString(3, h.eventType());
    ps.setLong(4, h.recordedAt());
    ps.setLong(5, h.observedAt());
    ps.setString(6, h.keyId().value());
    ps.setBytes(7, payload);
    ps.setString(8, h.payloadDigest().toString());
    ps.setString(9, h.prevHash().toString());
    ps.setString(10, hash.toString());
  }

  private byte[] payloadOf(long seq) throws Exception {
    try (Connection c = runtime().readDataSource().getConnection();
        PreparedStatement ps = c.prepareStatement("SELECT payload FROM audit_events WHERE seq = ?")) {
      ps.setLong(1, seq);
      try (ResultSet rs = ps.executeQuery()) {
        rs.next();
        return rs.getBytes(1);
      }
    }
  }

  /** {hash, key_id} of the record at seq. */
  private String[] recordAt(long seq) throws Exception {
    try (Connection c = runtime().readDataSource().getConnection();
        PreparedStatement ps =
            c.prepareStatement("SELECT hash, key_id FROM audit_events WHERE seq = ?")) {
      ps.setLong(1, seq);
      try (ResultSet rs = ps.executeQuery()) {
        rs.next();
        return new String[] {rs.getString(1), rs.getString(2)};
      }
    }
  }
}
