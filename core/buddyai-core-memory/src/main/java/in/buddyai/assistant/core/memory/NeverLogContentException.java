package in.buddyai.assistant.core.memory;

/** NEVER_LOG content is never stored as a chunk (ADR-002, ADR-006 section 4). */
public final class NeverLogContentException extends IllegalArgumentException {

  private static final long serialVersionUID = 1L;

  public NeverLogContentException() {
    super("NEVER_LOG content cannot be stored as a memory chunk");
  }
}
