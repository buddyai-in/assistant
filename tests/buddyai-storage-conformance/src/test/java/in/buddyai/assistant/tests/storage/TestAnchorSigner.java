package in.buddyai.assistant.tests.storage;

import in.buddyai.assistant.common.id.Ulid;
import in.buddyai.assistant.core.audit.spi.AnchorSigner;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.security.Signature;
import java.time.InstantSource;
import java.util.Random;

/** Test-only in-memory Ed25519 signer (ADR-007 section 4: the broker signer arrives in P2). */
class TestAnchorSigner implements AnchorSigner {

  private final String keyId = Ulid.next(InstantSource.system(), new Random()).value();
  private final KeyPair pair;

  TestAnchorSigner() {
    try {
      pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(e);
    }
  }

  @Override
  public String keyId() {
    return keyId;
  }

  @Override
  public PublicKey publicKey() {
    return pair.getPublic();
  }

  @Override
  public byte[] sign(byte[] statement) {
    try {
      Signature s = Signature.getInstance("Ed25519");
      s.initSign(pair.getPrivate());
      s.update(statement);
      return s.sign();
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("sign failed", e);
    }
  }

  /** Never prints key material. */
  @Override
  public String toString() {
    return "TestAnchorSigner[" + keyId + "]";
  }
}
