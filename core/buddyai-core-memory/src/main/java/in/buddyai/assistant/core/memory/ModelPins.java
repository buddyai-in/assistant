package in.buddyai.assistant.core.memory;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Pinned sha256 per model file, parsed from {@code embedding-model.sha256} (the same file the fetch script
 * uses, bundled on the classpath so the two cannot drift). Immutable.
 */
public record ModelPins(String revision, Map<String, String> sha256ByFile) {

  public ModelPins {
    sha256ByFile = Map.copyOf(sha256ByFile);
  }

  public String sha256(String file) {
    String v = sha256ByFile.get(file);
    if (v == null) {
      throw new IllegalArgumentException("no pin for " + file);
    }
    return v;
  }

  public static ModelPins bundled() throws IOException {
    try (InputStream in = ModelPins.class.getResourceAsStream("/embedding-model.sha256")) {
      if (in == null) {
        throw new IOException("embedding-model.sha256 missing from the classpath");
      }
      return parse(new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8)));
    }
  }

  static ModelPins parse(BufferedReader reader) throws IOException {
    String revision = null;
    Map<String, String> pins = new LinkedHashMap<>();
    String line;
    while ((line = reader.readLine()) != null) {
      String t = line.trim();
      if (t.startsWith("# revision:")) {
        revision = t.substring("# revision:".length()).trim();
      } else if (!t.isEmpty() && !t.startsWith("#")) {
        String[] parts = t.split("\\s+", 2);
        if (parts.length == 2) {
          pins.put(parts[1].trim(), parts[0].toLowerCase(Locale.ROOT));
        }
      }
    }
    if (revision == null || pins.isEmpty()) {
      throw new IOException("malformed embedding-model.sha256");
    }
    return new ModelPins(revision, pins);
  }
}
