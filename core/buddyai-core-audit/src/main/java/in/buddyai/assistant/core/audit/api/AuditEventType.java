package in.buddyai.assistant.core.audit.api;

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
}
