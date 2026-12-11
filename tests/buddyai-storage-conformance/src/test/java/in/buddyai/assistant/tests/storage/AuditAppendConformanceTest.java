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
import in.buddyai.assistant.core.audit.api.AuditReceipt;
import in.buddyai.assistant.core.audit.api.SubjectRef;
import in.buddyai.assistant.core.audit.chain.AuditHeader;
import in.buddyai.assistant.core.audit.chain.AuditIntegrityException;
import in.buddyai.assistant.core.audit.keys.KeyUnwrapException;
import in.buddyai.assistant.core.audit.chain.AuditRecordHasher;
import in.buddyai.assistant.core.audit.chain.ChainAuditLog;
import in.buddyai.assistant.core.audit.crypto.PayloadAad;
import in.buddyai.assistant.core.audit.crypto.PayloadCipher;
import in.buddyai.assistant.core.audit.keys.SubjectKeyStore;
import in.buddyai.assistant.core.storage.Durability;
import in.buddyai.assistant.core.storage.LockdownSwitch;
import in.buddyai.assistant.core.storage.StorageLockedDownException;
import in.buddyai.assistant.core.storage.StorageRuntime;
import in.buddyai.assistant.core.storage.WriterQueue;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import tools.jackson.databind.JsonNode;

/** CP-P1-29: audit append on both engines (ADR-007 sections 1-3, audit-spec). */
@Timeout(300)
abstract class AuditAppendConformanceTest {

  static final String GENESIS = "sha256:" + "0".repeat(64);
  static final String PERSON = "01HZX0000000000000000000AA";

  abstract StorageRuntime runtime();

  abstract SQLDialect jooqDialect();

  /** Every byte the database holds on disk (SQLite file + WAL) or dumps (PostgreSQL pg_dump). */
  abstract byte[] rawDatabaseBytes() throws Exception;

  final InMemoryKekProvider kek = new InMemoryKekProvider("test-kek-1");
  final LockdownSwitch lockdown = new LockdownSwitch();
  final InstantSource clock = InstantSource.fixed(Instant.parse("2026-12-10T10:00:00Z"));
  WriterQueue queue;
  ChainAuditLog log;

  /** Called by the subclass at the end of its setUp (superclass hooks run before the subclass's). */
  void openLog() {
    queue = WriterQueue.open(runtime(), lockdown);
    log = new ChainAuditLog(runtime(), queue, lockdown, kek, new SecureRandom(), clock);
  }

  /** Called by the subclass at the start of its tearDown, before the runtime closes. */
  void closeQueue() {
    queue.close();
  }

  static AuditEntry entry(String payload, SubjectRef subject, Set<String> never) {
    return new AuditEntry(
        AuditEventType.FACT_WRITTEN,
        subject,
        Instant.parse("2026-12-10T09:59:59Z"),
        null,
        CanonicalJson.of(payload),
        never);
  }

  static AuditEntry entry(String payload) {
    return entry(payload, SubjectRef.owner(), Set.of());
  }

  record Row(long seq, String eventId, String type, long rec, long obs, String keyId, byte[] payload,
      String digest, String prev, String hash) {}

  List<Row> rows() throws Exception {
    List<Row> out = new ArrayList<>();
    try (Connection c = runtime().readDataSource().getConnection();
        Statement st = c.createStatement();
        ResultSet rs =
            st.executeQuery(
                "SELECT seq, event_id, event_type, recorded_at, observed_at, key_id, payload,"
                    + " payload_digest, prev_hash, hash FROM audit_events ORDER BY seq")) {
      while (rs.next()) {
        out.add(new Row(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getLong(4), rs.getLong(5),
            rs.getString(6), rs.getBytes(7), rs.getString(8), rs.getString(9), rs.getString(10)));
      }
    }
    return out;
  }

  String[] head() throws Exception {
    try (Connection c = runtime().readDataSource().getConnection();
        Statement st = c.createStatement();
        ResultSet rs = st.executeQuery("SELECT seq, hash FROM audit_chain_head WHERE id = 1")) {
      rs.next();
      return new String[] {rs.getString(1), rs.getString(2)};
    }
  }

