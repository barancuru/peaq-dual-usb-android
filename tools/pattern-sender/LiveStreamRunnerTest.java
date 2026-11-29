package tr.curu.peaqsender;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;

public final class LiveStreamRunnerTest {
    static void require(boolean value){if(!value)throw new AssertionError();}
    public static void main(String[] args)throws Exception {
        CountDownLatch bothWriting=new CountDownLatch(2),secondEncoding=new CountDownLatch(1);
        List<Integer> a=new ArrayList<>(),b=new ArrayList<>();int[] offsets={0,0};
        BulkWriter.Sink[] sinks=new BulkWriter.Sink[2];
        for(int channel=0;channel<2;channel++) {
            final int id=channel;final List<Integer> seen=id==0?a:b;
            sinks[id]=(data,offset,length,timeout)->{
                require(timeout==100 && offset==offsets[id]);
                if(offset==0) {
                    seen.add((int)data[0]);
                    if(data[0]==1) {
                        bothWriting.countDown();
                        try {require(secondEncoding.await(2,TimeUnit.SECONDS));}
                        catch(InterruptedException error){throw new IOException(error);}
                    }
                }
                int count=Math.min(1000,length);offsets[id]+=count;
                if(offsets[id]==data.length)offsets[id]=0;
                return count;
            };
        }
        LiveStreamRunner.Result result=LiveStreamRunner.run((after,stop)->{
            if(after>=2)return null;
            if(after==1) {
                try {require(bothWriting.await(2,TimeUnit.SECONDS));}
                catch(InterruptedException error){throw new IOException(error);}
                secondEncoding.countDown();
            }
            byte[] data=new byte[5000];data[0]=(byte)(after<0?1:2);
            return new LiveStreamRunner.Packet(data[0],data);
        },sinks[0],sinks[1],60,1,()->false);
        require(a.equals(Arrays.asList(1,2)) && b.equals(Arrays.asList(1,2)));
        require(result.encoded==2);
        for(LiveStreamRunner.Channel stats:result.channels)require(stats.frames==2 && stats.bytes==10000 && stats.calls==10);
        CountDownLatch slowWriters=new CountDownLatch(2),allProduced=new CountDownLatch(1);
        BulkWriter.Sink slow=(data,offset,length,timeout)->{
            if(data[0]==1) {
                slowWriters.countDown();
                try {require(allProduced.await(2,TimeUnit.SECONDS));}
                catch(InterruptedException error){throw new IOException(error);}
            }
            return length;
        };
        LiveStreamRunner.Result dropped=LiveStreamRunner.run((after,stop)->{
            if(after==1) {
                try {require(slowWriters.await(2,TimeUnit.SECONDS));}
                catch(InterruptedException error){throw new IOException(error);}
            }
            if(after>=50){allProduced.countDown();return null;}
            long sequence=after<0?1:after+1;
            return new LiveStreamRunner.Packet(sequence,new byte[]{(byte)sequence});
        },slow,slow,60,1,()->false);
        require(dropped.encoded==50);
        for(LiveStreamRunner.Channel stats:dropped.channels)require(stats.frames==2 && stats.lastSequence==50);
        LiveStreamRunner.Result single=LiveStreamRunner.run((after,stop)->after<0?new LiveStreamRunner.Packet(1,new byte[]{1}):null,
            (d,o,n,t)->n,null,60,1,()->false);
        require(single.channels[0].frames==1 && single.channels[1].frames==0);
        LiveStreamRunner.Result kept=LiveStreamRunner.run((after,stop)->after<0?new LiveStreamRunner.Packet(1,new byte[]{1}):null,
            (d,o,n,t)->n,null,10,1,()->false,true);
        require(kept.channels[0].frames>=5 && kept.channels[0].uniqueFrames==1
            && kept.channels[0].repeatedFrames==kept.channels[0].frames-1);
        try {
            LiveStreamRunner.run((after,stop)->after<0?new LiveStreamRunner.Packet(1,new byte[]{1}):null,
                (d,o,n,t)->-1,(d,o,n,t)->n,60,1,()->false);
            throw new AssertionError("Failure accepted");
        } catch(IOException expected) {}
        try {
            LiveStreamRunner.run((after,stop)->{throw new AssertionError();},
                (d,o,n,t)->{throw new AssertionError();},(d,o,n,t)->{throw new AssertionError();},60,1,()->true);
            throw new AssertionError("Cancellation accepted");
        } catch(IOException expected) {}
        // Endless mode: runs past any fixed bound until cancelled, then returns statistics.
        java.util.concurrent.atomic.AtomicBoolean stopEndless=new java.util.concurrent.atomic.AtomicBoolean();
        long endlessStart=System.nanoTime();
        new Thread(()->{try{Thread.sleep(1500);}catch(InterruptedException ignored){}stopEndless.set(true);}).start();
        LiveStreamRunner.Result endless=LiveStreamRunner.runUntilCancelled((after,stop)->after<0?new LiveStreamRunner.Packet(1,new byte[]{1}):null,
            (d,o,n,t)->n,(d,o,n,t)->n,10,stopEndless::get,true);
        require(System.nanoTime()-endlessStart>=1_400_000_000L);
        for(LiveStreamRunner.Channel stats:endless.channels)require(stats.frames>=10 && stats.uniqueFrames==1);
        // A write aborted mid-frame by a clean stop is not a failure.
        java.util.concurrent.atomic.AtomicBoolean stopMid=new java.util.concurrent.atomic.AtomicBoolean();
        int[] writes={0};
        LiveStreamRunner.Result mid=LiveStreamRunner.runUntilCancelled((after,stop)->after<0?new LiveStreamRunner.Packet(1,new byte[200000]):null,
            (d,o,n,t)->{if(++writes[0]==80)stopMid.set(true);return Math.min(n,4096);},null,10,stopMid::get,true);
        require(mid.channels[0].frames>=1);
        // Graceful stop: the frame in flight is completed, never cut.
        require(mid.channels[0].bytes%200000==0 && mid.channels[0].abortedFrames==0 && writes[0]%49==0);
        // The other channel failing also lets this channel finish its frame.
        long[] peerBytes={0};int[] failWrites={0};
        try {
            LiveStreamRunner.runUntilCancelled((after,stop)->after<0?new LiveStreamRunner.Packet(1,new byte[200000]):null,
                (d,o,n,t)->++failWrites[0]==60?-1:Math.min(n,4096),
                (d,o,n,t)->{int c=Math.min(n,4096);synchronized(peerBytes){peerBytes[0]+=c;}return c;},10,()->false,true);
            throw new AssertionError("Peer failure accepted");
        } catch(IOException expected) {}
        require(peerBytes[0]>0 && peerBytes[0]%200000==0);
        // A writer that cannot finish within the grace period is cut and counted.
        java.util.concurrent.atomic.AtomicBoolean stopSlow=new java.util.concurrent.atomic.AtomicBoolean();
        int[] slowWrites={0};
        long slowStart=System.nanoTime();
        LiveStreamRunner.Result slowStop=LiveStreamRunner.runUntilCancelled((after,stop)->after<0?new LiveStreamRunner.Packet(1,new byte[200000]):null,
            (d,o,n,t)->{
                if(++slowWrites[0]==52)stopSlow.set(true); // Third chunk of the second frame.
                if(slowWrites[0]>=52)try{Thread.sleep(100);}catch(InterruptedException e){throw new IOException(e);}
                return Math.min(n,4096);
            },(d,o,n,t)->n,10,stopSlow::get,true);
        long slowNanos=System.nanoTime()-slowStart;
        require(slowNanos<3_500_000_000L && slowNanos>=1_900_000_000L && slowStop.channels[0].abortedFrames==1);
        // A real USB failure still fails in endless mode.
        try {
            LiveStreamRunner.runUntilCancelled((after,stop)->after<0?new LiveStreamRunner.Packet(1,new byte[]{1}):null,
                (d,o,n,t)->-1,(d,o,n,t)->n,10,()->false,true);
            throw new AssertionError("Endless failure accepted");
        } catch(IOException expected) {}
        try {
            LiveStreamRunner.runUntilCancelled((after,stop)->null,(d,o,n,t)->n,null,0,()->false,true);
            throw new AssertionError("Invalid fps accepted");
        } catch(IOException expected) {}
        System.out.println("PASS: encode/dual USB overlap, ordered partial writes, no repeated frames, fail-stop, cancellation and endless mode");
    }
}
