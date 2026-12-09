package in.buddyai.assistant.contracts.approval;

import static in.buddyai.assistant.contracts.Fixtures.roundTrip;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import in.buddyai.assistant.common.hash.Sha256Digest;
import in.buddyai.assistant.common.id.Ulid;
import in.buddyai.assistant.common.json.CanonicalJson;
import in.buddyai.assistant.contracts.capability.CapabilityId;
import in.buddyai.assistant.contracts.tool.ToolName;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class StandingApprovalTest {
  static final Ulid SID = Ulid.parse("01JF8Z7A2B3C4D5E6F7G8H9J0K");
  static final Instant FROM = Instant.parse("2026-12-09T00:00:00Z");
  static final Instant TO = Instant.parse("2026-12-16T00:00:00Z");
  static final CanonicalJson CONSTRAINT =
      CanonicalJson.of(
          "{\"type\":\"object\",\"properties\":{\"mode\":{\"const\":\"screen\"}},\"required\":[\"mode\"],\"additionalProperties\":false}");

  static ApprovalGrant grantFor(Ulid id, Sha256Digest hash) {
    return new ApprovalGrant(id, hash, ApproverFactor.NATIVE_DEVICE_KEY, "cred-1", "c2lnbmF0dXJl", null, null, FROM);
  }

  static StandingApproval standing(
      CapabilityId cap, Instant from, Instant to, Integer maxUses, Sha256Digest bindingHash, ApprovalGrant grant) {
    return new StandingApproval(
        SID,
        ToolName.parse("buddyai-connector-voice/screen_call"),
        cap,
        CONSTRAINT,
        Sha256Digest.parse(GoldenBindingTest.PLUGIN_HASH),
        from,
        to,
        maxUses,
        GoldenBindingTest.ownerStrong(),
        bindingHash,
        grant);
  }

  static Sha256Digest hashOf(CapabilityId cap, Instant from, Instant to, Integer maxUses) {
    // Build once with a placeholder hash to obtain bindingCanonicalJson() through the public API.
    return in.buddyai.assistant.common.hash.Sha256.ofCanonical(
        StandingApproval.bindingJson(
            SID,
            ToolName.parse("buddyai-connector-voice/screen_call"),
            CONSTRAINT,
            Sha256Digest.parse(GoldenBindingTest.PLUGIN_HASH),
            from,
            to,
            maxUses,
            GoldenBindingTest.ownerStrong()));
  }

  static StandingApproval valid(CapabilityId cap, Instant from, Instant to, Integer maxUses) {
    Sha256Digest h = hashOf(cap, from, to, maxUses);
    return standing(cap, from, to, maxUses, h, grantFor(SID, h));
  }

  /** The V7 fixture of contracts-spec section 10, bound with the spec's hash. */
  static StandingApproval v7Standing() {
    Sha256Digest h = Sha256Digest.parse(GoldenBindingTest.V7_HASH);
    return standing(CapabilityId.CALL_SCREEN, FROM, TO, null, h, grantFor(SID, h));
  }

  @Test
  void validStandingApprovalRoundTrips() {
    roundTrip(valid(CapabilityId.CALL_SCREEN, FROM, TO, null));
    roundTrip(valid(CapabilityId.CALL_SCREEN, FROM, TO, 5));
  }

  @Test
  void maxUsesIsPartOfTheBindingAsIntegerOrNull() {
    assertThat(valid(CapabilityId.CALL_SCREEN, FROM, TO, 5).bindingCanonicalJson().value()).contains("\"maxUses\":5");
    assertThat(valid(CapabilityId.CALL_SCREEN, FROM, TO, null).bindingCanonicalJson().value())
        .contains("\"maxUses\":null");
  }

  @Test
  void rejectsWrongBindingHash() {
    Sha256Digest wrong = Sha256Digest.parse(GoldenBindingTest.V4_HASH);
    assertThatThrownBy(() -> standing(CapabilityId.CALL_SCREEN, FROM, TO, null, wrong, grantFor(SID, wrong)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("bindingHash");
  }

  @Test
  void rejectsGrantMismatch() {
    Sha256Digest h = hashOf(CapabilityId.CALL_SCREEN, FROM, TO, null);
    assertThatThrownBy(
            () ->
                standing(
                    CapabilityId.CALL_SCREEN, FROM, TO, null, h, grantFor(Ulid.parse("01JF8Z5Q4N3XKJ2M7V9T6RWBCD"), h)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                standing(
                    CapabilityId.CALL_SCREEN,
                    FROM,
                    TO,
                    null,
                    h,
                    grantFor(SID, Sha256Digest.parse(GoldenBindingTest.V4_HASH))))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void rejectsCapabilitiesThatForbidStanding() {
    for (CapabilityId cap : new CapabilityId[] {CapabilityId.HOME_LOCK, CapabilityId.HOME_ALARM, CapabilityId.APPROVE_STRONG}) {
      assertThatThrownBy(() -> valid(cap, FROM, TO, null)).as(cap.value()).isInstanceOf(IllegalArgumentException.class);
    }
  }

  @Test
  void validityWindow() {
    assertThat(valid(CapabilityId.CALL_SCREEN, FROM, FROM.plus(Duration.ofDays(90)), null)).isNotNull();
    assertThatThrownBy(() -> valid(CapabilityId.CALL_SCREEN, FROM, FROM.plus(Duration.ofDays(90)).plusSeconds(1), null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> valid(CapabilityId.CALL_SCREEN, FROM, FROM, null)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> valid(CapabilityId.CALL_SCREEN, TO, FROM, null)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> valid(CapabilityId.CALL_SCREEN, FROM.plusMillis(1), TO, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> valid(CapabilityId.CALL_SCREEN, FROM, TO.plusMillis(1), null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void maxUsesAtLeastOne() {
    assertThat(valid(CapabilityId.CALL_SCREEN, FROM, TO, 1)).isNotNull();
    assertThatThrownBy(() -> valid(CapabilityId.CALL_SCREEN, FROM, TO, 0)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> valid(CapabilityId.CALL_SCREEN, FROM, TO, -1)).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void argsConstraintMustBeObject() {
    Sha256Digest h = hashOf(CapabilityId.CALL_SCREEN, FROM, TO, null);
    assertThatThrownBy(
            () ->
                new StandingApproval(
                    SID,
                    ToolName.parse("buddyai-connector-voice/screen_call"),
                    CapabilityId.CALL_SCREEN,
                    CanonicalJson.of("true"),
                    Sha256Digest.parse(GoldenBindingTest.PLUGIN_HASH),
                    FROM,
                    TO,
                    null,
                    GoldenBindingTest.ownerStrong(),
                    h,
                    grantFor(SID, h)))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
