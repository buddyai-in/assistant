package in.buddyai.assistant.contracts.trust;

/** Declaration order is ascending strictness (ADR-002). Combining values yields the strictest. */
public enum PrivacyClass {
  CLOUD_OK,
  LOCAL_ONLY,
  NEVER_LOG;

  public static PrivacyClass strictest(PrivacyClass a, PrivacyClass b) {
    return a.compareTo(b) >= 0 ? a : b;
  }

  public boolean atLeastAsStrictAs(PrivacyClass other) {
    return compareTo(other) >= 0;
  }

  public boolean mayLeaveHost() {
    return this == CLOUD_OK;
  }
}
