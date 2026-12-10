package in.buddyai.assistant.tests.storage;

import static in.buddyai.assistant.core.memory.db.Tables.WORKING_STATE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import in.buddyai.assistant.common.hash.Sha256;
import in.buddyai.assistant.common.json.CanonicalJson;
import in.buddyai.assistant.core.memory.working.Sweeper;
import in.buddyai.assistant.core.memory.working.WorkingState;
import in.buddyai.assistant.core.memory.working.WorkingState.Entry;
import in.buddyai.assistant.core.storage.LockdownSwitch;
import in.buddyai.assistant.core.storage.StorageRuntime;
import in.buddyai.assistant.core.storage.WriterQueue;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** CP-P1-19: working state with TTL and the generic sweeper, on both engines. */
abstract class WorkingStateConformanceTest {

  static final Instant T0 = Instant.parse("2026-12-10T10:00:00Z");
  static final Duration TTL = Duration.ofMinutes(10);

  abstract StorageRuntime runtime();

  abstract SQLDialect jooqDialect();

  private WriterQueue queue;

  // Opened lazily: the engine subclass migrates the runtime in its own @BeforeEach.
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

  private final AtomicReference<Instant> now = new AtomicReference<>(T0);

  private final Clock clock =
      new Clock() {
        @Override
        public ZoneOffset getZone() {
          return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
          return this;
        }

        @Override
        public Instant instant() {
          return now.get();
        }
      };

  private <T> T at(Instant when, Function<WorkingState, T> f) {
    now.set(when);
    return queue()
        .submit(tx -> f.apply(new WorkingState(DSL.using(tx.connection(), jooqDialect()), clock)));
  }

  private int sweepAt(Instant when) {
    now.set(when);
    return queue()
        .submit(
            tx ->
                new Sweeper(DSL.using(tx.connection(), jooqDialect()), clock)
                    .sweep(Sweeper.Target.WORKING_STATE));
  }

  private int rows() {
    return queue()
        .submit(tx -> DSL.using(tx.connection(), jooqDialect()).fetchCount(WORKING_STATE));
  }

  private void put(Instant when, String subject, String key, String json, Duration ttl) {
    at(
        when,
        s -> {
          s.put(subject, key, CanonicalJson.of(json), ttl);
          return null;
        });
  }

  private Optional<Entry> get(Instant when, String subject, String key) {
    return at(when, s -> s.get(subject, key));
  }

  private boolean remove(Instant when, String subject, String key) {
    return at(when, s -> s.remove(subject, key));
  }

  @Test
  void roundTripsValueWithCanonicalHashAndServerStamps() {
    put(T0, "owner", "draft", "{\"b\":2,\"a\":1}", TTL);
    Entry e = get(T0.plusSeconds(1), "owner", "draft").orElseThrow();
    assertThat(e.value().value()).isEqualTo("{\"a\":1,\"b\":2}");
    assertThat(e.valueHash()).isEqualTo(Sha256.ofCanonical(CanonicalJson.of("{\"a\":1,\"b\":2}")));
    assertThat(e.expiresAt()).isEqualTo(T0.plus(TTL));
    assertThat(e.updatedAt()).isEqualTo(T0);
  }

  @Test
  void expiredValueIsInvisibleAtTheBoundaryBeforeAnySweep() {
    put(T0, "owner", "k", "1", TTL);
    Instant expiry = T0.plus(TTL);
    assertThat(get(expiry.minusMillis(1), "owner", "k")).isPresent();
    assertThat(get(expiry, "owner", "k")).isEmpty();
    assertThat(get(expiry.plusSeconds(60), "owner", "k")).isEmpty();
    assertThat(rows()).isEqualTo(1); // still physically there: invisibility does not need the sweep
  }

  @Test
  void sweeperDeletesOnlyExpiredRowsAndTheBoundaryCounts() {
    put(T0, "owner", "short", "1", Duration.ofMinutes(1));
    put(T0, "owner", "long", "2", Duration.ofHours(1));
    assertThat(sweepAt(T0.plus(Duration.ofMinutes(1)).minusMillis(1))).isZero();
    assertThat(sweepAt(T0.plus(Duration.ofMinutes(1)))).isEqualTo(1);
    assertThat(rows()).isEqualTo(1);
    assertThat(get(T0.plus(Duration.ofMinutes(2)), "owner", "long")).isPresent();
    assertThat(sweepAt(T0.plus(Duration.ofMinutes(2)))).isZero();
  }

