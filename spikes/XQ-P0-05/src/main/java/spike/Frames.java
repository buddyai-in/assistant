package spike;

import java.util.Base64;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Twilio-style JSON frames. Hand-rolled to keep the spike dependency-free; P6 uses Jackson. */
public final class Frames {
    private static final Pattern EVENT = Pattern.compile("\"event\"\\s*:\\s*\"([a-z]+)\"");
    private static final Pattern SEQ = Pattern.compile("\"sequenceNumber\"\\s*:\\s*\"?(\\d+)\"?");
    private static final Pattern PAYLOAD = Pattern.compile("\"payload\"\\s*:\\s*\"([A-Za-z0-9+/=]*)\"");

    private Frames() {}

    public static String start(String streamSid) {
        return "{\"event\":\"start\",\"streamSid\":\"" + streamSid
                + "\",\"start\":{\"mediaFormat\":{\"encoding\":\"audio/x-mulaw\",\"sampleRate\":8000,\"channels\":1}}}";
    }

    public static String media(String streamSid, long seq, byte[] mulaw) {
        return "{\"event\":\"media\",\"streamSid\":\"" + streamSid + "\",\"sequenceNumber\":\"" + seq
                + "\",\"media\":{\"track\":\"inbound\",\"payload\":\""
                + Base64.getEncoder().encodeToString(mulaw) + "\"}}";
    }

    public static String stop(String streamSid) {
        return "{\"event\":\"stop\",\"streamSid\":\"" + streamSid + "\"}";
    }

    public static String event(String json) {
        Matcher m = EVENT.matcher(json);
        return m.find() ? m.group(1) : "";
    }

    public static long sequence(String json) {
        Matcher m = SEQ.matcher(json);
        return m.find() ? Long.parseLong(m.group(1)) : -1;
    }

    public static byte[] payload(String json) {
        Matcher m = PAYLOAD.matcher(json);
        return m.find() ? Base64.getDecoder().decode(m.group(1)) : new byte[0];
    }
}
