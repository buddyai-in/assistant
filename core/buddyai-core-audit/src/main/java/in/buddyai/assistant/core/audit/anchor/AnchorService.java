package in.buddyai.assistant.core.audit.anchor;

import static in.buddyai.assistant.core.audit.db.Tables.AUDIT_ANCHORS;
import static in.buddyai.assistant.core.audit.db.Tables.AUDIT_CHAIN_HEAD;

import in.buddyai.assistant.common.hash.Sha256Digest;
import in.buddyai.assistant.common.id.Ulid;
import in.buddyai.assistant.core.audit.spi.AnchorSigner;
import in.buddyai.assistant.core.audit.spi.AnchorSink;
import in.buddyai.assistant.core.storage.Durability;
import in.buddyai.assistant.core.storage.StorageRuntime;
import in.buddyai.assistant.core.storage.WriterQueue;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.jooq.DSLContext;
import org.jooq.Record2;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;

/**
 * Signs the chain head and hands the anchor to a sink away from the database (ADR-007 section 4).
 *
 * <p>An anchor is made after {@value #DEFAULT_APPEND_THRESHOLD} appends, or {@code maxAge} (10
 * minutes) after the first unanchored append was seen, whichever comes first, and once at clean
 * shutdown ({@link #close()}). Never without a new append. {@link #tick()} evaluates the schedule;
 * callers invoke it after appends, and {@link #start} runs it on a timer. The anchor is stored in
 * {@code audit_anchors} (append-only) in its own unit, then published; a sink failure is logged and
 * retried on the next tick from the stored copy.
 *
 * <p>The signer holds the private key; this class never sees it.
 */
public final class AnchorService implements AutoCloseable {

  public static final int DEFAULT_APPEND_THRESHOLD = 100;
  public static final Duration DEFAULT_MAX_AGE = Duration.ofMinutes(10);

  private static final System.Logger LOG = System.getLogger(AnchorService.class.getName());

  private final StorageRuntime runtime;
  private final WriterQueue queue;
  private final Ulid installId;
  private final Ulid signerKeyId;
  private final AnchorSigner signer;
  private final AnchorSink sink;
  private final InstantSource clock;
  private final int appendThreshold;
  private final Duration maxAge;
  private final SQLDialect dialect;

  private final Object tickLock = new Object();
  private volatile Instant firstPendingAt;
  private volatile boolean sinkCheckNeeded = true;
  private boolean closed; // guarded by this
  private ScheduledExecutorService scheduler;

  public AnchorService(
      StorageRuntime runtime,
      WriterQueue queue,
      Ulid installId,
      AnchorSigner signer,
      AnchorSink sink,
      InstantSource clock) {
    this(runtime, queue, installId, signer, sink, clock, DEFAULT_APPEND_THRESHOLD, DEFAULT_MAX_AGE);
  }

  public AnchorService(
      StorageRuntime runtime,
      WriterQueue queue,
      Ulid installId,
      AnchorSigner signer,
      AnchorSink sink,
      InstantSource clock,
      int appendThreshold,
      Duration maxAge) {
    this.runtime = Objects.requireNonNull(runtime, "runtime");
    this.queue = Objects.requireNonNull(queue, "queue");
    this.installId = Objects.requireNonNull(installId, "installId");
    this.signer = Objects.requireNonNull(signer, "signer");
    this.signerKeyId = Ulid.parse(signer.keyId());
    this.sink = Objects.requireNonNull(sink, "sink");
    this.clock = Objects.requireNonNull(clock, "clock");
    if (appendThreshold < 1 || maxAge.isZero() || maxAge.isNegative()) {
      throw new IllegalArgumentException("appendThreshold must be >= 1 and maxAge positive");
    }
    this.appendThreshold = appendThreshold;
    this.maxAge = maxAge;
    this.dialect =
        runtime.engine() == StorageRuntime.Engine.SQLITE ? SQLDialect.SQLITE : SQLDialect.POSTGRES;
  }