  @Test
  void putOverwritesAndRevivesAnExpiredButUnsweptKey() {
    put(T0, "owner", "k", "1", TTL);
    Instant later = T0.plus(TTL).plusSeconds(5);
    assertThat(get(later, "owner", "k")).isEmpty();
    put(later, "owner", "k", "2", TTL);
    assertThat(rows()).isEqualTo(1);
    assertThat(get(later, "owner", "k").orElseThrow().value().value()).isEqualTo("2");
    put(later.plusSeconds(1), "owner", "k", "3", TTL);
    assertThat(get(later.plusSeconds(2), "owner", "k").orElseThrow().value().value())
        .isEqualTo("3");
  }

  @Test
  void subjectsAreIsolatedAndRemoveWorks() {
    put(T0, "owner", "k", "1", TTL);
    put(T0, "guest", "k", "2", TTL);
    assertThat(get(T0, "guest", "k").orElseThrow().value().value()).isEqualTo("2");
    assertThat(remove(T0, "owner", "k")).isTrue();
    assertThat(remove(T0, "owner", "k")).isFalse();
    assertThat(get(T0, "owner", "k")).isEmpty();
    assertThat(get(T0, "guest", "k")).isPresent();
  }

  @Test
  void removeDoesNotReportAnExpiredRowAsRemoved() {
    put(T0, "owner", "k", "1", TTL);
    assertThat(remove(T0.plus(TTL), "owner", "k")).isFalse();
  }

