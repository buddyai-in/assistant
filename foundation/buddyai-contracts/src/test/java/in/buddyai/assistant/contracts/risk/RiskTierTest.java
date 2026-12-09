package in.buddyai.assistant.contracts.risk;

import static in.buddyai.assistant.contracts.risk.RiskTier.SAFETY_REFLEX;
import static in.buddyai.assistant.contracts.risk.RiskTier.TIER_0_READ;
import static in.buddyai.assistant.contracts.risk.RiskTier.TIER_1_REVERSIBLE;
import static in.buddyai.assistant.contracts.risk.RiskTier.TIER_2_EXTERNAL_OR_PHYSICAL;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class RiskTierTest {

  @Test
  void plannerTier() {
    assertThat(TIER_0_READ.isPlannerTier()).isTrue();
    assertThat(TIER_1_REVERSIBLE.isPlannerTier()).isTrue();
    assertThat(TIER_2_EXTERNAL_OR_PHYSICAL.isPlannerTier()).isTrue();
    assertThat(SAFETY_REFLEX.isPlannerTier()).isFalse();
  }

  @Test
  void maxAndAtLeast() {
    assertThat(RiskTier.max(TIER_0_READ, TIER_2_EXTERNAL_OR_PHYSICAL)).isEqualTo(TIER_2_EXTERNAL_OR_PHYSICAL);
    assertThat(RiskTier.max(TIER_1_REVERSIBLE, TIER_0_READ)).isEqualTo(TIER_1_REVERSIBLE);
    assertThat(TIER_2_EXTERNAL_OR_PHYSICAL.atLeast(TIER_1_REVERSIBLE)).isTrue();
    assertThat(TIER_0_READ.atLeast(TIER_1_REVERSIBLE)).isFalse();
    assertThat(TIER_1_REVERSIBLE.atLeast(TIER_1_REVERSIBLE)).isTrue();
  }

  @Test
  void safetyReflexIsNotComparable() {
    assertThatThrownBy(() -> RiskTier.max(SAFETY_REFLEX, TIER_0_READ)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> RiskTier.max(TIER_0_READ, SAFETY_REFLEX)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> RiskTier.max(SAFETY_REFLEX, SAFETY_REFLEX))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> SAFETY_REFLEX.atLeast(TIER_0_READ)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> TIER_0_READ.atLeast(SAFETY_REFLEX)).isInstanceOf(IllegalArgumentException.class);
  }
}
