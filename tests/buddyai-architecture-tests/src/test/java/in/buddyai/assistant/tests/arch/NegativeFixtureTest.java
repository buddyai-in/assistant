package in.buddyai.assistant.tests.arch;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.EvaluationResult;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

/**
 * Every ADR-001 section 5 rule must reject its negative fixture package (and the violation must be reported),
 * and must accept the matching compliant fixture, so a rule can neither be vacuous nor over-broad.
 */
class NegativeFixtureTest {

  private static final String FIXTURES = "in.buddyai.assistant.tests.arch.fixtures";

  private static EvaluationResult evaluate(Function<String, ArchRule> rule, String fixture) {
    String base = FIXTURES + "." + fixture;
    JavaClasses classes = new ClassFileImporter().importPackages(base);
    assertThat(classes).as("fixture package " + base + " must contain classes").isNotEmpty();
    return rule.apply(base).evaluate(classes);
  }

  private static String details(EvaluationResult r) {
    return String.join("\n", r.getFailureReport().getDetails());
  }

  // ---- rule 1: package dependency rules ----

  @Test
  void rule1RejectsConnectorToCoreCoreMemoryToSecurityAndSurfaceToAudit() {
    EvaluationResult r = evaluate(ArchitectureRules::rule1PackageDependencies, "r1.bad");
    assertThat(r.hasViolation()).isTrue();
    String d = details(r);
    assertThat(d).contains("VoiceConnector").contains("core.memory.MemoryThing");
    assertThat(d).contains("LeakyMemory").contains("core.security.SecurityThing");
    assertThat(d).contains("NtfySurface").contains("core.audit.AuditThing");
  }

  @Test
  void rule1AcceptsCompliantModules() {
    assertThat(evaluate(ArchitectureRules::rule1PackageDependencies, "r1.good").hasViolation()).isFalse();
  }

  @Test
  void rule1RejectsCoreSecurityUsingStorageAndStorageUsingAudit() {
    EvaluationResult r = evaluate(ArchitectureRules::rule1PackageDependencies, "r1.bad");
    String d = details(r);
    // ADR-001 Amendment 4: only audit, memory and app may use core-storage; storage depends on common only.
    assertThat(d).contains("security.StorageUser").contains("core.storage.StorageThing");
    assertThat(d).contains("storage.StorageThing").contains("core.audit.AuditThing");
  }

  // ---- rule 2: core isolation ----

  @Test
  void rule2RejectsAnEdgeClassUsingCore() {
    EvaluationResult r = evaluate(ArchitectureRules::rule2CoreIsolation, "r2.bad");
    assertThat(r.hasViolation()).isTrue();
    assertThat(details(r)).contains("edge.agent.Agent").contains("core.orchestrator.Orchestrator");
  }

  @Test
  void rule2AcceptsCoreAppWiringCore() {
    assertThat(evaluate(ArchitectureRules::rule2CoreIsolation, "r2.good").hasViolation()).isFalse();
  }

  // ---- rule 3: generated plugins ----

  @Test
  void rule3RejectsRuntimeProcessBuilderAndReflection() {
    EvaluationResult r = evaluate(ArchitectureRules::rule3GeneratedPlugins, "r3.bad");
    assertThat(r.hasViolation()).isTrue();
    String d = details(r);
    assertThat(d).contains("ExecEvil").contains("java.lang.Runtime");
    assertThat(d).contains("ProcEvil").contains("java.lang.ProcessBuilder");
    assertThat(d).contains("ReflectEvil").contains("java.lang.reflect.Method");
  }

  @Test
  void rule3AcceptsPluginApiAndPlainJava() {
    assertThat(evaluate(ArchitectureRules::rule3GeneratedPlugins, "r3.good").hasViolation()).isFalse();
  }

  // ---- rule 4: System.out / System.err ----

  @Test
  void rule4RejectsSystemOutAndErrOutsideTheAllowlist() {
    EvaluationResult r = evaluate(ArchitectureRules::rule4NoSystemOutErr, "r4.bad");
    assertThat(r.hasViolation()).isTrue();
    assertThat(details(r)).contains("Loud").contains("System.out").contains("System.err");
  }

