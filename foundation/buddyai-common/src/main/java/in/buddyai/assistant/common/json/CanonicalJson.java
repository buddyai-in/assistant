package in.buddyai.assistant.common.json;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonRawValue;
import com.fasterxml.jackson.annotation.JsonValue;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import tools.jackson.databind.JsonNode;

/**
 * Immutable, already-canonical (RFC 8785) JSON text. The only JSON carrier in contracts records
 * ({@link JsonNode} is mutable and never appears in a record).
 */
public record CanonicalJson(String value) {

  public CanonicalJson {
    Objects.requireNonNull(value, "value");
    if (!Jcs.canonicalize(value).equals(value)) {
      throw new IllegalArgumentException("value is not canonical JSON");
    }
  }

  public static CanonicalJson of(String anyJson) {
    return new CanonicalJson(Jcs.canonicalize(anyJson));
  }

  public static CanonicalJson of(JsonNode node) {
    return new CanonicalJson(Jcs.canonicalize(node));
  }

  public boolean isObject() {
    return value.startsWith("{");
  }

  /** A fresh, mutable tree on every call. */
  public JsonNode toTree() {
    return BuddyJson.mapper().readTree(value);
  }

  public byte[] utf8() {
    return value.getBytes(StandardCharsets.UTF_8);
  }

  @JsonValue
  @JsonRawValue
  public String value() {
    return value;
  }

  @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
  static CanonicalJson fromNode(JsonNode node) {
    return of(node);
  }
}
