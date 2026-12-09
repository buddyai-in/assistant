package in.buddyai.assistant.core.storage;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Shared kill switch for writes (ADR-006 section 2, ADR-007 section 5). Once set, every unit of work
 * throws {@link StorageLockedDownException}; reads are unaffected. Thread-safe.
 */
public final class LockdownSwitch {

  private final AtomicBoolean locked = new AtomicBoolean();

  public void lockdown() {
    locked.set(true);
  }

  /** Clears the lockdown. Only the acknowledged-incident path (ADR-007 section 5) may call this. */
  public void release() {
    locked.set(false);
  }

  public boolean isLockedDown() {
    return locked.get();
  }

  void requireOpen() {
    if (locked.get()) {
      throw new StorageLockedDownException();
    }
  }
}
