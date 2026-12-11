package in.buddyai.assistant.tests.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import in.buddyai.assistant.common.id.Ulid;
import in.buddyai.assistant.common.json.CanonicalJson;
import in.buddyai.assistant.core.audit.anchor.AnchorService;
import in.buddyai.assistant.core.audit.anchor.AnchorStatement;
import in.buddyai.assistant.core.audit.anchor.SignedAnchor;
import in.buddyai.assistant.core.audit.api.AuditEntry;
import in.buddyai.assistant.core.audit.api.AuditEventType;
import in.buddyai.assistant.core.audit.api.AuditReceipt;
import in.buddyai.assistant.core.audit.api.SubjectRef;
import in.buddyai.assistant.core.audit.chain.ChainAuditLog;
import in.buddyai.assistant.core.audit.spi.AnchorSink;
import in.buddyai.assistant.core.storage.LockdownSwitch;
import in.buddyai.assistant.core.storage.StorageRuntime;
import in.buddyai.assistant.core.storage.WriterQueue;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** CP-P1-32: signed chain anchors on both engines (ADR-007 section 4, audit-spec section 4). */
@Timeout(300)
abstract class AnchorServiceTest {

  abstract StorageRuntime runtime();

  /** Called by the subclass at the end of its setUp. */
  void openAll() {
    queue = WriterQueue.open(runtime(), lockdown);
    log = new ChainAuditLog(runtime(), queue, lockdown, kek, new SecureRandom(), clock);
    service = newService(sink, signer);
  }

  /** Called by the subclass at the start of its tearDown. */
  void closeQueue() {
    queue.close();
  }

  /** A clock the test moves by hand. */
  static final class MutableClock implements InstantSource {
    private final AtomicReference<Instant> now =
        new AtomicReference<>(Instant.parse("2026-12-10T10:00:00Z"));

    @Override
    public Instant instant() {
      return now.get();
    }

    void advance(Duration d) {
      now.updateAndGet(i -> i.plus(d));
    }
  }

  /** Records what was published; can be told to fail. */
  static final class RecordingSink implements AnchorSink {
    final List<SignedAnchor> published = new java.util.concurrent.CopyOnWriteArrayList<>();
    volatile boolean failing;

    @Override
    public void publish(SignedAnchor a) {
      if (failing) {
        throw new IllegalStateException("sink down");
      }
      published.add(a);
    }

    @Override
    public Optional<SignedAnchor> latest() {
      return published.isEmpty()
          ? Optional.empty()
          : Optional.of(published.get(published.size() - 1));
    }
  }

  final InMemoryKekProvider kek = new InMemoryKekProvider("test-kek-1");
  final LockdownSwitch lockdown = new LockdownSwitch();
  final MutableClock clock = new MutableClock();
  final RecordingSink sink = new RecordingSink();
  final TestAnchorSigner signer = new TestAnchorSigner();
  final Ulid installId = Ulid.next(InstantSource.system(), new Random());
  WriterQueue queue;
  ChainAuditLog log;
  AnchorService service;

  AnchorService newService(AnchorSink s, TestAnchorSigner sg) {
    return new AnchorService(runtime(), queue, installId, sg, s, clock);
  }

  AuditReceipt appendOne() {
    return log.append(
        new AuditEntry(
            AuditEventType.FACT_WRITTEN,
            SubjectRef.owner(),
            Instant.parse("2026-12-10T09:59:59Z"),
            null,
            CanonicalJson.of("{\"a\":1}"),
            Set.of()));
  }

  AuditReceipt appendMany(int n) {
    AuditReceipt last = null;
    for (int i = 0; i < n; i++) {
      last = appendOne();
    }
    return last;
  }

  long anchorRows() throws Exception {
    try (Connection c = runtime().readDataSource().getConnection();
        Statement st = c.createStatement();
        ResultSet rs = st.executeQuery("SELECT count(*) FROM audit_anchors")) {
      rs.next();
      return rs.getLong(1);
    }
  }

  @Test
  void anchorSignsTheHeadAndVerifiesWithThePublicKey() throws Exception {
    AuditReceipt head = appendMany(3);
    SignedAnchor a = service.anchorNow().orElseThrow();
    AnchorStatement st = a.parsed();
    assertThat(st.seq()).isEqualTo(3);
    assertThat(st.hash()).isEqualTo(head.hash());
    assertThat(st.installId()).isEqualTo(installId);
    assertThat(st.signerKeyId().value()).isEqualTo(signer.keyId());
    assertThat(st.recordedAt()).isEqualTo(clock.instant().toEpochMilli());
    assertThat(a.verify(signer.publicKey())).isTrue();
    assertThat(sink.published).containsExactly(a);
    assertThat(anchorRows()).isEqualTo(1);
  }

