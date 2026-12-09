package in.buddyai.assistant.contracts.approval;

import static in.buddyai.assistant.contracts.internal.Checks.nn;
import static in.buddyai.assistant.contracts.internal.Checks.pattern;
import static in.buddyai.assistant.contracts.internal.Checks.require;
import static in.buddyai.assistant.contracts.internal.Checks.secondPrecision;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import in.buddyai.assistant.common.hash.Sha256;
import in.buddyai.assistant.common.hash.Sha256Digest;
import in.buddyai.assistant.common.id.Ulid;
import in.buddyai.assistant.common.json.CanonicalJson;
import in.buddyai.assistant.contracts.tool.ToolName;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/**
 * The hash-bound object an approver signs (ADR-003). {@link #canonicalJson()} is the exact 8-member
 * object including {@code "v":1}; {@link #hash()} is SHA-256 over its RFC 8785 UTF-8 bytes. Only
 * {@link #BINDING_VERSION} is understood: any other or missing version is rejected.
 */
public record ApprovalBinding(
    ToolName toolName,
    CanonicalJson canonicalArgs,
    Sha256Digest pluginHash,
    Ulid approvalId,
    String nonce,
    Instant expiresAt,
    ApproverPolicy approverPolicy) {

  public static final int BINDING_VERSION = 1;

  private static final Pattern NONCE = Pattern.compile("^[A-Za-z0-9_-]{43}$");
  static final DateTimeFormatter TIMESTAMP =
      DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss'Z'").withZone(ZoneOffset.UTC);

  public ApprovalBinding {
    nn(toolName, "toolName");
    nn(canonicalArgs, "canonicalArgs");
    require(canonicalArgs.isObject(), "canonicalArgs must be a JSON object");
    nn(pluginHash, "pluginHash");
    nn(approvalId, "approvalId");
    pattern("nonce", nonce, NONCE);
    require(isCanonical32ByteBase64Url(nonce), "nonce must be base64url of exactly 32 bytes");
    secondPrecision("expiresAt", expiresAt);
    nn(approverPolicy, "approverPolicy");
  }

  private static boolean isCanonical32ByteBase64Url(String s) {
    try {
      byte[] raw = Base64.getUrlDecoder().decode(s);
      return raw.length == 32 && Base64.getUrlEncoder().withoutPadding().encodeToString(raw).equals(s);
    } catch (IllegalArgumentException e) {
      return false;
    }
  }

  /** The binding format version, serialized as the {@code v} member. */
  @JsonProperty("v")
  public int version() {
    return BINDING_VERSION;
  }

  /** Exact 8-member object of ADR-003, including {@code "v":1}. */
  public CanonicalJson canonicalJson() {
    String json =
        "{\"v\":" + BINDING_VERSION
            + ",\"toolName\":\"" + toolName
            + "\",\"canonicalArgs\":" + canonicalArgs.value()
            + ",\"pluginHash\":\"" + pluginHash
            + "\",\"approvalId\":\"" + approvalId
            + "\",\"nonce\":\"" + nonce
            + "\",\"expiresAt\":\"" + TIMESTAMP.format(expiresAt)
            + "\",\"approverPolicy\":" + approverPolicy.json() + "}";
    return CanonicalJson.of(json);
  }

  public Sha256Digest hash() {
    return Sha256.ofCanonical(canonicalJson());
  }

  /** Jackson entry point: {@code v} is mandatory and must equal {@link #BINDING_VERSION}. */
  @JsonCreator
  static ApprovalBinding fromJson(
      @JsonProperty("v") JsonNode v,
      @JsonProperty("toolName") ToolName toolName,
      @JsonProperty("canonicalArgs") CanonicalJson canonicalArgs,
      @JsonProperty("pluginHash") Sha256Digest pluginHash,
      @JsonProperty("approvalId") Ulid approvalId,
      @JsonProperty("nonce") String nonce,
      @JsonProperty("expiresAt") Instant expiresAt,
      @JsonProperty("approverPolicy") ApproverPolicy approverPolicy) {
    requireSupportedVersion(v);
    return new ApprovalBinding(toolName, canonicalArgs, pluginHash, approvalId, nonce, expiresAt, approverPolicy);
  }

  /**
   * Verifier entry point: rebuilds a binding from its canonical JSON (as an approver device or the
   * executor would). Rejects unknown or missing {@code v}, missing or extra members.
   */
  public static ApprovalBinding fromCanonicalJson(CanonicalJson json) {
    nn(json, "json");
    require(json.isObject(), "binding must be a JSON object");
    JsonNode n = json.toTree();
    requireSupportedVersion(n.get("v"));
    require(n.size() == 8, "binding must have exactly 8 members");
    for (String member : new String[] {"toolName", "canonicalArgs", "pluginHash", "approvalId", "nonce", "expiresAt", "approverPolicy"}) {
      require(n.has(member), "binding is missing member " + member);
    }
    JsonNode p = n.get("approverPolicy");
    require(p.isObject() && p.size() == 3 && p.has("policyId") && p.has("acceptedFactors") && p.has("stepUpRequired"),
        "approverPolicy has wrong shape");
    require(p.get("acceptedFactors").isArray() && p.get("stepUpRequired").isBoolean(), "approverPolicy has wrong types");
    List<ApproverFactor> factors = new ArrayList<>();
    for (JsonNode f : p.get("acceptedFactors")) {
      factors.add(ApproverFactor.valueOf(f.asString()));
    }
    require(n.get("nonce").isString() && n.get("expiresAt").isString(), "binding has wrong member types");
    ApprovalBinding result =
        new ApprovalBinding(
            ToolName.parse(n.get("toolName").asString()),
            CanonicalJson.of(n.get("canonicalArgs")),
            Sha256Digest.parse(n.get("pluginHash").asString()),
            Ulid.parse(n.get("approvalId").asString()),
            n.get("nonce").asString(),
            Instant.parse(n.get("expiresAt").asString()),
            new ApproverPolicy(p.get("policyId").asString(), factors, p.get("stepUpRequired").asBoolean()));
    // Byte identity: a verifier must hash exactly what the approver signed, no normalisation.
    require(result.canonicalJson().value().equals(json.value()), "binding is not in exact canonical form");
    return result;
  }

  static void requireSupportedVersion(JsonNode v) {
    require(
        v != null && v.isInt() && v.intValue() == BINDING_VERSION,
        "unsupported or missing binding version (only v=" + BINDING_VERSION + " is known)");
  }
}
