package in.buddyai.assistant.contracts.plugin;

import static in.buddyai.assistant.contracts.internal.Checks.nn;
import static in.buddyai.assistant.contracts.internal.Checks.nonBlank;
import static in.buddyai.assistant.contracts.internal.Checks.pattern;
import static in.buddyai.assistant.contracts.internal.Checks.require;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import in.buddyai.assistant.common.json.CanonicalJson;
import in.buddyai.assistant.contracts.capability.CapabilityCatalog;
import in.buddyai.assistant.contracts.capability.CapabilityDescriptor;
import in.buddyai.assistant.contracts.capability.CapabilityFlag;
import in.buddyai.assistant.contracts.capability.CapabilityId;
import in.buddyai.assistant.contracts.risk.RiskTier;
import in.buddyai.assistant.contracts.trust.PrivacyClass;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * One manifest {@code capabilities[]} entry. The JSON member for {@link #capability()} is {@code id}
 * (connector-spi-spec manifest schema). A declared tier or privacy below the catalog floor is a load
 * error, never silently raised (ADR-005). {@code tier} and {@code privacy} are omitted from JSON when
 * null (the schema allows only enum values there).
 */
public record CapabilityDeclaration(
    @JsonProperty("id") CapabilityId capability,
    String tool,
    String description,
    CanonicalJson inputSchema,
    CanonicalJson outputSchema,
    @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable RiskTier tier,
    @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable PrivacyClass privacy) {
  private static final Pattern TOOL = Pattern.compile("^[A-Za-z0-9_.-]{1,64}$");

  public CapabilityDeclaration {
    nn(capability, "capability");
    CapabilityDescriptor floor = CapabilityCatalog.get(capability);
    require(!floor.flags().contains(CapabilityFlag.SYSTEM), "capability is a SYSTEM capability");
    pattern("tool", tool, TOOL);
    nonBlank("description", description, 4096);
    nn(inputSchema, "inputSchema");
    nn(outputSchema, "outputSchema");
    require(inputSchema.isObject(), "inputSchema must be a JSON object");
    require(outputSchema.isObject(), "outputSchema must be a JSON object");
    if (tier != null) {
      require(tier != RiskTier.SAFETY_REFLEX, "tier must not be SAFETY_REFLEX");
      require(tier.atLeast(floor.floorTier()), "tier is below the catalog floor (MANIFEST_TIER_BELOW_FLOOR)");
    }
    if (privacy != null) {
      require(
          privacy.atLeastAsStrictAs(floor.privacyFloor()),
          "privacy is below the catalog floor (MANIFEST_PRIVACY_BELOW_FLOOR)");
    }
  }

  /** max(catalog floor, declared tier). */
  public RiskTier effectiveTier() {
    RiskTier floor = CapabilityCatalog.get(capability).floorTier();
    return tier == null ? floor : RiskTier.max(floor, tier);
  }

  /** strictest(catalog floor, declared privacy). */
  public PrivacyClass effectivePrivacy() {
    PrivacyClass floor = CapabilityCatalog.get(capability).privacyFloor();
    return privacy == null ? floor : PrivacyClass.strictest(floor, privacy);
  }
}
