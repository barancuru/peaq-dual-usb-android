package tr.curu.peaqsender;

import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

/** Two independent ordered writers, with a common start and fail-stop budget. */
public final class DualStreamRunner {
    public interface FrameProvider { byte[] frame(int channel,int index,BooleanSupplier cancelled) throws IOException; }
    public static final class Stats {
        public int frames, calls;
        public long bytes, maxFrameNanos, maxEncodeNanos, totalEncodeNanos, totalTransferNanos, maxTransferNanos;
    }
    public static Stats[] run(byte[][] frames, BulkWriter.Sink first, BulkWriter.Sink second,
            int count, long periodMillis, long budgetMillis, BooleanSupplier cancelled) throws IOException {
        if(frames.length!=2) throw new IOException("Expected two cached frames");
        return run((channel,index,stop)->frames[(index+channel)%2],first,second,count,periodMillis,budgetMillis,cancelled);
    }
    public static Stats[] run(FrameProvider provider, BulkWriter.Sink first, BulkWriter.Sink second,
            int count,long periodMillis,long budgetMillis,BooleanSupplier cancelled) throws IOException {
        if (count < 1 || count > 120 || periodMillis < 1
                || budgetMillis < count * periodMillis || budgetMillis > 60000)
            throw new IOException("Invalid dual-stream bounds");
        Stats[] stats = {new Stats(), new Stats()};
        AtomicReference<IOException> failure = new AtomicReference<>();
        CountDownLatch ready = new CountDownLatch(2), start = new CountDownLatch(1);
        long[] started = new long[1];
        long[] lastStart = new long[2];
        BulkWriter.Sink[] sinks = {first, second};
        Thread[] workers = new Thread[2];
        for (int channel = 0; channel < 2; channel++) {
            final int id = channel;
            workers[id] = new Thread(() -> {
                ready.countDown();
                try {
                    start.await();
                    long deadline = started[0] + budgetMillis * 1_000_000L;
                    BooleanSupplier stop = () -> cancelled.getAsBoolean() || failure.get() != null
                        || System.nanoTime() >= deadline;
                    for (int index = 0; index < count; index++) {
                        long target = started[0] + index * periodMillis * 1_000_000L;
                        // Pace from actual send start: a slow frame never causes a burst of catch-up writes.
                        if (index > 0) target = Math.max(target, lastStart[id] + periodMillis * 1_000_000L);
                        while (System.nanoTime() < target) {
                            if (stop.getAsBoolean()) throw new IOException("Dual stream stopped");
                            Thread.sleep(1, 0);
                        }
                        if (stop.getAsBoolean()) throw new IOException("Dual stream stopped");
                        long frameStart = System.nanoTime();
                        lastStart[id] = frameStart;
                        byte[] data=provider.frame(id,index,stop);
                        long encoded=System.nanoTime();
                        stats[id].maxEncodeNanos=Math.max(stats[id].maxEncodeNanos,encoded-frameStart);
                        stats[id].totalEncodeNanos+=encoded-frameStart;
                        BulkWriter.Result result = BulkWriter.send(data, sinks[id], stop);
                        long transferNanos=System.nanoTime()-encoded;
                        stats[id].totalTransferNanos+=transferNanos;
                        stats[id].maxTransferNanos=Math.max(stats[id].maxTransferNanos,transferNanos);
                        stats[id].frames++;
                        stats[id].calls += result.calls;
                        stats[id].bytes += result.bytes;
                        stats[id].maxFrameNanos = Math.max(stats[id].maxFrameNanos, System.nanoTime() - frameStart);
                    }
                } catch (IOException error) {
                    failure.compareAndSet(null, error);
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                    failure.compareAndSet(null, new IOException("Worker interrupted", error));
                } catch (RuntimeException error) {
                    failure.compareAndSet(null, new IOException("Worker failed", error));
                }
            }, "peaq-stream-" + id);
            workers[id].start();
        }
        boolean interrupted = false;
        try {
            ready.await();
        } catch (InterruptedException error) {
            interrupted = true;
            failure.compareAndSet(null, new IOException("Coordinator interrupted", error));
        } finally {
            started[0] = System.nanoTime();
            start.countDown();
        }
        for (Thread worker : workers) {
            while (worker.isAlive()) {
                try { worker.join(); }
                catch (InterruptedException error) {
                    interrupted = true;
                    failure.compareAndSet(null, new IOException("Coordinator interrupted", error));
                }
            }
        }
        if (interrupted) Thread.currentThread().interrupt();
        if (failure.get() != null) throw failure.get();
        return stats;
    }
}
