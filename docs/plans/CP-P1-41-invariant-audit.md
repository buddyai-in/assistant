# CP-P1-41: contracts invariant audit (carry-over P1-3)

- Author: tl-core-platform, 2026-12-10
- Source: `docs/specs/contracts-spec.md` §2–9 (frozen P0, including §12 rulings) and `docs/specs/orchestrator-ports-spec.md` §2–3 for §9 port records.
- Code audited: `foundation/buddyai-contracts` on `main` at 8fe61c5.
- Method: each spec invariant row (table rows, plus the invariant sentences written as prose in §3, §4 and §8) was checked against the test bodies, not the test names. Test paths are relative to `foundation/buddyai-contracts/src/test/java/in/buddyai/assistant/contracts/`.
- Status values: **COVERED** means every clause in the row has an asserting test. **PARTIAL** means the code enforces the row but at least one clause has no test. **CODE GAP** means the code does not enforce a clause, so a test for it would fail today.

## Summary

| Rows | COVERED | PARTIAL | CODE GAP |
|---|---|---|---|
| 75 | 75 | 0 | 0 |

All 13 gaps were closed by CP-P1-43..45 (branch `core-platform/CP-P1-43-45-contracts-gaps`, commits 0764b3a, 6cbed05, ab4466f). Reviewed by tl-core-platform on 2026-12-10: 151 tests green on JDK 25, merges cleanly onto main 8dd4025. The rows below keep the original findings and add the closing test.

## §2 trust

| Row | Status | Test(s) | Missing |
|---|---|---|---|
| `Provenance.source` regex | COVERED | `trust/TrustTest#provenanceSourceAcceptsVocabulary`, `#provenanceSourceRejectsOthers`, `#provenanceSourceLengthLimit` | |
| `Provenance` privacy, observedAt non-null | COVERED | `trust/TrustTest#provenanceNullChecks` | |
| `Taint.sources` non-empty, dedup, sorted | COVERED (CP-P1-44) | `trust/TrustTest#taintRejectsEmptyAndNull`, `#taintDedupesAndSorts`, `#taintSortsByObservedAtAfterSourceAndOrigin` | Was: every fixture uses the same `observedAt` (T0), so the third sort key (`observedAt`) is never tested. |

## §3 risk (prose)

| Row | Status | Test(s) |
|---|---|---|
| `isPlannerTier` false only for SAFETY_REFLEX | COVERED | `risk/RiskTierTest#plannerTier` |
| `max` throws on SAFETY_REFLEX | COVERED | `risk/RiskTierTest#safetyReflexIsNotComparable`, `#maxAndAtLeast` |
| `atLeast`, same SAFETY_REFLEX rule | COVERED | `risk/RiskTierTest#safetyReflexIsNotComparable`, `#maxAndAtLeast` |

## §4 capability (prose)

| Row | Status | Test(s) |
|---|---|---|
| Catalog content matches ADR-005 exactly, in order | COVERED | `capability/CapabilityCatalogTest#catalogHasNineteenRowsMatchingAdr005InOrder` |
| Closed set, one constant per row (19) | COVERED | `#oneConstantPerCatalogRow`, `#capabilityIdRejectsUnknownAndMalformed`, `#capabilityIdJsonIsString` |
| `floorTier`/`privacyFloor` null iff SYSTEM | COVERED | `#descriptorInvariants` |
| `floorTier != SAFETY_REFLEX` | COVERED | `#descriptorInvariants` |
| `degradesTo` only messaging.send → messaging.assisted_send | COVERED | `#descriptorInvariants`, `#catalogHasNineteenRowsMatchingAdr005InOrder` |
| `notifyFallback` true for every TIER_1/TIER_2 | COVERED | `#descriptorInvariants`, `#catalogHasNineteenRowsMatchingAdr005InOrder` |
| `UNTRUSTED_TRIGGER_UNDER_STANDING` set nowhere | COVERED | `#untrustedTriggerFlagIsSetNowhere`, `#descriptorInvariants` |
| `CapabilityId` regex `^[a-z]+\.[a-z_]+$` | COVERED | `#capabilityIdRejectsUnknownAndMalformed` |

