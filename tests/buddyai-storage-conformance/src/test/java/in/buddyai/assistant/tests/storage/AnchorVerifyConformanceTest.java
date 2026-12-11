package in.buddyai.assistant.tests.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import in.buddyai.assistant.common.hash.Sha256Digest;
import in.buddyai.assistant.common.id.Ulid;
import in.buddyai.assistant.common.json.CanonicalJson;
import in.buddyai.assistant.core.audit.anchor.AnchorService;
import in.buddyai.assistant.core.audit.anchor.AnchorStatement;
import in.buddyai.assistant.core.audit.anchor.AnchorVerification;
import in.buddyai.assistant.core.audit.anchor.AnchorVerifier;
import in.buddyai.assistant.core.audit.anchor.BootVerifier;
import in.buddyai.assistant.core.audit.anchor.DirectoryAnchorSink;
import in.buddyai.assistant.core.audit.anchor.SignedAnchor;
import in.buddyai.assistant.core.audit.api.AuditEntry;
import in.buddyai.assistant.core.audit.api.AuditEventType;
import in.buddyai.assistant.core.audit.api.SubjectRef;
import in.buddyai.assistant.core.audit.chain.ChainAuditLog;
import in.buddyai.assistant.core.audit.chain.ChainVerifier;
import in.buddyai.assistant.core.audit.chain.IncidentLog;
import in.buddyai.assistant.core.storage.LockdownSwitch;
import in.buddyai.assistant.core.storage.StorageLockedDownException;
import in.buddyai.assistant.core.storage.StorageRuntime;
import in.buddyai.assistant.core.storage.WriterQueue;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * CP-P1-33: the anchor verifier on both engines. Tamper cases simulate an attacker with file
 * access: append-only triggers are dropped, then history is edited or an old copy is restored.
 */
@Timeout(300)
abstract class AnchorVerifyConformanceTest {

  abstract StorageRuntime runtime();

  /** Test-only: removes the append-only protections, as an attacker with the file would. */
  abstract void dropAppendOnlyProtections(Connection c) throws Exception;

  final InMemoryKekProvider kek = new InMemoryKekProvider("test-kek-1");
  final LockdownSwitch lockdown = new LockdownSwitch();
  final InstantSource clock = InstantSource.fixed(Instant.parse("2026-12-10T10:00:00Z"));
  final SecureRandom random = new SecureRandom();
  final TestAnchorSigner signer = new TestAnchorSigner();
  final Ulid installId = Ulid.next(InstantSource.system(), new Random());
  Path scratch;
  Path sinkRoot;
  WriterQueue queue;
  ChainAuditLog log;
  DirectoryAnchorSink sink;
  AnchorService service;
  AnchorVerifier verifier;
  IncidentLog incidents;

  /** Called by the subclass at the end of its setUp. */
  void openAll() throws Exception {
    scratch = Files.createTempDirectory("buddyai-anchorverify-");
    sinkRoot = Files.createDirectory(scratch.resolve("usb"));
    DirectoryAnchorSink.provision(sinkRoot, installId);
    incidents = new IncidentLog(incidentFile(), clock, random);
    queue = WriterQueue.open(runtime(), lockdown);
    log = new ChainAuditLog(runtime(), queue, lockdown, kek, random, clock);
    sink = new DirectoryAnchorSink(sinkRoot, installId);
    service = new AnchorService(runtime(), queue, installId, signer, sink, clock);
    verifier = newVerifier(sink);
  }

  AnchorVerifier newVerifier(DirectoryAnchorSink s) {
    return new AnchorVerifier(
        runtime(), lockdown, incidents, installId, signer.publicKey(),
        Ulid.parse(signer.keyId()), s);
  }

  void closeQueue() {
    if (queue != null) {
      queue.close();
    }
  }

