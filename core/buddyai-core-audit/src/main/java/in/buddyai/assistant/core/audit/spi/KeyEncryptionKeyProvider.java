package in.buddyai.assistant.core.audit.spi;

/**
 * Wraps and unwraps data keys (ADR-007 section 2). The provider does the wrapping, so in P2 the KEK
 * never leaves the broker. P1 has only a test provider; there is no production KEK source.
 *
 * <p>{@code aad} is the UTF-8 of JCS {@code {"keyId","subjectId","v":1}}. Implementations must
 * authenticate it, so a wrapped key cannot be moved to another key id or subject. {@code unwrap}
 * throws {@link IllegalArgumentException} when the KEK, the AAD or the wrapped bytes are wrong.
 */
public interface KeyEncryptionKeyProvider {
  String currentKekId();

  byte[] wrap(String kekId, byte[] dek, byte[] aad);

  byte[] unwrap(String kekId, byte[] wrapped, byte[] aad);
}
