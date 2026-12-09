# Orchestrator ports specification (P0, frozen)

- Status: Signed off by architect, 2026-12-09
- Module: `foundation/buddyai-contracts`, package `in.buddyai.assistant.contracts.port` (ADR-001: surfaces depend only on contracts)
- Implementers: dev-foundation (types, CP-P0-09); dev-surfaces (web/PWA, ntfy, Telegram adapters, P3); dev-orchestrator (consumer side, P3); dev-approvals (signature verification, P2/P3)

## 1. Direction

| Port | Implemented by | Called by |
|---|---|---|
| `NotificationPort` | each surface (web push/PWA, ntfy, Telegram) | core-orchestrator, capability router (degradation step 4) |
| `ApprovalChannelPort` | each surface able to show approvals | core-orchestrator / core-security approval service |
| `EventIngressPort` | core-orchestrator | surfaces (to submit `UserMessage`, `ApprovalDecision`) |

`EventIngressPort` is added here because surfaces need one inbound path; it is the smallest interface that lets them return decisions without depending on core.

All port methods are called from virtual threads; implementations may block on I/O but must honour the timeouts below. Implementations must never log notification bodies, approval args or signatures above `CLOUD_OK` privacy.

## 2. Shared types

```java
package in.buddyai.assistant.contracts.port;

public enum NotificationPriority { LOW, NORMAL, HIGH, CRITICAL }

public record NotificationAction(String actionId, String label, @Nullable String deepLink) {}
// actionId ^[a-z0-9_-]{1,32}$; label non-blank ≤ 40; deepLink, if present, is either an absolute https URL
// with a host and no userinfo, or an app URL scheme (buddyai:, whatsapp:, tel:, sms:, mailto:; scheme compared
// case-insensitively). The record checks only this shape: contracts do not know the owner's host.
// The "owner's own host" rule is enforced by the orchestrator (NotificationPort semantics rule 6).

public record Notification(Ulid notificationId, NotificationPriority priority, String title, String body,
                           PrivacyClass privacy, @Nullable String copyText,
                           List<NotificationAction> actions, @Nullable Ulid relatesTo,
                           Instant createdAt, @Nullable Instant expiresAt) {}
// title non-blank ≤ 120; body ≤ 4000; copyText ≤ 16 000; actions ≤ 4; expiresAt > createdAt if present

public record DeliveryReceipt(String channelId, DeliveryStatus status, @Nullable String detail, Instant at) {}
public enum DeliveryStatus { DELIVERED, QUEUED, REDACTED_DELIVERED, REJECTED, UNAVAILABLE }

public enum SurfaceFeature { RICH_TEXT, ACTIONS, COPY_TEXT, DEEP_LINKS, STRONG_APPROVAL, SIMPLE_CONFIRM }
```

## 3. NotificationPort

```java
public interface NotificationPort {
  /** Stable id, e.g. "web", "ntfy", "telegram". ^[a-z0-9-]{1,32}$ */
  String channelId();

  /** Highest privacy class this channel may carry in clear. Telegram: CLOUD_OK.
   *  ntfy: CLOUD_OK unless configured as self-hosted on the tailnet (LOCAL_ONLY).
   *  Web push: CLOUD_OK for the push payload; full content is fetched by the PWA over the tailnet. */
  PrivacyClass privacyCeiling();

  Set<SurfaceFeature> features();

  /** Deliver or queue. Must return within 5 s; must not throw for delivery failures (use REJECTED/UNAVAILABLE). */
  DeliveryReceipt notify(Notification notification);
}
```

Semantics:
1. **Privacy gate (caller side, enforced by orchestrator before calling):** if `notification.privacy` is stricter than `privacyCeiling()`, the orchestrator sends a redacted copy: title `"Yashika"`, body `"You have a new item. Open the app to view it."`, no `copyText`, actions limited to one deep link into the PWA over the tailnet. The receipt status is `REDACTED_DELIVERED`. `NEVER_LOG` content is never placed in a `Notification` body at all; only the redacted form exists.
2. **Defence in depth (port side):** an implementation receiving a notification stricter than its ceiling must refuse with `REJECTED`, not deliver.
3. `copyText` (degradation step 4) is delivered only if the channel has `COPY_TEXT`; otherwise the orchestrator picks another channel or uses the redacted pointer.
4. Fan-out policy (which channels, in which order) is the orchestrator's; `CRITICAL` goes to all channels that can carry it.
5. Idempotent per `notificationId`: a repeated call must not produce a second visible notification.
6. **Deep-link host rule (orchestrator side, moved out of contracts 2026-12-09):** before calling any port, the orchestrator rejects (does not send, audits `NOTIFICATION_LINK_REJECTED`) a notification whose `https` deep link has a host other than the owner's configured hosts (PWA host on the tailnet and any host listed in `buddyai.yaml` `surfaces.allowedLinkHosts`), compared case-insensitively after IDNA normalisation, exact match (no suffix match). App-scheme links are not host-checked. Port implementations may assume this was done.