  @Test
  void aTamperedOrForeignSignatureIsRejected() throws Exception {
    appendOne();
    SignedAnchor a = service.anchorNow().orElseThrow();
    byte[] badSig = a.signature();
    badSig[0] ^= 1;
    assertThat(new SignedAnchor(a.statement(), badSig).verify(signer.publicKey())).isFalse();
    byte[] badStatement = a.statement();
    badStatement[badStatement.length - 3] ^= 1;
    assertThat(new SignedAnchor(badStatement, a.signature()).verify(signer.publicKey())).isFalse();
    assertThat(a.verify(new TestAnchorSigner().publicKey())).isFalse();
  }

  @Test
  void theStoredCopyEqualsThePublishedAnchor() throws Exception {
    appendOne();
    SignedAnchor a = service.anchorNow().orElseThrow();
    try (Connection c = runtime().readDataSource().getConnection();
        Statement st = c.createStatement();
        ResultSet rs =
            st.executeQuery(
                "SELECT statement, signature, hash, install_id, signer_key_id FROM audit_anchors")) {
      rs.next();
      assertThat(rs.getBytes(1)).isEqualTo(a.statement());
      assertThat(rs.getBytes(2)).isEqualTo(a.signature());
      assertThat(rs.getString(3)).isEqualTo(a.parsed().hash().toString());
      assertThat(rs.getString(4)).isEqualTo(installId.value());
      assertThat(rs.getString(5)).isEqualTo(signer.keyId());
    }
  }

  @Test
  void noAnchorWithoutNewAppends() throws Exception {
    assertThat(service.anchorNow()).isEmpty(); // empty chain
    assertThat(service.tick()).isEmpty();
    appendOne();
    assertThat(service.anchorNow()).isPresent();
    assertThat(service.anchorNow()).isEmpty(); // nothing new
    clock.advance(Duration.ofHours(1));
    assertThat(service.tick()).isEmpty();
    service.close();
    assertThat(anchorRows()).isEqualTo(1);
  }

  @Test
  void firesAfterHundredAppends() throws Exception {
    appendMany(99);
    assertThat(service.tick()).isEmpty();
    appendOne();
    SignedAnchor a = service.tick().orElseThrow();
    assertThat(a.parsed().seq()).isEqualTo(100);
    appendMany(99);
    assertThat(service.tick()).isEmpty();
    appendOne();
    assertThat(service.tick().orElseThrow().parsed().seq()).isEqualTo(200);
  }

  @Test
  void firesTenMinutesAfterTheFirstUnanchoredAppend() throws Exception {
    appendOne();
    assertThat(service.tick()).isEmpty(); // first sighting starts the timer
    clock.advance(Duration.ofMinutes(9).plusSeconds(59));
    assertThat(service.tick()).isEmpty();
    clock.advance(Duration.ofSeconds(1));
    assertThat(service.tick().orElseThrow().parsed().seq()).isEqualTo(1);
    // The timer restarts with the next unanchored append, not from the anchor.
    clock.advance(Duration.ofMinutes(30));
    appendOne();
    assertThat(service.tick()).isEmpty();
    clock.advance(Duration.ofMinutes(10));
    assertThat(service.tick().orElseThrow().parsed().seq()).isEqualTo(2);
  }

  @Test
  void cleanShutdownAnchorsPendingAppends() throws Exception {
    appendMany(5);
    service.close();
    assertThat(sink.published).hasSize(1);
    assertThat(sink.published.get(0).parsed().seq()).isEqualTo(5);
    service.close(); // idempotent
    assertThat(sink.published).hasSize(1);
  }

  @Test
  void aSinkFailureKeepsTheStoredAnchorAndIsRetried() throws Exception {
    appendOne();
    sink.failing = true;
    SignedAnchor a = service.anchorNow().orElseThrow();
    assertThat(anchorRows()).isEqualTo(1);
    assertThat(sink.published).isEmpty();
    sink.failing = false;
    assertThat(service.tick()).isEmpty(); // nothing new to anchor, but the missing publish is retried
    assertThat(sink.published).containsExactly(a);
  }

  @Test
  void aSigningFailureWritesNothing() throws Exception {
    appendOne();
    AnchorService failing =
        newService(
            sink,
            new TestAnchorSigner() {
              @Override
              public byte[] sign(byte[] statement) {
                throw new IllegalStateException("broker down");
              }
            });
    assertThatThrownBy(failing::anchorNow).isInstanceOf(IllegalStateException.class);
    assertThat(anchorRows()).isZero();
    assertThat(sink.published).isEmpty();
  }

