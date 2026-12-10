package in.buddyai.assistant.tests.storage;

import static in.buddyai.assistant.core.audit.db.Tables.SUBJECT_KEYS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import in.buddyai.assistant.common.id.Ulid;
import in.buddyai.assistant.common.json.CanonicalJson;
import in.buddyai.assistant.core.audit.crypto.PayloadAad;
import in.buddyai.assistant.core.audit.crypto.PayloadCipher;
import in.buddyai.assistant.core.audit.keys.DataKey;
import in.buddyai.assistant.core.audit.keys.KeyDestroyedException;
import in.buddyai.assistant.core.audit.keys.KeyUnwrapException;
import in.buddyai.assistant.core.audit.keys.SubjectKeyStore;
import in.buddyai.assistant.core.storage.StorageRuntime;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.Test;

/** CP-P1-27: SubjectKeyStore behaves the same on both engines (ADR-007 section 2, ADR-008). */
abstract class SubjectKeyStoreConformanceTest {

  static final String OWNER = "owner";
  static final String PERSON = "01HZX0000000000000000000AA";

  abstract StorageRuntime runtime();

  abstract SQLDialect jooqDialect();

  private final InMemoryKekProvider kek = new InMemoryKekProvider("test-kek-1");

  private <T> T withStore(InMemoryKekProvider provider, long max, Function<SubjectKeyStore, T> f)
      throws SQLException {
    try (Connection c = runtime().writeDataSource().getConnection()) {
      DSLContext dsl = DSL.using(c, jooqDialect());
      return f.apply(new SubjectKeyStore(dsl, provider, new SecureRandom(), Clock.systemUTC(), max));
    }
  }

  private <T> T withStore(Function<SubjectKeyStore, T> f) throws SQLException {
    return withStore(kek, SubjectKeyStore.MAX_RECORDS_PER_KEY, f);
  }

  private long rowCount(String subject) throws SQLException {
    try (Connection c = runtime().writeDataSource().getConnection()) {
      return DSL.using(c, jooqDialect()).fetchCount(SUBJECT_KEYS, SUBJECT_KEYS.SUBJECT_ID.eq(subject));
    }
  }

  @Test
  void roundTripUnwrapsTheIssuedDek() throws Exception {
    DataKey issued = withStore(s -> s.reserveForAppend(OWNER));
    byte[] unwrapped = withStore(s -> s.unwrap(issued.keyId()));
    assertThat(unwrapped).hasSize(32).isEqualTo(issued.dek());
  }

  @Test
  void storedRowHoldsOnlyTheWrappedDekAndTheKekId() throws Exception {
    DataKey issued = withStore(s -> s.reserveForAppend(OWNER));
    try (Connection c = runtime().writeDataSource().getConnection()) {
      var r =
          DSL.using(c, jooqDialect())
              .selectFrom(SUBJECT_KEYS)
              .where(SUBJECT_KEYS.KEY_ID.eq(issued.keyId().value()))
              .fetchOne();
      assertThat(r.getKekId()).isEqualTo("test-kek-1");
      assertThat(r.getSubjectId()).isEqualTo(OWNER);
      assertThat(r.getWrappedDek()).isNotEqualTo(issued.dek());
      assertThat(contains(r.getWrappedDek(), issued.dek())).isFalse();
    }
  }

  @Test
  void aWrongKekFails() throws Exception {
    DataKey issued = withStore(s -> s.reserveForAppend(OWNER));
    InMemoryKekProvider other = new InMemoryKekProvider("test-kek-1"); // same id, other key
    assertThatThrownBy(
            () -> withStore(other, SubjectKeyStore.MAX_RECORDS_PER_KEY, s -> s.unwrap(issued.keyId())))
        .isInstanceOf(KeyUnwrapException.class);
  }