  static AuditHeader header(Row r) {
    return new AuditHeader(r.seq, Ulid.parse(r.eventId), r.type, r.rec, r.obs, Ulid.parse(r.keyId),
        Sha256Digest.parse(r.digest), Sha256Digest.parse(r.prev));
  }

  /** Independent recomputation: hash, digest, links, gap-free seq. */
  void assertChainValid(int expectedCount) throws Exception {
    List<Row> rows = rows();
    assertThat(rows).hasSize(expectedCount);
    String prev = GENESIS;
    long seq = 0;
    for (Row r : rows) {
      assertThat(r.seq).isEqualTo(++seq);
      assertThat(r.prev).isEqualTo(prev);
      assertThat(AuditRecordHasher.hash(header(r)).toString()).isEqualTo(r.hash);
      assertThat(Sha256.of(r.payload).toString()).isEqualTo(r.digest);
      prev = r.hash;
    }
    if (expectedCount > 0) {
      assertThat(head()).containsExactly(String.valueOf(expectedCount), prev);
    }
  }

  @Test
  void chainLinksCorrectlyAcrossManyAppends() throws Exception {
    List<AuditReceipt> receipts = new ArrayList<>();
    for (int i = 0; i < 60; i++) {
      SubjectRef s = i % 3 == 0 ? SubjectRef.owner() : i % 3 == 1 ? SubjectRef.system() : SubjectRef.entity(Ulid.parse(PERSON));
      receipts.add(log.append(entry("{\"i\":" + i + "}", s, Set.of())));
    }
    assertChainValid(60);
    List<Row> rows = rows();
    for (int i = 0; i < 60; i++) {
      assertThat(receipts.get(i).seq()).isEqualTo(i + 1);
      assertThat(receipts.get(i).hash().toString()).isEqualTo(rows.get(i).hash);
      assertThat(receipts.get(i).eventId().value()).isEqualTo(rows.get(i).eventId);
    }
    assertThat(rows.get(0).prev).isEqualTo(GENESIS);
  }

  @Test
  void headerCarriesClockObservedAtAndNoSubject() throws Exception {
    log.append(entry("{\"a\":1}", SubjectRef.entity(Ulid.parse(PERSON)), Set.of()));
    Row r = rows().get(0);
    assertThat(r.rec).isEqualTo(clock.instant().toEpochMilli());
    assertThat(r.obs).isEqualTo(Instant.parse("2026-12-10T09:59:59Z").toEpochMilli());
    assertThat(r.type).isEqualTo("memory.fact.written");
    JsonNode canonical = AuditRecordHasher.canonicalJson(header(r)).toTree();
    List<String> names = new ArrayList<>();
    canonical.propertyNames().forEach(names::add);
    assertThat(names)
        .containsExactlyInAnyOrder("v", "seq", "eventId", "eventType", "recordedAt", "observedAt",
            "keyId", "payloadDigest", "prevHash");
    assertThat(canonical.toString()).doesNotContain(PERSON);
  }

  @Test
  void concurrentAppendsViaWriterQueueAreGapFreeAndLinked() throws Exception {
    int threads = 8;
    int per = 200;
    ExecutorService pool = Executors.newFixedThreadPool(threads);
    try {
      List<Future<?>> fs = new ArrayList<>();
      for (int t = 0; t < threads; t++) {
        final int id = t;
        fs.add(pool.submit(() -> {
          for (int i = 0; i < per; i++) {
            final int n = i;
            queue.submit(Durability.FULL, tx -> log.append(tx, entry("{\"t\":" + id + ",\"i\":" + n + "}")));
          }
          return null;
        }));
      }
      for (Future<?> f : fs) {
        f.get();
      }
    } finally {
      pool.shutdownNow();
    }
    assertChainValid(threads * per);
  }

