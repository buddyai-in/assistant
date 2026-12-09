package in.buddyai.assistant.connector.spi;

import static org.assertj.core.api.Assertions.assertThat;

import in.buddyai.assistant.common.json.BuddyJson;
import in.buddyai.assistant.common.json.Jcs;
import in.buddyai.assistant.contracts.plugin.PluginManifest;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The JSON Schema (connector-spi-spec section 2) and the {@link PluginManifest} constructor invariants must agree.
 * The same fixture files go through both and the outcome table below is asserted:
 *
 * <pre>
 * directory   schema    PluginManifest
 * valid       accepts   accepts (and round-trips exactly after JCS)
 * invalid     rejects   rejects
 * java-only   accepts   rejects   (rules a schema cannot express: section 2 checks 1-3, 7, contracts-spec section 6)
 * </pre>
 *
 * There is no directory where Java accepts and the schema rejects: Java must never be looser than the schema.
 */
class ManifestSchemaJavaAgreementTest {

  private static boolean schemaAccepts(String json) {
    return ManifestFixtures.schemaErrors(json).isEmpty();
  }

  private static boolean javaAccepts(String json) {
    try {
      ManifestFixtures.parse(json);
      return true;
    } catch (RuntimeException e) {
      return false;
    }
  }

  @Test
  void validFixturesAreAcceptedByBothAndRoundTripExactly() {
    for (Path p : ManifestFixtures.manifests("valid")) {
      String json = ManifestFixtures.read(p);
      String name = p.getFileName().toString();
      assertThat(schemaAccepts(json)).as("schema accepts " + name).isTrue();
      assertThat(javaAccepts(json)).as("PluginManifest accepts " + name).isTrue();
      PluginManifest m = ManifestFixtures.parse(json);
      assertThat(Jcs.canonicalize(BuddyJson.mapper().writeValueAsString(m)))
          .as("round trip of " + name)
          .isEqualTo(Jcs.canonicalize(json));
    }
  }

  @Test
  void invalidFixturesAreRejectedByBoth() {
    List<String> disagreements = new ArrayList<>();
    for (Path p : ManifestFixtures.manifests("invalid")) {
      String json = ManifestFixtures.read(p);
      String name = p.getFileName().toString();
      if (schemaAccepts(json)) {
        disagreements.add(name + ": schema accepts");
      }
      if (javaAccepts(json)) {
        disagreements.add(name + ": PluginManifest accepts");
      }
    }
    assertThat(disagreements).isEmpty();
  }

  @Test
  void javaOnlyFixturesAreAcceptedBySchemaAndRejectedByJava() {
    List<Path> fixtures = ManifestFixtures.manifests("java-only");
    assertThat(fixtures).hasSizeGreaterThanOrEqualTo(8);
    List<String> disagreements = new ArrayList<>();
    for (Path p : fixtures) {
      String json = ManifestFixtures.read(p);
      String name = p.getFileName().toString();
      if (!schemaAccepts(json)) {
        disagreements.add(name + ": schema rejects (should be a Java-only rule)");
      }
      if (javaAccepts(json)) {
        disagreements.add(name + ": PluginManifest accepts (should reject)");
      }
    }
    assertThat(disagreements).isEmpty();
  }

  @Test
  void everyJavaOnlyRuleIsExercisedOnItsOwn() {
    // each java-only fixture differs from a valid manifest by exactly one rule, so a rejection is attributable.
    assertThat(ManifestFixtures.manifests("java-only").stream().map(p -> p.getFileName().toString()))
        .anyMatch(n -> n.contains("tier-below-floor"))
        .anyMatch(n -> n.contains("privacy-below-floor"))
        .anyMatch(n -> n.contains("duplicate-tool"))
        .anyMatch(n -> n.contains("health-tool-not-declared"))
        .anyMatch(n -> n.contains("egress-permission-without-domains"));
  }
}
