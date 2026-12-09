package in.buddyai.assistant.common.hash;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Objects;
import java.util.regex.Pattern;

/** A SHA-256 digest; text form is {@code sha256:<64 lowercase hex>}. */
public record Sha256Digest(byte[] bytes) {
  private static final Pattern TEXT = Pattern.compile("^sha256:[0-9a-f]{64}$");

  public Sha256Digest {
    Objects.requireNonNull(bytes, "bytes");
    if (bytes.length != 32) {
      throw new IllegalArgumentException("bytes must be exactly 32 bytes");
    }
    bytes = bytes.clone();
  }

  @JsonCreator
  public static Sha256Digest parse(String text) {
    Objects.requireNonNull(text, "text");
    if (!TEXT.matcher(text).matches()) {
      throw new IllegalArgumentException("text must be 'sha256:' followed by 64 lowercase hex digits");
    }
    return new Sha256Digest(HexFormat.of().parseHex(text.substring(7)));
  }

  @Override
  public byte[] bytes() {
    return bytes.clone();
  }

  public boolean constantTimeEquals(Sha256Digest other) {
    return MessageDigest.isEqual(bytes, other.bytes);
  }

  @Override
  public boolean equals(Object o) {
    return o instanceof Sha256Digest d && Arrays.equals(bytes, d.bytes);
  }

  @Override
  public int hashCode() {
    return Arrays.hashCode(bytes);
  }

  @JsonValue
  @Override
  public String toString() {
    return "sha256:" + HexFormat.of().formatHex(bytes);
  }
}
