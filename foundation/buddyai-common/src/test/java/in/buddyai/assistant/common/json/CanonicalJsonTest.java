package in.buddyai.assistant.common.json;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ObjectNode;

class CanonicalJsonTest {

  record Holder(CanonicalJson payload) {}

  @Test
  void ofCanonicalizes() {
    CanonicalJson c = CanonicalJson.of("{\"b\": 1, \"a\": 2.0}");
    assertThat(c.value()).isEqualTo("{\"a\":2,\"b\":1}");
    assertThat(c.isObject()).isTrue();
    assertThat(CanonicalJson.of("[1]").isObject()).isFalse();
  }

  @Test
  void constructorRejectsNonCanonical() {
    assertThatThrownBy(() -> new CanonicalJson("{\"b\":1,\"a\":2}"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new CanonicalJson("{ }")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new CanonicalJson(null)).isInstanceOf(NullPointerException.class);
  }

  @Test
  void utf8AndTreeAreFreshCopies() {
    CanonicalJson c = CanonicalJson.of("{\"a\":\"€\"}");
    assertThat(c.utf8()).hasSize(11);
    c.utf8()[0] = 0;
    assertThat(c.utf8()[0]).isEqualTo((byte) '{');
    ((ObjectNode) c.toTree()).put("x", 1);
    assertThat(c.toTree().has("x")).isFalse();
  }

  @Test
  void ofNode() {
    var node = BuddyJson.mapper().readTree("{\"z\":1,\"a\":null}");
    assertThat(CanonicalJson.of(node).value()).isEqualTo("{\"a\":null,\"z\":1}");
  }

  @Test
  void jacksonEmbedsRawAndCanonicalizesOnRead() {
    var m = BuddyJson.mapper();
    CanonicalJson c = CanonicalJson.of("{\"a\":[1,2],\"b\":1}");
    String json = m.writeValueAsString(new Holder(c));
    assertThat(json).isEqualTo("{\"payload\":{\"a\":[1,2],\"b\":1}}");
    assertThat(m.readValue("{\"payload\":{\"b\":1,\"a\":[1,2]}}", Holder.class).payload())
        .isEqualTo(c);
  }
}
