package in.buddyai.assistant.common.json;

/** Thrown when input is not valid JSON for RFC 8785 canonicalization (or violates the I-JSON guards). */
public final class JcsException extends IllegalArgumentException {
  private static final long serialVersionUID = 1L;

  public JcsException(String message) {
    super(message);
  }

  public JcsException(String message, Throwable cause) {
    super(message, cause);
  }
}
