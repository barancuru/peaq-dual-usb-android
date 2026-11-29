package tr.curu.peaqsender;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public final class DualStreamRunnerTest {
    static void require(boolean value) { if (!value) throw new AssertionError(); }
    public static void main(String[] args) throws Exception {
        byte[][] frames = {new byte[]{10,11,12}, new byte[]{20,21,22}};
        CountDownLatch both = new CountDownLatch(2);
        List<Integer> a = new ArrayList<>(), b = new ArrayList<>();
        BulkWriter.Sink[] sinks = new BulkWriter.Sink[2];
        for (int i=0;i<2;i++) {
            final List<Integer> values = i==0 ? a : b;
            sinks[i] = (data,offset,length,timeout)-> {
                if (values.isEmpty()) {
                    both.countDown();
                    try { require(both.await(1,TimeUnit.SECONDS)); }
                    catch (InterruptedException error) { throw new IOException(error); }
                }
                require(timeout==100);
                values.add((int)data[offset]);
                return 1; // Exercise partial writes on both channels.
            };
        }
        DualStreamRunner.Stats[] result = DualStreamRunner.run(frames,sinks[0],sinks[1],4,2,1000,()->false);
        require(a.equals(Arrays.asList(10,11,12,20,21,22,10,11,12,20,21,22)));
        require(b.equals(Arrays.asList(20,21,22,10,11,12,20,21,22,10,11,12)));
        for (DualStreamRunner.Stats stats:result) require(stats.frames==4 && stats.bytes==12 && stats.calls==12);
        AtomicBoolean failed = new AtomicBoolean(false);
        try {
            DualStreamRunner.run(frames,(d,o,n,t)->{failed.set(true);return -1;},
                (d,o,n,t)->n,120,5,1000,()->false);
            throw new AssertionError("Failure accepted");
        } catch (IOException expected) { require(failed.get()); }
        try {
            DualStreamRunner.run(frames,(d,o,n,t)->{throw new AssertionError();},
                (d,o,n,t)->{throw new AssertionError();},2,1,1000,()->true);
            throw new AssertionError("Cancellation accepted");
        } catch (IOException expected) {}
        int[] generated={0,0};
        List<Integer> dynamicA=new ArrayList<>(),dynamicB=new ArrayList<>();
        DualStreamRunner.Stats[] live=DualStreamRunner.run((channel,index,stop)-> {
            generated[channel]++;
            return new byte[]{(byte)(channel*10+index)};
        },(d,o,n,t)->{dynamicA.add((int)d[o]);return n;},
          (d,o,n,t)->{dynamicB.add((int)d[o]);return n;},4,1,1000,()->false);
        require(generated[0]==4 && generated[1]==4);
        require(dynamicA.equals(Arrays.asList(0,1,2,3)) && dynamicB.equals(Arrays.asList(10,11,12,13)));
        require(live[0].frames==4 && live[1].frames==4);
        System.out.println("PASS: concurrent channels, opposite frames, partial offsets, stats, fail-stop and cancellation");
    }
}
