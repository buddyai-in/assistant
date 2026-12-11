package in.buddyai.assistant.core.audit.api;

import java.util.Arrays;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/** Event-type catalogue (audit-spec section 3). Codes are stable once released and never reused. */
public enum AuditEventType {
  FACT_WRITTEN("memory.fact.written"),
  FACT_PROPOSED("memory.fact.proposed"),
  FACT_PROMOTED("memory.fact.promoted"),
  FACT_REJECTED("memory.fact.rejected"),
  APPROVAL_CREATED("approval.created"),
  APPROVAL_GRANTED("approval.granted"),
  APPROVAL_DENIED("approval.denied"),
  APPROVAL_WITHDRAWN("approval.withdrawn"),
  APPROVAL_CONSUMED("approval.consumed"),
  APPROVAL_EXPIRED("approval.expired"),
  STANDING_APPROVAL_USED("standing_approval.used"),
  STANDING_APPROVAL_REVOKED("standing_approval.revoked"),
  STANDING_APPROVAL_INVALIDATED("standing_approval.invalidated"),
  SUBJECT_FORGET_REQUESTED("subject.forget_requested"),
  SUBJECT_FORGOTTEN("subject.forgotten"),
  INTEGRITY_LOCKDOWN("integrity.lockdown"),
  INTEGRITY_ACKNOWLEDGED("integrity.acknowledged");

  private final String code;

  AuditEventType(String code) {
    this.code = code;
  }

  public String code() {
    return code;
  }

  /**
   * Looks a type up by its stable code. An unknown code (including the reserved but not yet added
   * {@code approval.hash_mismatch}) is rejected: a new type is a code change, never data.
   */
  public static AuditEventType fromCode(String code) {
    Objects.requireNonNull(code, "code");
    AuditEventType t = BY_CODE.get(code);
    if (t == null) {
      throw new IllegalArgumentException("unknown audit event type: " + code);
    }
    return t;
  }

  private static final Map<String, AuditEventType> BY_CODE =
      Arrays.stream(values()).collect(Collectors.toUnmodifiableMap(AuditEventType::code, t -> t));
}