## §5 tool

| Row | Status | Test(s) |
|---|---|---|
| `ToolName.pluginId` regex | COVERED | `tool/ToolTypesTest#toolNameRejectsBadParts` |
| `ToolName.tool`, `ToolSchema.name` regex | COVERED | `#toolNameRejectsBadParts`, `#toolSchemaInvariants` |
| `ToolSchema.description` non-blank ≤ 4096 | COVERED | `#toolSchemaInvariants` |
| `ToolSchema.inputSchema`/`outputSchema` objects | COVERED | `#toolSchemaInvariants` |
| `ToolCallProposal.args` object ≤ 256 KiB UTF-8 | COVERED | `#proposalInvariants`, `#proposalArgsSizeLimit` |
| `ToolCallProposal.capability` no SYSTEM | COVERED | `#proposalInvariants` |
| `ToolCallProposal.rationale` ≤ 2000 | COVERED | `#proposalInvariants` |
| `ToolCallProposal.idempotencyKey` regex | COVERED | `#proposalInvariants` |
| `ToolCallProposal` has no tier field | COVERED | `#proposalHasNoTierField` |
| `ToolCallResult` status/output/error shapes | COVERED | `#resultSuccessAndFailureShapes` |

## §6 plugin

| Row | Status | Test(s) | Missing |
|---|---|---|---|
| `id` regex | COVERED | `plugin/PluginManifestTest#manifestFieldInvariants` | |
| `version` SemVer | COVERED | `#manifestFieldInvariants` | |
| `vendor` non-blank ≤ 128 | COVERED (CP-P1-44) | `#manifestFieldInvariants` (blank, 128, 129) | |
| `license` non-blank ≤ 128 | COVERED (CP-P1-44) | `#manifestFieldInvariants` (blank, 128, 129) | |
| `platforms` non-empty; ANY alone | COVERED | `#anyCombinedWithLinuxRejected` | |
| `capabilities` non-empty; tool names unique | COVERED | `#manifestFieldInvariants`, `#duplicateToolNamesRejected` | |
| `CapabilityDeclaration` constructor | COVERED | `#systemCapabilityRejected`, `#underFloorTierRejected`, `#underFloorPrivacyRejected`, `#declarationFieldInvariants` | |
| `CapabilityDeclaration` JSON (`id` member, null tier/privacy omitted) | COVERED | `#sampleManifestRoundTripsEqualToInputAfterJcs`, `#healthCheckNoneOmitsToolAndDeclarationOmitsNullTierPrivacy` | |
| `network.egress` or `network.egress:<q>` ⇒ egressDomains non-empty | COVERED (CP-P1-44) | `#secretsPermissionsAndEgress` (bare and qualified `network.egress:api`) | |
| `HealthCheckSpec` JSON omits null tool | COVERED | `#healthCheckNoneOmitsToolAndDeclarationOmitsNullTierPrivacy` | |
| `requiredSecrets[].name` regex, unique | COVERED | `#secretsPermissionsAndEgress` | |
| `requiredPermissions` vocabulary, unique, sorted | COVERED | `#secretsPermissionsAndEgress`, `#permissionsAndEgressAreStoredSorted` | |
| `egressDomains` regex, no bare `*`, unique, sorted | COVERED | `#secretsPermissionsAndEgress`, `#permissionsAndEgressAreStoredSorted` | |
| `configSchema` object | COVERED | `#manifestFieldInvariants` | |
| `HealthCheckSpec` TOOL/NONE, interval, timeout | COVERED | `#healthCheckInvariants` | |
| `CapabilityDeclaration.description` non-blank ≤ 4096 | COVERED | `#declarationFieldInvariants` | |

## §7 approval

