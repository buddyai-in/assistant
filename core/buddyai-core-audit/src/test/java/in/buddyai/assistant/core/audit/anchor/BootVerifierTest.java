package in.buddyai.assistant.core.audit.anchor;

import static org.assertj.core.api.Assertions.assertThat;

import in.buddyai.assistant.common.hash.Sha256Digest;
import in.buddyai.assistant.core.audit.chain.VerificationResult;
import in.buddyai.assistant.core.storage.LockdownSwitch;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

/** The boot-verify caller contract (CP-P1-31 review): inconclusive fails closed and never locks down. */
class BootVerifierTest {

  private static final Sha256Digest H = Sha256Digest.parse("sha256:" + "ab".repeat(32));
  private static final AnchorVerification NO_ANCHOR =
      new AnchorVerification(AnchorVerification.Status.NO_ANCHOR, null, null, null, null, "none", null);
  private static final VerificationResult CLEAN =
      new VerificationResult(true, 3, 3, null, null, null, null);
  private static final VerificationResult TAMPERED =
      new VerificationResult(false, 1, 1, "HASH_MISMATCH", 2L, "bad", "INC1");

  private final LockdownSwitch lockdown = new LockdownSwitch();
  private final List<Duration> sleeps = new ArrayList<>();

  private BootVerifier verifier(
      Supplier<AnchorVerification> anchor, BootVerifier.ChainStep chain, int attempts) {
    return new BootVerifier(
        anchor::get, chain, attempts, Duration.ofMillis(100), Duration.ofMillis(350), sleeps::add, lockdown);
  }

  @Test
  void aCleanRunOpensTheWriterOnce() {
    var opened = new AtomicInteger();
    var booted = verifier(() -> NO_ANCHOR, a -> CLEAN, 3).boot(() -> {
      opened.incrementAndGet();
      return null;
    });
    assertThat(booted.outcome().status()).isEqualTo(BootVerifier.Status.VERIFIED);
    assertThat(booted.outcome().attempts()).isEqualTo(1);
    assertThat(sleeps).isEmpty();
    assertThat(opened).hasValue(1);
  }

  @Test
  void inconclusiveRetriesWithBoundedBackoffThenFailsClosed() {
    var opened = new AtomicInteger();
    var calls = new AtomicInteger();
    BootVerifier v =
        verifier(
            () -> NO_ANCHOR,
            a -> {
              calls.incrementAndGet();
              throw new IllegalStateException("audit chain kept growing; verification not concluded");
            },
            4);
    var booted = v.boot(() -> {
      opened.incrementAndGet();
      return null;
    });
    assertThat(booted.outcome().status()).isEqualTo(BootVerifier.Status.INCONCLUSIVE);
    assertThat(booted.outcome().attempts()).isEqualTo(4);
    assertThat(calls).hasValue(4);
    assertThat(sleeps)
        .containsExactly(Duration.ofMillis(100), Duration.ofMillis(200), Duration.ofMillis(350));
    assertThat(opened).hasValue(0);
    assertThat(booted.queue()).isEmpty();
    assertThat(lockdown.isLockedDown()).isFalse(); // no lockdown, no incident
  }

  @Test
  void aDatabaseReadErrorIsTreatedTheSameWay() {
    var anchorCalls = new AtomicInteger();
    BootVerifier v =
        verifier(
            () -> {
              anchorCalls.incrementAndGet();
              throw new org.jooq.exception.DataAccessException("disk I/O error");
            },
            a -> CLEAN,
            3);
    var o = v.verify();
    assertThat(o.status()).isEqualTo(BootVerifier.Status.INCONCLUSIVE);
    assertThat(anchorCalls).hasValue(3);
    assertThat(o.error()).contains("disk I/O error");
  }

  @Test
  void aTransientFailureThenSuccessOpens() {
    var n = new AtomicInteger();
    BootVerifier v =
        verifier(
            () -> NO_ANCHOR,
            a -> {
              if (n.incrementAndGet() < 3) {
                throw new IllegalStateException("inconclusive");
              }
              return CLEAN;
            },
            5);
    var o = v.verify();
    assertThat(o.status()).isEqualTo(BootVerifier.Status.VERIFIED);
    assertThat(o.attempts()).isEqualTo(3);
  }

  @Test
  void aReturnedFailureIsNeverRetriedAndNeverBecomesInconclusive() {
    var n = new AtomicInteger();
    BootVerifier v =
        verifier(
            () -> NO_ANCHOR,
            a -> {
              n.incrementAndGet();
              return TAMPERED;
            },
            5);
    var opened = new AtomicInteger();
    var booted = v.boot(() -> {
      opened.incrementAndGet();
      return null;
    });
    assertThat(booted.outcome().status()).isEqualTo(BootVerifier.Status.FAILED);
    assertThat(booted.outcome().chain()).isSameAs(TAMPERED);
    assertThat(n).hasValue(1);
    assertThat(sleeps).isEmpty();
    assertThat(opened).hasValue(0);
  }

  @Test
  void anExceptionWhileLockedDownIsFailedAndNeverRetried() {
    var calls = new AtomicInteger();
    BootVerifier v =
        verifier(
            () -> {
              calls.incrementAndGet();
              lockdown.lockdown(); // the verifier set lockdown, then the incident write threw
              throw new IllegalStateException("incident log not writable");
            },
            a -> CLEAN,
            5);
    var opened = new AtomicInteger();
    var booted = v.boot(() -> {
      opened.incrementAndGet();
      return null;
    });
    assertThat(booted.outcome().status()).isEqualTo(BootVerifier.Status.FAILED);
    assertThat(booted.outcome().error()).contains("incident log not writable");
    assertThat(calls).hasValue(1);
    assertThat(sleeps).isEmpty();
    assertThat(opened).hasValue(0);
  }

  @Test
  void aFailedAnchorStopsBeforeTheChainStep() {
    var chainCalls = new AtomicInteger();
    var failed =
        new AnchorVerification(
            AnchorVerification.Status.FAILED, "ANCHOR_FORGED", null, null, null, "x", "INC2");
    var o =
        verifier(() -> failed, a -> {
          chainCalls.incrementAndGet();
          return CLEAN;
        }, 3).verify();
    assertThat(o.status()).isEqualTo(BootVerifier.Status.FAILED);
    assertThat(o.anchor()).isSameAs(failed);
    assertThat(chainCalls).hasValue(0);
  }

  @Test
  void anInterruptDuringBackoffEndsInconclusiveAndKeepsTheFlag() {
    BootVerifier v =
        new BootVerifier(
            () -> NO_ANCHOR,
            a -> {
              throw new IllegalStateException("inconclusive");
            },
            5,
            Duration.ofMillis(1),
            Duration.ofMillis(1),
            d -> {
              throw new InterruptedException();
            },
            lockdown);
    try {
      assertThat(v.verify().status()).isEqualTo(BootVerifier.Status.INCONCLUSIVE);
      assertThat(Thread.currentThread().isInterrupted()).isTrue();
    } finally {
      Thread.interrupted();
    }
  }
}
