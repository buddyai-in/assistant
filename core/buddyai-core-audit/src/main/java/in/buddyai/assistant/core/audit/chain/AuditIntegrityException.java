package in.buddyai.assistant.core.audit.chain;

/** The chain failed an integrity check during append; the lockdown switch has been set. */
public final class AuditIntegrityException extends IllegalStateException {
  private static final long serialVersionUID = 1L;

  private final String kind;

  public AuditIntegrityException(String kind, String detail) {
    this(kind, detail, null);
  }

  public AuditIntegrityException(String kind, String detail, Throwable cause) {
    super(kind + ": " + detail, cause);
    this.kind = kind;
  }

  /** Incident kind code from audit-spec section 5. */
  public String kind() {
    return kind;
  }
}
