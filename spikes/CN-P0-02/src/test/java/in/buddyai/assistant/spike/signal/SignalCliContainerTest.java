package in.buddyai.assistant.spike.signal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import in.buddyai.assistant.common.json.BuddyJson;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Talks to signal-cli (separate process, GPLv3 isolated) over stdio JSON-RPC. No account, no network. */
class SignalCliContainerTest {
  /** Official image built by the signal-cli project, pinned by digest (see docs/spikes/CN-P0-02.md). */
  static final String IMAGE =
      "ghcr.io/asamk/signal-cli@sha256:5b5aee2ff2a7b94e7aad36465f16ebc621e76a98fafc7c35728e12a67acbc658";

  private static boolean dockerAvailable() {
    try {
      Process p = new ProcessBuilder("docker", "image", "inspect", IMAGE).redirectErrorStream(true).start();
      p.getInputStream().readAllBytes();
      return p.waitFor() == 0;
    } catch (Exception e) {
      return false;
    }
  }

  @Test
  void versionAndListAccountsAnswerOverJsonRpcWithEmptyConfigAndNoNetwork() throws Exception {
    assumeTrue(dockerAvailable(), "docker or pinned image not available; run `docker pull " + IMAGE + "`");
    try (var sc = SignalCliProcess.start(List.of("docker", "run", "-i", "--rm", "--network", "none",
        "--platform", "linux/amd64", "--read-only", "--tmpfs", "/var/lib/signal-cli:rw,uid=999,gid=999,mode=0700", "--tmpfs", "/tmp:rw,exec,nosuid",
        "--cap-drop", "ALL", "--security-opt", "no-new-privileges", IMAGE, "jsonRpc"))) {
      JsonNode version = sc.call("version", 1);
      assertThat(version.path("result").path("version").asString()).matches("\\d+\\.\\d+\\.\\d+");
      JsonNode accounts = sc.call("listAccounts", 2);
      assertThat(accounts.path("result").isArray()).isTrue();
      assertThat(accounts.path("result")).isEmpty();
      assertThat(accounts.path("id").asInt()).isEqualTo(2);
      assertThat(BuddyJson.mapper().readTree(sc.call("noSuchMethod", 3).toString()).path("error").path("code").asInt())
          .isEqualTo(-32601);
    }
  }
}
