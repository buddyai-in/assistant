package spike;

import java.io.*;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.*;

/**
 * Minimal RFC 6455 text-frame WebSocket server (the JDK has none). One virtual thread per connection reads
 * frames; one virtual thread per media frame runs the pipeline. Binds loopback only. No TLS or provider
 * signature check here (P6 adds both).
 */
public final class WsServer implements AutoCloseable {
    private final ServerSocket server;
    private final Pipeline pipeline;
    private final ExecutorService vt = Executors.newVirtualThreadPerTaskExecutor();
    /** frame-in (server receive) to pipeline-out (response written), nanoseconds. */
    public final List<Long> latenciesNanos = new CopyOnWriteArrayList<>();

    public WsServer(Pipeline pipeline) throws IOException {
        this.pipeline = pipeline;
        this.server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        vt.submit(this::acceptLoop);
    }

    public int port() {
        return server.getLocalPort();
    }

    private void acceptLoop() {
        try {
            while (!server.isClosed()) {
                Socket s = server.accept();
                s.setTcpNoDelay(true);
                vt.submit(() -> serve(s));
            }
        } catch (IOException ignored) {
        }
    }

    private void serve(Socket s) {
        try (s; var in = new DataInputStream(new BufferedInputStream(s.getInputStream()));
             var out = s.getOutputStream()) {
            handshake(in, out);
            Object writeLock = new Object();
            var inflight = new java.util.ArrayList<Future<?>>();
            while (true) {
                String msg = readText(in);
                if (msg == null) break;
                long tIn = System.nanoTime();
                switch (Frames.event(msg)) {
                    case "media" -> inflight.add(vt.submit(() -> {
                        try {
                            byte[] resp = pipeline.process(Frames.payload(msg));
                            String json = Frames.media("MZ-out", Frames.sequence(msg), resp);
                            synchronized (writeLock) { writeText(out, json); }
                            latenciesNanos.add(System.nanoTime() - tIn);
                        } catch (Exception e) {
                            System.err.println("pipeline error: " + e);
                        }
                    }));
                    case "stop" -> {
                        for (Future<?> f : inflight) f.get();
                        synchronized (writeLock) { writeText(out, Frames.stop("MZ-out")); }
                    }
                    default -> { }
                }
            }
        } catch (Exception e) {
            if (!server.isClosed()) System.err.println("ws connection ended: " + e);
        }
    }

    private static void handshake(DataInputStream in, OutputStream out) throws Exception {
        String key = null, line;
        while (!(line = readLine(in)).isEmpty()) {
            if (line.toLowerCase().startsWith("sec-websocket-key:")) key = line.substring(18).trim();
        }
        if (key == null) throw new IOException("not a websocket upgrade");
        String accept = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1")
                .digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes(StandardCharsets.US_ASCII)));
        out.write(("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                + "Sec-WebSocket-Accept: " + accept + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }

    private static String readLine(DataInputStream in) throws IOException {
        var sb = new StringBuilder();
        int c;
        while ((c = in.read()) != -1 && c != '\n') if (c != '\r') sb.append((char) c);
        if (c == -1) throw new EOFException();
        return sb.toString();
    }

    /** Returns text payload, or null on close frame / EOF. No fragmentation support. */
    private static String readText(DataInputStream in) throws IOException {
        int b0 = in.read();
        if (b0 == -1) return null;
        int opcode = b0 & 0x0F;
        int b1 = in.readUnsignedByte();
        long len = b1 & 0x7F;
        if (len == 126) len = in.readUnsignedShort();
        else if (len == 127) len = in.readLong();
        byte[] mask = new byte[4];
        if ((b1 & 0x80) != 0) in.readFully(mask);
        byte[] data = new byte[(int) len];
        in.readFully(data);
        for (int i = 0; i < data.length; i++) data[i] ^= mask[i & 3];
        if (opcode == 8) return null;
        return opcode == 1 ? new String(data, StandardCharsets.UTF_8) : "";
    }

    private static void writeText(OutputStream out, String text) throws IOException {
        byte[] d = text.getBytes(StandardCharsets.UTF_8);
        var bo = new ByteArrayOutputStream();
        bo.write(0x81);
        if (d.length < 126) bo.write(d.length);
        else if (d.length < 65536) { bo.write(126); bo.write(d.length >> 8); bo.write(d.length & 0xFF); }
        else throw new IOException("frame too large for spike");
        bo.write(d);
        out.write(bo.toByteArray());
        out.flush();
    }

    @Override
    public void close() throws IOException {
        server.close();
        vt.shutdownNow();
    }
}
