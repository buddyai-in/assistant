package in.buddyai.assistant.tests.arch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClass;

import in.buddyai.assistant.tests.arch.fixtures.engine.EngineProbeRules;
import org.junit.jupiter.api.Test;
import org.junit.platform.launcher.LauncherDiscoveryRequest;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;
import org.junit.platform.launcher.listeners.TestExecutionSummary;

/**
 * ADR-001 Amendment 1: prove that archunit-junit5 1.5.1 discovers and executes rules on JUnit Platform 6 and that
 * a rule which must fail does fail (instead of "0 tests run"). The probe class is run through the Launcher so
 * its deliberately failing rule does not fail the build.
 */
class EngineOnJUnit6Test {

  @Test
  void archUnitEngineDiscoversAndExecutesRulesAndReportsAFailingRule() {
    LauncherDiscoveryRequest request =
        LauncherDiscoveryRequestBuilder.request().selectors(selectClass(EngineProbeRules.class)).build();
    SummaryGeneratingListener listener = new SummaryGeneratingListener();

    LauncherFactory.create().execute(request, listener);

    TestExecutionSummary summary = listener.getSummary();
    assertThat(summary.getTestsFoundCount()).as("rules discovered by the ArchUnit engine").isEqualTo(2);
    assertThat(summary.getTestsStartedCount()).as("rules executed").isEqualTo(2);
    assertThat(summary.getTestsSucceededCount()).as("the compliant rule passes").isEqualTo(1);
    assertThat(summary.getTestsFailedCount()).as("the rule that must fail does fail").isEqualTo(1);
    assertThat(summary.getFailures().get(0).getException().getMessage())
        .contains("edge.agent.Agent")
        .contains("core.orchestrator.Orchestrator");
  }

  @Test
  void theEngineRunningOnThePlatformIsVersion6() {
    String platformVersion =
        org.junit.platform.launcher.core.LauncherFactory.class.getPackage().getImplementationVersion();
    assertThat(platformVersion).as("junit-platform-launcher version").startsWith("6.");
  }
}
