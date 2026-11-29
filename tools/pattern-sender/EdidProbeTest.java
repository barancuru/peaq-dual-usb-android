package tr.curu.peaqsender;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;

public final class EdidProbeTest {
    static void check(boolean value) { if (!value) throw new AssertionError(); }
    static byte[] edid() {
        byte[] data = new byte[128];
        for (int i=1; i<=6; i++) data[i]=(byte)255;
        data[54]=1;
        data[56]=(byte)128; data[58]=(byte)0x70;
        data[59]=56; data[61]=0x40;
        checksum(data);
        return data;
    }
    static void checksum(byte[] data) {
        data[127]=0;
        int sum=0;
        for(byte b:data)sum+=b&255;
        data[127]=(byte)-sum;
    }
    static void bad(byte[] data) throws Exception {
        try { EdidProbe.parse(data,128); } catch(IOException expected) { return; }
        throw new AssertionError("invalid EDID accepted");
    }
    public static void main(String[] args) throws Exception {
        byte[] data=edid();
        AtomicInteger calls=new AtomicInteger();
        EdidProbe.Report report=EdidProbe.read((type,request,value,index,buffer,length,timeout)->{
            check(type==0xc1 && request==0x41 && index==0 && timeout==100);
            int call=calls.getAndIncrement();
            if(call==0){check(value==0&&length==2);buffer[0]=(byte)128;return 2;}
            check(call==1&&value==1&&length==128);
            System.arraycopy(data,0,buffer,0,128);return 128;
        },0);
        check(calls.get()==2&&report.width==1920&&report.height==1080&&report.fullHdDetailedTiming);
        byte[] corrupt=data.clone();corrupt[20]++;bad(corrupt);
        corrupt=data.clone();corrupt[0]=1;checksum(corrupt);bad(corrupt);
        bad(new byte[127]);
        corrupt=data.clone();corrupt[54]=0;checksum(corrupt);bad(corrupt);
        try { EdidProbe.read((t,r,v,i,b,l,m)->1,0);throw new AssertionError(); }
        catch(IOException expected) { }
        System.out.println("PASS: IN-only setup, size/read completeness, mode fields, checksum and malformed data");
    }
}
