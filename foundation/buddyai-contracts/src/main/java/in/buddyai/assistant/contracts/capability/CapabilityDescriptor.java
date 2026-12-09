package in.buddyai.assistant.contracts.capability;

import static in.buddyai.assistant.contracts.internal.Checks.nn;
import static in.buddyai.assistant.contracts.internal.Checks.require;

import in.buddyai.assistant.contracts.risk.RiskTier;
import in.buddyai.assistant.contracts.trust.PrivacyClass;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;
import org.jspecify.annotations.Nullable;

public record CapabilityDescriptor(
    CapabilityId id,
    @Nullable RiskTier floorTier,
    @Nullable PrivacyClass privacyFloor,
    Set<CapabilityFlag> flags,
    @Nullable CapabilityId degradesTo,
    boolean notifyFallback) {

  public CapabilityDescriptor {
    nn(id, "id");
    nn(flags, "flags");
    flags = flags.isEmpty() ? Set.of() : Collections.unmodifiableSet(EnumSet.copyOf(flags));
    boolean system = flags.contains(CapabilityFlag.SYSTEM);
    require((floorTier == null) == system, "floorTier must be null if and only if the SYSTEM flag is set");
    require((privacyFloor == null) == system, "privacyFloor must be null if and only if the SYSTEM flag is set");
    require(floorTier != RiskTier.SAFETY_REFLEX, "floorTier must not be SAFETY_REFLEX");
    require(
        !flags.contains(CapabilityFlag.UNTRUSTED_TRIGGER_UNDER_STANDING),
        "UNTRUSTED_TRIGGER_UNDER_STANDING is not set on any capability yet");
    if (degradesTo != null) {
      require(
          id.equals(CapabilityId.MESSAGING_SEND) && degradesTo.equals(CapabilityId.MESSAGING_ASSISTED_SEND),
          "degradesTo is only allowed for messaging.send -> messaging.assisted_send");
    }
    boolean needsFallback =
        floorTier == RiskTier.TIER_1_REVERSIBLE || floorTier == RiskTier.TIER_2_EXTERNAL_OR_PHYSICAL;
    require(!needsFallback || notifyFallback, "notifyFallback must be true for TIER_1 and TIER_2 capabilities");
  }
}
