package in.buddyai.assistant.core.audit.keys;

/**
 * A stored key could not be unwrapped: wrong KEK, or the row was altered. ADR-007 section 5 treats
 * this as a lockdown trigger (wired in P2). The message never carries key material.
 */
public final class KeyUnwrapException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  public KeyUnwrapException(String keyId, Throwable cause) {
    super("data key could not be unwrapped: " + keyId, cause);
  }
}