  /** Runs {@link #tick()} every {@code interval} on a daemon thread until {@link #close()}. */
  public synchronized void start(Duration interval) {
    if (closed || scheduler != null) {
      throw new IllegalStateException("already started or closed");
    }
    scheduler =
        Executors.newSingleThreadScheduledExecutor(
            r -> {
              Thread t = new Thread(r, "buddyai-anchor");
              t.setDaemon(true);
              return t;
            });
    scheduler.scheduleWithFixedDelay(
        () -> {
          try {
            tick();
          } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING, "anchor tick failed: " + e.getClass().getSimpleName());
          }
        },
        interval.toMillis(),
        interval.toMillis(),
        TimeUnit.MILLISECONDS);
  }

  /**
   * Evaluates the schedule and anchors if it is due. Also republishes a stored anchor the sink is
   * missing. Returns the anchor made, if any.
   */
  public Optional<SignedAnchor> tick() {
    synchronized (tickLock) {
      return tickLocked();
    }
  }

  private Optional<SignedAnchor> tickLocked() {
    retryPublish();
    long headSeq;
    long lastAnchor;
    try (Connection c = runtime.readDataSource().getConnection()) {
      DSLContext dsl = DSL.using(c, dialect);
      headSeq = headSeq(dsl);
      lastAnchor = latestAnchorSeq(dsl);
    } catch (SQLException e) {
      throw new IllegalStateException("could not read the chain head", e);
    }
    if (headSeq - lastAnchor <= 0) {
      firstPendingAt = null;
      return Optional.empty();
    }
    Instant now = clock.instant();
    Instant first = firstPendingAt;
    if (first == null || now.isBefore(first)) {
      first = now; // first sighting, or the clock went backwards: restart the timer
      firstPendingAt = first;
    }
    boolean due =
        headSeq - lastAnchor >= appendThreshold || !now.isBefore(first.plus(maxAge));
    return due ? anchorNow() : Optional.empty();
  }

  /**
   * Anchors the current head unless it is already anchored (or the chain is empty). Signing happens
   * inside the unit of work, so a signing failure writes nothing.
   */
  public Optional<SignedAnchor> anchorNow() {
    SignedAnchor anchor = store();
    if (anchor == null) {
      return Optional.empty();
    }
    publish(anchor);
    return Optional.of(anchor);
  }

  /** Stores the anchor in its own unit (the writer queue serialises it); null if nothing to do. */
  private SignedAnchor store() {
    SignedAnchor anchor = queue.submit(Durability.FULL, tx -> {
      DSLContext dsl = DSL.using(tx.connection(), dialect);
      Record2<Long, String> head =
          dsl.select(AUDIT_CHAIN_HEAD.SEQ, AUDIT_CHAIN_HEAD.HASH)
              .from(AUDIT_CHAIN_HEAD)
              .where(AUDIT_CHAIN_HEAD.ID.eq(1))
              .fetchOne();
      if (head == null || head.value1() < 1 || head.value1() <= latestAnchorSeq(dsl)) {
        return null;
      }
      AnchorStatement statement =
          new AnchorStatement(
              installId,
              head.value1(),
              Sha256Digest.parse(head.value2()),
              clock.instant().toEpochMilli(),
              signerKeyId);
      byte[] bytes = statement.bytes();
      SignedAnchor signed = new SignedAnchor(bytes, signer.sign(bytes));
      dsl.insertInto(AUDIT_ANCHORS)
          .set(AUDIT_ANCHORS.SEQ, statement.seq())
          .set(AUDIT_ANCHORS.INSTALL_ID, installId.value())
          .set(AUDIT_ANCHORS.HASH, statement.hash().toString())
          .set(AUDIT_ANCHORS.RECORDED_AT, statement.recordedAt())
          .set(AUDIT_ANCHORS.SIGNER_KEY_ID, signerKeyId.value())
          .set(AUDIT_ANCHORS.STATEMENT, bytes)
          .set(AUDIT_ANCHORS.SIGNATURE, signed.signature())
          .execute();
      return signed;
    });
    firstPendingAt = null;
    return anchor;
  }

  /** Stops the timer and makes the final anchor if appends are pending. Idempotent; never throws. */
  @Override
  public void close() {
    ScheduledExecutorService s;
    synchronized (this) {
      if (closed) {
        return;
      }
      closed = true;
      s = scheduler;
      scheduler = null;
    }
    if (s != null) {
      s.shutdown();
      try {
        if (!s.awaitTermination(5, TimeUnit.SECONDS)) {
          s.shutdownNow();
        }
      } catch (InterruptedException e) {
        s.shutdownNow();
        Thread.currentThread().interrupt();
      }
    }
    try {
      SignedAnchor last = store();
      if (last != null) {
        publishBounded(last);
      }
    } catch (RuntimeException e) {
      LOG.log(System.Logger.Level.WARNING, "shutdown anchor failed: " + e.getClass().getSimpleName());
    }
  }

  /** Publishes on a helper thread and gives up after 5 seconds, so a hung sink cannot block close. */
  private void publishBounded(SignedAnchor anchor) {
    Thread t = new Thread(() -> publish(anchor), "buddyai-anchor-close");
    t.setDaemon(true);
    t.start();
    try {
      t.join(5000);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  private void publish(SignedAnchor anchor) {
    try {
      sink.publish(anchor);
      sinkCheckNeeded = false;
    } catch (RuntimeException e) {
      sinkCheckNeeded = true;
      LOG.log(System.Logger.Level.WARNING, "anchor publish failed: " + e.getClass().getSimpleName());
    }
  }

  /** If the sink is behind the stored anchors, republishes the latest stored one. */
  private void retryPublish() {
    if (!sinkCheckNeeded) {
      return;
    }
    try (Connection c = runtime.readDataSource().getConnection()) {
      DSLContext dsl = DSL.using(c, dialect);
      var row =
          dsl.select(AUDIT_ANCHORS.STATEMENT, AUDIT_ANCHORS.SIGNATURE)
              .from(AUDIT_ANCHORS)
              .orderBy(AUDIT_ANCHORS.SEQ.desc())
              .limit(1)
              .fetchOne();
      if (row == null) {
        sinkCheckNeeded = false;
        return;
      }
      SignedAnchor stored = new SignedAnchor(row.value1(), row.value2());
      long sinkSeq = sink.latest().map(a -> a.parsed().seq()).orElse(0L);
      if (sinkSeq < stored.parsed().seq()) {
        publish(stored);
      } else {
        sinkCheckNeeded = false;
      }
    } catch (SQLException | RuntimeException e) {
      LOG.log(System.Logger.Level.WARNING, "anchor sink check failed: " + e.getClass().getSimpleName());
    }
  }

  private static long headSeq(DSLContext dsl) {
    Long seq = dsl.select(AUDIT_CHAIN_HEAD.SEQ).from(AUDIT_CHAIN_HEAD).where(AUDIT_CHAIN_HEAD.ID.eq(1))
        .fetchOne(AUDIT_CHAIN_HEAD.SEQ);
    return seq == null ? 0 : seq;
  }

  private static long latestAnchorSeq(DSLContext dsl) {
    Long seq = dsl.select(DSL.max(AUDIT_ANCHORS.SEQ)).from(AUDIT_ANCHORS).fetchOne(0, Long.class);
    return seq == null ? 0 : seq;
  }
}
