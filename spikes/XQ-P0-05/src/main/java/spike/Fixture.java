package spike;

import java.util.ArrayList;
import java.util.List;

/** Synthetic "recorded" stream: speech-like amplitude-modulated tone, as 20 ms mu-law frames (160 bytes). */
public final class Fixture {
    public static final int FRAME_SAMPLES = 160;

    private Fixture() {}

    public static List<byte[]> tone(int frames) {
        List<byte[]> out = new ArrayList<>();
        for (int f = 0; f < frames; f++) {
            short[] pcm = new short[FRAME_SAMPLES];
            for (int i = 0; i < FRAME_SAMPLES; i++) {
                double t = (f * FRAME_SAMPLES + i) / 8000.0;
                double env = 0.5 + 0.5 * Math.sin(2 * Math.PI * 3 * t); // syllable-rate envelope
                pcm[i] = (short) (12000 * env * Math.sin(2 * Math.PI * (220 + 80 * Math.sin(t)) * t));
            }
            out.add(MuLaw.encode(pcm));
        }
        return out;
    }
}
