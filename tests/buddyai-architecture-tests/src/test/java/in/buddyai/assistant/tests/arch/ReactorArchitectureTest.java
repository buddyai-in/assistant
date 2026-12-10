package in.buddyai.assistant.tests.arch;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/**
 * ADR-001 section 5 rules 1-7 over the whole reactor classpath. Run by the archunit-junit5 engine; the engine
 * itself is proven on JUnit Platform 6 by {@link EngineOnJUnit6Test}.
 */
@AnalyzeClasses(
    packages = ArchitectureRules.BASE,
    importOptions = {ImportOption.DoNotIncludeTests.class})
class ReactorArchitectureTest {

  @ArchTest
  static final ArchRule rule1PackageDependencies = ArchitectureRules.rule1PackageDependencies(ArchitectureRules.BASE);

  @ArchTest
  static final ArchRule rule2CoreIsolation = ArchitectureRules.rule2CoreIsolation(ArchitectureRules.BASE);

  @ArchTest
  static final ArchRule rule3GeneratedPlugins = ArchitectureRules.rule3GeneratedPlugins(ArchitectureRules.BASE);

  @ArchTest
  static final ArchRule rule4NoSystemOutErr = ArchitectureRules.rule4NoSystemOutErr(ArchitectureRules.BASE);

  @ArchTest
  static final ArchRule rule5NoGetenv = ArchitectureRules.rule5NoGetenv(ArchitectureRules.BASE);

  @ArchTest
  static final ArchRule rule6SpringOnlyInAppAndSurfaces =
      ArchitectureRules.rule6SpringOnlyInAppAndSurfaces(ArchitectureRules.BASE);

  @ArchTest
  static final ArchRule rule7ContractsImmutable = ArchitectureRules.rule7ContractsImmutable(ArchitectureRules.BASE);

  @ArchTest
  static final ArchRule rule8LockdownReleaseOnlyFromAudit =
      ArchitectureRules.rule8LockdownReleaseOnlyFromAudit(ArchitectureRules.BASE);

  @ArchTest
  static final ArchRule rule9AuditInternalsOnlyViaApi =
      ArchitectureRules.rule9AuditInternalsOnlyViaApi(ArchitectureRules.BASE);
}
