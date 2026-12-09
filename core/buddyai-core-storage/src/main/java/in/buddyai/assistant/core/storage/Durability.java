package in.buddyai.assistant.core.storage;

/** SQLite {@code synchronous} level for one unit of work; ignored on PostgreSQL (always durable). */
public enum Durability {
  /** {@code synchronous=NORMAL}: the default for ordinary memory writes. */
  NORMAL,
  /** {@code synchronous=FULL}: required for any unit that contains an audit append (ADR-006 section 2). */
  FULL
}