  @Test
  void aWrappedKeyRelabelledToAnotherSubjectDoesNotUnwrap() throws Exception {
    DataKey a = withStore(s -> s.reserveForAppend(OWNER));
    // The wrap AAD binds keyId and subjectId: re-labelling the row must break the unwrap.
    try (Connection c = runtime().writeDataSource().getConnection()) {
      DSL.using(c, jooqDialect())
          .update(SUBJECT_KEYS)
          .set(SUBJECT_KEYS.SUBJECT_ID, PERSON)
          .where(SUBJECT_KEYS.KEY_ID.eq(a.keyId().value()))
          .execute();
    }
    assertThatThrownBy(() -> withStore(s -> s.unwrap(a.keyId()))).isInstanceOf(KeyUnwrapException.class);
  }

  @Test
  void swappingWrappedDeksBetweenRowsOrRelabellingTheKeyIdDoesNotUnwrap() throws Exception {
    DataKey a = withStore(s -> s.reserveForAppend(OWNER));
    DataKey b = withStore(s -> s.reserveForAppend(PERSON));
    try (Connection c = runtime().writeDataSource().getConnection()) {
      DSLContext dsl = DSL.using(c, jooqDialect());
      byte[] wa = dsl.select(SUBJECT_KEYS.WRAPPED_DEK).from(SUBJECT_KEYS)
          .where(SUBJECT_KEYS.KEY_ID.eq(a.keyId().value())).fetchOne(SUBJECT_KEYS.WRAPPED_DEK);
      byte[] wb = dsl.select(SUBJECT_KEYS.WRAPPED_DEK).from(SUBJECT_KEYS)
          .where(SUBJECT_KEYS.KEY_ID.eq(b.keyId().value())).fetchOne(SUBJECT_KEYS.WRAPPED_DEK);
      dsl.update(SUBJECT_KEYS).set(SUBJECT_KEYS.WRAPPED_DEK, wb)
          .where(SUBJECT_KEYS.KEY_ID.eq(a.keyId().value())).execute();
      dsl.update(SUBJECT_KEYS).set(SUBJECT_KEYS.WRAPPED_DEK, wa)
          .where(SUBJECT_KEYS.KEY_ID.eq(b.keyId().value())).execute();
    }
    assertThatThrownBy(() -> withStore(s -> s.unwrap(a.keyId()))).isInstanceOf(KeyUnwrapException.class);
    assertThatThrownBy(() -> withStore(s -> s.unwrap(b.keyId()))).isInstanceOf(KeyUnwrapException.class);
    // relabel the key id of a fresh row
    DataKey d = withStore(s -> s.reserveForAppend("system"));
    String forged = "01HZX0000000000000000000ZZ";
    try (Connection c = runtime().writeDataSource().getConnection()) {
      DSL.using(c, jooqDialect()).update(SUBJECT_KEYS).set(SUBJECT_KEYS.KEY_ID, forged)
          .where(SUBJECT_KEYS.KEY_ID.eq(d.keyId().value())).execute();
    }
    assertThatThrownBy(() -> withStore(s -> s.unwrap(Ulid.parse(forged)))).isInstanceOf(KeyUnwrapException.class);
  }

  @Test
  void destroyMakesPayloadsUndecryptableAndRemovesTheWrappedBytes() throws Exception {
    DataKey issued = withStore(s -> s.reserveForAppend(PERSON));
    PayloadCipher cipher = new PayloadCipher(new SecureRandom());
    PayloadAad aad =
        new PayloadAad(Ulid.parse("01HZX0000000000000000000CC"), "memory.written", issued.keyId(), 1);
    byte[] stored = cipher.encrypt(issued.dek(), aad, CanonicalJson.of("{\"a\":1}"), Set.of());
    assertThat(cipher.decrypt(this.<byte[]>withStore(s -> s.unwrap(issued.keyId())), aad, stored).value())
        .isEqualTo("{\"a\":1}");

    byte[] wrappedBefore;
    try (Connection c = runtime().writeDataSource().getConnection()) {
      wrappedBefore =
          DSL.using(c, jooqDialect())
              .select(SUBJECT_KEYS.WRAPPED_DEK)
              .from(SUBJECT_KEYS)
              .where(SUBJECT_KEYS.KEY_ID.eq(issued.keyId().value()))
              .fetchOne(SUBJECT_KEYS.WRAPPED_DEK);
    }

    List<Ulid> destroyed = withStore(s -> s.destroy(PERSON));

    assertThat(destroyed).containsExactly(issued.keyId());
    assertThatThrownBy(() -> withStore(s -> s.unwrap(issued.keyId())))
        .isInstanceOf(KeyDestroyedException.class);
    assertThat(rowCount(PERSON)).isZero();
    try (Connection c = runtime().writeDataSource().getConnection()) {
      List<byte[]> all =
          DSL.using(c, jooqDialect())
              .select(SUBJECT_KEYS.WRAPPED_DEK)
              .from(SUBJECT_KEYS)
              .fetch(SUBJECT_KEYS.WRAPPED_DEK);
      assertThat(all).noneMatch(b -> Arrays.equals(b, wrappedBefore));
    }
  }

