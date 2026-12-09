package in.buddyai.assistant.core.memory;

/**
 * Widest audience allowed to see a chunk (ADR-006 section 4). Declaration order is the scope
 * order {@code OWNER < HOUSEHOLD < EXTERNAL}. Lives in core-memory, not in contracts.
 */
public enum VisibilityScope {
  OWNER,
  HOUSEHOLD,
  EXTERNAL;

  /** Scope of a new chunk. */
  public static final VisibilityScope DEFAULT = OWNER;

  /** A chunk with this scope is visible to a caller with {@code audience} iff scope >= audience. */
  public boolean visibleTo(VisibilityScope audience) {
    return compareTo(audience) >= 0;
  }
}
