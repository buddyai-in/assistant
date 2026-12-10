package in.buddyai.assistant.core.audit.keys;

import in.buddyai.assistant.common.id.Ulid;
import java.util.Objects;

/**
 * A plaintext data key and its id. The key is only in memory; {@code toString} never shows it, and
 * equality is by identity so a key is not compared or hashed by content by accident. {@link #dek()}
 * returns a copy, and the holder should zero it after use.
 */
public final class DataKey {
  private final Ulid keyId;
  private final byte[] dek;
  private volatile boolean destroyed;

  public DataKey(Ulid keyId, byte[] dek) {
    this.keyId = Objects.requireNonNull(keyId, "keyId");
    this.dek = Objects.requireNonNull(dek, "dek").clone();
  }

  public Ulid keyId() {
    return keyId;
  }

  /** @throws IllegalStateException after {@link #destroy()} */
  public byte[] dek() {
    if (destroyed) {
      throw new IllegalStateException("data key destroyed");
    }
    return dek.clone();
  }

  /** Zeroes the held key. Idempotent. */
  public void destroy() {
    destroyed = true;
    java.util.Arrays.fill(dek, (byte) 0);
  }

  @Override
  public String toString() {
    return "DataKey[keyId=" + keyId.value() + ", dek=<redacted>]";
  }
}
