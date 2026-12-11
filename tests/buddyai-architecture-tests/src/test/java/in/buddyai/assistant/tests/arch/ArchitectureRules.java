package in.buddyai.assistant.tests.arch;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noMethods;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.CompositeArchRule;
import com.tngtech.archunit.lang.conditions.ArchConditions;
import java.util.ArrayList;
import java.util.List;

/**
 * Shared ArchUnit rule base (ADR-001 section 5, rules 1-7). Every rule is a function of the root package so the
 * same rule runs over the real reactor ({@link #BASE}) and over a negative fixture package that mimics the
 * module layout under a different root.
 */
public final class ArchitectureRules {

  /** Base package of every BuddyAI module (ADR-001 section 1). */
  public static final String BASE = "in.buddyai.assistant";

  private static final DescribedPredicate<JavaClass> IS_SEALED =
      new DescribedPredicate<>("be sealed") {
        @Override
        public boolean test(JavaClass input) {
          return input.isSealed();
        }
      };

  private ArchitectureRules() {}

  // ---------------------------------------------------------------------------------------------
  // Module table (ADR-001 section 2/3): package pattern of every module, relative to the base.
  // ---------------------------------------------------------------------------------------------

  /** A reactor module identified by its root package. */
  private enum Mod {
    COMMON("common.."),
    CONTRACTS("contracts.."),
    PLUGIN_API("plugin.api.."),
    SECRET_CLIENT("secret.client.."),
    SECRET_BROKER("secret.broker.."),
    CONNECTOR_SPI("connector.spi.."),
    CONNECTOR_SDK("connector.sdk.."),
    CONNECTOR_TCK("connector.tck.."),
    CORE_STORAGE("core.storage.."),
    CORE_AUDIT("core.audit.."),
    CORE_MEMORY("core.memory.."),
    CORE_SECURITY("core.security.."),
    CORE_LLM("core.llm.."),
    CORE_MCP_HOST("core.mcphost.."),
    CORE_CAPABILITY("core.capability.."),
    CORE_ORCHESTRATOR("core.orchestrator.."),
    CORE_SKILLBUILDER("core.skillbuilder.."),
    CORE_APP("core.app.."),
    SURFACES("surface.."),
    /** connectors/*: everything under connector.. that is not spi, sdk or tck. */
    CONNECTORS("connector.."),
    EDGE("edge.."),
    MESH("mesh.."),
    PLUGIN_TEMPLATE("plugin.template.."),
    PLUGIN_CONTRACT_TESTS("plugin.contracttests.."),
    GENERATED_PLUGINS("plugin.generated.."),
    TESTS("tests..");

    final String suffix;

    Mod(String suffix) {
      this.suffix = suffix;
    }

    DescribedPredicate<JavaClass> in(String base) {
      DescribedPredicate<JavaClass> inPackage = JavaClass.Predicates.resideInAnyPackage(base + "." + suffix);
      if (this == CONNECTORS) {
        return inPackage
            .and(DescribedPredicate.not(CONNECTOR_SPI.in(base)))
            .and(DescribedPredicate.not(CONNECTOR_SDK.in(base)))
            .and(DescribedPredicate.not(CONNECTOR_TCK.in(base)))
            .as("modules " + base + ".connector.<name>..");
      }
      return inPackage;
    }
  }

  private static DescribedPredicate<JavaClass> anyOf(String base, List<Mod> mods) {
    DescribedPredicate<JavaClass> p = DescribedPredicate.alwaysFalse();
    for (Mod m : mods) {
      p = p.or(m.in(base));
    }
    return p;
  }