  @Test
  void rollbackLeavesNoRecordAndNoHeadAdvance() throws Exception {
    log.append(entry("{\"first\":1}"));
    String[] before = head();
    assertThatThrownBy(
            () ->
                queue.submit(Durability.FULL, tx -> {
                  log.append(tx, entry("{\"x\":1}", SubjectRef.entity(Ulid.parse(PERSON)), Set.of()));
                  throw new IllegalStateException("boom");
                }))
        .isInstanceOf(IllegalStateException.class);
    assertThat(rows()).hasSize(1);
    assertThat(head()).containsExactly(before);
    try (Connection c = runtime().readDataSource().getConnection();
        Statement st = c.createStatement();
        ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM subject_keys WHERE subject_id = '" + PERSON + "'")) {
      rs.next();
      assertThat(rs.getLong(1)).isZero();
    }
    log.append(entry("{\"second\":1}"));
    assertChainValid(2);
  }

  @Test
  void aFailedChangeAndItsAuditRecordRollBackTogether() throws Exception {
    // the audit record is in the same transaction as the caller's change
    try (Connection c = runtime().writeDataSource().getConnection();
        Statement st = c.createStatement()) {
      st.execute("CREATE TABLE change_probe (k INTEGER PRIMARY KEY)");
    }
    queue.submit(Durability.FULL, tx -> {
      try (Statement st = tx.connection().createStatement()) {
        st.execute("INSERT INTO change_probe VALUES (1)");
      }
      return log.append(tx, entry("{\"c\":1}"));
    });
    assertThatThrownBy(() -> queue.submit(Durability.FULL, tx -> {
      try (Statement st = tx.connection().createStatement()) {
        st.execute("INSERT INTO change_probe VALUES (2)");
      }
      log.append(tx, entry("{\"c\":2}"));
      try (Statement st = tx.connection().createStatement()) {
        st.execute("INSERT INTO change_probe VALUES (1)"); // duplicate key
      }
      return null;
    })).isInstanceOf(Exception.class);
    assertChainValid(1);
  }

  @Test
  void refusesWhenLockedDown() throws Exception {
    log.append(entry("{\"a\":1}"));
    lockdown.lockdown();
    assertThatThrownBy(() -> log.append(entry("{\"a\":2}"))).isInstanceOf(StorageLockedDownException.class);
    lockdown.release();
    assertChainValid(1);
  }

  @Test
  void refusesWhenLockdownIsSetInsideARunningUnit() throws Exception {
    assertThatThrownBy(() -> queue.submit(Durability.FULL, tx -> {
      lockdown.lockdown();
      return log.append(tx, entry("{\"a\":1}"));
    })).isInstanceOf(StorageLockedDownException.class);
    lockdown.release();
    assertThat(rows()).isEmpty();
  }

  @Test
  void aCanaryPayloadIsAbsentFromTheRawDatabaseBytes() throws Exception {
    String canary = "CANARY-" + Long.toHexString(new SecureRandom().nextLong()) + "-needle";
    for (int i = 0; i < 5; i++) {
      log.append(entry("{\"note\":\"" + canary + "\"}"));
    }
    byte[] raw = rawDatabaseBytes();
    assertThat(raw.length).isGreaterThan(1000);
    assertThat(indexOf(raw, canary.getBytes(StandardCharsets.UTF_8))).isEqualTo(-1);
    assertThat(indexOf(raw, "memory.fact.written".getBytes(StandardCharsets.UTF_8))).isNotEqualTo(-1); // the scan works
  }

