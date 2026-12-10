package in.buddyai.assistant.core.audit.chain;

import org.jspecify.annotations.Nullable;

/**
 * Outcome of a chain verification. On failure {@code kind} is an incident kind from audit-spec
 * section 5 and {@code firstBadSeq} the first sequence number that cannot be trusted.
 */
public record VerificationResult(
    boolean ok,
    long recordsVerified,
    long headSeq,
    @Nullable String kind,
    @Nullable Long firstBadSeq,
    @Nullable String detail,
    @Nullable String incidentId) {

  static VerificationResult ok(long recordsVerified, long headSeq) {
    return new VerificationResult(true, recordsVerified, headSeq, null, null, null, null);
  }
}
