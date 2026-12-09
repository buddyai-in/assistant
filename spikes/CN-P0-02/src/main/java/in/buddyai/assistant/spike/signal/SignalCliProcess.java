package in.buddyai.assistant.spike.signal;

import in.buddyai.assistant.common.json.BuddyJson;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.TimeUnit;
import tools.jackson.databind.JsonNode;

/** Minimal newline-delimited JSON-RPC 2.0 client over a child process's stdio. stderr is inherited (never stdout). */
public final class SignalCliProcess implements AutoCloseable {
  private final Process process;
  private final BufferedWriter out;
  private final BufferedReader in;

  private SignalCliProcess(Process process) {
    this.process = process;
    this.out = new BufferedWriter(new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8));
    this.in = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8));
  }

  public static SignalCliProcess start(List<String> command) throws IOException {
    return new SignalCliProcess(new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD).start());
  }

  /** Sends one request and returns the response with the same id; interleaved notifications are skipped. */
  public JsonNode call(String method, int id) throws IOException {
    out.write("{\"jsonrpc\":\"2.0\",\"method\":\"" + method + "\",\"id\":" + id + "}\n");
    out.flush();
    String line;
    while ((line = in.readLine()) != null) {
      JsonNode n = BuddyJson.mapper().readTree(line);
      if (n.path("id").asInt(-1) == id) {
        return n;
      }
    }
    throw new IOException("signal-cli closed stdout before answering " + method);
  }

  @Override
  public void close() throws IOException {
    out.close(); // EOF on stdin makes signal-cli exit cleanly
    try {
      if (!process.waitFor(15, TimeUnit.SECONDS)) {
        process.destroyForcibly();
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      process.destroyForcibly();
    }
  }
}
