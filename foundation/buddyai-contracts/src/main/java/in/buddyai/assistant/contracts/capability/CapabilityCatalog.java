package in.buddyai.assistant.contracts.capability;

import in.buddyai.assistant.contracts.risk.RiskTier;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** The closed capability catalog of ADR-005. Adding a capability requires an ADR. */
public final class CapabilityCatalog {
  private static final Map<CapabilityId, CapabilityDescriptor> BY_ID;

  static {
    Map<CapabilityId, CapabilityDescriptor> m = new LinkedHashMap<>();
    for (CatalogRows.Row r : CatalogRows.ROWS) {
      boolean fallback =
          r.tier() == RiskTier.TIER_1_REVERSIBLE || r.tier() == RiskTier.TIER_2_EXTERNAL_OR_PHYSICAL;
      CapabilityId id = new CapabilityId(r.id());
      m.put(
          id,
          new CapabilityDescriptor(
              id,
              r.tier(),
              r.privacy(),
              r.flags(),
              r.degradesTo() == null ? null : new CapabilityId(r.degradesTo()),
              fallback));
    }
    BY_ID = Map.copyOf(m);
    ALL = List.copyOf(m.values());
  }

  private static final List<CapabilityDescriptor> ALL;

  private CapabilityCatalog() {}

  public static CapabilityDescriptor get(CapabilityId id) {
    return Objects.requireNonNull(BY_ID.get(Objects.requireNonNull(id, "id")), "unknown capability");
  }

  /** In the order of the ADR-005 table. */
  public static List<CapabilityDescriptor> all() {
    return ALL;
  }

  public static boolean contains(String id) {
    return id != null && CatalogRows.contains(id);
  }
}