  @Test
  void neverLogFieldsAreStoredAsHmacMarkerPerSpec() throws Exception {
    log.append(entry("{\"otp\":\"123456\",\"state\":\"ok\"}", SubjectRef.owner(), Set.of("/otp")));
    Row r = rows().get(0);
    byte[] dek = unwrapDek(r.keyId);
    CanonicalJson plain =
        new PayloadCipher(new SecureRandom())
            .decrypt(dek, new PayloadAad(Ulid.parse(r.eventId), r.type, Ulid.parse(r.keyId), r.seq), r.payload);
    assertThat(plain.value()).doesNotContain("123456");
    JsonNode tree = plain.toTree();
    assertThat(tree.get("state").asString()).isEqualTo("ok");
    assertThat(tree.get("otp").get("redacted").asString()).isEqualTo("NEVER_LOG");
    // independent HKDF-SHA256 + HMAC per audit-spec section 2
    byte[] prk = hmac(new byte[32], dek);
    byte[] info = "buddyai/audit/redact/v1".getBytes(StandardCharsets.UTF_8);
    byte[] in = new byte[info.length + 1];
    System.arraycopy(info, 0, in, 0, info.length);
    in[info.length] = 1;
    byte[] redactKey = hmac(prk, in);
    String expected =
        "hmac-sha256:" + HexFormat.of().formatHex(hmac(redactKey, Jcs.canonicalize(CanonicalJson.of("\"123456\"").toTree()).getBytes(StandardCharsets.UTF_8)));
    assertThat(tree.get("otp").get("hmac").asString()).isEqualTo(expected);
  }

  @Test
  void aBadNeverLogPointerWritesNothing() throws Exception {
    assertThatThrownBy(() -> log.append(entry("{\"a\":1}", SubjectRef.owner(), Set.of("/typo"))))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(rows()).isEmpty();
    assertThat(head()).containsExactly("0", GENESIS);
  }

  @Test
  void anOversizePayloadWritesNothing() throws Exception {
    String big = "{\"x\":\"" + "a".repeat(17 * 1024) + "\"}";
    assertThatThrownBy(() -> log.append(entry(big))).isInstanceOf(IllegalArgumentException.class);
    assertThat(rows()).isEmpty();
  }

  /** The cap is on the canonical bytes: exactly 16 KiB is accepted, one more byte is not. */
  @Test
  void thePayloadCapIsExactly16KiBOfCanonicalBytes() throws Exception {
    String overhead = "{\"x\":\"\"}"; // 8 bytes canonical
    String atCap = "{\"x\":\"" + "a".repeat(AuditEntry.MAX_PAYLOAD_BYTES - overhead.length()) + "\"}";
    assertThat(atCap.getBytes(StandardCharsets.UTF_8)).hasSize(AuditEntry.MAX_PAYLOAD_BYTES);
    log.append(entry(atCap));
    assertThatThrownBy(() -> log.append(entry(atCap.replace("\"}", "a\"}"))))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(rows()).hasSize(1);
  }

  /** The cap applies after redaction: a large NEVER_LOG value is replaced by a small marker. */
  @Test
  void aLargeNeverLogValueIsRedactedBeforeTheCapIsChecked() throws Exception {
    String big = "{\"secret\":\"" + "s".repeat(20 * 1024) + "\",\"state\":\"ok\"}";
    log.append(entry(big, SubjectRef.owner(), Set.of("/secret")));
    assertThat(rows()).hasSize(1);
    assertThat(rawDatabaseBytes().length).isLessThan(2_000_000);
  }

  @Test
  void neverLogReachesNestedObjectAndArrayElements() throws Exception {
    log.append(
        entry(
            "{\"a\":{\"pin\":\"4242\"},\"list\":[\"keep\",\"hide-me\"]}",
            SubjectRef.owner(),
            Set.of("/a/pin", "/list/1")));
    Row r = rows().get(0);
    byte[] dek = unwrapDek(r.keyId);
    JsonNode tree =
        new PayloadCipher(new SecureRandom())
            .decrypt(dek, new PayloadAad(Ulid.parse(r.eventId), r.type, Ulid.parse(r.keyId), r.seq), r.payload)
            .toTree();
    assertThat(tree.toString()).doesNotContain("4242").doesNotContain("hide-me").contains("keep");
    assertThat(tree.get("a").get("pin").get("redacted").asString()).isEqualTo("NEVER_LOG");
    assertThat(tree.get("list").get(1).get("hmac").asString()).startsWith("hmac-sha256:");
  }