  /** ADR-001 section 3: module -> internal modules it may depend on (itself is always allowed). */
  private static List<Object[]> allowedDependencies() {
    Mod[] none = {};
    List<Object[]> rows = new ArrayList<>();
    rows.add(row(Mod.COMMON, none));
    rows.add(row(Mod.CONTRACTS, Mod.COMMON));
    rows.add(row(Mod.PLUGIN_API, none));
    rows.add(row(Mod.SECRET_CLIENT, Mod.COMMON, Mod.CONTRACTS));
    rows.add(row(Mod.SECRET_BROKER, Mod.COMMON, Mod.CONTRACTS, Mod.SECRET_CLIENT));
    rows.add(row(Mod.CONNECTOR_SPI, Mod.COMMON, Mod.CONTRACTS));
    rows.add(row(Mod.CONNECTOR_SDK, Mod.COMMON, Mod.CONTRACTS, Mod.CONNECTOR_SPI, Mod.SECRET_CLIENT));
    rows.add(row(Mod.CONNECTOR_TCK, Mod.COMMON, Mod.CONTRACTS, Mod.CONNECTOR_SPI, Mod.CONNECTOR_SDK));
    rows.add(row(Mod.CORE_STORAGE, Mod.COMMON));
    rows.add(row(Mod.CORE_AUDIT, Mod.COMMON, Mod.CONTRACTS, Mod.CORE_STORAGE));
    rows.add(row(Mod.CORE_MEMORY, Mod.COMMON, Mod.CONTRACTS, Mod.CORE_STORAGE, Mod.CORE_AUDIT));
    rows.add(row(Mod.CORE_SECURITY, Mod.COMMON, Mod.CONTRACTS, Mod.CORE_AUDIT, Mod.CORE_MEMORY));
    rows.add(row(Mod.CORE_LLM, Mod.COMMON, Mod.CONTRACTS, Mod.CORE_SECURITY));
    rows.add(row(Mod.CORE_MCP_HOST, Mod.COMMON, Mod.CONTRACTS, Mod.CORE_SECURITY, Mod.SECRET_CLIENT));
    rows.add(
        row(
            Mod.CORE_CAPABILITY,
            Mod.COMMON,
            Mod.CONTRACTS,
            Mod.CONNECTOR_SPI,
            Mod.CORE_SECURITY,
            Mod.CORE_MCP_HOST));
    rows.add(
        row(
            Mod.CORE_ORCHESTRATOR,
            Mod.COMMON,
            Mod.CONTRACTS,
            Mod.CORE_AUDIT,
            Mod.CORE_MEMORY,
            Mod.CORE_SECURITY,
            Mod.CORE_LLM,
            Mod.CORE_MCP_HOST,
            Mod.CORE_CAPABILITY));
    rows.add(
        row(
            Mod.CORE_SKILLBUILDER,
            Mod.COMMON,
            Mod.CONTRACTS,
            Mod.PLUGIN_API,
            Mod.CORE_AUDIT,
            Mod.CORE_SECURITY));
    rows.add(
        row(
            Mod.CORE_APP,
            Mod.COMMON,
            Mod.CONTRACTS,
            Mod.SECRET_CLIENT,
            Mod.SURFACES,
            Mod.CORE_STORAGE,
            Mod.CORE_AUDIT,
            Mod.CORE_MEMORY,
            Mod.CORE_SECURITY,
            Mod.CORE_LLM,
            Mod.CORE_MCP_HOST,
            Mod.CORE_CAPABILITY,
            Mod.CORE_ORCHESTRATOR,
            Mod.CORE_SKILLBUILDER));
    rows.add(row(Mod.SURFACES, Mod.COMMON, Mod.CONTRACTS));
    Mod[] sdkConsumers = {Mod.COMMON, Mod.CONTRACTS, Mod.CONNECTOR_SPI, Mod.CONNECTOR_SDK, Mod.SECRET_CLIENT};
    rows.add(row(Mod.CONNECTORS, sdkConsumers));
    rows.add(row(Mod.EDGE, sdkConsumers));
    rows.add(row(Mod.MESH, sdkConsumers));
    rows.add(row(Mod.PLUGIN_TEMPLATE, Mod.PLUGIN_API));
    rows.add(row(Mod.PLUGIN_CONTRACT_TESTS, Mod.PLUGIN_API, Mod.CONNECTOR_TCK));
    return rows;
  }

  private static Object[] row(Mod module, Mod... allowed) {
    return new Object[] {module, allowed};
  }

  // ---------------------------------------------------------------------------------------------
  // Rule 1: package dependency rules mirroring ADR-001 table 3.
  // ---------------------------------------------------------------------------------------------

  public static ArchRule rule1PackageDependencies(String base) {
    List<ArchRule> rules = new ArrayList<>();
    for (Object[] r : allowedDependencies()) {
      Mod module = (Mod) r[0];
      Mod[] allowed = (Mod[]) r[1];
      List<Mod> forbidden = new ArrayList<>(List.of(Mod.values()));
      forbidden.remove(module);
      for (Mod a : allowed) {
        forbidden.remove(a);
      }
      // generated plugins are policed by rule 3; tests may be depended on by nobody.
      rules.add(
          noClasses()
              .that(module.in(base))
              .should()
              .dependOnClassesThat(anyOf(base, forbidden))
              .because("ADR-001 section 3: " + module.name() + " may only depend on " + List.of(allowed))
              .allowEmptyShould(true));
    }
    CompositeArchRule all = CompositeArchRule.of(rules.get(0));
    for (ArchRule r : rules.subList(1, rules.size())) {
      all = all.and(r);
    }
    return all;
  }

  // ---------------------------------------------------------------------------------------------
  // Rule 2: only core.. (incl. core-app wiring) and tests may touch core..
  // ---------------------------------------------------------------------------------------------