## 4. ApprovalChannelPort

```java
public interface ApprovalChannelPort {
  String channelId();

  /** Factors this channel can collect a signature for. Telegram/ntfy: empty set (link-out only).
   *  Web PWA: WEBAUTHN_PASSKEY. Native apps (later): NATIVE_DEVICE_KEY. */
  Set<ApproverFactor> supportedFactors();

  /** Present the request. Must return within 5 s. The channel must show humanSummary AND the full
   *  canonical args, tool name and expiry. If supportedFactors() ∩ request.binding().approverPolicy()
   *  .acceptedFactors() is empty, the channel shows a deep link to a channel that can sign
   *  (normally the PWA) and nothing else actionable. */
  DeliveryReceipt present(ApprovalRequest request);

  /** Remove/disable the request on this channel (decided elsewhere, expired, superseded). Idempotent. */
  void withdraw(Ulid approvalId, WithdrawReason reason);

  enum WithdrawReason { DECIDED_ELSEWHERE, EXPIRED, SUPERSEDED, CANCELLED }
}
```

Semantics:
1. The channel never decides. It collects the owner's decision and submits an `ApprovalDecision` event through `EventIngressPort`. For `APPROVED`, the `ApprovalGrant` carries the signature produced **on the approver device** over the hash the device computed itself from the canonical args (ADR-003). The channel must not compute or forward a server-provided hash as the thing to sign.
2. `DENIED` needs no signature but must come from an authenticated owner session (provenance `TRUSTED_USER`).
3. Approval requests are `LOCAL_ONLY` by default: a channel with `privacyCeiling()` of `CLOUD_OK` (Telegram, public ntfy) receives only a redacted pointer ("Approval needed — open Yashika") and a deep link; it never receives args.
4. The first valid decision wins; the orchestrator calls `withdraw(DECIDED_ELSEWHERE)` on all other channels.
5. On expiry the orchestrator calls `withdraw(EXPIRED)`; late decisions are rejected by the approval service (state no longer `PENDING`) and audited.
6. Step-up (`approverPolicy.stepUpRequired`): the channel must require a fresh user-verified assertion (no cached session) for this specific request.

## 5. EventIngressPort

```java
public interface EventIngressPort {
  /** Accepts only UserMessage and ApprovalDecision from surfaces. Returns quickly; processing is async.
   *  The orchestrator re-validates provenance against the authenticated session identified by sessionId;
   *  surfaces cannot assert TRUSTED_USER on their own. */
  IngressReceipt submit(Event event, SessionRef session);
}

public record SessionRef(String sessionId, String surfaceId, ApproverFactor authenticatedWith,
                         Instant authenticatedAt, Instant lastInteractionAt) {}
public record IngressReceipt(Ulid eventId, IngressStatus status, @Nullable String reason) {}
public enum IngressStatus { ACCEPTED, DUPLICATE, REJECTED }
```

Rules: duplicate `eventId` → `DUPLICATE`; any other `Event` subtype → `REJECTED`; session unknown or expired → `REJECTED`. `SessionRef.lastInteractionAt` feeds the "active session" check of ADR-002 (10-minute window).

## 6. Choices made (owner review)

1. Ports live in contracts (ADR-001 choice 1) and `EventIngressPort` is added as the inbound counterpart.
2. Approval args are `LOCAL_ONLY`: cloud-relayed channels (Telegram, public ntfy, web-push payload) get only a redacted pointer.
3. 5-second return budget for `notify` and `present`.
4. Only the PWA (passkey) collects TIER_2 signatures until native apps exist (P8).
