package spike;

import java.util.Arrays;
import java.util.List;

/** Dependency-free self-checking tests (spike is outside the Maven reactor). Exit code 1 on failure. */
public final class Tests {
    static int failures = 0;

    static void check(boolean ok, String name) {
        System.err.println((ok ? "PASS " : "FAIL ") + name);
        if (!ok) failures++;
    }

    public static void main(String[] args) throws Exception {
        // mu-law: known G.711 vectors and round-trip error bound
        check(MuLaw.encode((short) 0) == (byte) 0xFF, "encode(0)==0xFF");
        check(MuLaw.decode((byte) 0xFF) == 0, "decode(0xFF)==0");
        check(MuLaw.encode((short) 32767) == (byte) 0x80, "encode(max)==0x80");
        boolean bounded = true;
        for (int s = -32768; s <= 32767; s += 7) {
            int back = MuLaw.decode(MuLaw.encode((short) s));
            if (Math.abs(back - s) > Math.abs(s) / 16 + 64) bounded = false;
        }
        check(bounded, "mulaw round-trip error bounded");

        // Twilio-style framing
        String json = Frames.media("MZ1", 7, new byte[] {1, 2, 3});
        check("media".equals(Frames.event(json)), "frame event=media");
        check(Frames.sequence(json) == 7, "frame sequence");
        check(Arrays.equals(Frames.payload(json), new byte[] {1, 2, 3}), "frame payload base64");

        // End-to-end replay through a real local WebSocket, small and unpaced
        var cfg = new Pipeline.Config(20, 10);
        List<Long> lat = Harness.run(Fixture.tone(25), cfg, false).serverLatenciesNanos();
        check(lat.size() == 25, "all 25 frames produced pipeline output, got " + lat.size());
        long min = lat.stream().mapToLong(Long::longValue).min().orElse(0);
        check(min >= 30_000_000L, "latency includes stub delays (min ms=" + min / 1_000_000 + ")");
        if (failures > 0) System.exit(1);
        System.err.println("ALL TESTS PASSED");
    }
}
