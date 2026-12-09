package in.buddyai.assistant.contracts.trust;

import static in.buddyai.assistant.contracts.Fixtures.ID1;
import static in.buddyai.assistant.contracts.Fixtures.ID2;
import static in.buddyai.assistant.contracts.Fixtures.T0;
import static in.buddyai.assistant.contracts.Fixtures.external;
import static in.buddyai.assistant.contracts.Fixtures.prov;
import static in.buddyai.assistant.contracts.Fixtures.roundTrip;
import static in.buddyai.assistant.contracts.Fixtures.system;
import static in.buddyai.assistant.contracts.Fixtures.user;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class TrustTest {

  @Test
  void trustLevelOrderAndMin() {
    assertThat(TrustLevel.values())
        .containsExactly(TrustLevel.UNTRUSTED_EXTERNAL, TrustLevel.VERIFIED_SYSTEM, TrustLevel.TRUSTED_USER);
    assertThat(TrustLevel.min(TrustLevel.TRUSTED_USER, TrustLevel.VERIFIED_SYSTEM))
        .isEqualTo(TrustLevel.VERIFIED_SYSTEM);
    assertThat(TrustLevel.min(TrustLevel.UNTRUSTED_EXTERNAL, TrustLevel.TRUSTED_USER))
        .isEqualTo(TrustLevel.UNTRUSTED_EXTERNAL);
  }

  @Test
  void privacyOrderStrictestAndLeaving() {
    assertThat(PrivacyClass.values())
        .containsExactly(PrivacyClass.CLOUD_OK, PrivacyClass.LOCAL_ONLY, PrivacyClass.NEVER_LOG);
    assertThat(PrivacyClass.strictest(PrivacyClass.CLOUD_OK, PrivacyClass.NEVER_LOG))
        .isEqualTo(PrivacyClass.NEVER_LOG);
    assertThat(PrivacyClass.strictest(PrivacyClass.LOCAL_ONLY, PrivacyClass.CLOUD_OK))
        .isEqualTo(PrivacyClass.LOCAL_ONLY);
    assertThat(PrivacyClass.LOCAL_ONLY.atLeastAsStrictAs(PrivacyClass.CLOUD_OK)).isTrue();
    assertThat(PrivacyClass.CLOUD_OK.atLeastAsStrictAs(PrivacyClass.LOCAL_ONLY)).isFalse();
    assertThat(PrivacyClass.NEVER_LOG.atLeastAsStrictAs(PrivacyClass.NEVER_LOG)).isTrue();
    assertThat(PrivacyClass.CLOUD_OK.mayLeaveHost()).isTrue();
    assertThat(PrivacyClass.LOCAL_ONLY.mayLeaveHost()).isFalse();
    assertThat(PrivacyClass.NEVER_LOG.mayLeaveHost()).isFalse();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "surface:web", "connector:email", "plugin:x.y-z", "ha:light.kitchen", "frigate:cam/1", "cron:daily",
        "webhook:github", "core:orchestrator", "llm:local~"
      })
  void provenanceSourceAcceptsVocabulary(String source) {
    if (source.contains("~")) {
      assertThatThrownBy(() -> prov(source, TrustLevel.TRUSTED_USER, PrivacyClass.CLOUD_OK, null))
          .isInstanceOf(IllegalArgumentException.class);
    } else {
      assertThat(prov(source, TrustLevel.TRUSTED_USER, PrivacyClass.CLOUD_OK, null).source()).isEqualTo(source);
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "web", "surface:", "unknown:x", "Surface:web", "surface:a b", "surface:é"})
  void provenanceSourceRejectsOthers(String source) {
    assertThatThrownBy(() -> prov(source, TrustLevel.TRUSTED_USER, PrivacyClass.CLOUD_OK, null))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("source");
  }

  @Test
  void provenanceSourceLengthLimit() {
    String ok = "surface:" + "a".repeat(128);
    assertThat(prov(ok, TrustLevel.TRUSTED_USER, PrivacyClass.CLOUD_OK, null).source()).isEqualTo(ok);
    assertThatThrownBy(() -> prov(ok + "a", TrustLevel.TRUSTED_USER, PrivacyClass.CLOUD_OK, null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void provenanceNullChecks() {
    assertThatThrownBy(() -> new Provenance("surface:web", null, PrivacyClass.CLOUD_OK, null, T0))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new Provenance("surface:web", TrustLevel.TRUSTED_USER, null, null, T0))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(
            () -> new Provenance("surface:web", TrustLevel.TRUSTED_USER, PrivacyClass.CLOUD_OK, null, null))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(
            () -> new Provenance(null, TrustLevel.TRUSTED_USER, PrivacyClass.CLOUD_OK, null, T0))
        .isInstanceOf(NullPointerException.class);
  }

  @Test
  void provenanceRoundTripWithNullOrigin() {
    assertThat(roundTrip(user())).contains("\"originEventId\":null");
    roundTrip(prov("connector:email", TrustLevel.UNTRUSTED_EXTERNAL, PrivacyClass.LOCAL_ONLY, ID1));
  }

  @Test
  void taintRejectsEmptyAndNull() {
    assertThatThrownBy(() -> new Taint(List.of())).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new Taint(null)).isInstanceOf(NullPointerException.class);
    assertThatThrownBy(Taint::of).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void taintDedupesAndSorts() {
    Provenance b = prov("surface:b", TrustLevel.TRUSTED_USER, PrivacyClass.CLOUD_OK, ID2);
    Provenance a2 = prov("surface:a", TrustLevel.TRUSTED_USER, PrivacyClass.CLOUD_OK, ID2);
    Provenance a1 = prov("surface:a", TrustLevel.TRUSTED_USER, PrivacyClass.CLOUD_OK, ID1);
    Provenance aNull = prov("surface:a", TrustLevel.TRUSTED_USER, PrivacyClass.CLOUD_OK, null);
    Taint t = Taint.of(b, a2, a1, aNull, b, a1);
    assertThat(t.sources()).containsExactly(aNull, a1, a2, b);
  }

  @Test
  void taintSortsByObservedAtAfterSourceAndOrigin() {
    Provenance late = new Provenance("surface:a", TrustLevel.TRUSTED_USER, PrivacyClass.CLOUD_OK, ID1, T0.plusSeconds(60));
    Provenance early = new Provenance("surface:a", TrustLevel.TRUSTED_USER, PrivacyClass.CLOUD_OK, ID1, T0);
    assertThat(Taint.of(late, early).sources()).containsExactly(early, late);
    assertThat(Taint.of(early, late).sources()).containsExactly(early, late);
  }

  @Test
  void taintUnionMinTrustStrictestPrivacy() {
    Taint u = Taint.of(user());
    Taint e = Taint.of(external());
    Taint both = u.union(e);
    assertThat(both.sources()).hasSize(2);
    assertThat(both.minTrust()).isEqualTo(TrustLevel.UNTRUSTED_EXTERNAL);
    assertThat(both.strictestPrivacy()).isEqualTo(PrivacyClass.LOCAL_ONLY);
    assertThat(both.containsUntrusted()).isTrue();
    assertThat(u.containsUntrusted()).isFalse();
    assertThat(u.minTrust()).isEqualTo(TrustLevel.TRUSTED_USER);
    assertThat(Taint.of(user(), system()).minTrust()).isEqualTo(TrustLevel.VERIFIED_SYSTEM);
    assertThat(u.union(u)).isEqualTo(u);
  }

  @Test
  void taintSourcesAreImmutable() {
    Taint t = Taint.of(user());
    assertThatThrownBy(() -> t.sources().add(external())).isInstanceOf(UnsupportedOperationException.class);
  }

  @Test
  void taintRoundTrip() {
    roundTrip(Taint.of(user(), external(), system()));
  }
}
