package in.buddyai.assistant.core.audit.spi;

import java.security.PublicKey;

/**
 * Signs anchor statements with Ed25519 (ADR-007 section 4). The private key stays behind this
 * interface: in P1 a test signer holds it in memory, in P2 the secret broker signs and the key is
 * non-exportable. Implementations must never log or print key material.
 */
public interface AnchorSigner {

  /** ULID of the signing key; it goes into every statement as {@code signerKeyId}. */
  String keyId();

  /** The Ed25519 public key a verifier pins. */
  PublicKey publicKey();

  /** Raw Ed25519 signature over {@code statement} (the statement's UTF-8 bytes). */
  byte[] sign(byte[] statement);
}
