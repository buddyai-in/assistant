package in.buddyai.assistant.core.memory;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** ADR-006 section 4: a chunk is visible to an audience iff chunk.scope >= audience. */
class VisibilityScopeTest {

  @Test
  void orderIsOwnerHouseholdExternal() {
    assertThat(VisibilityScope.values())
        .containsExactly(
            VisibilityScope.OWNER, VisibilityScope.HOUSEHOLD, VisibilityScope.EXTERNAL);
  }

  @Test
  void ownerAudienceSeesEverything() {
    for (VisibilityScope chunk : VisibilityScope.values()) {
      assertThat(chunk.visibleTo(VisibilityScope.OWNER)).isTrue();
    }
  }

  @Test
  void externalAudienceSeesOnlyExternalChunks() {
    assertThat(VisibilityScope.OWNER.visibleTo(VisibilityScope.EXTERNAL)).isFalse();
    assertThat(VisibilityScope.HOUSEHOLD.visibleTo(VisibilityScope.EXTERNAL)).isFalse();
    assertThat(VisibilityScope.EXTERNAL.visibleTo(VisibilityScope.EXTERNAL)).isTrue();
  }

  @Test
  void householdAudienceSeesHouseholdAndExternalChunks() {
    assertThat(VisibilityScope.OWNER.visibleTo(VisibilityScope.HOUSEHOLD)).isFalse();
    assertThat(VisibilityScope.HOUSEHOLD.visibleTo(VisibilityScope.HOUSEHOLD)).isTrue();
    assertThat(VisibilityScope.EXTERNAL.visibleTo(VisibilityScope.HOUSEHOLD)).isTrue();
  }

  @Test
  void defaultForNewChunksIsOwner() {
    assertThat(VisibilityScope.DEFAULT).isEqualTo(VisibilityScope.OWNER);
  }
}
