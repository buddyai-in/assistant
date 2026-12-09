package spike;

/**
 * decode mu-law -> PCM16 -> stub STT (configurable delay) -> stub TTS (configurable delay) -> encode mu-law.
 * Stages are blocking calls, which is fine on virtual threads. Real engines plug in at {@link #stt}/{@link #tts}.
 */
public final class Pipeline {
    public record Config(long sttDelayMs, long ttsDelayMs) {}

    private final Config cfg;

    public Pipeline(Config cfg) {
        this.cfg = cfg;
    }

    public byte[] process(byte[] mulawIn) throws InterruptedException {
        short[] pcm = MuLaw.decode(mulawIn);
        String text = stt(pcm);
        short[] speech = tts(text, pcm.length);
        return MuLaw.encode(speech);
    }

    /** Plug point: whisper.cpp local process / cloud streaming STT. Stub: sleep, return a token. */
    String stt(short[] pcm) throws InterruptedException {
        Thread.sleep(cfg.sttDelayMs());
        long energy = 0;
        for (short s : pcm) energy += (long) s * s;
        return energy > 0 ? "voiced" : "silence";
    }

    /** Plug point: piper separate process / cloud TTS. Stub: sleep, emit a 440 Hz tone frame. */
    short[] tts(String text, int samples) throws InterruptedException {
        Thread.sleep(cfg.ttsDelayMs());
        short[] out = new short[samples];
        if (text.equals("silence")) return out;
        for (int i = 0; i < samples; i++) out[i] = (short) (8000 * Math.sin(2 * Math.PI * 440 * i / 8000.0));
        return out;
    }
}
