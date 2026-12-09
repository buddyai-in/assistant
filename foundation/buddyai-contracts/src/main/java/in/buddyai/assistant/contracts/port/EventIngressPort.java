package in.buddyai.assistant.contracts.port;

import in.buddyai.assistant.contracts.event.Event;

/** Inbound path from surfaces to the orchestrator (orchestrator-ports-spec section 5). */
public interface EventIngressPort {

  /**
   * Accepts only UserMessage and ApprovalDecision from surfaces. Returns quickly; processing is
   * async. The orchestrator re-validates provenance against the authenticated session; surfaces
   * cannot assert TRUSTED_USER on their own. Duplicate eventId yields DUPLICATE, any other Event
   * subtype or an unknown or expired session yields REJECTED.
   */
  IngressReceipt submit(Event event, SessionRef session);
}
