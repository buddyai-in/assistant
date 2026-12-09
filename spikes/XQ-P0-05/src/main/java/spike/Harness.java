package spike;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.util.*;
import java.util.concurrent.*;

/** Replays a fixture through a local WebSocket server and measures latency. */
public final class Harness {
    public record Result(List<Long> serverLatenciesNanos, List<Long> clientRttNanos) {}

    public static Result run(List<byte[]> frames, Pipeline.Config cfg, boolean paced) throws Exception {
        try (var server = new WsServer(new Pipeline(cfg))) {
            Map<Long, Long> sentAt = new ConcurrentHashMap<>();
            List<Long> rtt = new CopyOnWriteArrayList<>();
            CountDownLatch done = new CountDownLatch(1);
            var buf = new StringBuilder();
            var listener = new WebSocket.Listener() {
                @Override
                public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
                    buf.append(data);
                    if (last) {
                        String m = buf.toString();
                        buf.setLength(0);
                        long now = System.nanoTime();
                        switch (Frames.event(m)) {
                            case "media" -> {
                                Long t0 = sentAt.get(Frames.sequence(m));
                                if (t0 != null) rtt.add(now - t0);
                            }
                            case "stop" -> done.countDown();
                            default -> { }
                        }
                    }
                    ws.request(1);
                    return null;
                }
            };
            WebSocket ws = HttpClient.newHttpClient().newWebSocketBuilder()
                    .buildAsync(URI.create("ws://127.0.0.1:" + server.port() + "/voice/stream"), listener)
                    .get(5, TimeUnit.SECONDS);
            ws.sendText(Frames.start("MZ-in"), true).get();
            long base = System.nanoTime();
            for (int i = 0; i < frames.size(); i++) {
                if (paced) { // absolute schedule: 20 ms cadence without drift
                    long wait = base + i * 20_000_000L - System.nanoTime();
                    if (wait > 0) Thread.sleep(wait / 1_000_000, (int) (wait % 1_000_000));
                }
                sentAt.put((long) i, System.nanoTime());
                ws.sendText(Frames.media("MZ-in", i, frames.get(i)), true).get();
            }
            ws.sendText(Frames.stop("MZ-in"), true).get();
            if (!done.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("no stop echo");
            ws.sendClose(WebSocket.NORMAL_CLOSURE, "").get(2, TimeUnit.SECONDS);
            return new Result(new ArrayList<>(server.latenciesNanos), rtt);
        }
    }

    static double pct(List<Long> nanos, double q) {
        var s = nanos.stream().sorted().toList();
        return s.get((int) Math.min(s.size() - 1, Math.ceil(q * s.size()) - 1)) / 1e6;
    }

    static String stats(String label, List<Long> n) {
        return String.format("%s: n=%d p50=%.2f ms p95=%.2f ms p99=%.2f ms max=%.2f ms",
                label, n.size(), pct(n, 0.50), pct(n, 0.95), pct(n, 0.99), pct(n, 1.0));
    }

    public static void main(String[] args) throws Exception {
        int frames = args.length > 0 ? Integer.parseInt(args[0]) : 500;
        long stt = args.length > 1 ? Long.parseLong(args[1]) : 150;
        long tts = args.length > 2 ? Long.parseLong(args[2]) : 100;
        var r = run(Fixture.tone(frames), new Pipeline.Config(stt, tts), true);
        System.out.printf("frames=%d (20 ms, paced real time) stubSTT=%d ms stubTTS=%d ms%n", frames, stt, tts);
        System.out.println(stats("server frame-in -> pipeline-out", r.serverLatenciesNanos()));
        System.out.println(stats("client send -> response received", r.clientRttNanos()));
        System.out.printf("overhead above stub delays (server p50/p95): %.2f / %.2f ms%n",
                pct(r.serverLatenciesNanos(), 0.5) - stt - tts, pct(r.serverLatenciesNanos(), 0.95) - stt - tts);
    }
}
