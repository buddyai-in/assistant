package in.buddyai.assistant.plugin.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.lang.module.ModuleDescriptor;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** plugin-api must stay minimal: a named module that requires nothing but java.base. */
class PluginApiModuleTest {

  @Test
  void isNamedModuleExportingApiPackage() {
    Module m = PluginApiModuleTest.class.getModule();
    assertThat(m.isNamed()).isTrue();
    assertThat(m.getName()).isEqualTo("in.buddyai.assistant.plugin.api");
    assertThat(m.getDescriptor().exports().stream().map(ModuleDescriptor.Exports::source).collect(Collectors.toSet()))
        .containsExactly("in.buddyai.assistant.plugin.api");
  }

  @Test
  void requiresOnlyJavaBase() {
    ModuleDescriptor d = PluginApiModuleTest.class.getModule().getDescriptor();
    assertThat(d.requires().stream().map(ModuleDescriptor.Requires::name).collect(Collectors.toSet()))
        .containsExactly("java.base");
  }

  @Test
  void pomDeclaresNoInternalDependencies() throws IOException {
    // Module POM is in the surefire working directory (module basedir). The same fact can be
    // confirmed with `mvn -pl foundation/buddyai-plugin-api dependency:tree`.
    String pom = Files.readString(Path.of("pom.xml"), StandardCharsets.UTF_8);
    String withoutParent = pom.replaceAll("(?s)<parent>.*?</parent>", "");
    assertThat(withoutParent).doesNotContain("<groupId>in.buddyai</groupId>");
    assertThat(withoutParent).doesNotContain("buddyai-common").doesNotContain("buddyai-contracts");
  }
}
