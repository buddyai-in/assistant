package in.buddyai.assistant.contracts.port;

import in.buddyai.assistant.common.id.Ulid;
import in.buddyai.assistant.contracts.approval.ApprovalRequest;
import in.buddyai.assistant.contracts.approval.ApproverFactor;
import java.util.Set;

/**
 * A surface able to show approval requests (orchestrator-ports-spec section 4). The channel never
 * decides: it collects the owner's decision and submits an ApprovalDecision through
 * {@link EventIngressPort}. It must not compute or forward a server-provided hash as the thing to
 * sign (ADR-003).
 */
public interface ApprovalChannelPort {

  String channelId();

  /** Factors this channel can collect a signature for. Link-out-only channels return an empty set. */
  Set<ApproverFactor> supportedFactors();

  /**
   * Present the request; must return within 5 s. Must show humanSummary and the full canonical args,
   * tool name and expiry. If supportedFactors() does not intersect the request's accepted factors,
   * show a deep link to a channel that can sign and nothing else actionable.
   */
  DeliveryReceipt present(ApprovalRequest request);

  /** Remove or disable the request on this channel (decided elsewhere, expired, superseded). Idempotent. */
  void withdraw(Ulid approvalId, WithdrawReason reason);

  enum WithdrawReason {
    DECIDED_ELSEWHERE,
    EXPIRED,
    SUPERSEDED,
    CANCELLED
  }
}
