package in.buddyai.assistant.contracts.plugin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import in.buddyai.assistant.common.json.BuddyJson;
import in.buddyai.assistant.common.json.CanonicalJson;
import in.buddyai.assistant.common.json.Jcs;
import in.buddyai.assistant.contracts.capability.CapabilityId;
import in.buddyai.assistant.contracts.risk.RiskTier;
import in.buddyai.assistant.contracts.trust.PrivacyClass;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class PluginManifestTest {
  private static final CanonicalJson OBJ = CanonicalJson.of("{\"type\":\"object\"}");

  private static final String SAMPLE =
      """
      {
        "id": "buddyai-connector-voice",
        "version": "1.2.3-rc.1+build.5",
        "vendor": "BuddyAI",
        "license": "Apache-2.0",
        "platforms": ["linux", "macos"],
        "capabilities": [
          {"id": "call.screen", "tool": "screen_call", "description": "Screens an incoming call",
           "inputSchema": {"type":"object","properties":{"mode":{"const":"screen"}}},
           "outputSchema": {"type":"object"}, "tier": "TIER_2_EXTERNAL_OR_PHYSICAL", "privacy": "NEVER_LOG"},
          {"id": "device.status", "tool": "status", "description": "Reports status",
           "inputSchema": {"type":"object"}, "outputSchema": {"type":"object"}}
        ],
        "requiredSecrets": [{"name": "api_key", "description": "Provider API key"}],
        "requiredPermissions": ["device.microphone", "network.egress", "telephony.media"],
        "egressDomains": ["*.example.com", "api.example.org"],
        "tosRisk": "gray",
        "configSchema": {"type": "object", "properties": {"region": {"type": "string"}}},
        "healthCheck": {"type": "tool", "tool": "status", "intervalSeconds": 60, "timeoutSeconds": 5}
      }
      """;

  private static CapabilityDeclaration decl(CapabilityId id, String tool, RiskTier tier, PrivacyClass privacy) {
    return new CapabilityDeclaration(id, tool, "d", OBJ, OBJ, tier, privacy);
  }

  private static PluginManifest manifest(
      Set<Platform> platforms,
      List<CapabilityDeclaration> caps,
      List<SecretRequirement> secrets,
      List<String> perms,
      List<String> egress,
      HealthCheckSpec hc) {
    return new PluginManifest("my-plugin", "1.0.0", "v", "MIT", platforms, caps, secrets, perms, egress, TosRisk.NONE, OBJ, hc);
  }

  private static final HealthCheckSpec NO_HC = new HealthCheckSpec(HealthCheckType.NONE, null, 30, 5);

  private static PluginManifest simple() {
    return manifest(
        Set.of(Platform.ANY), List.of(decl(CapabilityId.DEVICE_STATUS, "status", null, null)), List.of(), List.of(), List.of(), NO_HC);
  }

  @Test
  void sampleManifestRoundTripsEqualToInputAfterJcs() {
    var m = BuddyJson.mapper();
    PluginManifest parsed = m.readValue(SAMPLE, PluginManifest.class);
    assertThat(parsed.capabilities().getFirst().capability()).isEqualTo(CapabilityId.CALL_SCREEN);
    assertThat(parsed.platforms()).containsExactlyInAnyOrder(Platform.LINUX, Platform.MACOS);
    assertThat(Jcs.canonicalize(m.writeValueAsString(parsed))).isEqualTo(Jcs.canonicalize(SAMPLE));
    assertThat(m.readValue(m.writeValueAsString(parsed), PluginManifest.class)).isEqualTo(parsed);
  }

  @Test
  void healthCheckNoneOmitsToolAndDeclarationOmitsNullTierPrivacy() {
    String json = BuddyJson.mapper().writeValueAsString(simple());
    assertThat(json).doesNotContain("\"tool\":null").doesNotContain("\"tier\"").doesNotContain("\"privacy\"");
    assertThat(json).contains("\"platforms\":[\"any\"]").contains("\"tosRisk\":\"none\"");
  }

  @Test
  void anyCombinedWithLinuxRejected() {
    assertThatThrownBy(
            () ->
                manifest(
                    Set.of(Platform.ANY, Platform.LINUX),
                    List.of(decl(CapabilityId.DEVICE_STATUS, "status", null, null)), List.of(), List.of(), List.of(), NO_HC))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("platforms");
    assertThatThrownBy(() -> manifest(Set.of(), List.of(decl(CapabilityId.DEVICE_STATUS, "s", null, null)), List.of(), List.of(), List.of(), NO_HC))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void underFloorTierRejected() {
    assertThatThrownBy(() -> decl(CapabilityId.MESSAGING_SEND, "t", RiskTier.TIER_1_REVERSIBLE, null))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("MANIFEST_TIER_BELOW_FLOOR");
    assertThatThrownBy(() -> decl(CapabilityId.HOME_LIGHT, "t", RiskTier.TIER_0_READ, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> decl(CapabilityId.HOME_LIGHT, "t", RiskTier.SAFETY_REFLEX, null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void underFloorPrivacyRejected() {
    assertThatThrownBy(() -> decl(CapabilityId.MESSAGING_READ, "t", null, PrivacyClass.CLOUD_OK))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("MANIFEST_PRIVACY_BELOW_FLOOR");
  }

  @Test
  void systemCapabilityRejected() {
    assertThatThrownBy(() -> decl(CapabilityId.APPROVE_STRONG, "t", null, null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void effectiveTierAndPrivacy() {
    assertThat(decl(CapabilityId.HOME_LIGHT, "t", null, null).effectiveTier()).isEqualTo(RiskTier.TIER_1_REVERSIBLE);
    assertThat(decl(CapabilityId.HOME_LIGHT, "t", RiskTier.TIER_2_EXTERNAL_OR_PHYSICAL, null).effectiveTier())
        .isEqualTo(RiskTier.TIER_2_EXTERNAL_OR_PHYSICAL);
    assertThat(decl(CapabilityId.HOME_LIGHT, "t", null, null).effectivePrivacy()).isEqualTo(PrivacyClass.CLOUD_OK);
    assertThat(decl(CapabilityId.HOME_LIGHT, "t", null, PrivacyClass.NEVER_LOG).effectivePrivacy())
        .isEqualTo(PrivacyClass.NEVER_LOG);
    assertThat(decl(CapabilityId.MESSAGING_READ, "t", null, null).effectivePrivacy()).isEqualTo(PrivacyClass.LOCAL_ONLY);
  }

  @Test
  void declarationFieldInvariants() {
    assertThatThrownBy(() -> new CapabilityDeclaration(CapabilityId.DEVICE_STATUS, "bad tool", "d", OBJ, OBJ, null, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new CapabilityDeclaration(CapabilityId.DEVICE_STATUS, "t", " ", OBJ, OBJ, null, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new CapabilityDeclaration(CapabilityId.DEVICE_STATUS, "t", "d".repeat(4097), OBJ, OBJ, null, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new CapabilityDeclaration(CapabilityId.DEVICE_STATUS, "t", "d", CanonicalJson.of("[]"), OBJ, null, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new CapabilityDeclaration(CapabilityId.DEVICE_STATUS, "t", "d", OBJ, CanonicalJson.of("true"), null, null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void manifestFieldInvariants() {
    var caps = List.of(decl(CapabilityId.DEVICE_STATUS, "status", null, null));
    var any = Set.of(Platform.ANY);
    for (String badId : new String[] {"Bad", "", "-x", "a".repeat(65)}) {
      assertThatThrownBy(() -> new PluginManifest(badId, "1.0.0", "v", "MIT", any, caps, List.of(), List.of(), List.of(), TosRisk.NONE, OBJ, NO_HC))
          .as(badId).isInstanceOf(IllegalArgumentException.class);
    }
    for (String badVersion : new String[] {"1.0", "01.0.0", "1.0.0-", "v1.0.0", "1.0.0+"}) {
      assertThatThrownBy(() -> new PluginManifest("p", badVersion, "v", "MIT", any, caps, List.of(), List.of(), List.of(), TosRisk.NONE, OBJ, NO_HC))
          .as(badVersion).isInstanceOf(IllegalArgumentException.class);
    }
    assertThatThrownBy(() -> new PluginManifest("p", "1.0.0", " ", "MIT", any, caps, List.of(), List.of(), List.of(), TosRisk.NONE, OBJ, NO_HC))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(new PluginManifest("p", "1.0.0", "v".repeat(128), "L".repeat(128), any, caps, List.of(), List.of(), List.of(), TosRisk.NONE, OBJ, NO_HC))
        .isNotNull();
    assertThatThrownBy(() -> new PluginManifest("p", "1.0.0", "v".repeat(129), "MIT", any, caps, List.of(), List.of(), List.of(), TosRisk.NONE, OBJ, NO_HC))
        .isInstanceOf(IllegalArgumentException.class);
    for (String blank : new String[] {"", " "}) {
      assertThatThrownBy(() -> new PluginManifest("p", "1.0.0", "v", blank, any, caps, List.of(), List.of(), List.of(), TosRisk.NONE, OBJ, NO_HC))
          .as("license '" + blank + "'").isInstanceOf(IllegalArgumentException.class);
    }
    assertThatThrownBy(() -> new PluginManifest("p", "1.0.0", "v", "L".repeat(129), any, caps, List.of(), List.of(), List.of(), TosRisk.NONE, OBJ, NO_HC))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new PluginManifest("p", "1.0.0", "v", "MIT", any, List.of(), List.of(), List.of(), List.of(), TosRisk.NONE, OBJ, NO_HC))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new PluginManifest("p", "1.0.0", "v", "MIT", any, caps, List.of(), List.of(), List.of(), TosRisk.NONE, CanonicalJson.of("[]"), NO_HC))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void duplicateToolNamesRejected() {
    var dup = List.of(decl(CapabilityId.DEVICE_STATUS, "same", null, null), decl(CapabilityId.PRESENCE_DETECT, "same", null, null));
    assertThatThrownBy(() -> manifest(Set.of(Platform.ANY), dup, List.of(), List.of(), List.of(), NO_HC))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void secretsPermissionsAndEgress() {
    var caps = List.of(decl(CapabilityId.DEVICE_STATUS, "status", null, null));
    var any = Set.of(Platform.ANY);
    assertThatThrownBy(() -> manifest(any, caps, List.of(new SecretRequirement("k", "d"), new SecretRequirement("k", "e")), List.of(), List.of(), NO_HC))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new SecretRequirement("Bad-Name", "d")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new SecretRequirement("ok", "")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> manifest(any, caps, List.of(), List.of("fs.read", "fs.read"), List.of(), NO_HC))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> manifest(any, caps, List.of(), List.of("root.access"), List.of(), NO_HC))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> manifest(any, caps, List.of(), List.of(), List.of("*"), NO_HC))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> manifest(any, caps, List.of(), List.of(), List.of("*.com", "a.b.c", "x"), NO_HC))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> manifest(any, caps, List.of(), List.of(), List.of("a.example.com", "a.example.com"), NO_HC))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> manifest(any, caps, List.of(), List.of("network.egress"), List.of(), NO_HC))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("egress");
    assertThatThrownBy(() -> manifest(any, caps, List.of(), List.of("network.egress:api"), List.of(), NO_HC))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("egress");
    assertThat(manifest(any, caps, List.of(), List.of("network.egress:api"), List.of("api.example.com"), NO_HC)).isNotNull();
  }

  @Test
  void permissionsAndEgressAreStoredSorted() {
    var caps = List.of(decl(CapabilityId.DEVICE_STATUS, "status", null, null));
    PluginManifest m =
        manifest(Set.of(Platform.ANY), caps, List.of(), List.of("telephony.media", "fs.read:~/docs", "network.egress"),
            List.of("z.example.com", "*.a.example.com"), NO_HC);
    assertThat(m.requiredPermissions()).containsExactly("fs.read:~/docs", "network.egress", "telephony.media");
    assertThat(m.egressDomains()).containsExactly("*.a.example.com", "z.example.com");
  }

  @Test
  void healthCheckInvariants() {
    assertThatThrownBy(() -> new HealthCheckSpec(HealthCheckType.TOOL, null, 30, 5)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new HealthCheckSpec(HealthCheckType.NONE, "t", 30, 5)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new HealthCheckSpec(HealthCheckType.NONE, null, 9, 5)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new HealthCheckSpec(HealthCheckType.NONE, null, 3601, 5)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new HealthCheckSpec(HealthCheckType.NONE, null, 30, 0)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new HealthCheckSpec(HealthCheckType.NONE, null, 100, 61)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new HealthCheckSpec(HealthCheckType.NONE, null, 10, 10)).isInstanceOf(IllegalArgumentException.class);
    assertThat(new HealthCheckSpec(HealthCheckType.NONE, null, 10, 9)).isNotNull();
    var caps = List.of(decl(CapabilityId.DEVICE_STATUS, "status", null, null));
    assertThatThrownBy(() -> manifest(Set.of(Platform.ANY), caps, List.of(), List.of(), List.of(), new HealthCheckSpec(HealthCheckType.TOOL, "other", 30, 5)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(manifest(Set.of(Platform.ANY), caps, List.of(), List.of(), List.of(), new HealthCheckSpec(HealthCheckType.TOOL, "status", 30, 5))).isNotNull();
  }

  @Test
  void unknownCapabilityInManifestJsonFailsDeserialization() {
    String bad = SAMPLE.replace("\"call.screen\"", "\"call.teleport\"");
    assertThatThrownBy(() -> BuddyJson.mapper().readValue(bad, PluginManifest.class)).isInstanceOf(RuntimeException.class);
  }

  @Test
  void collectionsAreImmutable() {
    PluginManifest m = simple();
    assertThatThrownBy(() -> m.capabilities().clear()).isInstanceOf(UnsupportedOperationException.class);
    assertThatThrownBy(() -> m.platforms().clear()).isInstanceOf(UnsupportedOperationException.class);
  }
}