  @Test
  void rule4AcceptsTheStdioTransportAndLoggingBootstrap() {
    assertThat(evaluate(ArchitectureRules::rule4NoSystemOutErr, "r4.good").hasViolation()).isFalse();
  }

  // ---- rule 5: System.getenv ----

  @Test
  void rule5RejectsGetenvOutsideConfigAndBrokerBootstrap() {
    EvaluationResult r = evaluate(ArchitectureRules::rule5NoGetenv, "r5.bad");
    assertThat(r.hasViolation()).isTrue();
    assertThat(details(r)).contains("EnvReader").contains("getenv");
    assertThat(r.getFailureReport().getDetails()).hasSize(2); // both overloads are caught
  }

  @Test
  void rule5AcceptsAllowlistedPackages() {
    assertThat(evaluate(ArchitectureRules::rule5NoGetenv, "r5.good").hasViolation()).isFalse();
  }

  // ---- rule 6: Spring ----

  @Test
  void rule6RejectsSpringOutsideCoreAppAndSurfaces() {
    EvaluationResult r = evaluate(ArchitectureRules::rule6SpringOnlyInAppAndSurfaces, "r6.bad");
    assertThat(r.hasViolation()).isTrue();
    assertThat(details(r)).contains("SpringUser").contains("org.springframework");
  }

  @Test
  void rule6AcceptsSpringInCoreAppAndSurfaces() {
    assertThat(evaluate(ArchitectureRules::rule6SpringOnlyInAppAndSurfaces, "r6.good").hasViolation()).isFalse();
  }

  // ---- rule 7: contracts are immutable value types ----

  @Test
  void rule7RejectsMutableClassPublicFieldSetterOpenInterfaceAndPublicStaticMutable() {
    EvaluationResult r = evaluate(ArchitectureRules::rule7ContractsImmutable, "r7.bad");
    assertThat(r.hasViolation()).isTrue();
    String d = details(r);
    assertThat(d).contains("MutableThing"); // class that is neither record nor enum, public field, setter
    assertThat(d).contains("setCount");
    assertThat(d).contains("OpenInterface"); // not sealed, not a port
    assertThat(d).contains("LeakyRecord").contains("counter"); // public static non-final
    assertThat(d).contains("CapabilityCatalog").contains("modifier FINAL"); // the one allowed static holder must be final
    assertThat(d).contains("contracts.model.CapabilityCatalog"); // exemption is by fully qualified name, not simple name
  }

  @Test
  void rule7AcceptsRecordsEnumsSealedInterfacesPortsAndInternalHelpers() {
    EvaluationResult r = evaluate(ArchitectureRules::rule7ContractsImmutable, "r7.good");
    assertThat(details(r)).isEmpty();
    assertThat(r.hasViolation()).isFalse();
  }

  // ---- rule 8: only IntegrityGuard (core.audit) and tests may release the lockdown ----

  @Test
  void rule8RejectsLockdownReleaseOutsideAuditAndTests() {
    EvaluationResult r = evaluate(ArchitectureRules::rule8LockdownReleaseOnlyFromAudit, "r8.bad");
    assertThat(r.hasViolation()).isTrue();
    assertThat(details(r)).contains("Releaser").contains("LockdownSwitch.release");
  }

  @Test
  void rule8AcceptsAuditReleaseAndOtherLockdownCalls() {
    assertThat(evaluate(ArchitectureRules::rule8LockdownReleaseOnlyFromAudit, "r8.good").hasViolation())
        .isFalse();
  }

  // ---- rule 9: audit internals are reachable only through core.audit.api ----

  @Test
  void rule9RejectsAuditInternalsUsedOutsideAuditAndApp() {
    EvaluationResult r = evaluate(ArchitectureRules::rule9AuditInternalsOnlyViaApi, "r9.bad");
    assertThat(r.hasViolation()).isTrue();
    String d = details(r);
    assertThat(d).contains("PeeksAtChain").contains("core.audit.chain.ChainThing");
    assertThat(d).contains("PeeksAtKeys").contains("core.audit.keys.KeyThing");
  }

  @Test
  void rule9AcceptsApiUseAuditInternalsAndCoreAppWiring() {
    assertThat(evaluate(ArchitectureRules::rule9AuditInternalsOnlyViaApi, "r9.good").hasViolation())
        .isFalse();
  }
}
