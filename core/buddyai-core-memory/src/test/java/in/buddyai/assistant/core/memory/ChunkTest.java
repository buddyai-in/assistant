package in.buddyai.assistant.core.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import in.buddyai.assistant.contracts.trust.PrivacyClass;
import in.buddyai.assistant.contracts.trust.TrustLevel;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class ChunkTest {

  static final String ID = "01HZX0000000000000000000AA";

  static Chunk.Builder valid() {
    return Chunk.builder()
        .id(ID)
        .subjectId("owner")
        .source("chat")
        .originEventId("01HZX0000000000000000000BB")
        .content("Meeting with Asha on Friday")
        .searchText("meeting with asha on friday")
        .trustLevel(TrustLevel.TRUSTED_USER)
        .privacyClass(PrivacyClass.CLOUD_OK)
        .observedAt(Instant.parse("2026-12-10T10:00:00Z"))
        .createdAt(Instant.parse("2026-12-10T10:00:01Z"));
  }

  @Test
  void defaultsToOwnerScopeAndNoModel() {
    Chunk c = valid().build();
    assertThat(c.visibilityScope()).isEqualTo(VisibilityScope.OWNER);
    assertThat(c.modelId()).isNull();
  }

  @Test
  void neverLogContentIsRejectedAtConstruction() {
    assertThatThrownBy(() -> valid().privacyClass(PrivacyClass.NEVER_LOG).build())
        .isInstanceOf(NeverLogContentException.class);
  }

  @Test
  void idMustBe26Characters() {
    assertThatThrownBy(() -> valid().id("short").build())
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void blankContentSubjectAndSourceAreRejected() {
    assertThatThrownBy(() -> valid().content(" ").build())
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> valid().subjectId("").build())
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> valid().source(" ").build())
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void requiredFieldsAreNotNull() {
    assertThatThrownBy(() -> valid().trustLevel(null).build())
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> valid().observedAt(null).build())
        .isInstanceOf(NullPointerException.class);
  }
}
