package in.buddyai.assistant.tests.arch.fixtures.engine;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/**
 * Executed only through the JUnit Launcher by EngineOnJUnit6Test, never by surefire (name does not match the
 * surefire includes). One rule must fail on the bad package, one must pass on the good package.
 */
@AnalyzeClasses(packages = "in.buddyai.assistant.tests.arch.fixtures.r2.bad", importOptions = ImportOption.DoNotIncludeJars.class)
public class EngineProbeRules {

  @ArchTest
  static final ArchRule mustFail =
      noClasses().that().resideInAPackage("..edge..").should().dependOnClassesThat().resideInAPackage("..core..");

  @ArchTest
  static final ArchRule mustPass =
      noClasses().that().resideInAPackage("..core..").should().dependOnClassesThat().resideInAPackage("..edge..");
}
