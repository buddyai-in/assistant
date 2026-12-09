package in.buddyai.assistant.core.storage;

/** One atomic write. Any exception rolls the unit back and is rethrown to the submitter. */
@FunctionalInterface
public interface UnitOfWork<T> {
  T run(Tx tx) throws Exception;
}
