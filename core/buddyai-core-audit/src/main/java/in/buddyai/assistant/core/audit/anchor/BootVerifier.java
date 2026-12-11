package in.buddyai.assistant.core.audit.anchor;

import in.buddyai.assistant.core.audit.chain.ChainVerifier;
import in.buddyai.assistant.core.audit.chain.VerificationResult;
import in.buddyai.assistant.core.storage.LockdownSwitch;
import in.buddyai.assistant.core.storage.WriterQueue;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/**
 * Boot-time verification, run before the writer queue accepts appends (CP-P1-31 review contract).
 *
 * <p>Steps: check the newest anchor ({@link AnchorVerifier}); if it verified, verify the chain after
 * the anchored record (tail), otherwise verify the whole chain. Outcomes:
 *
 * <ul>
 *   <li>{@code VERIFIED}: writes may open.
 *   <li>{@code FAILED}: a step returned {@code ok=false}/{@code FAILED}. Lockdown and incident were
 *       already done by the verifier. Never retried.
 *   <li>{@code INCONCLUSIVE}: a step threw (the chain verifier's pass limit, a database read error).
 *       The step is retried up to {@code maxAttempts} times with doubling, capped backoff; if it
 *       still does not conclude the boot fails closed: writes stay closed, no lockdown, no incident.
 * </ul>
 *
 * <p>An exception thrown while the {@link LockdownSwitch} is already set (a verifier locked down and
 * then failed to record the incident) is {@code FAILED}, not retried.
 *
 * <p>Only an exception is retried; a returned failure is never swallowed or retried. An unavailable
 * or empty anchor sink does not stop boot, the chain is then verified in full; the caller decides
 * whether to alert on {@code outcome.anchor().status()}.
 *
 * <p>Scope of {@code VERIFIED}: after a verified anchor only the records after {@code anchorSeq} were
 * checked. Records up to the anchor are covered by the anchor hash alone, not re-hashed. The caller
 * (CP-P1-34) must therefore start the background full chain verify at boot; {@code VERIFIED} here is
 * not a statement about the older history.
 */
public final class BootVerifier {

  public static final int DEFAULT_MAX_ATTEMPTS = 5;
  private static final System.Logger LOG = System.getLogger(BootVerifier.class.getName());

  public enum Status {
    VERIFIED,
    FAILED,
    INCONCLUSIVE
  }

  @FunctionalInterface
  public interface AnchorStep {
    AnchorVerification run();
  }

  @FunctionalInterface
  public interface ChainStep {
    VerificationResult run(AnchorVerification anchor);
  }

  @FunctionalInterface
  public interface Sleeper {
    void sleep(Duration d) throws InterruptedException;
  }

  /** {@code anchor} and {@code chain} are the last results seen (null if that step never returned). */
  public record Outcome(
      Status status,
      @Nullable AnchorVerification anchor,
      @Nullable VerificationResult chain,
      int attempts,
      @Nullable String error) {}

  /** The outcome and, only when it is {@code VERIFIED}, the opened writer queue. */
  public record Booted(Outcome outcome, Optional<WriterQueue> queue) {}

  private final AnchorStep anchorStep;
  private final ChainStep chainStep;
  private final int maxAttempts;
  private final Duration initialBackoff;
  private final Duration maxBackoff;
  private final Sleeper sleeper;
  private final LockdownSwitch lockdown;

  BootVerifier(
      AnchorStep anchorStep,
      ChainStep chainStep,
      int maxAttempts,
      Duration initialBackoff,
      Duration maxBackoff,
      Sleeper sleeper,
      LockdownSwitch lockdown) {
    if (maxAttempts < 1) {
      throw new IllegalArgumentException("maxAttempts must be >= 1");
    }
    this.anchorStep = Objects.requireNonNull(anchorStep, "anchorStep");
    this.chainStep = Objects.requireNonNull(chainStep, "chainStep");
    this.maxAttempts = maxAttempts;
    this.initialBackoff = Objects.requireNonNull(initialBackoff, "initialBackoff");
    this.maxBackoff = Objects.requireNonNull(maxBackoff, "maxBackoff");
    this.sleeper = Objects.requireNonNull(sleeper, "sleeper");
    this.lockdown = Objects.requireNonNull(lockdown, "lockdown");
  }

  public static BootVerifier of(
      ChainVerifier chain, AnchorVerifier anchors, LockdownSwitch lockdown) {
    Objects.requireNonNull(lockdown, "lockdown");
    return new BootVerifier(
        anchors::verify,
        a ->
            a.status() == AnchorVerification.Status.VERIFIED
                ? chain.verifyAfter(a.anchorSeq(), a.anchorHash())
                : chain.verifyFull(),
        DEFAULT_MAX_ATTEMPTS,
        Duration.ofSeconds(1),
        Duration.ofSeconds(30),
        d -> Thread.sleep(d),
        lockdown);
  }

  /**
   * Verifies, then opens the writer queue through {@code opener} only if the result is
   * {@code VERIFIED}. In every other case {@code opener} is never called.
   */
  public Booted boot(Supplier<WriterQueue> opener) {
    Objects.requireNonNull(opener, "opener");
    Outcome o = verify();
    return new Booted(o, o.status() == Status.VERIFIED ? Optional.ofNullable(opener.get()) : Optional.empty());
  }

  public Outcome verify() {
    AnchorVerification anchor = null;
    VerificationResult chain = null;
    String error = null;
    Duration backoff = initialBackoff;
    for (int attempt = 1; attempt <= maxAttempts; attempt++) {
      try {
        anchor = anchorStep.run();
        if (anchor.failed()) {
          return new Outcome(Status.FAILED, anchor, null, attempt, null);
        }
        chain = chainStep.run(anchor);
        if (!chain.ok()) {
          return new Outcome(Status.FAILED, anchor, chain, attempt, null);
        }
        return new Outcome(Status.VERIFIED, anchor, chain, attempt, null);
      } catch (RuntimeException e) {
        // Inconclusive (pass limit, database read error): not tampering. Retry, then fail closed.
        error = String.valueOf(e.getMessage());
        if (lockdown.isLockedDown()) {
          // A verifier already set lockdown and then failed (for example the incident write threw).
          // That is a failure, not an inconclusive read; a retry would only write duplicate incidents.
          LOG.log(System.Logger.Level.ERROR,
              "boot verification failed while locked down (attempt " + attempt + "): " + error);
          return new Outcome(Status.FAILED, anchor, chain, attempt, error);
        }
        LOG.log(System.Logger.Level.WARNING,
            "boot verification inconclusive (attempt " + attempt + " of " + maxAttempts + "): " + error);
      }
      if (attempt < maxAttempts) {
        try {
          sleeper.sleep(backoff);
        } catch (InterruptedException ie) {
          Thread.currentThread().interrupt();
          return new Outcome(Status.INCONCLUSIVE, anchor, chain, attempt, "interrupted while waiting to retry: " + error);
        }
        backoff = backoff.multipliedBy(2).compareTo(maxBackoff) > 0 ? maxBackoff : backoff.multipliedBy(2);
      }
    }
    LOG.log(System.Logger.Level.ERROR,
        "boot verification did not conclude after " + maxAttempts + " attempts; refusing to open for writes");
    return new Outcome(Status.INCONCLUSIVE, anchor, chain, maxAttempts, error);
  }
}
