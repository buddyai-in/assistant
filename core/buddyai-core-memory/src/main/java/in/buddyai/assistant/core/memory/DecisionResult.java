package in.buddyai.assistant.core.memory;

import in.buddyai.assistant.core.memory.FactService.WriteResult;
import java.util.Objects;

/**
 * Outcome of {@link FactService#decide}. A denied decider is not a result: it throws
 * {@link FactDeniedException}. Callers (audit, surfaces) tell the four outcomes apart.
 */
public sealed interface DecisionResult {

  /** The owner accepted a pending proposal; a TRUSTED_USER version now references it. */
  record Accepted(WriteResult.Canonical canonical) implements DecisionResult {
    public Accepted {
      Objects.requireNonNull(canonical, "canonical");
    }
  }

  /** The owner rejected a pending proposal. Terminal; no canonical row was written. */
  record Rejected() implements DecisionResult {}

  /** The proposal was already confirmed or rejected; this call affected 0 rows. */
  record AlreadyDecided() implements DecisionResult {}

  /** No proposal with this id exists for the subject. */
  record NotFound() implements DecisionResult {}
}
