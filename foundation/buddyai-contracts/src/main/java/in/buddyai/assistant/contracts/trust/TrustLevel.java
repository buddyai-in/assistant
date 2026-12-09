package in.buddyai.assistant.contracts.trust;

/** Declaration order is ascending trust (ADR-002). Combining values yields the minimum. */
public enum TrustLevel {
  UNTRUSTED_EXTERNAL,
  VERIFIED_SYSTEM,
  TRUSTED_USER;

  public static TrustLevel min(TrustLevel a, TrustLevel b) {
    return a.compareTo(b) <= 0 ? a : b;
  }
}
