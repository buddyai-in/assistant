package in.buddyai.assistant.core.memory;

/** A model or tokenizer file does not match its pinned sha256 (CP-P1-13, ADR-006 section 5). Fails closed. */
public final class ModelIntegrityException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  public ModelIntegrityException(String file, String expected, String actual) {
    super("embedding model integrity check failed for " + file + ": expected sha256 " + expected + ", got " + actual);
  }
}
