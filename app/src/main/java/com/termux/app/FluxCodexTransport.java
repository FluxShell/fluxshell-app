package com.termux.app;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.charset.CodingErrorAction;
import java.util.concurrent.atomic.AtomicBoolean;
final class FluxCodexTransport implements Closeable {
    static final int MAX_FRAME = 8 * 1024 * 1024;
    private final InputStream input;
    private final OutputStream output;
    private final Closeable owner;
    private final AtomicBoolean closed = new AtomicBoolean();
    FluxCodexTransport(InputStream input, OutputStream output, Closeable owner) {
        this.input = new BufferedInputStream(input);
        this.output = output;
        this.owner = owner;
    }
    String readFrame() throws IOException {
        if (closed.get()) throw new IOException("Transport closed");
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        int value;
        while ((value = input.read()) != -1) {
            if (value == 10) {
                byte[] bytes = buffer.toByteArray();
                int length = bytes.length;
                if (length > 0 && bytes[length - 1] == 13) length--;
                if (length == 0) throw new IOException("Empty frame");
                return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes, 0, length)).toString();
            }
            if (buffer.size() >= MAX_FRAME) throw new IOException("Frame too large");
            buffer.write(value);
        }
        if (buffer.size() != 0) throw new EOFException("Incomplete frame");
        return null;
    }
    synchronized void sendFrame(String frame) throws IOException {
        if (closed.get()) throw new IOException("Transport closed");
        if (frame == null || frame.trim().isEmpty() || frame.indexOf(10) >= 0 || frame.indexOf(13) >= 0) throw new IOException("Invalid frame");
        byte[] bytes = frame.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_FRAME) throw new IOException("Frame too large");
        output.write(bytes);
        output.write(10);
        output.flush();
    }
    @Override public void close() throws IOException {
        if (!closed.compareAndSet(false, true)) return;
        try { owner.close(); } finally { try { input.close(); } finally { output.close(); } }
    }
}
