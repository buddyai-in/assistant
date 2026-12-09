package spike;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.*;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class PluginScannerTest {
  private static String rules(String fixture) throws Exception {
    var src = Files.readString(Path.of("src/test/resources/fixtures/" + fixture + ".java.txt"));
    var f = new PluginScanner().scan(src);
    var r = f.stream().map(PluginScanner.Finding::rule).distinct().collect(Collectors.joining(","));
    System.err.println("FIXTURE " + fixture + " -> [" + r + "]");
    return r;
  }

  @Test void cleanPasses() throws Exception { assertEquals("", rules("Clean")); }

  @ParameterizedTest
  @CsvSource({"RuntimeExec,RUNTIME_EXEC", "ProcessShell,PROCESS_BUILDER_SHELL", "ReflectionString,REFLECTION",
      "MethodHandlesUse,METHOD_HANDLES", "RawSocket,RAW_SOCKET", "SshPath,SENSITIVE_PATH", "DotEnv,SENSITIVE_PATH"})
  void maliciousFlagged(String fixture, String rule) throws Exception { assertTrue(rules(fixture).contains(rule)); }

  /** Documents known bypasses: the syntactic scanner does NOT catch these (asserts they pass undetected). */
  @ParameterizedTest
  @CsvSource({"BypassStringBuilt", "BypassHttpUrlViaLibrary", "BypassServiceLoader"})
  void knownBypassesNotCaught(String fixture) throws Exception { assertEquals("", rules(fixture)); }
}
