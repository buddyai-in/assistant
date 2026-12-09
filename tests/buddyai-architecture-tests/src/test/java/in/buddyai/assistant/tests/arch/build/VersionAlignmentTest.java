package in.buddyai.assistant.tests.arch.build;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * ADR-001 Amendment 1: {@code buddyai-bom} is the single source of versions. core-app and every surfaces module
 * import the Spring Boot BOM, so each must still resolve exactly the versions buddyai-bom manages.
 */
class VersionAlignmentTest {

  @Test
  void aSpringBootVersionDifferingFromTheBomIsReported() {
    Map<String, String> bom =
        Map.of("tools.jackson.core:jackson-databind:jar", "3.3.0", "org.flywaydb:flyway-core:jar", "13.13.0");
    Map<String, String> module =
        Map.of(
            "tools.jackson.core:jackson-databind:jar", "3.1.8", // Boot's version won: wrong import order
            "org.flywaydb:flyway-core:jar", "13.13.0",
            "org.springframework:spring-core:jar", "7.0.0"); // not in the BOM: ignored

    assertThat(EffectivePoms.mismatches(bom, module))
        .containsExactly("tools.jackson.core:jackson-databind:jar: bom=3.3.0 module=3.1.8");
  }

  @Test
  void identicalVersionsProduceNoMismatch() {
    Map<String, String> bom = Map.of("org.jspecify:jspecify:jar", "1.0.1");
    assertThat(EffectivePoms.mismatches(bom, Map.of("org.jspecify:jspecify:jar", "1.0.1"))).isEmpty();
  }

  @Test
  void aBomManagedArtifactThatTheModuleDoesNotManageIsReported() {
    Map<String, String> bom = Map.of("org.jspecify:jspecify:jar", "1.0.1");
    assertThat(EffectivePoms.mismatches(bom, Map.of()))
        .containsExactly("org.jspecify:jspecify:jar: bom=1.0.1 module=<unmanaged>");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "core/buddyai-core-app",
        "surfaces/buddyai-surface-web",
        "surfaces/buddyai-surface-ntfy",
        "surfaces/buddyai-surface-telegram"
      })
  void everyDependencyVersionResolvedByCoreAppAndSurfacesEqualsTheBom(String module) throws IOException {
    Path root = EffectivePoms.reactorRoot();
    Map<String, String> bom = EffectivePoms.managedVersions(EffectivePoms.effectivePom(root, "bom"));
    Map<String, String> actual = EffectivePoms.managedVersions(EffectivePoms.effectivePom(root, module));

    assertThat(bom).as("bom manages versions").isNotEmpty();
    assertThat(EffectivePoms.mismatches(bom, actual)).as("versions differing from buddyai-bom in " + module).isEmpty();
  }
}