  @Test
  void destroyingOneSubjectLeavesOthersDecryptable() throws Exception {
    DataKey owner = withStore(s -> s.reserveForAppend(OWNER));
    DataKey person = withStore(s -> s.reserveForAppend(PERSON));
    withStore(s -> s.destroy(PERSON));
    assertThat(this.<byte[]>withStore(s -> s.unwrap(owner.keyId()))).isEqualTo(owner.dek());
    assertThatThrownBy(() -> withStore(s -> s.unwrap(person.keyId())))
        .isInstanceOf(KeyDestroyedException.class);
  }

  @Test
  void destroyIsIdempotentAndReportsNothingTheSecondTime() throws Exception {
    withStore(s -> s.reserveForAppend(PERSON));
    assertThat(this.<List<Ulid>>withStore(s -> s.destroy(PERSON))).hasSize(1);
    assertThat(this.<List<Ulid>>withStore(s -> s.destroy(PERSON))).isEmpty();
  }

  @Test
  void anUnknownKeyIdIsReportedAsDestroyed() {
    assertThatThrownBy(() -> withStore(s -> s.unwrap(Ulid.parse("01HZX0000000000000000000ZZ"))))
        .isInstanceOf(KeyDestroyedException.class);
  }

  @Test
  void aSubjectKeepsOneKeyUntilTheRecordLimitThenGetsANewKeyId() throws Exception {
    DataKey k1 = withStore(kek, 2, s -> s.reserveForAppend(OWNER));
    DataKey k2 = withStore(kek, 2, s -> s.reserveForAppend(OWNER));
    DataKey k3 = withStore(kek, 2, s -> s.reserveForAppend(OWNER));
    assertThat(k2.keyId()).isEqualTo(k1.keyId());
    assertThat(k3.keyId()).isNotEqualTo(k1.keyId());
    assertThat(k3.dek()).isNotEqualTo(k1.dek());
    assertThat(rowCount(OWNER)).isEqualTo(2);
    // The old key still decrypts old records.
    assertThat(this.<byte[]>withStore(s -> s.unwrap(k1.keyId()))).isEqualTo(k1.dek());
  }

  @Test
  void theLimitIsTwoToThe31() {
    assertThat(SubjectKeyStore.MAX_RECORDS_PER_KEY).isEqualTo(1L << 31);
  }

  @Test
  void keysNeverAppearInToString() throws Exception {
    DataKey k = withStore(s -> s.reserveForAppend(OWNER));
    String hex = java.util.HexFormat.of().formatHex(k.dek());
    String b64 = java.util.Base64.getEncoder().encodeToString(k.dek());
    assertThat(k.toString())
        .doesNotContain(hex)
        .doesNotContain(b64)
        .doesNotContain(Arrays.toString(k.dek()));
  }

  @Test
  void subjectMustBeOwnerSystemOrAUlid() {
    assertThatThrownBy(() -> withStore(s -> s.reserveForAppend("alice@example.com")))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private static boolean contains(byte[] haystack, byte[] needle) {
    outer:
    for (int i = 0; i + needle.length <= haystack.length; i++) {
      for (int j = 0; j < needle.length; j++) {
        if (haystack[i + j] != needle[j]) {
          continue outer;
        }
      }
      return true;
    }
    return false;
  }
}