  @Test
  void aSecondServiceSeesTheStoredAnchorAndWritesNothing() throws Exception {
    appendOne();
    service.anchorNow();
    AnchorService other = newService(new RecordingSink(), signer);
    assertThat(other.anchorNow()).isEmpty();
    assertThat(anchorRows()).isEqualTo(1);
  }

  @Test
  void aClockThatGoesBackDoesNotDelayTheTenMinuteTrigger() throws Exception {
    appendOne();
    assertThat(service.tick()).isEmpty(); // timer starts
    clock.advance(Duration.ofHours(-1));
    assertThat(service.tick()).isEmpty(); // timer restarts at the earlier time
    clock.advance(Duration.ofMinutes(10));
    assertThat(service.tick().orElseThrow().parsed().seq()).isEqualTo(1);
  }

  @Test
  void aMissingSinkFolderLeavesTheAnchorPendingForRetry() throws Exception {
    java.nio.file.Path root = java.nio.file.Files.createTempDirectory("buddyai-sink-");
    java.nio.file.Path folder = root.resolve("usb");
    AnchorService s =
        newService(new in.buddyai.assistant.core.audit.anchor.DirectoryAnchorSink(folder, installId), signer);
    appendOne();
    SignedAnchor a = s.anchorNow().orElseThrow();
    assertThat(anchorRows()).isEqualTo(1);
    assertThat(java.nio.file.Files.exists(folder)).isFalse();
    java.nio.file.Files.createDirectory(folder); // the disk is mounted
    in.buddyai.assistant.core.audit.anchor.DirectoryAnchorSink.provision(folder, installId);
    assertThat(s.tick()).isEmpty();
    assertThat(new in.buddyai.assistant.core.audit.anchor.DirectoryAnchorSink(folder, installId).latest())
        .contains(a);
  }

  @Test
  void theSchedulerAnchorsInTheBackgroundAndCloseStopsIt() throws Exception {
    appendMany(100);
    service.start(Duration.ofMillis(20));
    long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
    while (sink.published.isEmpty() && System.nanoTime() < deadline) {
      Thread.sleep(10);
    }
    assertThat(sink.published).hasSize(1);
    assertThatThrownBy(() -> service.start(Duration.ofMillis(20)))
        .isInstanceOf(IllegalStateException.class);
    service.close();
    appendMany(100);
    Thread.sleep(200);
    assertThat(sink.published).hasSize(1); // timer is stopped
    assertThatThrownBy(() -> service.start(Duration.ofMillis(20)))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void aHungSinkDoesNotBlockClose() throws Exception {
    java.util.concurrent.CountDownLatch hang = new java.util.concurrent.CountDownLatch(1);
    AnchorSink hung =
        new AnchorSink() {
          @Override
          public void publish(SignedAnchor a) {
            try {
              hang.await();
            } catch (InterruptedException e) {
              Thread.currentThread().interrupt();
            }
          }

          @Override
          public Optional<SignedAnchor> latest() {
            return Optional.empty();
          }
        };
    AnchorService s = newService(hung, signer);
    appendOne();
    Thread t = new Thread(() -> s.anchorNow());
    t.setDaemon(true);
    t.start();
    Thread.sleep(300); // t is now stuck inside publish
    appendOne();
    try {
      org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(Duration.ofSeconds(15), s::close);
      assertThat(anchorRows()).isEqualTo(2); // the final anchor is stored even if it was not published
    } finally {
      hang.countDown();
      t.join(5000);
    }
  }

  @Test
  void aHungSchedulerTickDoesNotBlockCloseAndIsInterrupted() throws Exception {
    java.util.concurrent.CountDownLatch entered = new java.util.concurrent.CountDownLatch(1);
    java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
    java.util.concurrent.atomic.AtomicBoolean interrupted = new java.util.concurrent.atomic.AtomicBoolean();
    AnchorSink hung =
        new AnchorSink() {
          @Override
          public void publish(SignedAnchor a) {
            entered.countDown();
            while (true) { // ignores interrupts (a sink stuck in uninterruptible I/O), but records them
              try {
                release.await();
                return;
              } catch (InterruptedException e) {
                interrupted.set(true);
              }
            }
          }

          @Override
          public Optional<SignedAnchor> latest() {
            return Optional.empty();
          }
        };
    AnchorService s = newService(hung, signer);
    appendMany(100);
    s.start(Duration.ofMillis(20));
    try {
      assertThat(entered.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
      appendOne();
      org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(Duration.ofSeconds(15), s::close);
      assertThat(interrupted.get()).isTrue(); // shutdownNow ran after the bounded wait
      assertThat(anchorRows()).isEqualTo(2);
    } finally {
      release.countDown();
    }
  }
}