  @AfterEach
  void deleteScratch() throws Exception {
    if (scratch != null) {
      try (Stream<Path> s = Files.walk(scratch)) {
        s.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  Path incidentFile() {
    return scratch.resolve("integrity").resolve("incidents.jsonl");
  }

  static String anchorFile(long seq) {
    return String.format("anchor-%020d.json", seq);
  }

  void appendEvents(int n) {
    for (int i = 1; i <= n; i++) {
      log.append(
          new AuditEntry(
              AuditEventType.FACT_WRITTEN,
              SubjectRef.owner(),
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

  String hashAt(long seq) throws Exception {
    try (Connection c = runtime().readDataSource().getConnection();
        Statement st = c.createStatement();
        ResultSet rs = st.executeQuery("SELECT hash FROM audit_events WHERE seq = " + seq)) {
      rs.next();
      return rs.getString(1);
    }
  }

  /** Puts the database back to the state it had at {@code seq}, head row included. */
  void restoreTo(long seq) throws Exception {
    tamper(
        "DELETE FROM audit_events WHERE seq > " + seq,
        "UPDATE audit_chain_head SET seq = " + seq + ", hash = '" + hashAt(seq) + "' WHERE id = 1");
  }

  /** Anchors the head now, as the second device would hold it. */
  SignedAnchor anchorNow() {
    return service.anchorNow().orElseThrow();
  }

  void publishStatement(long seq, Ulid install, Ulid keyId, Sha256Digest hash, TestAnchorSigner by) {
    AnchorStatement st = new AnchorStatement(install, seq, hash, 1L, keyId);
    byte[] bytes = st.bytes();
    sink.publish(new SignedAnchor(bytes, by.sign(bytes)));
  }

  AnchorVerification expectFailure(String kind) throws Exception {
    AnchorVerification r = verifier.verify();
    assertThat(r.status()).isEqualTo(AnchorVerification.Status.FAILED);
    assertThat(r.kind()).isEqualTo(kind);
    assertThat(lockdown.isLockedDown()).isTrue();
    assertThatThrownBy(() -> appendEvents(1)).isInstanceOf(StorageLockedDownException.class);
    List<String> lines = Files.readAllLines(incidentFile());
    assertThat(lines).hasSize(1);
    var line = CanonicalJson.of(lines.get(0)).toTree();
    assertThat(line.get("kind").asString()).isEqualTo(kind);
    assertThat(line.get("incidentId").asString()).isEqualTo(r.incidentId());
    return r;
  }

  void expectNoSideEffects() {
    assertThat(lockdown.isLockedDown()).isFalse();
    assertThat(Files.exists(incidentFile())).isFalse();
  }

  @Test
  void aMatchingAnchorVerifies() throws Exception {
    appendEvents(5);
    SignedAnchor a = anchorNow();
    AnchorVerification r = verifier.verify();
    assertThat(r.status()).isEqualTo(AnchorVerification.Status.VERIFIED);
    assertThat(r.anchorSeq()).isEqualTo(5L);
    assertThat(r.anchorHash()).isEqualTo(a.parsed().hash());
    expectNoSideEffects();
  }

  @Test
  void aHeadBeyondTheAnchorStillVerifies() throws Exception {
    appendEvents(3);
    anchorNow();
    appendEvents(4);
    assertThat(verifier.verify().status()).isEqualTo(AnchorVerification.Status.VERIFIED);
    expectNoSideEffects();
  }

  @Test
  void theLatestAnchorIsTheOneChecked() throws Exception {
    appendEvents(3);
    anchorNow();
    appendEvents(2);
    anchorNow();
    assertThat(verifier.verify().anchorSeq()).isEqualTo(5L);
  }

  @Test
  void anEmptySinkIsNoAnchorNotAFailure() throws Exception {
    appendEvents(3);
    assertThat(verifier.verify().status()).isEqualTo(AnchorVerification.Status.NO_ANCHOR);
    expectNoSideEffects();
  }

  @Test
  void truncatingTheLastFiveEventsIsRollback() throws Exception {
    appendEvents(10);
    anchorNow();
    restoreTo(5); // events and head row both cut: the chain itself is consistent
    expectFailure("ANCHOR_ROLLBACK");
  }

  @Test
  void truncatingEventsLeavingTheHeadRowIsStillRollback() throws Exception {
    appendEvents(10);
    anchorNow();
    tamper("DELETE FROM audit_events WHERE seq > 5");
    expectFailure("ANCHOR_ROLLBACK");
  }

  @Test
  void restoringAnOlderDatabaseCopyIsRollback() throws Exception {
    appendEvents(3);
    String atCopy = hashAt(3);
    appendEvents(6);
    anchorNow(); // anchored at seq 9
    restoreTo(3);
    assertThat(hashAt(3)).isEqualTo(atCopy);
    AnchorVerification r = expectFailure("ANCHOR_ROLLBACK");
    assertThat(r.anchorSeq()).isEqualTo(9L);
    assertThat(r.firstBadSeq()).isEqualTo(4L);
  }

  @Test
  void anEditedHashAtTheAnchorSeqIsMismatch() throws Exception {
    appendEvents(6);
    anchorNow();
    tamper("UPDATE audit_events SET hash = 'sha256:" + "d".repeat(64) + "' WHERE seq = 6");
    AnchorVerification r = expectFailure("ANCHOR_MISMATCH");
    assertThat(r.firstBadSeq()).isEqualTo(6L);
  }

  @Test
  void aHistoryRewrittenAfterRestoreIsMismatch() throws Exception {
    appendEvents(4);
    anchorNow();
    restoreTo(2);
    appendEvents(5); // a different history now reaches past seq 4
    expectFailure("ANCHOR_MISMATCH");
  }

  @Test
  void aMissingRecordAtTheAnchorSeqWithALaterHeadIsMismatch() throws Exception {
    appendEvents(6);
    // anchor at 3, then the record at 3 vanishes while 4..6 remain
    appendOnlyAnchorAt3();
    tamper("DELETE FROM audit_events WHERE seq = 3");
    expectFailure("ANCHOR_MISMATCH");
  }

  private void appendOnlyAnchorAt3() throws Exception {
    publishStatement(
        3, installId, Ulid.parse(signer.keyId()), Sha256Digest.parse(hashAt(3)), signer);
  }

  @Test
  void anAnchorSignedByTheWrongKeyIsForged() throws Exception {
    appendEvents(3);
    publishStatement(
        3, installId, Ulid.parse(signer.keyId()), Sha256Digest.parse(hashAt(3)), new TestAnchorSigner());
    expectFailure("ANCHOR_FORGED");
  }

  @Test
  void aForeignInstallIdIsForgedEvenWithAValidSignature() throws Exception {
    appendEvents(3);
    Ulid other = Ulid.next(InstantSource.system(), new Random());
    publishStatement(3, other, Ulid.parse(signer.keyId()), Sha256Digest.parse(hashAt(3)), signer);
    expectFailure("ANCHOR_FORGED");
  }

  @Test
  void aSignerKeyIdThatIsNotThePinnedOneIsForged() throws Exception {
    appendEvents(3);
    Ulid other = Ulid.next(InstantSource.system(), new Random());
    publishStatement(3, installId, other, Sha256Digest.parse(hashAt(3)), signer);
    expectFailure("ANCHOR_FORGED");
  }

  @Test
  void aForgedLatestAnchorIsNotSkippedForAnOlderValidOne() throws Exception {
    appendEvents(3);
    anchorNow();
    appendEvents(2);
    publishStatement(
        5, installId, Ulid.parse(signer.keyId()), Sha256Digest.parse(hashAt(5)), new TestAnchorSigner());
    expectFailure("ANCHOR_FORGED");
  }

  @Test
  void anUnreadableNewestAnchorOverARollbackIsForgedNotVerified() throws Exception {
    appendEvents(3);
    anchorNow(); // seq 3
    appendEvents(5);
    anchorNow(); // seq 8
    restoreTo(5);
    Files.writeString(
        sinkRoot.resolve(installId.value()).resolve(anchorFile(8)), "garbage");
    expectFailure("ANCHOR_FORGED");
  }

  @Test
  void aNewestAnchorWhoseNameAndSeqDisagreeIsForged() throws Exception {
    appendEvents(3);
    anchorNow(); // seq 3
    Path d = sinkRoot.resolve(installId.value());
    Files.copy(d.resolve(anchorFile(3)), d.resolve(anchorFile(9)));
    expectFailure("ANCHOR_FORGED");
  }

  @Test
  void bootOnAnUnreadableNewestAnchorFailsOnceWithoutRetry() throws Exception {
    appendEvents(3);
    anchorNow();
    Files.writeString(
        sinkRoot.resolve(installId.value()).resolve(anchorFile(3)), "garbage");
    var opened = new java.util.concurrent.atomic.AtomicInteger();
    BootVerifier.Booted b =
        BootVerifier.of(new ChainVerifier(runtime(), lockdown, incidents), verifier, lockdown)
            .boot(() -> { opened.incrementAndGet(); return null; });
    assertThat(b.outcome().status()).isEqualTo(BootVerifier.Status.FAILED);
    assertThat(b.outcome().attempts()).isEqualTo(1);
    assertThat(opened).hasValue(0);
    assertThat(Files.readAllLines(incidentFile())).hasSize(1);
  }

  @Test
  void aForgedAnchorIsReportedBeforeAnyChainComparison() throws Exception {
    // Forged and also inconsistent with the chain: forged wins, the statement cannot be trusted.
    appendEvents(2);
    publishStatement(
        9, installId, Ulid.parse(signer.keyId()), Sha256Digest.parse("sha256:" + "e".repeat(64)),
        new TestAnchorSigner());
    AnchorVerification r = expectFailure("ANCHOR_FORGED");
    assertThat(r.firstBadSeq()).isNull();
  }

  @Test
  void aMissingSinkRootIsUnavailableAndNothingIsCreated() throws Exception {
    appendEvents(3);
    anchorNow();
    Path gone = scratch.resolve("unmounted").resolve("usb");
    AnchorVerification r = newVerifier(new DirectoryAnchorSink(gone, installId)).verify();
    assertThat(r.status()).isEqualTo(AnchorVerification.Status.SINK_UNAVAILABLE);
    assertThat(Files.exists(scratch.resolve("unmounted"))).isFalse();
    expectNoSideEffects();
  }

  @Test
  void anUnavailableSinkDoesNotHideARollbackOnceItIsBack() throws Exception {
    appendEvents(6);
    anchorNow();
    restoreTo(2);
    Path gone = scratch.resolve("later");
    DirectoryAnchorSink late = new DirectoryAnchorSink(gone, installId);
    assertThat(newVerifier(late).verify().status())
        .isEqualTo(AnchorVerification.Status.SINK_UNAVAILABLE);
    Files.createDirectory(gone); // an empty mount point: still not a provisioned sink
    assertThat(newVerifier(late).verify().status())
        .isEqualTo(AnchorVerification.Status.SINK_UNAVAILABLE);
    DirectoryAnchorSink.provision(gone, installId); // provisioned, nothing published yet
    assertThat(newVerifier(late).verify().status()).isEqualTo(AnchorVerification.Status.NO_ANCHOR);
    expectFailure("ANCHOR_ROLLBACK"); // the real sink still catches it
  }

  @Test
  void aDatabaseReadErrorIsInconclusiveNotAFailure() throws Exception {
    appendEvents(2);
    anchorNow();
    StorageRuntime broken =
        new StorageRuntime() {
          @Override
          public Engine engine() {
            return runtime().engine();
          }

          @Override
          public DataSource writeDataSource() {
            return runtime().writeDataSource();
          }

          @Override
          public DataSource readDataSource() {
            return new BrokenDataSource();
          }

          @Override
          public void close() {}
        };
    AnchorVerifier v =
        new AnchorVerifier(
            broken, lockdown, incidents, installId, signer.publicKey(),
            Ulid.parse(signer.keyId()), sink);
    assertThatThrownBy(v::verify).isInstanceOf(IllegalStateException.class);
    expectNoSideEffects();
  }

  private static final class BrokenDataSource implements DataSource {
    @Override
    public Connection getConnection() throws SQLException {
      throw new SQLException("disk I/O error");
    }

    @Override
    public Connection getConnection(String u, String p) throws SQLException {
      throw new SQLException("disk I/O error");
    }

    @Override
    public java.io.PrintWriter getLogWriter() {
      return null;
    }

    @Override
    public void setLogWriter(java.io.PrintWriter out) {}

    @Override
    public void setLoginTimeout(int seconds) {}

    @Override
    public int getLoginTimeout() {
      return 0;
    }

    @Override
    public java.util.logging.Logger getParentLogger() {
      return null;
    }

    @Override
    public <T> T unwrap(Class<T> iface) throws SQLException {
      throw new SQLException("not a wrapper");
    }

    @Override
    public boolean isWrapperFor(Class<?> iface) {
      return false;
    }
  }

  // ---- boot verification ----

  private BootVerifier boot() {
    ChainVerifier chain = new ChainVerifier(runtime(), lockdown, incidents);
    return BootVerifier.of(chain, verifier, lockdown);
  }

  @Test
  void bootOpensTheWriterOnlyAfterACleanVerify() throws Exception {
    appendEvents(4);
    anchorNow();
    appendEvents(2);
    var opened = new java.util.concurrent.atomic.AtomicInteger();
    BootVerifier.Booted b =
        boot().boot(
                () -> {
                  opened.incrementAndGet();
                  return queue;
                });
    assertThat(b.outcome().status()).isEqualTo(BootVerifier.Status.VERIFIED);
    assertThat(b.outcome().anchor().status()).isEqualTo(AnchorVerification.Status.VERIFIED);
    assertThat(b.outcome().chain().recordsVerified()).isEqualTo(2L); // tail after the anchor
    assertThat(b.queue()).containsSame(queue);
    assertThat(opened).hasValue(1);
  }

  @Test
  void bootOnATamperedAnchorNeverOpensTheWriter() throws Exception {
    appendEvents(8);
    anchorNow();
    restoreTo(3);
    var opened = new java.util.concurrent.atomic.AtomicInteger();
    BootVerifier.Booted b =
        boot().boot(
                () -> {
                  opened.incrementAndGet();
                  return queue;
                });
    assertThat(b.outcome().status()).isEqualTo(BootVerifier.Status.FAILED);
    assertThat(b.outcome().anchor().kind()).isEqualTo("ANCHOR_ROLLBACK");
    assertThat(b.queue()).isEmpty();
    assertThat(opened).hasValue(0);
    assertThat(lockdown.isLockedDown()).isTrue();
  }

  @Test
  void bootWithAnUnavailableSinkStillVerifiesTheWholeChain() throws Exception {
    appendEvents(4);
    anchorNow();
    AnchorVerifier gone =
        newVerifier(new DirectoryAnchorSink(scratch.resolve("nope"), installId));
    BootVerifier.Outcome o =
        BootVerifier.of(new ChainVerifier(runtime(), lockdown, incidents), gone, lockdown)
            .verify();
    assertThat(o.status()).isEqualTo(BootVerifier.Status.VERIFIED);
    assertThat(o.anchor().status()).isEqualTo(AnchorVerification.Status.SINK_UNAVAILABLE);
    assertThat(o.chain().recordsVerified()).isEqualTo(4L); // full verify, no anchor to start from
    expectNoSideEffects();
  }

  @Test
  void bootOnATamperedChainBehindAValidAnchorFails() throws Exception {
    appendEvents(4);
    anchorNow();
    appendEvents(3);
    tamper("UPDATE audit_events SET recorded_at = 1 WHERE seq = 6");
    BootVerifier.Outcome o = boot().verify();
    assertThat(o.status()).isEqualTo(BootVerifier.Status.FAILED);
    assertThat(o.chain().ok()).isFalse();
    assertThat(o.chain().firstBadSeq()).isEqualTo(6L);
  }
}
