package in.buddyai.assistant.core.audit.keys;

/** The data key is gone (subject forgotten, ADR-008), so the payloads under it cannot be read. */
public final class KeyDestroyedException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  public KeyDestroyedException(String keyId) {
    super("data key destroyed or unknown: " + keyId);
  }
}
