package in.buddyai.assistant.connector.spi;

import static org.assertj.core.api.Assertions.assertThat;

import com.networknt.schema.Error;
import in.buddyai.assistant.common.json.BuddyJson;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** connector-spi-spec section 2: the schema accepts the valid samples and rejects each invalid one. */
class ManifestSchemaTest {

  @Test
  void schemaResourceIsShippedAtTheSpecifiedPathAndIsDraft2020AndFrozenId() {
    var schema = BuddyJson.mapper().readTree(ManifestFixtures.schemaText());
    assertThat(schema.get("$schema").asString()).isEqualTo("https://json-schema.org/draft/2020-12/schema");
    assertThat(schema.get("$id").asString()).isEqualTo("https://buddyai.in/schemas/buddyai-manifest/1.json");
  }

  @Test
  void validSamplesAreAccepted() {
    List<Path> valid = ManifestFixtures.manifests("valid");
    assertThat(valid).hasSize(3);
    for (Path p : valid) {
      assertThat(ManifestFixtures.schemaErrors(ManifestFixtures.read(p))).as(p.getFileName().toString()).isEmpty();
    }
  }

  @Test
  void everyInvalidSampleIsRejectedAtTheExpectedLocation() {
    Map<String, String> expected = expectedLocations();
    List<Path> invalid = ManifestFixtures.manifests("invalid");
    assertThat(invalid.size()).as("at least 8 invalid samples").isGreaterThanOrEqualTo(8);
    for (Path p : invalid) {
      String name = p.getFileName().toString();
      List<Error> errors = ManifestFixtures.schemaErrors(ManifestFixtures.read(p));
      assertThat(errors).as(name + " must be rejected").isNotEmpty();
      String location = expected.get(name);
      assertThat(location).as("expected location for " + name).isNotNull();
      if (!location.equals("/")) {
        assertThat(errors.stream().map(ManifestFixtures::pointer))
            .as(name + " error locations " + errors)
            .anyMatch(ptr -> ptr.startsWith(location));
      }
    }
  }

  @Test
  void theThreeRulesNamedByTheKickoffPlanAreCovered() {
    assertThat(ManifestFixtures.manifests("invalid").stream().map(p -> p.getFileName().toString()))
        .anyMatch(n -> n.contains("approve-strong"))
        .anyMatch(n -> n.contains("bare-star-egress"))
        .anyMatch(n -> n.contains("platform-any-plus-linux"));
  }

  @Test
  void beyondSchemaSamplesAreAcceptedBySchemaBecauseOnlyJavaChecksThem() {
    // connector-spi-spec section 2 "Checks beyond the schema": a JSON Schema cannot express these.
    for (Path p : ManifestFixtures.manifests("java-only")) {
      assertThat(ManifestFixtures.schemaErrors(ManifestFixtures.read(p))).as(p.getFileName().toString()).isEmpty();
    }
  }

  private static Map<String, String> expectedLocations() {
    Path file = ManifestFixtures.dir("invalid").resolve("expected-locations.json");
    return BuddyJson.mapper().readValue(ManifestFixtures.read(file), new tools.jackson.core.type.TypeReference<>() {});
  }
}
