package in.buddyai.assistant.tests.storage;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * XQ-P1-01: discovers the versioned migrations ({@code V<n>__*.sql}) of every module and dialect
 * under a classpath root, across directories and jars, so module migrations plug in without this
 * harness naming them. Layout: {@code <root>/<module>/<dialect>/V<n>__<name>.sql}.
 */
final class MigrationVersions {

  static final List<String> DIALECTS = List.of("sqlite", "postgresql");
  private static final Pattern VERSIONED = Pattern.compile("V(\\d+)__.+\\.sql");

  private MigrationVersions() {}

  /** Versions found for one module and dialect under {@code root}; empty when the folder is absent. */
  static SortedSet<Integer> versions(String root, String module, String dialect) {
    String path = root + "/" + module + "/" + dialect;
    SortedSet<Integer> out = new TreeSet<>();
    try {
      for (URL url : Collections.list(MigrationVersions.class.getClassLoader().getResources(path))) {
        for (String name : fileNames(url)) {
          Matcher m = VERSIONED.matcher(name);
          if (m.matches()) {
            out.add(Integer.valueOf(m.group(1)));
          }
        }
      }
    } catch (IOException | URISyntaxException e) {
      throw new IllegalStateException("cannot list " + path, e);
    }
    return out;
  }

  /** Parity gaps for the given modules; empty when every dialect has the same version set. */
  static List<String> gaps(String root, List<String> modules) {
    List<String> gaps = new ArrayList<>();
    for (String module : modules) {
      Map<String, SortedSet<Integer>> byDialect = new TreeMap<>();
      SortedSet<Integer> all = new TreeSet<>();
      for (String d : DIALECTS) {
        SortedSet<Integer> v = versions(root, module, d);
        byDialect.put(d, v);
        all.addAll(v);
      }
      if (all.isEmpty()) {
        gaps.add(module + ": no migrations found under " + root);
        continue;
      }
      for (String d : DIALECTS) {
        for (Integer v : all) {
          if (!byDialect.get(d).contains(v)) {
            gaps.add(module + ": V" + v + " missing for " + d);
          }
        }
      }
    }
    return gaps;
  }

  private static List<String> fileNames(URL url) throws IOException, URISyntaxException {
    List<String> names = new ArrayList<>();
    if ("jar".equals(url.getProtocol())) {
      String spec = url.toString();
      URI jar = URI.create(spec.substring(0, spec.indexOf("!")));
      try (FileSystem fs = FileSystems.newFileSystem(jar, Map.of())) {
        list(fs.getPath(spec.substring(spec.indexOf("!") + 1)), names);
      }
    } else {
      list(Paths.get(url.toURI()), names);
    }
    return names;
  }

  private static void list(Path dir, List<String> into) throws IOException {
    try (Stream<Path> files = Files.list(dir)) {
      files.map(p -> p.getFileName().toString()).forEach(into::add);
    }
  }
}
