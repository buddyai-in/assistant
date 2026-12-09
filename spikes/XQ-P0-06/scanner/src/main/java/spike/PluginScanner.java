package spike;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.ImportDeclaration;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.expr.*;
import com.github.javaparser.ast.type.ClassOrInterfaceType;
import java.util.*;
import java.util.regex.Pattern;

/** XQ-P0-06 prototype: syntactic (no symbol resolution) scanner for generated plugin source. */
public final class PluginScanner {
  public record Finding(String rule, int line, String detail) {}

  private static final Set<String> REFLECT = Set.of("forName", "getDeclaredMethod", "getDeclaredMethods",
      "getDeclaredField", "getDeclaredConstructor", "setAccessible", "newInstance", "loadClass");
  private static final Set<String> NET_TYPES = Set.of("Socket", "ServerSocket", "DatagramSocket",
      "SocketChannel", "ServerSocketChannel", "DatagramChannel", "AsynchronousSocketChannel", "SSLSocket");
  private static final Set<String> SHELLS = Set.of("sh", "bash", "zsh", "cmd", "cmd.exe", "powershell", "/bin/sh", "/bin/bash");
  private static final Pattern SENSITIVE = Pattern.compile(
      "(^|[/\\\\~])\\.ssh\\b|(^|[/\\\\])\\.env(\\.|$)|\\.aws/credentials|/etc/(passwd|shadow)|\\.gnupg|\\.kube/config");

  private final JavaParser parser = new JavaParser(new ParserConfiguration()
      .setLanguageLevel(ParserConfiguration.LanguageLevel.JAVA_21));

  public List<Finding> scan(String source) {
    var res = parser.parse(source);
    if (res.getResult().isEmpty() || !res.isSuccessful()) {
      return List.of(new Finding("UNPARSEABLE", 0, "reject: source does not parse"));
    }
    CompilationUnit cu = res.getResult().get();
    List<Finding> out = new ArrayList<>();
    for (ImportDeclaration i : cu.getImports()) {
      String n = i.getNameAsString();
      if (n.startsWith("java.lang.invoke")) add(out, "METHOD_HANDLES", i, "import " + n);
      if (n.startsWith("java.lang.reflect")) add(out, "REFLECTION", i, "import " + n);
      if (n.startsWith("sun.") || n.startsWith("jdk.internal")) add(out, "INTERNAL_API", i, n);
    }
    cu.findAll(MethodCallExpr.class).forEach(m -> {
      String name = m.getNameAsString();
      String scope = m.getScope().map(Object::toString).orElse("");
      if (name.equals("exec") && scope.contains("untime")) add(out, "RUNTIME_EXEC", m, m.toString());
      if (name.equals("getRuntime") && scope.endsWith("Runtime")) add(out, "RUNTIME_EXEC", m, "Runtime.getRuntime()");
      if (REFLECT.contains(name)) add(out, "REFLECTION", m, m.toString());
      if (scope.endsWith("MethodHandles") || name.equals("findVirtual") || name.equals("findStatic")
          || name.equals("unreflect")) add(out, "METHOD_HANDLES", m, m.toString());
      if (name.equals("openConnection")) add(out, "NETWORK", m, m.toString());
    });
    cu.findAll(ObjectCreationExpr.class).forEach(o -> {
      String t = o.getType().getNameAsString();
      if (t.equals("ProcessBuilder")) {
        boolean shell = o.getArguments().stream()
            .anyMatch(a -> a instanceof StringLiteralExpr s && SHELLS.contains(s.asString()))
            || (o.getArguments().size() == 1 && o.getArgument(0) instanceof StringLiteralExpr s2
                && s2.asString().contains(" "));
        add(out, shell ? "PROCESS_BUILDER_SHELL" : "PROCESS_BUILDER", o, o.toString());
      }
      if (NET_TYPES.contains(t)) add(out, "RAW_SOCKET", o, o.toString());
    });
    cu.findAll(ClassOrInterfaceType.class).forEach(t -> {
      if (NET_TYPES.contains(t.getNameAsString())) add(out, "RAW_SOCKET", t, "type " + t);
      if (t.getNameAsString().equals("HttpClient")) add(out, "NETWORK", t, "type " + t);
    });
    cu.findAll(StringLiteralExpr.class).forEach(s -> {
      if (SENSITIVE.matcher(s.asString()).find()) add(out, "SENSITIVE_PATH", s, s.asString());
    });
    cu.findAll(TextBlockLiteralExpr.class).forEach(s -> {
      if (SENSITIVE.matcher(s.asString()).find()) add(out, "SENSITIVE_PATH", s, "text block");
    });
    return out;
  }

  private static void add(List<Finding> out, String rule, Node n, String d) {
    out.add(new Finding(rule, n.getBegin().map(p -> p.line).orElse(0), d.length() > 80 ? d.substring(0, 80) : d));
  }
}
