package in.buddyai.assistant.core.storage;

import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;

/** Maps what a unit of work threw to what a blocking submitter sees. */
final class Failures {

  private Failures() {}

  /** Runtime exceptions and errors pass through unchanged; checked ones are wrapped. */
  static RuntimeException unwrap(Throwable t) {
    Throwable c = t;
    while ((c instanceof CompletionException || c instanceof ExecutionException) && c.getCause() != null) {
      c = c.getCause();
    }
    if (c instanceof RuntimeException r) {
      return r;
    }
    if (c instanceof Error e) {
      throw e;
    }
    return new StorageException("Write failed: " + c.getClass().getSimpleName(), c);
  }
}
