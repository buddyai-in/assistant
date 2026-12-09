package in.buddyai.assistant.tests.arch.build;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/** Test helper: runs {@code mvn help:effective-pom} on a reactor module and reads its managed versions. */
final class EffectivePoms {

  private EffectivePoms() {}

  /** Reactor root, injected by surefire (see this module's pom). */
  static Path reactorRoot() {
    String root = System.getProperty("buddyai.reactor.root");
    if (root == null || root.isBlank()) {
      throw new IllegalStateException("system property buddyai.reactor.root is not set (run through Maven)");
    }
    return Path.of(root);
  }

  /** Writes and parses the effective POM of {@code module} (path relative to the reactor root). */
  static Document effectivePom(Path root, String module) throws IOException {
    Path out = Files.createTempFile("effective-pom-", ".xml");
    try {
      String mavenHome = System.getProperty("maven.home");
      String mvn =
          mavenHome == null || mavenHome.isBlank()
              ? "mvn"
              : Path.of(mavenHome, "bin", System.getProperty("os.name").startsWith("Windows") ? "mvn.cmd" : "mvn")
                  .toString();
      Path logFile = Files.createTempFile("effective-pom-log-", ".txt");
      try {
        Process p =
            new ProcessBuilder(
                    mvn, "-B", "-q", "-pl", module, "help:effective-pom", "-Doutput=" + out.toAbsolutePath())
                .directory(root.toFile())
                .redirectErrorStream(true)
                .redirectOutput(logFile.toFile())
                .start();
        if (!p.waitFor(5, TimeUnit.MINUTES)) {
          p.destroyForcibly();
          throw new IOException("mvn help:effective-pom timed out after 5 minutes for " + module);
        }
        if (p.exitValue() != 0) {
          throw new IOException(
              "mvn help:effective-pom failed for " + module + ":\n" + Files.readString(logFile));
        }
      } finally {
        Files.deleteIfExists(logFile);
      }
      return parse(out);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IOException(e);
    } finally {
      Files.deleteIfExists(out);
    }
  }

  private static Document parse(Path file) throws IOException {
    try {
      DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
      f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
      f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
      f.setNamespaceAware(false);
      return f.newDocumentBuilder().parse(file.toFile());
    } catch (Exception e) {
      throw new IOException("cannot parse effective pom " + file, e);
    }
  }

  /** {@code groupId:artifactId[:classifier]:type -> version} of the project's {@code dependencyManagement}. */
  static Map<String, String> managedVersions(Document effectivePom) {
    Map<String, String> result = new TreeMap<>();
    Element project = effectivePom.getDocumentElement();
    if (!"project".equals(project.getTagName())) {
      // help:effective-pom wraps several projects in <projects>; take the first
      project = (Element) project.getElementsByTagName("project").item(0);
    }
    Element mgmt = child(project, "dependencyManagement");
    Element deps = mgmt == null ? null : child(mgmt, "dependencies");
    if (deps == null) {
      return result;
    }
    NodeList list = deps.getChildNodes();
    for (int i = 0; i < list.getLength(); i++) {
      Node n = list.item(i);
      if (n instanceof Element d && d.getTagName().equals("dependency")) {
        String type = text(d, "type");
        String classifier = text(d, "classifier");
        String key =
            text(d, "groupId")
                + ":"
                + text(d, "artifactId")
                + (classifier == null ? "" : ":" + classifier)
                + ":"
                + (type == null ? "jar" : type);
        result.put(key, text(d, "version"));
      }
    }
    return result;
  }

  /** Every artifact managed by the BOM must be managed at the same version by the module. */
  static List<String> mismatches(Map<String, String> bom, Map<String, String> module) {
    List<String> out = new ArrayList<>();
    new TreeMap<>(bom)
        .forEach(
            (key, version) -> {
              String actual = module.get(key);
              if (!version.equals(actual)) {
                out.add(key + ": bom=" + version + " module=" + (actual == null ? "<unmanaged>" : actual));
              }
            });
    return out;
  }

  private static Element child(Element parent, String name) {
    NodeList list = parent.getChildNodes();
    for (int i = 0; i < list.getLength(); i++) {
      if (list.item(i) instanceof Element e && e.getTagName().equals(name)) {
        return e;
      }
    }
    return null;
  }

  private static String text(Element parent, String name) {
    Element e = child(parent, name);
    return e == null ? null : e.getTextContent().trim();
  }
}