| Row | Status | Test(s) | Missing |
|---|---|---|---|
| `ApproverPolicy.policyId` regex | COVERED | `approval/ApprovalTypesTest#policyInvariants` | |
| `ApproverPolicy.acceptedFactors` non-empty, no duplicates, sorted | COVERED | `#policyInvariants` | |
| `ApprovalBinding.canonicalArgs` object | COVERED | `#bindingInvariants` | |
| `ApprovalBinding.nonce` 43 chars, 32 bytes | COVERED | `#bindingInvariants` | |
| `ApprovalBinding.expiresAt` second precision | COVERED | `#bindingInvariants` | |
| `canonicalJson()` member encodings | COVERED | `approval/GoldenBindingTest#v4_canonical_bytes_and_hash`, `#v5_…`, `#v6_…`, `ApprovalTypesTest#bindingCanonicalJsonHasEightMembers` | |
| `v` in Jackson form | COVERED (CP-P1-44) | `GoldenBindingTest#binding_json_carries_version_and_round_trips`, `#binding_with_version_other_than_one_is_rejected` | Was: `1.0` not tested. Now added to `#binding_with_version_other_than_one_is_rejected`. |
| `fromCanonicalJson` rejections | COVERED (CP-P1-45) | `GoldenBindingTest#canonical_binding_with_unsupported_version_is_rejected_by_verifier_entry_point`, `#fromCanonicalJsonRequiresByteIdenticalRoundTrip`, `#fromCanonicalJsonRejectsMalformedBindings` (24 cases), `#fromCanonicalJsonRejectsNonObjects` | Was not tested: non-object input; any of the other 7 members missing; `approverPolicy` with an extra or missing member, or the wrong type; an unknown factor name; `expiresAt` with an offset instead of `Z`. |
| `ApprovalRequest` | COVERED | `ApprovalTypesTest#requestRejectsApprovalIdMismatch`, `#requestRejectsWrongBindingHash`, `#requestRejectsNonTier2`, `#requestTtlAtMostFifteenMinutes`, `#requestHumanSummary`, `#stepUpCapabilityRequiresStepUpPolicy` | |
| `ApprovalGrant` shapes | COVERED (CP-P1-44) | `ApprovalTypesTest#grantShapes` | Was: a non-base64url `clientDataJson` with WEBAUTHN_PASSKEY is not tested (only `authenticatorData` is). |
| `StandingApproval` | COVERED | `approval/StandingApprovalTest#*` (all 8), `GoldenBindingTest#v7_standing_approval_binding` | Note: no catalog capability has STEP_UP without NO_STANDING, so the two flags are only tested together. This cannot be split without a test-only descriptor. |

## §8 event: per-event table

| Row | Status | Test(s) |
|---|---|---|
| UserMessage | COVERED | `event/EventTest#userMessageRules` |
| WebhookReceived | COVERED | `#webhookTrustRules`, `#webhookIdAndPayloadLimit` |
| HaStateChanged | COVERED | `#haRules` |
| FrigateDetection | COVERED | `#frigateRules` |
| CronFired | COVERED | `#cronRules` |
| ApprovalDecision | COVERED | `#approvalDecisionRules` |
| MessageReceived | COVERED | `#messageReceivedRules` |
| CallEvent | COVERED | `#callEventRules` |

## §8 event: string bounds table

| Row | Status | Test(s) | Missing |
|---|---|---|---|
| `connectorId` manifest regex | COVERED | `event/EventBoundsTest#connectorIdMustMatchManifestIdRegex` | |
| `conversationId`, `senderId`, `callId` non-blank ≤ 256 | COVERED (CP-P1-44) | `#messageReceivedBounds`, `#callEventBounds`, `#blankIdentifiersAreRejected` | |
| `senderDisplayName`, `remoteParty` null or ≤ 256 | COVERED | `#messageReceivedBounds`, `#callEventBounds` | |
| `transcriptText` null or ≤ 65 536 | COVERED | `#callEventBounds`, `EventTest#callEventRules` | |
| `frigateEventId` non-blank ≤ 128 | COVERED (CP-P1-44) | `#frigateBounds`, `#blankIdentifiersAreRejected` | |
| `camera`, `label` non-blank ≤ 64 | COVERED | `#frigateBounds`, `EventTest#frigateRules` | |
| `zones` ≤ 32 entries, each non-blank ≤ 64 | COVERED (CP-P1-43, code fixed) | `#frigateBounds` (count, length), `#frigateZonesAndSnapshotRefMustNotBeBlank` | Was: `FrigateDetection` checked each zone with `maxLen`, not `nonBlank`, so `""` and `" "` are accepted. |
| `snapshotRef` null or non-blank ≤ 512 | COVERED (CP-P1-43, code fixed) | `#frigateBounds` (length, null), `#frigateZonesAndSnapshotRefMustNotBeBlank` | Was: `FrigateDetection` used `maxLenOrNull`, not `nonBlankOrNull`, so `""` is accepted. |
| `oldState` null or ≤ 255; `newState` ≤ 255, non-null | COVERED (CP-P1-44) | `#haStateBounds` (incl. null `newState`) | |

