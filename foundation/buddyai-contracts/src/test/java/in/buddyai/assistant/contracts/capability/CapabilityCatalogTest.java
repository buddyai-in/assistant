package in.buddyai.assistant.contracts.capability;

import static in.buddyai.assistant.contracts.capability.CapabilityFlag.NO_STANDING;
import static in.buddyai.assistant.contracts.capability.CapabilityFlag.REQUIRES_BRIEF;
import static in.buddyai.assistant.contracts.capability.CapabilityFlag.STANDING_ONLY;
import static in.buddyai.assistant.contracts.capability.CapabilityFlag.STEP_UP;
import static in.buddyai.assistant.contracts.capability.CapabilityFlag.SYSTEM;
import static in.buddyai.assistant.contracts.risk.RiskTier.TIER_0_READ;
import static in.buddyai.assistant.contracts.risk.RiskTier.TIER_1_REVERSIBLE;
import static in.buddyai.assistant.contracts.risk.RiskTier.TIER_2_EXTERNAL_OR_PHYSICAL;
import static in.buddyai.assistant.contracts.trust.PrivacyClass.CLOUD_OK;
import static in.buddyai.assistant.contracts.trust.PrivacyClass.LOCAL_ONLY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import in.buddyai.assistant.common.json.BuddyJson;
import in.buddyai.assistant.contracts.Fixtures;
import in.buddyai.assistant.contracts.risk.RiskTier;
import in.buddyai.assistant.contracts.trust.PrivacyClass;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class CapabilityCatalogTest {

  /** The ADR-005 table, typed independently of the implementation. */
  private record Row(String id, RiskTier tier, PrivacyClass privacy, Set<CapabilityFlag> flags, String degradesTo) {}

  private static final List<Row> ADR_005 =
      List.of(
          new Row("messaging.read", TIER_0_READ, LOCAL_ONLY, Set.of(), null),
          new Row("messaging.draft", TIER_1_REVERSIBLE, LOCAL_ONLY, Set.of(), null),
          new Row("messaging.send", TIER_2_EXTERNAL_OR_PHYSICAL, LOCAL_ONLY, Set.of(), "messaging.assisted_send"),
          new Row("messaging.assisted_send", TIER_2_EXTERNAL_OR_PHYSICAL, LOCAL_ONLY, Set.of(), null),
          new Row("call.place", TIER_2_EXTERNAL_OR_PHYSICAL, LOCAL_ONLY, Set.of(), null),
          new Row("call.agent", TIER_2_EXTERNAL_OR_PHYSICAL, LOCAL_ONLY, Set.of(REQUIRES_BRIEF), null),
          new Row("call.screen", TIER_2_EXTERNAL_OR_PHYSICAL, LOCAL_ONLY, Set.of(STANDING_ONLY), null),
          new Row("home.light", TIER_1_REVERSIBLE, CLOUD_OK, Set.of(), null),
          new Row("home.climate", TIER_1_REVERSIBLE, CLOUD_OK, Set.of(), null),
          new Row("home.lock", TIER_2_EXTERNAL_OR_PHYSICAL, LOCAL_ONLY, Set.of(STEP_UP, NO_STANDING), null),
          new Row("home.alarm", TIER_2_EXTERNAL_OR_PHYSICAL, LOCAL_ONLY, Set.of(STEP_UP, NO_STANDING), null),
          new Row("vision.person_event", TIER_0_READ, LOCAL_ONLY, Set.of(), null),
          new Row("device.files", TIER_0_READ, LOCAL_ONLY, Set.of(), null),
          new Row("device.status", TIER_0_READ, CLOUD_OK, Set.of(), null),
          new Row("device.clipboard", TIER_1_REVERSIBLE, LOCAL_ONLY, Set.of(), null),
          new Row("device.exec", TIER_2_EXTERNAL_OR_PHYSICAL, LOCAL_ONLY, Set.of(), null),
          new Row("presence.detect", TIER_0_READ, LOCAL_ONLY, Set.of(), null),
          new Row("notify.push", TIER_0_READ, CLOUD_OK, Set.of(), null),
          new Row("approve.strong", null, null, Set.of(SYSTEM), null));

  @Test
  void catalogHasNineteenRowsMatchingAdr005InOrder() {
    List<CapabilityDescriptor> all = CapabilityCatalog.all();
    assertThat(all).hasSize(19);
    assertThat(ADR_005).hasSize(19);
    for (int i = 0; i < ADR_005.size(); i++) {
      Row expected = ADR_005.get(i);
      CapabilityDescriptor d = all.get(i);
      assertThat(d.id().value()).as("row %d id", i).isEqualTo(expected.id());
      assertThat(d.floorTier()).as(expected.id() + " tier").isEqualTo(expected.tier());
      assertThat(d.privacyFloor()).as(expected.id() + " privacy").isEqualTo(expected.privacy());
      assertThat(d.flags()).as(expected.id() + " flags").isEqualTo(expected.flags());
      assertThat(d.degradesTo() == null ? null : d.degradesTo().value())
          .as(expected.id() + " degradesTo")
          .isEqualTo(expected.degradesTo());
      boolean tier12 = expected.tier() == TIER_1_REVERSIBLE || expected.tier() == TIER_2_EXTERNAL_OR_PHYSICAL;
      assertThat(d.notifyFallback()).as(expected.id() + " notifyFallback").isEqualTo(tier12);
      assertThat(CapabilityCatalog.get(d.id())).isSameAs(d);
      assertThat(CapabilityCatalog.contains(expected.id())).isTrue();
    }
  }

  @Test
  void oneConstantPerCatalogRow() throws Exception {
    List<String> constants = new ArrayList<>();
    for (var f : CapabilityId.class.getDeclaredFields()) {
      if (Modifier.isStatic(f.getModifiers()) && f.getType() == CapabilityId.class) {
        constants.add(((CapabilityId) f.get(null)).value());
      }
    }
    assertThat(constants).hasSize(19).containsExactlyInAnyOrderElementsOf(ADR_005.stream().map(Row::id).toList());
  }

  @Test
  void untrustedTriggerFlagIsSetNowhere() {
    assertThat(CapabilityCatalog.all()).noneMatch(d -> d.flags().contains(CapabilityFlag.UNTRUSTED_TRIGGER_UNDER_STANDING));
  }

  @Test
  void capabilityIdRejectsUnknownAndMalformed() {
    for (String bad : new String[] {"messaging.unknown", "Messaging.read", "messaging", "a.b.c", "", "home.lock "}) {
      assertThatThrownBy(() -> new CapabilityId(bad)).as(bad).isInstanceOf(IllegalArgumentException.class);
    }
    assertThatThrownBy(() -> new CapabilityId(null)).isInstanceOf(NullPointerException.class);
    assertThat(CapabilityCatalog.contains("messaging.unknown")).isFalse();
    assertThat(CapabilityCatalog.contains(null)).isFalse();
  }

  @Test
  void capabilityIdJsonIsString() {
    var m = BuddyJson.mapper();
    assertThat(m.writeValueAsString(CapabilityId.HOME_LOCK)).isEqualTo("\"home.lock\"");
    assertThat(m.readValue("\"home.lock\"", CapabilityId.class)).isEqualTo(CapabilityId.HOME_LOCK);
    assertThatThrownBy(() -> m.readValue("\"nope.nope\"", CapabilityId.class)).isInstanceOf(RuntimeException.class);
  }

  @Test
  void descriptorInvariants() {
    CapabilityId lock = CapabilityId.HOME_LOCK;
    // floor null iff SYSTEM
    assertThatThrownBy(() -> new CapabilityDescriptor(lock, null, null, Set.of(), null, true))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> new CapabilityDescriptor(lock, TIER_2_EXTERNAL_OR_PHYSICAL, LOCAL_ONLY, Set.of(SYSTEM), null, true))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new CapabilityDescriptor(lock, TIER_2_EXTERNAL_OR_PHYSICAL, null, Set.of(), null, true))
        .isInstanceOf(IllegalArgumentException.class);
    // SAFETY_REFLEX never a floor
    assertThatThrownBy(() -> new CapabilityDescriptor(lock, RiskTier.SAFETY_REFLEX, LOCAL_ONLY, Set.of(), null, true))
        .isInstanceOf(IllegalArgumentException.class);
    // degradesTo only messaging.send -> messaging.assisted_send
    assertThatThrownBy(
            () ->
                new CapabilityDescriptor(
                    lock, TIER_2_EXTERNAL_OR_PHYSICAL, LOCAL_ONLY, Set.of(), CapabilityId.MESSAGING_SEND, true))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                new CapabilityDescriptor(
                    CapabilityId.MESSAGING_SEND,
                    TIER_2_EXTERNAL_OR_PHYSICAL,
                    LOCAL_ONLY,
                    Set.of(),
                    CapabilityId.HOME_LOCK,
                    true))
        .isInstanceOf(IllegalArgumentException.class);
    // notifyFallback mandatory for tier 1/2
    assertThatThrownBy(() -> new CapabilityDescriptor(lock, TIER_2_EXTERNAL_OR_PHYSICAL, LOCAL_ONLY, Set.of(), null, false))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                new CapabilityDescriptor(
                    CapabilityId.HOME_LIGHT, TIER_1_REVERSIBLE, CLOUD_OK, Set.of(), null, false))
        .isInstanceOf(IllegalArgumentException.class);
    // the reserved flag cannot be used
    assertThatThrownBy(
            () ->
                new CapabilityDescriptor(
                    CapabilityId.CALL_SCREEN,
                    TIER_2_EXTERNAL_OR_PHYSICAL,
                    LOCAL_ONLY,
                    Set.of(CapabilityFlag.UNTRUSTED_TRIGGER_UNDER_STANDING),
                    null,
                    true))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new CapabilityDescriptor(null, TIER_0_READ, LOCAL_ONLY, Set.of(), null, false))
        .isInstanceOf(NullPointerException.class);
  }

  @Test
  void descriptorFlagsAreImmutable() {
    Set<CapabilityFlag> flags = CapabilityCatalog.get(CapabilityId.HOME_LOCK).flags();
    assertThatThrownBy(() -> flags.add(CapabilityFlag.SYSTEM)).isInstanceOf(UnsupportedOperationException.class);
  }

  @Test
  void descriptorRoundTrip() {
    Fixtures.roundTrip(CapabilityCatalog.get(CapabilityId.MESSAGING_SEND));
    Fixtures.roundTrip(CapabilityCatalog.get(CapabilityId.APPROVE_STRONG));
  }
}
