package in.buddyai.assistant.tests.storage;

import in.buddyai.assistant.core.audit.spi.KeyEncryptionKeyProvider;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Test-only KEK provider (ADR-007 section 2: no production KEK in P1). Holds one random AES-256 KEK. */
final class InMemoryKekProvider implements KeyEncryptionKeyProvider {

  private final String kekId;
  private final byte[] kek = new byte[32];
  private final SecureRandom random = new SecureRandom();

  InMemoryKekProvider(String kekId) {
    this.kekId = kekId;
    random.nextBytes(kek);
  }

  @Override
  public String currentKekId() {
    return kekId;
  }

  @Override
  public byte[] wrap(String id, byte[] dek, byte[] aad) {
    requireKnown(id);
    try {
      byte[] nonce = new byte[12];
      random.nextBytes(nonce);
      Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
      c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(kek, "AES"), new GCMParameterSpec(128, nonce));
      c.updateAAD(aad);
      byte[] ct = c.doFinal(dek);
      byte[] out = new byte[12 + ct.length];
      System.arraycopy(nonce, 0, out, 0, 12);
      System.arraycopy(ct, 0, out, 12, ct.length);
      return out;
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(e);
    }
  }

  @Override
  public byte[] unwrap(String id, byte[] wrapped, byte[] aad) {
    requireKnown(id);
    try {
      Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
      c.init(
          Cipher.DECRYPT_MODE,
          new SecretKeySpec(kek, "AES"),
          new GCMParameterSpec(128, Arrays.copyOfRange(wrapped, 0, 12)));
      c.updateAAD(aad);
      return c.doFinal(wrapped, 12, wrapped.length - 12);
    } catch (GeneralSecurityException e) {
      throw new IllegalArgumentException("unwrap failed", e);
    }
  }

  private void requireKnown(String id) {
    if (!kekId.equals(id)) {
      throw new IllegalArgumentException("unknown kek id");
    }
  }

  @Override
  public String toString() {
    return "InMemoryKekProvider[" + kekId + "]";
  }
}