## §8 event: prose ("All events")

| Row | Status | Test(s) |
|---|---|---|
| `provenance.originEventId` null or equals `eventId` | COVERED | `event/EventTest#provenanceOriginMustBeNullOrEventId` |
| `AttachmentRef.sizeBytes` ≥ 0; `mediaType` regex | COVERED | `#attachmentRefRules` |
| `AttachmentRef.ref` ≤ 512, no credentials in URL | COVERED | `#attachmentRefRules` |

## §9 port (orchestrator-ports-spec §2–3)

| Row | Status | Test(s) | Missing |
|---|---|---|---|
| `NotificationAction.actionId` regex, `label` non-blank ≤ 40 | COVERED | `port/PortTypesTest#actionIdAndLabel` | |
| `NotificationAction.deepLink` shape | COVERED (CP-P1-44) | `#deepLinkAllowList` (incl. `HTTPS:`, `TEL:`, `BuddyAI:`, `Mailto:`) | Was: the spec says the scheme is compared case-insensitively (the code lowercases it), but no test uses an upper-case scheme such as `HTTPS://…` or `TEL:`. |
| `Notification` title/body/copyText/actions/expiresAt | COVERED | `#notificationInvariants`, `#notificationActionsAtMostFour`, `#notificationExpiry` | |
| `channelId` `^[a-z0-9-]{1,32}$` (DeliveryReceipt) | COVERED | `#deliveryReceipt` | |

## Follow-up tasks for dev-foundation

None of these change the spec or the API, so they do not need the architect. Each one is test-first. For the two code gaps, the new test must be red on current `main` before the fix.

| ID | Task | Owner | Depends on | Acceptance test | Status |
|---|---|---|---|---|---|
| CP-P1-43 | Fix `FrigateDetection` so zone entries are non-blank and `snapshotRef` is null or non-blank (`nonBlank` / `nonBlankOrNull`). | dev-foundation | CP-P1-01 merged | New `EventBoundsTest#frigateZonesAndSnapshotRefMustNotBeBlank` is red on 8fe61c5 and green after the fix. | Done (reviewed 2026-12-10, not yet merged) |
| CP-P1-44 | Add the missing assertions to tests where the code already enforces the rule: Taint sort by `observedAt`; vendor ≤ 128; blank license; `network.egress:<q>`; `v`=`1.0` rejected; `clientDataJson` base64url; blank conversationId/senderId/callId/frigateEventId; null `newState`; upper-case deep-link scheme. | dev-foundation | CP-P1-01 merged | The tests named in this file's PARTIAL rows assert each missing clause. `mvn -B -pl foundation/buddyai-contracts -am verify` is green. | Done (reviewed 2026-12-10, not yet merged) |
| CP-P1-45 | `fromCanonicalJson` rejection matrix: non-object; each of the 7 non-`v` members missing; `approverPolicy` with an extra, missing or wrong-typed member; unknown factor; `expiresAt` with an offset. Use one parameterized test. | dev-foundation | CP-P1-01 merged | `GoldenBindingTest#fromCanonicalJsonRejectsMalformedBindings` covers every case listed in the §7 table row. If any case is accepted today, it is reported as a code gap before the fix. | Done (reviewed 2026-12-10, not yet merged) |

When CP-P1-43..45 are green, this checklist goes into `gate-P1-report.md` (XQ-P1-07) with every row COVERED.