  public static ArchRule rule2CoreIsolation(String base) {
    return noClasses()
        .that()
        .resideOutsideOfPackages(base + ".core..", base + ".tests..")
        .should()
        .dependOnClassesThat()
        .resideInAPackage(base + ".core..")
        .because("ADR-001 section 5 rule 2: core/* is unreachable from connectors, edge, surfaces and plugins")
        .allowEmptyShould(true);
  }

  // ---------------------------------------------------------------------------------------------
  // Rule 3: generated plugins see plugin.api and a restricted java.. only.
  // ---------------------------------------------------------------------------------------------

  public static ArchRule rule3GeneratedPlugins(String base) {
    DescribedPredicate<JavaClass> allowed =
        JavaClass.Predicates.resideInAnyPackage(base + ".plugin.generated..", base + ".plugin.api..", "java..")
            .and(DescribedPredicate.not(JavaClass.Predicates.resideInAnyPackage("java.lang.reflect..", "java.lang.invoke..")))
            .and(DescribedPredicate.not(JavaClass.Predicates.belongToAnyOf(ProcessBuilder.class, Runtime.class)))
            .as("plugin.api, own package, or java.. except reflect/invoke/ProcessBuilder/Runtime");
    return classes()
        .that()
        .resideInAPackage(base + ".plugin.generated..")
        .should()
        .onlyAccessClassesThat(allowed)
        .because("ADR-001 section 5 rule 3 (allowlist owned by dev-skillbuilder, reviewed in P7)")
        .allowEmptyShould(true);
  }

  // ---------------------------------------------------------------------------------------------
  // Rule 4: System.out / System.err.
  // ---------------------------------------------------------------------------------------------

  /** Allowlist (assumption, see report): the STDIO JSON-RPC transport owns stdout. */
  public static final String STDOUT_ALLOWED = "connector.sdk.stdio..";

  /** Allowlist (assumption, see report): the logging bootstrap owns stderr. */
  public static final String STDERR_ALLOWED = "common.logging.bootstrap..";

  public static ArchRule rule4NoSystemOutErr(String base) {
    ArchRule out =
        noClasses()
            .that()
            .resideOutsideOfPackages(base + "." + STDOUT_ALLOWED, base + ".tests..")
            .should(ArchConditions.accessField(System.class, "out"))
            .because("CLAUDE.md rule 4: stdout carries JSON-RPC frames only; System.out only in the STDIO transport")
            .allowEmptyShould(true);
    ArchRule err =
        noClasses()
            .that()
            .resideOutsideOfPackages(base + "." + STDERR_ALLOWED, base + ".tests..")
            .should(ArchConditions.accessField(System.class, "err"))
            .because("ADR-001 section 5 rule 4: System.err only in the logging bootstrap")
            .allowEmptyShould(true);
    return CompositeArchRule.of(out).and(err);
  }

  // ---------------------------------------------------------------------------------------------
  // Rule 5: System.getenv.
  // ---------------------------------------------------------------------------------------------

  public static ArchRule rule5NoGetenv(String base) {
    ArchCondition<JavaClass> callsGetenv =
        ArchConditions.callMethodWhere(
            com.tngtech.archunit.core.domain.JavaCall.Predicates.target(
                    com.tngtech.archunit.core.domain.properties.HasName.Predicates.name("getenv"))
                .and(
                    com.tngtech.archunit.core.domain.JavaCall.Predicates.target(
                        com.tngtech.archunit.core.domain.properties.HasOwner.Predicates.With.owner(
                            JavaClass.Predicates.equivalentTo(System.class)))));
    return noClasses()
        .that()
        .resideOutsideOfPackages(
            base + ".core.app.config..", base + ".secret.broker.bootstrap..", base + ".tests..")
        .should(callsGetenv)
        .because("CLAUDE.md rule 5: secrets never come from the environment; only non-secret BUDDYAI_* config")
        .allowEmptyShould(true);
  }

  // ---------------------------------------------------------------------------------------------
  // Rule 6: Spring only in core-app and surfaces.
  // ---------------------------------------------------------------------------------------------

  public static ArchRule rule6SpringOnlyInAppAndSurfaces(String base) {
    return noClasses()
        .that()
        .resideOutsideOfPackages(base + ".core.app..", base + ".surface..", base + ".tests..")
        .should()
        .dependOnClassesThat()
        .resideInAPackage("org.springframework..")
        .because("ADR-001 section 4/5 rule 6: Spring Boot only in core-app and surfaces")
        .allowEmptyShould(true);
  }

  // ---------------------------------------------------------------------------------------------
  // Rule 7: contracts are immutable value types.
  // ---------------------------------------------------------------------------------------------

  /** contracts-spec section 4: the one public static holder in contracts (not a record or enum), relative to base. */
  static final String STATIC_CATALOG = "contracts.capability.CapabilityCatalog";

