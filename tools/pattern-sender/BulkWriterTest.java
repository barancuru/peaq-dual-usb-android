package tr.curu.peaqsender;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;

public final class BulkWriterTest {
    static void check(boolean value) { if (!value) throw new AssertionError(); }
    static void fails(BulkWriter.Sink sink, boolean cancel) throws Exception {
        try { BulkWriter.send(new byte[9], sink, () -> cancel); }
        catch (IOException expected) { return; }
        throw new AssertionError("failure accepted");
    }
    static void fullSend(int size) throws Exception {
        byte[] frame = new byte[size];
        AtomicInteger seen = new AtomicInteger();
        BulkWriter.Result result = BulkWriter.send(frame, (data, offset, length, timeout) -> {
            check(data == frame && offset == seen.get() && length <= 4096 && timeout == 100);
            seen.addAndGet(length);
            return length;
        }, () -> false);
        check(result.bytes == frame.length && result.calls == (size+4095)/4096);
    }
    public static void main(String[] args) throws Exception {
        fullSend(130689);
        fullSend(129665);
        fullSend(2*1024*1024+17);
        try {BulkWriter.send(new byte[8*1024*1024+1],(d,o,l,t)->{throw new AssertionError();},()->false);throw new AssertionError();}
        catch(IOException expected) {}
        AtomicInteger partial = new AtomicInteger();
        BulkWriter.Result result = BulkWriter.send(new byte[5000], (data, offset, length, timeout) -> {
            check(offset == partial.get());
            int returned = Math.min(1000, length);
            partial.addAndGet(returned);
            return returned;
        }, () -> false);
        check(result.bytes == 5000 && result.calls == 5);
        fails((d,o,l,t) -> -1, false);
        fails((d,o,l,t) -> 0, false);
        fails((d,o,l,t) -> l + 1, false);
        fails((d,o,l,t) -> { throw new AssertionError("cancelled writer called"); }, true);
        byte[] varied=new byte[253569];
        for(int i=0;i<varied.length;i++)varied[i]=(byte)(i*31+(i>>>8));
        for(int chunk:new int[]{16384,65536}) {
            java.io.ByteArrayOutputStream received=new java.io.ByteArrayOutputStream();
            BulkWriter.Result wide=BulkWriter.send(varied,(data,offset,length,timeout)->{
                check(offset==received.size() && length==Math.min(chunk,varied.length-offset) && timeout==100);
                int count=Math.min(length,chunk/2); // Short completion must preserve bytes and progress.
                received.write(data,offset,count);return count;
            },()->false,chunk);
            check(wide.bytes==varied.length && java.util.Arrays.equals(varied,received.toByteArray()));
        }
        try {BulkWriter.send(varied,(d,o,l,t)->{throw new AssertionError();},()->false,4097);throw new AssertionError();}
        catch(IOException expected){}
        System.out.println("PASS: exact offsets/chunks, partial continuation, failure and cancellation");
    }
}
