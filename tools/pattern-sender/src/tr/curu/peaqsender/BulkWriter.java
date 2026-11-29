package tr.curu.peaqsender;

import java.io.IOException;
import java.util.function.BooleanSupplier;

/** Bounded one-buffer sender. No control requests, resets or retry-from-zero. */
public final class BulkWriter {
    public interface Sink { int write(byte[] data, int offset, int length, int timeout) throws IOException; }
    public static final class Result {
        public final int bytes, calls;
        Result(int bytes, int calls) { this.bytes = bytes; this.calls = calls; }
    }

    public static Result send(byte[] data, Sink sink, BooleanSupplier cancelled) throws IOException {
        return send(data,sink,cancelled,4096);
    }
    public static Result send(byte[] data,Sink sink,BooleanSupplier cancelled,int maxChunk)throws IOException {
        if(maxChunk!=4096 && maxChunk!=16384 && maxChunk!=65536)throw new IOException("Unsupported USB chunk size");
        if (data.length == 0 || data.length > 8 * 1024 * 1024) throw new IOException("Invalid frame size");
        int offset = 0, calls = 0;
        long deadline = System.nanoTime() + 10_000_000_000L;
        while (offset < data.length) {
            if (cancelled.getAsBoolean() || System.nanoTime() >= deadline)
                throw new IOException("Cancelled or time budget reached");
            int requested = Math.min(maxChunk, data.length - offset);
            int returned = sink.write(data, offset, requested, 100);
            calls++;
            if (returned <= 0 || returned > requested)
                throw new IOException("Bulk failed at offset " + offset + ", result=" + returned);
            offset += returned;
        }
        return new Result(offset, calls);
    }
}
