package in.buddyai.assistant.common.hash;

import in.buddyai.assistant.common.json.CanonicalJson;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Objects;

public final class Sha256 {
  private Sha256() {}

  public static Sha256Digest of(byte[] data) {
    Objects.requireNonNull(data, "data");
    try {
      return new Sha256Digest(MessageDigest.getInstance("SHA-256").digest(data));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 unavailable", e); // mandated by every JDK
    }
  }

  /** SHA-256 over the UTF-8 bytes of an already canonical JSON value. */
  public static Sha256Digest ofCanonical(CanonicalJson json) {
    return of(json.utf8());
  }
}
