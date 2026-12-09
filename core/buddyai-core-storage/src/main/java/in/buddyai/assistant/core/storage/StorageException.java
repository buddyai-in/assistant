package in.buddyai.assistant.core.storage;

/** The storage runtime could not be opened. The message never contains credentials. */
public class StorageException extends RuntimeException {
  public StorageException(String message, Throwable cause) {
    super(message, cause);
  }
}
