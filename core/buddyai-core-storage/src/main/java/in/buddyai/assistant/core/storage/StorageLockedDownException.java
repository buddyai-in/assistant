package in.buddyai.assistant.core.storage;

/** A write was attempted while the {@link LockdownSwitch} is set. Reads still work. */
public class StorageLockedDownException extends StorageException {
  public StorageLockedDownException() {
    super("Storage is locked down: writes are refused until the incident is acknowledged", null);
  }
}
