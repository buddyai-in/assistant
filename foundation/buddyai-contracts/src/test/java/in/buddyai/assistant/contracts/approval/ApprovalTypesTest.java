package in.buddyai.assistant.contracts.approval;

import static in.buddyai.assistant.contracts.Fixtures.ID1;
import static in.buddyai.assistant.contracts.Fixtures.ID2;
import static in.buddyai.assistant.contracts.Fixtures.roundTrip;
import static in.buddyai.assistant.contracts.Fixtures.user;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import in.buddyai.assistant.common.hash.Sha256Digest;
import in.buddyai.assistant.common.id.Ulid;
import in.buddyai.assistant.common.json.CanonicalJson;
import in.buddyai.assistant.contracts.capability.CapabilityId;
import in.buddyai.assistant.contracts.risk.RiskTier;
import in.buddyai.assistant.contracts.tool.ToolName;
import in.buddyai.assistant.contracts.trust.Taint;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class ApprovalTypesTest {
  static final Instant EXPIRES = Instant.parse("2026-12-09T10:20:00Z");
  static final Ulid APPROVAL_ID = Ulid.parse("01JF8Z5Q4N3XKJ2M7V9T6RWBCD");

  private static ApprovalBinding binding() {
    return GoldenBindingTest.v4("Lunch on Friday?", GoldenBindingTest.NONCE_V4);
  }

  private static ApprovalRequest request(
      ApprovalBinding b, Sha256Digest hash, CapabilityId cap, RiskTier tier, String summary, Instant createdAt) {
    return new ApprovalRequest(APPROVAL_ID, ID2, cap, tier, b, hash, summary, Taint.of(user()), createdAt);
  }

  private static ApprovalRequest validRequest() {
    ApprovalBinding b = binding();
    return request(b, b.hash(), CapabilityId.MESSAGING_SEND, RiskTier.TIER_2_EXTERNAL_OR_PHYSICAL, "Send email to Alice", EXPIRES.minus(Duration.ofMinutes(10)));
  }

  // ---- enums and policy

  @Test
  void enumsAndFactorOrder() {
    assertThat(ApproverFactor.values()).containsExactly(ApproverFactor.NATIVE_DEVICE_KEY, ApproverFactor.WEBAUTHN_PASSKEY);
    assertThat(ApprovalOutcome.values()).containsExactly(ApprovalOutcome.APPROVED, ApprovalOutcome.DENIED);
    assertThat(ApprovalState.values())
        .containsExactly(
            ApprovalState.PENDING, ApprovalState.GRANTED, ApprovalState.CONSUMED, ApprovalState.DENIED,
            ApprovalState.EXPIRED, ApprovalState.WITHDRAWN);
  }

  @Test
  void policyInvariants() {
    ApproverPolicy p = new ApproverPolicy("p-1", List.of(ApproverFactor.WEBAUTHN_PASSKEY, ApproverFactor.NATIVE_DEVICE_KEY), true);
    assertThat(p.acceptedFactors()).containsExactly(ApproverFactor.NATIVE_DEVICE_KEY, ApproverFactor.WEBAUTHN_PASSKEY);
    roundTrip(p);
    assertThatThrownBy(() -> new ApproverPolicy("p", List.of(), false)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ApproverPolicy("p", List.of(ApproverFactor.NATIVE_DEVICE_KEY, ApproverFactor.NATIVE_DEVICE_KEY), false))
        .isInstanceOf(IllegalArgumentException.class);
    for (String bad : new String[] {"", "-p", "P", "a_b", "a".repeat(65)}) {
      assertThatThrownBy(() -> new ApproverPolicy(bad, List.of(ApproverFactor.NATIVE_DEVICE_KEY), false)).as(bad)
          .isInstanceOf(IllegalArgumentException.class);
    }
    assertThatThrownBy(() -> new ApproverPolicy("p", null, false)).isInstanceOf(NullPointerException.class);
  }

  // ---- binding

  @Test
  void bindingInvariants() {
    ToolName tool = ToolName.parse("buddyai-connector-email/send_message");
    CanonicalJson args = CanonicalJson.of("{}");
    Sha256Digest ph = Sha256Digest.parse(GoldenBindingTest.PLUGIN_HASH);
    ApproverPolicy pol = GoldenBindingTest.ownerStrong();
    String nonce = GoldenBindingTest.NONCE_V4;
    assertThat(new ApprovalBinding(tool, args, ph, APPROVAL_ID, nonce, EXPIRES, pol)).isNotNull();
    assertThatThrownBy(() -> new ApprovalBinding(tool, CanonicalJson.of("[]"), ph, APPROVAL_ID, nonce, EXPIRES, pol))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ApprovalBinding(tool, args, ph, APPROVAL_ID, nonce, EXPIRES.plusMillis(1), pol))
        .isInstanceOf(IllegalArgumentException.class);
    for (String badNonce : new String[] {"", "short", nonce + "A", nonce.substring(1), nonce.replace('A', '+'),
        // 43 chars of valid alphabet whose last char has non-zero trailing bits (non-canonical base64url)
        nonce.substring(0, 42) + "9"}) {
      assertThatThrownBy(() -> new ApprovalBinding(tool, args, ph, APPROVAL_ID, badNonce, EXPIRES, pol)).as(badNonce)
          .isInstanceOf(IllegalArgumentException.class);
    }
    assertThatThrownBy(() -> new ApprovalBinding(null, args, ph, APPROVAL_ID, nonce, EXPIRES, pol)).isInstanceOf(NullPointerException.class);
  }

  @Test
  void bindingCanonicalJsonHasEightMembers() {
    var node = binding().canonicalJson().toTree();
    assertThat(node.size()).isEqualTo(8);
    assertThat(node.get("v").isIntegralNumber()).isTrue();
    assertThat(node.get("v").asInt()).isEqualTo(1);
  }

  // ---- request

  @Test
  void validRequestRoundTrips() {
    roundTrip(validRequest());
  }

  @Test
  void requestRejectsWrongBindingHash() {
    ApprovalBinding b = binding();
    Sha256Digest wrong = Sha256Digest.parse(GoldenBindingTest.V5_HASH);
    assertThatThrownBy(() -> request(b, wrong, CapabilityId.MESSAGING_SEND, RiskTier.TIER_2_EXTERNAL_OR_PHYSICAL, "s", EXPIRES.minusSeconds(60)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("bindingHash");
  }

  @Test
  void requestRejectsApprovalIdMismatch() {
    ApprovalBinding b = binding();
    assertThatThrownBy(
            () -> new ApprovalRequest(ID2, ID2, CapabilityId.MESSAGING_SEND, RiskTier.TIER_2_EXTERNAL_OR_PHYSICAL, b, b.hash(), "s", Taint.of(user()), EXPIRES.minusSeconds(60)))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void requestRejectsNonTier2() {
    ApprovalBinding b = binding();
    for (RiskTier t : new RiskTier[] {RiskTier.TIER_0_READ, RiskTier.TIER_1_REVERSIBLE, RiskTier.SAFETY_REFLEX}) {
      assertThatThrownBy(() -> request(b, b.hash(), CapabilityId.MESSAGING_SEND, t, "s", EXPIRES.minusSeconds(60)))
          .as(t.name()).isInstanceOf(IllegalArgumentException.class);
    }
  }

  @Test
  void requestTtlAtMostFifteenMinutes() {
    ApprovalBinding b = binding();
    assertThat(request(b, b.hash(), CapabilityId.MESSAGING_SEND, RiskTier.TIER_2_EXTERNAL_OR_PHYSICAL, "s", EXPIRES.minus(Duration.ofMinutes(15)))).isNotNull();
    assertThatThrownBy(() -> request(b, b.hash(), CapabilityId.MESSAGING_SEND, RiskTier.TIER_2_EXTERNAL_OR_PHYSICAL, "s", EXPIRES.minus(Duration.ofMinutes(15)).minusSeconds(1)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> request(b, b.hash(), CapabilityId.MESSAGING_SEND, RiskTier.TIER_2_EXTERNAL_OR_PHYSICAL, "s", EXPIRES.minus(Duration.ofMinutes(16))))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> request(b, b.hash(), CapabilityId.MESSAGING_SEND, RiskTier.TIER_2_EXTERNAL_OR_PHYSICAL, "s", EXPIRES))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> request(b, b.hash(), CapabilityId.MESSAGING_SEND, RiskTier.TIER_2_EXTERNAL_OR_PHYSICAL, "s", EXPIRES.plusSeconds(1)))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void requestHumanSummary() {
    ApprovalBinding b = binding();
    Instant created = EXPIRES.minusSeconds(60);
    assertThatThrownBy(() -> request(b, b.hash(), CapabilityId.MESSAGING_SEND, RiskTier.TIER_2_EXTERNAL_OR_PHYSICAL, " ", created))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> request(b, b.hash(), CapabilityId.MESSAGING_SEND, RiskTier.TIER_2_EXTERNAL_OR_PHYSICAL, "s".repeat(501), created))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(request(b, b.hash(), CapabilityId.MESSAGING_SEND, RiskTier.TIER_2_EXTERNAL_OR_PHYSICAL, "s".repeat(500), created)).isNotNull();
  }

  @Test
  void stepUpCapabilityRequiresStepUpPolicy() {
    ApprovalBinding noStepUp = binding();
    assertThatThrownBy(() -> request(noStepUp, noStepUp.hash(), CapabilityId.HOME_LOCK, RiskTier.TIER_2_EXTERNAL_OR_PHYSICAL, "Unlock", EXPIRES.minusSeconds(60)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("stepUp");
    ApprovalBinding withStepUp =
        new ApprovalBinding(
            noStepUp.toolName(), noStepUp.canonicalArgs(), noStepUp.pluginHash(), noStepUp.approvalId(), noStepUp.nonce(), noStepUp.expiresAt(),
            new ApproverPolicy("owner-strong", List.of(ApproverFactor.WEBAUTHN_PASSKEY), true));
    assertThat(request(withStepUp, withStepUp.hash(), CapabilityId.HOME_LOCK, RiskTier.TIER_2_EXTERNAL_OR_PHYSICAL, "Unlock", EXPIRES.minusSeconds(60))).isNotNull();
  }

  // ---- grant

  private static ApprovalGrant passkey(String cred, String sig, String authData, String clientData) {
    return new ApprovalGrant(ID1, binding().hash(), ApproverFactor.WEBAUTHN_PASSKEY, cred, sig, authData, clientData, EXPIRES);
  }

  @Test
  void grantShapes() {
    roundTrip(passkey("Y3JlZA", "c2ln", "YXV0aA", "Y2xpZW50"));
    roundTrip(new ApprovalGrant(ID1, binding().hash(), ApproverFactor.NATIVE_DEVICE_KEY, "k1", "c2ln", null, null, EXPIRES));

    assertThatThrownBy(() -> passkey("Y3JlZA", "c2ln", null, "Y2xpZW50")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> passkey("Y3JlZA", "c2ln", "YXV0aA", null)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ApprovalGrant(ID1, binding().hash(), ApproverFactor.NATIVE_DEVICE_KEY, "k1", "c2ln", "YXV0aA", null, EXPIRES))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ApprovalGrant(ID1, binding().hash(), ApproverFactor.NATIVE_DEVICE_KEY, "k1", "c2ln", null, "Y2xpZW50", EXPIRES))
        .isInstanceOf(IllegalArgumentException.class);
    for (String bad : new String[] {"", "has space", "pad==", "a+b", "a/b"}) {
      assertThatThrownBy(() -> passkey(bad, "c2ln", "YXV0aA", "Y2xpZW50")).as("cred " + bad).isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> passkey("Y3JlZA", bad, "YXV0aA", "Y2xpZW50")).as("sig " + bad).isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> passkey("Y3JlZA", "c2ln", bad, "Y2xpZW50")).as("authData " + bad).isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> passkey("Y3JlZA", "c2ln", "YXV0aA", bad)).as("clientData " + bad).isInstanceOf(IllegalArgumentException.class);
    }
  }
}
