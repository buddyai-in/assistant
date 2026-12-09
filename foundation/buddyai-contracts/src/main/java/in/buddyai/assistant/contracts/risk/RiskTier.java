package in.buddyai.assistant.contracts.risk;

/**
 * Planner path order: TIER_0 &lt; TIER_1 &lt; TIER_2. {@code SAFETY_REFLEX} is outside the order; any
 * comparison with it throws (ADR-002).
 */
public enum RiskTier {
  TIER_0_READ,
  TIER_1_REVERSIBLE,
  TIER_2_EXTERNAL_OR_PHYSICAL,
  SAFETY_REFLEX;

  /** False only for SAFETY_REFLEX. */
  public boolean isPlannerTier() {
    return this != SAFETY_REFLEX;
  }

  public static RiskTier max(RiskTier a, RiskTier b) {
    requireComparable(a, b);
    return a.compareTo(b) >= 0 ? a : b;
  }

  public boolean atLeast(RiskTier other) {
    requireComparable(this, other);
    return compareTo(other) >= 0;
  }

  private static void requireComparable(RiskTier a, RiskTier b) {
    if (!a.isPlannerTier() || !b.isPlannerTier()) {
      throw new IllegalArgumentException("SAFETY_REFLEX is not comparable with planner tiers");
    }
  }
}
