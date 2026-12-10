package in.buddyai.assistant.core.audit.api;

import in.buddyai.assistant.core.storage.Tx;

public interface AuditLog {
  /**
   * Appends inside the caller's unit of work, so the record is atomic with the change it records.
   * The unit must run with {@code Durability.FULL}. Throws {@code StorageLockedDownException} when
   * locked down.
   */
  AuditReceipt append(Tx tx, AuditEntry entry);

  /** Appends in its own unit of work ({@code Durability.FULL}). */
  AuditReceipt append(AuditEntry entry);
}
