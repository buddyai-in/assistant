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

import in.buddyai.assistant.contracts.risk.RiskTier;
import in.buddyai.assistant.contracts.trust.PrivacyClass;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Raw ADR-005 table, keyed by plain strings so that {@link CapabilityId} validation never depends on
 * {@link CapabilityCatalog} class initialization (avoids a static-init cycle).
 */
final class CatalogRows {
  private CatalogRows() {}

  record Row(
      String id,
      @Nullable RiskTier tier,
      @Nullable PrivacyClass privacy,
      Set<CapabilityFlag> flags,
      @Nullable String degradesTo) {}

  /** Order and content exactly as the table in ADR-005. */
  static final List<Row> ROWS =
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

  static boolean contains(String id) {
    for (Row r : ROWS) {
      if (r.id().equals(id)) {
        return true;
      }
    }
    return false;
  }
}
