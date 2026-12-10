package in.buddyai.assistant.core.audit.anchor;

import java.security.GeneralSecurityException;
import java.security.PublicKey;
import java.security.Signature;
import java.util.Arrays;
import java.util.Objects;

/** An anchor statement (its exact bytes) and its Ed25519 signature. Immutable; arrays are copied. */
public final class SignedAnchor {

  private final byte[] statement;
  private final byte[] signature;

  public SignedAnchor(byte[] statement, byte[] signature) {
    this.statement = Objects.requireNonNull(statement, "statement").clone();
    this.signature = Objects.requireNonNull(signature, "signature").clone();
  }

  public byte[] statement() {
    return statement.clone();
  }

  public byte[] signature() {
    return signature.clone();
  }

  /** The statement fields. Throws {@link IllegalArgumentException} if the bytes are not a statement. */
  public AnchorStatement parsed() {
    return AnchorStatement.parse(statement);
  }

  /** True only if {@code signature} is a valid Ed25519 signature of the statement bytes under {@code key}. */
  public boolean verify(PublicKey key) {
    Objects.requireNonNull(key, "key");
    try {
      Signature s = Signature.getInstance("Ed25519");
      s.initVerify(key);
      s.update(statement);
      return s.verify(signature);
    } catch (GeneralSecurityException e) {
      return false;
    }
  }

  @Override
  public boolean equals(Object o) {
    return o instanceof SignedAnchor a
        && Arrays.equals(statement, a.statement)
        && Arrays.equals(signature, a.signature);
  }

  @Override
  public int hashCode() {
    return 31 * Arrays.hashCode(statement) + Arrays.hashCode(signature);
  }

  @Override
  public String toString() {
    return "SignedAnchor[" + statement.length + " statement bytes, " + signature.length + " signature bytes]";
  }
}
