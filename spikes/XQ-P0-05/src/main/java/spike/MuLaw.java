package spike;

/** G.711 mu-law codec (8 kHz, 8-bit companded <-> PCM16). */
public final class MuLaw {
    private static final int BIAS = 0x84;
    private static final int CLIP = 32635;

    private MuLaw() {}

    public static byte encode(short pcm) {
        int s = pcm;
        int sign = (s >> 8) & 0x80;
        if (sign != 0) s = -s;
        if (s > CLIP) s = CLIP;
        s += BIAS;
        int exp = 7;
        for (int mask = 0x4000; (s & mask) == 0 && exp > 0; exp--, mask >>= 1) { }
        int mant = (s >> (exp + 3)) & 0x0F;
        return (byte) ~(sign | (exp << 4) | mant);
    }

    public static short decode(byte u) {
        int v = ~u & 0xFF;
        int sign = v & 0x80;
        int exp = (v >> 4) & 0x07;
        int mant = v & 0x0F;
        int s = (((mant << 3) + BIAS) << exp) - BIAS;
        return (short) (sign != 0 ? -s : s);
    }

    public static short[] decode(byte[] u) {
        short[] out = new short[u.length];
        for (int i = 0; i < u.length; i++) out[i] = decode(u[i]);
        return out;
    }

    public static byte[] encode(short[] pcm) {
        byte[] out = new byte[pcm.length];
        for (int i = 0; i < pcm.length; i++) out[i] = encode(pcm[i]);
        return out;
    }
}
