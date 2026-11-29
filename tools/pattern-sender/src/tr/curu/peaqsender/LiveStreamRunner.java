package tr.curu.peaqsender;

import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

/** One encoder and two ordered USB writers, joined before ownership is released. */
public final class LiveStreamRunner {
    public static final class Packet {
        public final long sequence;
        public final byte[] data; // Immutable after publication.
        public Packet(long id,byte[] value){sequence=id;data=value;}
    }
    public interface Producer { Packet next(long after,BooleanSupplier stopped)throws IOException; }
    static final long STOP_GRACE_NANOS=2_000_000_000L;
    /**
     * 0.59 thermal cap with hysteresis: above 42.0 °C new frames drop to 20/s, back to {@code full} below 40.0 °C.
     * {@code tenths} is the battery temperature in 0.1 °C (BatteryManager.EXTRA_TEMPERATURE); unknown (<=0) keeps current.
     */
    static int thermalFps(int tenths,int current,int full) {
        if(tenths<=0)return current;
        if(tenths>420)return Math.min(20,full);
        if(tenths<400)return full;
        return current;
    }
    static final long KEEPALIVE_NANOS=100_000_000L; // unchanged frame repeated 10/s (pre-0.44 behaviour)
    private static final class Published {
        final Packet packet;
        Published(Packet value){packet=value;}
    }
    public static final class Channel {
        public long frames,uniqueFrames,repeatedFrames,bytes,calls,usbNanos,maxUsbNanos,lastSequence=-1;
        /** Frames cut mid-transfer because the stop grace expired (endless mode). */
        public long abortedFrames;
    }
    public static final class Result {
        public long encoded,encodeNanos,maxEncodeNanos,elapsedNanos;
        public final Channel[] channels={new Channel(),new Channel()};
    }
    public static Result run(Producer producer,BulkWriter.Sink first,BulkWriter.Sink second,
            int fps,int seconds,BooleanSupplier cancelled)throws IOException {
        return run(producer,first,second,fps,seconds,cancelled,false);
    }
    public static Result run(Producer producer,BulkWriter.Sink first,BulkWriter.Sink second,
            int fps,int seconds,BooleanSupplier cancelled,boolean keepAlive)throws IOException {
        if(fps<1 || fps>60 || seconds<1 || seconds>900)throw new IOException("Invalid live bounds");
        return execute(producer,first,second,fps,seconds,cancelled,keepAlive);
    }
    /** Streams until {@code cancelled} turns true or a failure occurs; a clean cancel returns the statistics. */
    public static Result runUntilCancelled(Producer producer,BulkWriter.Sink first,BulkWriter.Sink second,
            int fps,BooleanSupplier cancelled,boolean keepAlive)throws IOException {
        if(fps<1 || fps>60)throw new IOException("Invalid live bounds");
        return execute(producer,first,second,fps,-1,cancelled,keepAlive);
    }
    private static Result execute(Producer producer,BulkWriter.Sink first,BulkWriter.Sink second,
            int fps,int seconds,BooleanSupplier cancelled,boolean keepAlive)throws IOException {
        final boolean endless=seconds<0;
        if(cancelled.getAsBoolean())throw new IOException("Live stream cancelled");
        Result result=new Result();
        AtomicReference<Published> latest=new AtomicReference<>();
        AtomicReference<IOException> failure=new AtomicReference<>();
        int channelCount=second==null?1:2;
        CountDownLatch ready=new CountDownLatch(channelCount+1),start=new CountDownLatch(1);
        long[] began=new long[1];
        Thread[] workers=new Thread[channelCount+1];
        workers[0]=new Thread(()->{
            ready.countDown();
            try {
                start.await();
                long end=endless?Long.MAX_VALUE:began[0]+seconds*1_000_000_000L,last=-1;
                BooleanSupplier stop=()->cancelled.getAsBoolean() || failure.get()!=null || System.nanoTime()>=end;
                while(!stop.getAsBoolean()) {
                    long at=System.nanoTime();
                    Packet packet;
                    try {packet=producer.next(last,stop);}
                    catch(IOException error) {
                        if(System.nanoTime()>=end && !cancelled.getAsBoolean() && failure.get()==null)break;
                        if(endless && cancelled.getAsBoolean() && failure.get()==null)break; // Encode interrupted by a clean stop.
                        throw error;
                    }
                    if(packet==null){Thread.sleep(1);continue;}
                    if(stop.getAsBoolean())break;
                    if(packet.sequence<=last || packet.data==null || packet.data.length==0 || packet.data.length>8*1024*1024)
                        throw new IOException("Invalid encoded publication");
                    long duration=System.nanoTime()-at;
                    result.encoded++;result.encodeNanos+=duration;result.maxEncodeNanos=Math.max(result.maxEncodeNanos,duration);
                    last=packet.sequence;
                    latest.set(new Published(packet)); // One latest complete packet; no accumulating queue.
                }
            } catch(InterruptedException error){Thread.currentThread().interrupt();failure.compareAndSet(null,new IOException("Encoder interrupted",error));}
            catch(IOException error){failure.compareAndSet(null,error);}
            catch(RuntimeException error){failure.compareAndSet(null,new IOException("Encoder failed",error));}
        },"peaq-live-encode");
        BulkWriter.Sink[] sinks={first,second};
        for(int channel=0;channel<channelCount;channel++) {
            final int id=channel;
            workers[id+1]=new Thread(()->{
                ready.countDown();
                try {
                    start.await();
                    long end=endless?Long.MAX_VALUE:began[0]+seconds*1_000_000_000L;
                    long hardEnd=endless?Long.MAX_VALUE:end+1_500_000_000L,next=began[0],lastSent=began[0]-KEEPALIVE_NANOS;
                    BooleanSupplier stop=()->cancelled.getAsBoolean() || failure.get()!=null || System.nanoTime()>=hardEnd;
                    // Endless mode: a stop (or the other channel failing) lets the frame in flight finish within
                    // STOP_GRACE_NANOS, so the panel is not left holding a partial frame for the next session.
                    long[] stopSeen={0};
                    BooleanSupplier abort=!endless?stop:()->{
                        if(System.nanoTime()>=hardEnd)return true;
                        if(!cancelled.getAsBoolean() && failure.get()==null)return false;
                        long now=System.nanoTime();
                        if(stopSeen[0]==0)stopSeen[0]=now;
                        return now-stopSeen[0]>=STOP_GRACE_NANOS;
                    };
                    Channel stats=result.channels[id];
                    while(System.nanoTime()<end && !stop.getAsBoolean()) {
                        Published published=latest.get();
                        // New frames go out at up to fps; an unchanged frame is only repeated as a keep-alive
                        // (KEEPALIVE_NANOS), so a higher fps does not multiply idle USB traffic.
                        boolean fresh=published!=null && published.packet.sequence>stats.lastSequence;
                        long now=System.nanoTime();
                        if(published==null || (fresh?now<next:(!keepAlive || now<lastSent+KEEPALIVE_NANOS))) {
                            Thread.sleep(1);continue;
                        }
                        long at=System.nanoTime();
                        BulkWriter.Result sent=BulkWriter.send(published.packet.data,sinks[id],abort,65536);
                        long duration=System.nanoTime()-at;
                        if(published.packet.sequence==stats.lastSequence)stats.repeatedFrames++;else stats.uniqueFrames++;
                        stats.frames++;stats.bytes+=sent.bytes;stats.calls+=sent.calls;stats.usbNanos+=duration;
                        stats.maxUsbNanos=Math.max(stats.maxUsbNanos,duration);stats.lastSequence=published.packet.sequence;
                        next=at+1_000_000_000L/fps; // Slow writes never trigger a catch-up burst.
                        lastSent=at;
                    }
                } catch(InterruptedException error){Thread.currentThread().interrupt();failure.compareAndSet(null,new IOException("USB writer interrupted",error));}
                catch(IOException error){
                    // In endless mode a write aborted by a clean stop is not a failure.
                    if(endless && (cancelled.getAsBoolean() || failure.get()!=null) && error.getMessage()!=null
                            && error.getMessage().startsWith("Cancelled"))result.channels[id].abortedFrames++; // Grace expired mid-frame.
                    if(!(endless && cancelled.getAsBoolean()))failure.compareAndSet(null,error);
                }
                catch(RuntimeException error){failure.compareAndSet(null,new IOException("USB writer failed",error));}
            },"peaq-live-usb-"+id);
        }
        for(Thread worker:workers)worker.start();
        boolean interrupted=false;
        try {ready.await();}
        catch(InterruptedException error){interrupted=true;failure.compareAndSet(null,new IOException("Coordinator interrupted",error));}
        finally {began[0]=System.nanoTime();start.countDown();}
        for(Thread worker:workers)while(worker.isAlive()) {
            try {worker.join();}
            catch(InterruptedException error){interrupted=true;failure.compareAndSet(null,new IOException("Coordinator interrupted",error));}
        }
        result.elapsedNanos=System.nanoTime()-began[0];
        if(interrupted)Thread.currentThread().interrupt();
        if(failure.get()!=null)throw failure.get();
        if(cancelled.getAsBoolean() && !endless)throw new IOException("Live stream cancelled");
        if(result.channels[0].frames==0 || (second!=null && result.channels[1].frames==0))throw new IOException("No completed live frames");
        return result;
    }
}