  @Test
  void aHeadThatDoesNotMatchTheLastRecordIsRefusedAndLocksDown() throws Exception {
    log.append(entry("{\"a\":1}"));
    try (Connection c = runtime().writeDataSource().getConnection();
        Statement st = c.createStatement()) {
      st.execute("UPDATE audit_chain_head SET seq = 5, hash = 'sha256:" + "a".repeat(64) + "' WHERE id = 1");
    }
    assertThatThrownBy(() -> log.append(entry("{\"a\":2}"))).isInstanceOf(AuditIntegrityException.class)
        .extracting(e -> ((AuditIntegrityException) e).kind()).isEqualTo("HEAD_MISMATCH");
    assertThat(lockdown.isLockedDown()).isTrue();
    assertThat(rows()).hasSize(1);
  }

  @Test
  void lockdownSetWhileWaitingForTheHeadLockIsHonoured() throws Exception {
    java.util.concurrent.CountDownLatch holding = new java.util.concurrent.CountDownLatch(1);
    java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
    var first = queue.submitAsync(Durability.FULL, tx -> {
      log.append(tx, entry("{\"a\":1}"));
      holding.countDown();
      release.await();
      return null;
    });
    holding.await();
    var second = queue.submitAsync(Durability.FULL, tx -> log.append(tx, entry("{\"a\":2}")));
    Thread.sleep(500); // PostgreSQL: the second unit is now blocked in SELECT ... FOR UPDATE
    lockdown.lockdown();
    release.countDown();
    first.get();
    assertThatThrownBy(second::get).hasCauseInstanceOf(StorageLockedDownException.class);
    lockdown.release();
    assertChainValid(1);
  }

  @Test
  void aSwappedWrappedDekIsAnUnwrapTagFailureAndLocksDown() throws Exception {
    log.append(entry("{\"a\":1}", SubjectRef.owner(), Set.of()));
    log.append(entry("{\"a\":2}", SubjectRef.entity(Ulid.parse(PERSON)), Set.of()));
    try (Connection c = runtime().writeDataSource().getConnection();
        Statement st = c.createStatement()) {
      st.execute("CREATE TABLE swap_tmp (s VARCHAR(30), w " + (jooqDialect() == SQLDialect.SQLITE ? "BLOB" : "BYTEA") + ")");
      st.execute("INSERT INTO swap_tmp SELECT subject_id, wrapped_dek FROM subject_keys");
      st.execute("UPDATE subject_keys SET wrapped_dek = (SELECT w FROM swap_tmp WHERE s <> subject_keys.subject_id)");
    }
    assertThatThrownBy(() -> log.append(entry("{\"a\":3}")))
        .isInstanceOf(AuditIntegrityException.class)
        .hasCauseInstanceOf(KeyUnwrapException.class)
        .extracting(e -> ((AuditIntegrityException) e).kind()).isEqualTo("UNWRAP_TAG_FAILURE");
    assertThat(lockdown.isLockedDown()).isTrue();
    assertThat(rows()).hasSize(2);
  }

  private static AuditEntry withCorrelation(String payload, Ulid corr, Set<String> never) {
    return new AuditEntry(AuditEventType.FACT_WRITTEN, SubjectRef.owner(),
        Instant.parse("2026-12-10T09:59:59Z"), corr, CanonicalJson.of(payload), never);
  }

  private JsonNode decryptedPayload(Row r) throws Exception {
    return new PayloadCipher(new SecureRandom())
        .decrypt(unwrapDek(r.keyId), new PayloadAad(Ulid.parse(r.eventId), r.type, Ulid.parse(r.keyId), r.seq), r.payload)
        .toTree();
  }

  @Test
  void correlationIdIsAddedInsideTheEncryptedPayloadAfterRedaction() throws Exception {
    Ulid corr = Ulid.parse("01J9ZK3Q8M5W2R7T4V6X8Y0A1B");
    log.append(withCorrelation("{\"otp\":\"1\",\"s\":\"x\"}", corr, Set.of("/otp")));
    JsonNode tree = decryptedPayload(rows().get(0));
    assertThat(tree.get("correlationId").asString()).isEqualTo(corr.value());
    assertThat(tree.get("otp").get("redacted").asString()).isEqualTo("NEVER_LOG");
    assertThat(indexOf(rawDatabaseBytes(), corr.value().getBytes(StandardCharsets.UTF_8))).isEqualTo(-1);
  }