  public static ArchRule rule7ContractsImmutable(String base) {
    String contracts = base + ".contracts..";
    String internal = base + ".contracts.internal..";
    String ports = base + ".contracts.port..";
    String catalog = base + "." + STATIC_CATALOG;

    ArchRule publicTypes =
        classes()
            .that()
            .resideInAPackage(contracts)
            .and()
            .resideOutsideOfPackage(internal)
            .and()
            .arePublic()
            .and()
            .areNotInterfaces()
            .and()
            .doNotHaveFullyQualifiedName(catalog)
            .should()
            .beRecords()
            .orShould()
            .beEnums()
            .because("contracts types are final records or enums")
            .allowEmptyShould(true);
    ArchRule catalogFinal =
        classes()
            .that()
            .haveFullyQualifiedName(catalog)
            .should()
            .haveModifier(com.tngtech.archunit.core.domain.JavaModifier.FINAL)
            .because("the spec-defined static catalog is the only non-record, non-enum public class and must be final")
            .allowEmptyShould(true);
    ArchRule interfaces =
        classes()
            .that()
            .resideInAPackage(contracts)
            .and()
            .resideOutsideOfPackages(internal, ports)
            .and()
            .areInterfaces()
            .and()
            .areNotAnnotations()
            .and()
            .arePublic()
            .should(ArchCondition.from(IS_SEALED))
            .because("contracts interfaces are sealed (ports excepted: they are implemented by core and surfaces)")
            .allowEmptyShould(true);
    ArchRule instanceFields =
        fields()
            .that()
            .areDeclaredInClassesThat()
            .resideInAPackage(contracts)
            .and()
            .areNotStatic()
            .should()
            .bePrivate()
            .andShould()
            .beFinal()
            .because("no mutable or public instance state in contracts")
            .allowEmptyShould(true);
    ArchRule staticFields =
        fields()
            .that()
            .areDeclaredInClassesThat()
            .resideInAPackage(contracts)
            .and()
            .areStatic()
            .and()
            .arePublic()
            .should()
            .beFinal()
            .because("no public mutable static state in contracts")
            .allowEmptyShould(true);
    ArchRule noSetters =
        noMethods()
            .that()
            .areDeclaredInClassesThat()
            .resideInAPackage(contracts)
            .should()
            .haveNameMatching("set[A-Z].*")
            .because("no setters in contracts")
            .allowEmptyShould(true);
    return CompositeArchRule.of(publicTypes).and(catalogFinal).and(interfaces).and(instanceFields).and(staticFields).and(noSetters);
  }

  /**
   * ADR-007 section 5: only the IntegrityGuard (core.audit) may clear the lockdown, and only after a
   * TRUSTED_USER acknowledgement. Tests may call it to set up scenarios.
   */
  public static ArchRule rule8LockdownReleaseOnlyFromAudit(String base) {
    ArchCondition<JavaClass> callsRelease =
        ArchConditions.callMethodWhere(
            com.tngtech.archunit.core.domain.JavaCall.Predicates.target(
                    com.tngtech.archunit.core.domain.properties.HasName.Predicates.name("release"))
                .and(
                    com.tngtech.archunit.core.domain.JavaCall.Predicates.target(
                        com.tngtech.archunit.core.domain.properties.HasOwner.Predicates.With.owner(
                            com.tngtech.archunit.core.domain.properties.HasName.Predicates.name(
                                base + ".core.storage.LockdownSwitch")))));
    return noClasses()
        .that()
        .resideOutsideOfPackages(base + ".core.audit..", base + ".tests..")
        .should(callsRelease)
        .because("ADR-007 section 5: only the IntegrityGuard may release the storage lockdown")
        .allowEmptyShould(true);
  }

  /**
   * CP-P1-30 / ADR-007 section 3: the exported surface of core-audit is {@code core.audit.api}. Any other
   * class, in a core module or outside core, may reach only that package. core-app wires the
   * implementation (chain, keys, anchors, spi) and tests exercise it; core-audit itself is exempt.
   */
  public static ArchRule rule9AuditInternalsOnlyViaApi(String base) {
    return noClasses()
        .that()
        .resideOutsideOfPackages(base + ".core.audit..", base + ".core.app..", base + ".tests..")
        .should()
        .dependOnClassesThat(
            JavaClass.Predicates.resideInAPackage(base + ".core.audit..")
                .and(DescribedPredicate.not(JavaClass.Predicates.resideInAPackage(base + ".core.audit.api.."))))
        .because("ADR-007 section 3: only core.audit.api is exported; chain, keys, crypto, anchor, spi and db are internal")
        .allowEmptyShould(true);
  }
}
