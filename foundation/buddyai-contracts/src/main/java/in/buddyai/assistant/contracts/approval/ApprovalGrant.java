package in.buddyai.assistant.contracts.approval;

import static in.buddyai.assistant.contracts.internal.Checks.nn;
import static in.buddyai.assistant.contracts.internal.Checks.pattern;
import static in.buddyai.assistant.contracts.internal.Checks.require;

import in.buddyai.assistant.common.hash.Sha256Digest;
import in.buddyai.assistant.common.id.Ulid;
import java.time.Instant;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * The signature material produced on the approver device. Contracts check shapes only; signature
 * verification belongs to the approval service.
 */
public record ApprovalGrant(
    Ulid approvalId,
    Sha256Digest bindingHash,
    ApproverFactor factor,
    String credentialId,
    String signature,
    @Nullable String authenticatorData,
    @Nullable String clientDataJson,
    Instant signedAt) {
  private static final Pattern B64URL = Pattern.compile("^[A-Za-z0-9_-]+$");

  public ApprovalGrant {
    nn(approvalId, "approvalId");
    nn(bindingHash, "bindingHash");
    nn(factor, "factor");
    pattern("credentialId", credentialId, B64URL);
    pattern("signature", signature, B64URL);
    nn(signedAt, "signedAt");
    if (factor == ApproverFactor.WEBAUTHN_PASSKEY) {
      require(authenticatorData != null, "authenticatorData is required for WEBAUTHN_PASSKEY");
      require(clientDataJson != null, "clientDataJson is required for WEBAUTHN_PASSKEY");
      pattern("authenticatorData", authenticatorData, B64URL);
      pattern("clientDataJson", clientDataJson, B64URL);
    } else {
      require(authenticatorData == null, "authenticatorData must be null for NATIVE_DEVICE_KEY");
      require(clientDataJson == null, "clientDataJson must be null for NATIVE_DEVICE_KEY");
    }
  }
}
