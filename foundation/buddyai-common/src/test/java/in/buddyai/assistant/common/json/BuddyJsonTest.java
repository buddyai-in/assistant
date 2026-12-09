package in.buddyai.assistant.common.json;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import tools.jackson.core.JacksonException;

class BuddyJsonTest {
  record Sample(String name, @Nullable String note, Instant at, int n) {}

  @Test
  void mapperIsSingleton() {
    assertThat(BuddyJson.mapper()).isSameAs(BuddyJson.mapper());
  }

  @Test
  void roundTripWritesExplicitNullsAndIsoInstants() {
    var m = BuddyJson.mapper();
    Sample s = new Sample("x", null, Instant.parse("2026-12-09T10:20:00Z"), 3);
    String json = m.writeValueAsString(s);
    assertThat(json).contains("\"note\":null").contains("\"at\":\"2026-12-09T10:20:00Z\"");
    assertThat(m.readValue(json, Sample.class)).isEqualTo(s);
  }

  @Test
  void failsOnUnknownDuplicateAndNullPrimitive() {
    var m = BuddyJson.mapper();
    String at = "\"at\":\"2026-12-09T10:20:00Z\"";
    assertThatThrownBy(
            () -> m.readValue("{\"name\":\"x\",\"note\":null," + at + ",\"n\":1,\"extra\":1}", Sample.class))
        .isInstanceOf(JacksonException.class);
    assertThatThrownBy(
            () -> m.readValue("{\"name\":\"x\",\"name\":\"y\",\"note\":null," + at + ",\"n\":1}", Sample.class))
        .isInstanceOf(JacksonException.class);
    assertThatThrownBy(
            () -> m.readValue("{\"name\":\"x\",\"note\":null," + at + ",\"n\":null}", Sample.class))
        .isInstanceOf(JacksonException.class);
  }
}
