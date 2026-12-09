package in.buddyai.assistant.connector.spi;

import com.networknt.schema.Error;
import com.networknt.schema.InputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import in.buddyai.assistant.common.json.BuddyJson;
import in.buddyai.assistant.contracts.plugin.PluginManifest;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

/** Test helper: loads the manifest schema from the jar resource and the sample manifests from test resources. */
final class ManifestFixtures {

  static final String SCHEMA_RESOURCE = "/in/buddyai/assistant/connector/spi/buddyai-manifest.schema.json";

  private static final Schema SCHEMA = loadSchema();

  private ManifestFixtures() {}

  private static Schema loadSchema() {
    try (InputStream in = ManifestFixtures.class.getResourceAsStream(SCHEMA_RESOURCE)) {
      if (in == null) {
        throw new IllegalStateException("schema resource missing: " + SCHEMA_RESOURCE);
      }
      return SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12).getSchema(in, InputFormat.JSON);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** The raw schema document as shipped in the jar. */
  static String schemaText() {
    try (InputStream in = ManifestFixtures.class.getResourceAsStream(SCHEMA_RESOURCE)) {
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** Schema validation errors of the document (empty = valid). */
  static List<Error> schemaErrors(String json) {
    return SCHEMA.validate(json, InputFormat.JSON);
  }

  /** Parses with the shared mapper; throws if any PluginManifest invariant fails. */
  static PluginManifest parse(String json) {
    return BuddyJson.mapper().readValue(json, PluginManifest.class);
  }

  /** JSON pointer ("/a/0/b") of the instance location of an error. */
  static String pointer(Error error) {
    String loc = error.getInstanceLocation().toString();
    if (loc.startsWith("/")) {
      return loc;
    }
    // JSONPath form: $.a[0].b
    String p = loc.replaceFirst("^\\$", "").replaceAll("\\[(\\d+)]", "/$1").replace('.', '/');
    return p.isEmpty() ? "/" : (p.startsWith("/") ? p : "/" + p);
  }

  static Path dir(String name) {
    try {
      URL url = ManifestFixtures.class.getResource("/manifests/" + name);
      if (url == null) {
        throw new IllegalStateException("fixture directory missing: manifests/" + name);
      }
      return Path.of(url.toURI());
    } catch (URISyntaxException e) {
      throw new IllegalStateException(e);
    }
  }

  /** The manifest documents of a fixture directory, sorted by file name. */
  static List<Path> manifests(String name) {
    try (Stream<Path> s = Files.list(dir(name))) {
      return s.filter(p -> p.getFileName().toString().endsWith(".json"))
          .filter(p -> !p.getFileName().toString().startsWith("expected-"))
          .sorted()
          .toList();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  static String read(Path p) {
    try {
      return Files.readString(p, StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
