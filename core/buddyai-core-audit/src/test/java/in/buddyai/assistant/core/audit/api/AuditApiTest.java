package in.buddyai.assistant.core.audit.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import in.buddyai.assistant.common.id.Ulid;
import in.buddyai.assistant.common.json.CanonicalJson;
import in.buddyai.assistant.core.audit.crypto.PayloadCipher;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** CP-P1-30: the public audit API surface. End-to-end append behaviour is in the storage conformance suite. */
class AuditApiTest {

  private static final Instant T = Instant.parse("2026-12-10T10:00:00Z");

  @Test
  void anUnknownEventTypeCodeIsRejected() {
    assertThatThrownBy(() -> AuditEventType.fromCode("memory.fact.exploded"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("memory.fact.exploded");
    assertThatThrownBy(() -> AuditEventType.fromCode(""))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> AuditEventType.fromCode("MEMORY.FACT.WRITTEN"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> AuditEventType.fromCode(null)).isInstanceOf(NullPointerException.class);
  }

  @Test
  void theReservedHashMismatchCodeIsNotYetAType() {
    // audit-spec section 3: reserved, added with the P2 consume path
    assertThatThrownBy(() -> AuditEventType.fromCode("approval.hash_mismatch"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void everyKnownCodeRoundTripsAndFollowsTheGrammar() {
    Set<String> seen = new HashSet<>();
    for (AuditEventType t : AuditEventType.values()) {
      assertThat(AuditEventType.fromCode(t.code())).isSameAs(t);
      assertThat(t.code()).matches("[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)+");
      assertThat(seen.add(t.code())).as("duplicate code " + t.code()).isTrue();
    }
  }

  @Test
  void thePayloadCapIs16KiBAndAnnounced() {
    assertThat(AuditEntry.MAX_PAYLOAD_BYTES).isEqualTo(16 * 1024);
    assertThat(PayloadCipher.MAX_PAYLOAD_BYTES).isEqualTo(AuditEntry.MAX_PAYLOAD_BYTES);
  }

  @Test
  void anEntryRejectsNullsAndCopiesItsPointerSet() {
    Set<String> pointers = new HashSet<>(Set.of("/otp"));
    AuditEntry e =
        new AuditEntry(AuditEventType.FACT_WRITTEN, SubjectRef.owner(), T, null,
            CanonicalJson.of("{\"otp\":\"1\"}"), pointers);
    pointers.add("/other");
    assertThat(e.neverLogPointers()).containsExactly("/otp");
    assertThatThrownBy(() -> e.neverLogPointers().add("/x"))
        .isInstanceOf(UnsupportedOperationException.class);

    CanonicalJson p = CanonicalJson.of("{}");
    assertThatThrownBy(() -> new AuditEntry(null, SubjectRef.owner(), T, null, p, Set.of()))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new AuditEntry(AuditEventType.FACT_WRITTEN, null, T, null, p, Set.of()))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(
            () -> new AuditEntry(AuditEventType.FACT_WRITTEN, SubjectRef.owner(), null, null, p, Set.of()))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(
            () -> new AuditEntry(AuditEventType.FACT_WRITTEN, SubjectRef.owner(), T, null, null, Set.of()))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(
            () -> new AuditEntry(AuditEventType.FACT_WRITTEN, SubjectRef.owner(), T, null, p, null))
        .isInstanceOf(NullPointerException.class);
  }

  @Test
  void theConvenienceFactoryDefaultsToNoCorrelationAndNoRedaction() {
    CanonicalJson p = CanonicalJson.of("{\"a\":1}");
    AuditEntry e = AuditEntry.of(AuditEventType.APPROVAL_CREATED, SubjectRef.system(), T, p);
    assertThat(e.correlationId()).isNull();
    assertThat(e.neverLogPointers()).isEmpty();
    assertThat(e.payload()).isEqualTo(p);
  }

  @Test
  void subjectRefsAreValueTypes() {
    Ulid person = Ulid.parse("01HZX0000000000000000000AA");
    assertThat(SubjectRef.entity(person)).isEqualTo(SubjectRef.entity(person));
    assertThat(SubjectRef.entity(person).id()).isEqualTo(person.value());
    assertThat(SubjectRef.owner()).isEqualTo(SubjectRef.owner());
    assertThat(SubjectRef.owner()).isNotEqualTo(SubjectRef.system());
    assertThatThrownBy(() -> SubjectRef.entity(null)).isInstanceOf(NullPointerException.class);
  }
}
