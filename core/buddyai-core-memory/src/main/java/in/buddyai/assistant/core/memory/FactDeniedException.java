package in.buddyai.assistant.core.memory;

/** A fact operation was refused by the write gate (ADR-002) or names something that does not exist. */
public final class FactDeniedException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  public FactDeniedException(String message) {
    super(message);
  }
}