  @Test
  void ttlMustBePositiveAndTimeIsNeverCallerSupplied() {
    assertThatThrownBy(() -> put(T0, "owner", "k", "1", Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> put(T0, "owner", "k", "1", Duration.ofSeconds(-1)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(
            Arrays.stream(WorkingState.class.getDeclaredMethods())
                .flatMap(m -> Arrays.stream(m.getParameterTypes())))
        .doesNotContain(Instant.class, long.class);
  }

  @Test
  void databaseRejectsMistypedInstantsOnSqlite() {
    if (jooqDialect() != SQLDialect.SQLITE) {
      return;
    }
    assertThatThrownBy(
            () ->
                queue()
                    .submit(
                        tx ->
                            DSL.using(tx.connection(), jooqDialect())
                                .execute(
                                    "INSERT INTO working_state(subject_id,state_key,value_json,value_hash,expires_at,created_at,updated_at)"
                                        + " VALUES('o','k','1','sha256:00','zzz',1,1)")))
        .hasMessageContaining("working_state");
  }

  @Test
  void insertOrReplaceCannotBypassTheGuardOnSqlite() {
    if (jooqDialect() != SQLDialect.SQLITE) {
      return;
    }
    put(T0, "owner", "k", "1", TTL);
    assertThatThrownBy(
            () ->
                queue()
                    .submit(
                        tx ->
                            DSL.using(tx.connection(), jooqDialect())
                                .execute(
                                    "INSERT OR REPLACE INTO working_state(subject_id,state_key,value_json,value_hash,expires_at,created_at,updated_at)"
                                        + " VALUES('owner','k','2','sha256:00',5,1,1)")))
        .hasMessageContaining("working_state");
  }

  private int exec(String sql) {
    return queue().submit(tx -> DSL.using(tx.connection(), jooqDialect()).execute(sql));
  }

  @Test
  void sweeperCannotBeAimedAtOtherTables() {
    assertThat(Sweeper.Target.values()).containsExactly(Sweeper.Target.WORKING_STATE);
    assertThat(
            Arrays.stream(Sweeper.class.getDeclaredMethods())
                .filter(m -> java.lang.reflect.Modifier.isPublic(m.getModifiers()))
                .flatMap(m -> Arrays.stream(m.getParameterTypes())))
        .doesNotContain(org.jooq.Table.class, org.jooq.Field.class);
    exec(
        "INSERT INTO approvals(approval_id,proposal_id,binding_json,binding_hash,state,expires_at,created_at)"
            + " VALUES('A','P','{}','sha256:00','PENDING',1,1)");
    sweepAt(T0);
    int left =
        queue()
            .submit(
                tx ->
                    DSL.using(tx.connection(), jooqDialect())
                        .fetchCount(in.buddyai.assistant.core.memory.db.Tables.APPROVALS));
    assertThat(left).isEqualTo(1);
  }

  @Test
  void tamperedValueFailsTheHashCheckOnRead() {
    put(T0, "owner", "k", "{\"a\":1}", TTL);
    exec("UPDATE working_state SET value_json = '{\"a\":2}' WHERE state_key = 'k'");
    assertThatThrownBy(() -> get(T0, "owner", "k")).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void nonCanonicalStoredValueIsRejectedOnRead() {
    put(T0, "owner", "k", "{\"a\":1,\"b\":2}", TTL);
    exec("UPDATE working_state SET value_json = '{ \"b\":2, \"a\":1 }' WHERE state_key = 'k'");
    assertThatThrownBy(() -> get(T0, "owner", "k")).isInstanceOf(RuntimeException.class);
  }

  @Test
  void valueSizeIsCappedAt65536CharsInJavaAndInTheDatabase() {
    String ok = "\"" + "a".repeat(65536 - 2) + "\"";
    put(T0, "owner", "ok", ok, TTL);
    assertThat(get(T0, "owner", "ok")).isPresent();
    String big = "\"" + "a".repeat(65536 - 1) + "\"";
    assertThatThrownBy(() -> put(T0, "owner", "big", big, TTL))
        .isInstanceOf(IllegalArgumentException.class);
    String raw = "x".repeat(65537);
    assertThatThrownBy(
            () ->
                exec(
                    "INSERT INTO working_state(subject_id,state_key,value_json,value_hash,expires_at,created_at,updated_at)"
                        + " VALUES('o','raw','"
                        + raw
                        + "','sha256:00',5,1,1)"))
        .isInstanceOf(RuntimeException.class);
  }

  @Test
  void reviveOfAnExpiredKeyResetsCreatedAt() {
    put(T0, "owner", "k", "1", TTL);
    Instant later = T0.plus(TTL).plusSeconds(5);
    put(later, "owner", "k", "2", TTL);
    assertThat(get(later, "owner", "k").orElseThrow().createdAt()).isEqualTo(later);
    put(later.plusSeconds(1), "owner", "k", "3", TTL);
    assertThat(get(later.plusSeconds(1), "owner", "k").orElseThrow().createdAt()).isEqualTo(later);
  }

  @Test
  void rawSqlCannotChangeImmutableColumnsOfALiveRow() {
    put(T0, "owner", "k", "1", TTL); // live: expires_at > updated_at
    assertThatThrownBy(
            () -> exec("UPDATE working_state SET created_at = created_at - 1 WHERE state_key = 'k'"))
        .isInstanceOf(RuntimeException.class);
    assertThatThrownBy(
            () -> exec("UPDATE working_state SET subject_id = 'other' WHERE state_key = 'k'"))
        .isInstanceOf(RuntimeException.class);
    assertThatThrownBy(
            () -> exec("UPDATE working_state SET state_key = 'k2' WHERE state_key = 'k'"))
        .isInstanceOf(RuntimeException.class);
    Entry e = get(T0, "owner", "k").orElseThrow();
    assertThat(e.createdAt()).isEqualTo(T0);
  }

  @Test
  void rawRevivalMustStampCreatedAtAndUpdatedAtTogether() {
    put(T0, "owner", "k", "1", TTL);
    long expires = T0.plus(TTL).toEpochMilli();
    // created_at differs from updated_at although updated_at is past expiry: not a revival.
    assertThatThrownBy(
            () ->
                exec(
                    "UPDATE working_state SET created_at = "
                        + (expires - 5)
                        + ", updated_at = "
                        + (expires + 1)
                        + " WHERE state_key = 'k'"))
        .isInstanceOf(RuntimeException.class);
    // A genuine revival stamps both with now (at or past expiry) and is accepted.
    assertThat(
            exec(
                "UPDATE working_state SET created_at = "
                    + (expires + 1)
                    + ", updated_at = "
                    + (expires + 1)
                    + " WHERE state_key = 'k'"))
        .isEqualTo(1);
  }

  @Test
  void racingPutsOnANewKeyBothSucceedOnPostgres() throws Exception {
    if (jooqDialect() != SQLDialect.POSTGRES) {
      return;
    }
    java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(2);
    try {
      for (int i = 0; i < 200; i++) {
        String key = "race" + i;
        java.util.concurrent.CyclicBarrier barrier = new java.util.concurrent.CyclicBarrier(2);
        java.util.List<java.util.concurrent.Future<?>> fs = new java.util.ArrayList<>();
        for (int t = 0; t < 2; t++) {
          String v = String.valueOf(t);
          fs.add(
              pool.submit(
                  () -> {
                    try (java.sql.Connection c = runtime().writeDataSource().getConnection()) {
                      // Explicit transaction: the loser of the race must not abort the caller's tx.
                      c.setAutoCommit(false);
                      org.jooq.DSLContext d = DSL.using(c, jooqDialect());
                      d.fetchCount(WORKING_STATE);
                      barrier.await();
                      new WorkingState(d, clock).put("owner", key, CanonicalJson.of(v), TTL);
                      d.fetchCount(WORKING_STATE); // would fail with "transaction is aborted"
                      c.commit();
                    }
                    return null;
                  }));
        }
        for (java.util.concurrent.Future<?> f : fs) {
          f.get();
        }
        assertThat(get(T0, "owner", key)).isPresent();
      }
    } finally {
      pool.shutdownNow();
    }
  }
}
