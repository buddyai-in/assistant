package in.buddyai.assistant.contracts.tool;

public enum ToolCallStatus {
  SUCCEEDED,
  FAILED,
  AMBIGUOUS,
  UNAVAILABLE,
  UNSUPPORTED,
  DENIED_BY_POLICY,
  APPROVAL_REQUIRED,
  APPROVAL_EXPIRED;

  /** True when the provider certainly did not perform the side effect (safe to degrade). */
  public boolean sideEffectExcluded() {
    return switch (this) {
      case UNAVAILABLE, UNSUPPORTED, DENIED_BY_POLICY, APPROVAL_REQUIRED, APPROVAL_EXPIRED -> true;
      case SUCCEEDED, FAILED, AMBIGUOUS -> false;
    };
  }
}