  @Test
  void correlationIdIsAbsentWhenNull() throws Exception {
    log.append(entry("{\"s\":\"x\"}"));
    assertThat(decryptedPayload(rows().get(0)).has("correlationId")).isFalse();
  }

  @Test
  void aPointerCannotTargetCorrelationId() throws Exception {
    Ulid corr = Ulid.parse("01J9ZK3Q8M5W2R7T4V6X8Y0A1B");
    assertThatThrownBy(() -> log.append(withCorrelation("{\"s\":1}", corr, Set.of("/correlationId"))))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(rows()).isEmpty();
  }

  @Test
  void aNonObjectPayloadOrAProducerCorrelationIdIsRejectedAndNothingIsWritten() throws Exception {
    Ulid corr = Ulid.parse("01J9ZK3Q8M5W2R7T4V6X8Y0A1B");
    for (String bad : List.of("[1]", "\"s\"", "5", "{\"correlationId\":\"x\"}")) {
      assertThatThrownBy(() -> log.append(withCorrelation(bad, null, Set.of())))
          .as(bad).isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> log.append(withCorrelation(bad, corr, Set.of())))
          .as(bad).isInstanceOf(IllegalArgumentException.class);
    }
    assertThat(rows()).isEmpty();
    assertThat(head()).containsExactly("0", GENESIS);
  }

  @Test
  void theSizeCapIsCheckedAfterCorrelationIdIsAdded() throws Exception {
    Ulid corr = Ulid.parse("01J9ZK3Q8M5W2R7T4V6X8Y0A1B");
    String payload = "{\"x\":\"" + "a".repeat(16 * 1024 - 8 - 10) + "\"}"; // 16374 bytes
    log.append(withCorrelation(payload, null, Set.of()));
    assertThatThrownBy(() -> log.append(withCorrelation(payload, corr, Set.of())))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(rows()).hasSize(1);
  }

  @Test
  void payloadDecryptsOnlyUnderItsOwnAad() throws Exception {
    log.append(entry("{\"a\":1}"));
    Row r = rows().get(0);
    byte[] dek = unwrapDek(r.keyId);
    PayloadCipher cipher = new PayloadCipher(new SecureRandom());
    assertThat(cipher.decrypt(dek, new PayloadAad(Ulid.parse(r.eventId), r.type, Ulid.parse(r.keyId), r.seq), r.payload).value())
        .isEqualTo("{\"a\":1}");
    assertThatThrownBy(() -> cipher.decrypt(dek, new PayloadAad(Ulid.parse(r.eventId), r.type, Ulid.parse(r.keyId), r.seq + 1), r.payload))
        .isInstanceOf(javax.crypto.AEADBadTagException.class);
  }

  private byte[] unwrapDek(String keyId) throws Exception {
    try (Connection c = runtime().writeDataSource().getConnection()) {
      return new SubjectKeyStore(DSL.using(c, jooqDialect()), kek, new SecureRandom(), clock)
          .unwrap(Ulid.parse(keyId));
    }
  }

  static byte[] hmac(byte[] key, byte[] data) {
    try {
      Mac m = Mac.getInstance("HmacSHA256");
      m.init(new SecretKeySpec(key, "HmacSHA256"));
      return m.doFinal(data);
    } catch (java.security.GeneralSecurityException e) {
      throw new IllegalStateException(e);
    }
  }

  static int indexOf(byte[] hay, byte[] needle) {
    outer:
    for (int i = 0; i <= hay.length - needle.length; i++) {
      for (int j = 0; j < needle.length; j++) {
        if (hay[i + j] != needle[j]) {
          continue outer;
        }
      }
      return i;
    }
    return -1;
  }
}
