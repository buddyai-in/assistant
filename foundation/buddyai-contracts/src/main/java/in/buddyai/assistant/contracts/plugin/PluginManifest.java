package in.buddyai.assistant.contracts.plugin;

import static in.buddyai.assistant.contracts.internal.Checks.nn;
import static in.buddyai.assistant.contracts.internal.Checks.nonBlank;
import static in.buddyai.assistant.contracts.internal.Checks.pattern;
import static in.buddyai.assistant.contracts.internal.Checks.require;

import in.buddyai.assistant.common.json.CanonicalJson;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** The connector / plugin manifest (ADR-005). Mirrors the JSON Schema of connector-spi-spec section 2. */
public record PluginManifest(
    String id,
    String version,
    String vendor,
    String license,
    Set<Platform> platforms,
    List<CapabilityDeclaration> capabilities,
    List<SecretRequirement> requiredSecrets,
    List<String> requiredPermissions,
    List<String> egressDomains,
    TosRisk tosRisk,
    CanonicalJson configSchema,
    HealthCheckSpec healthCheck) {

  private static final Pattern ID = Pattern.compile("^[a-z0-9][a-z0-9.-]{0,63}$");
  private static final Pattern SEMVER =
      Pattern.compile(
          "^(0|[1-9]\\d*)\\.(0|[1-9]\\d*)\\.(0|[1-9]\\d*)(?:-((?:0|[1-9]\\d*|\\d*[a-zA-Z-][0-9a-zA-Z-]*)"
              + "(?:\\.(?:0|[1-9]\\d*|\\d*[a-zA-Z-][0-9a-zA-Z-]*))*))?"
              + "(?:\\+([0-9a-zA-Z-]+(?:\\.[0-9a-zA-Z-]+)*))?$");
  private static final Pattern PERMISSION =
      Pattern.compile(
          "^(network\\.egress|network\\.lan|fs\\.read|fs\\.write|process\\.spawn|device\\.camera"
              + "|device\\.microphone|device\\.clipboard|device\\.notifications|device\\.location"
              + "|telephony\\.media)(:[A-Za-z0-9._/~*-]{1,256})?$");
  private static final Pattern EGRESS = Pattern.compile("^(\\*\\.)?([a-z0-9-]{1,63}\\.)+[a-z]{2,63}$");

  public PluginManifest {
    pattern("id", id, ID);
    pattern("version", version, SEMVER);
    nonBlank("vendor", vendor, 128);
    nonBlank("license", license, 128);

    nn(platforms, "platforms");
    require(!platforms.isEmpty(), "platforms must not be empty");
    platforms = Collections.unmodifiableSet(EnumSet.copyOf(platforms));
    require(!platforms.contains(Platform.ANY) || platforms.size() == 1, "platforms: 'any' cannot be combined");

    nn(capabilities, "capabilities");
    capabilities = List.copyOf(capabilities);
    require(!capabilities.isEmpty(), "capabilities must not be empty");
    Set<String> tools = new HashSet<>();
    for (CapabilityDeclaration c : capabilities) {
      require(tools.add(c.tool()), "capabilities: tool names must be unique");
    }

    nn(requiredSecrets, "requiredSecrets");
    requiredSecrets = List.copyOf(requiredSecrets);
    Set<String> secretNames = new HashSet<>();
    for (SecretRequirement s : requiredSecrets) {
      require(secretNames.add(s.name()), "requiredSecrets: names must be unique");
    }

    requiredPermissions = sortedUnique("requiredPermissions", requiredPermissions, PERMISSION);
    egressDomains = sortedUnique("egressDomains", egressDomains, EGRESS);
    // connector-spi-spec section 2, check 7
    require(
        requiredPermissions.stream().noneMatch(p -> p.equals("network.egress") || p.startsWith("network.egress:"))
            || !egressDomains.isEmpty(),
        "network.egress permission requires a non-empty egressDomains");

    nn(tosRisk, "tosRisk");
    nn(configSchema, "configSchema");
    require(configSchema.isObject(), "configSchema must be a JSON object");
    nn(healthCheck, "healthCheck");
    if (healthCheck.type() == HealthCheckType.TOOL) {
      require(tools.contains(healthCheck.tool()), "healthCheck.tool must equal a declared tool");
    }
  }

  private static List<String> sortedUnique(String field, List<String> values, Pattern each) {
    nn(values, field);
    List<String> copy = new ArrayList<>(List.copyOf(values));
    for (String v : copy) {
      pattern(field, v, each);
    }
    require(new HashSet<>(copy).size() == copy.size(), field + " must be unique");
    Collections.sort(copy);
    return List.copyOf(copy);
  }
}
