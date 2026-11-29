package tr.curu.peaqsender;

import java.io.*;
import java.util.*;

public final class FrameDeltaTest {
    static void put(ByteArrayOutputStream out,int value){for(int i=0;i<4;i++)out.write(value>>>(8*i));}
    static byte[] full(int changed) {
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        for(int index:new int[]{0,2,1,3}) {
            put(out,0xd0000001|(index<<10)|(index==3?0x08000000:0));put(out,index==changed?99:index);
        }
        while(out.size()%128!=0)put(out,0xffffd9ff);out.write(0);return out.toByteArray();
    }
    public static void main(String[] args)throws Exception {
        FrameDelta.Frame baseline=FrameDelta.parse(full(-1),4),target=FrameDelta.parse(full(2),4);
        if(FrameDelta.between(baseline,baseline)!=null)throw new AssertionError();
        FrameDelta.Update delta=FrameDelta.between(baseline,target);
        if(delta.changed!=1 || delta.data.length!=129)throw new AssertionError();
        int header=java.nio.ByteBuffer.wrap(delta.data).order(java.nio.ByteOrder.LITTLE_ENDIAN).getInt();
        if(((header>>>10)&65535)!=2 || (header&0x08000000)==0 || delta.data[4]!=99)throw new AssertionError();
        if(FrameDelta.between(null,target).changed!=4)throw new AssertionError();
        if(FrameDelta.between(baseline,FrameDelta.parse(full(1),4)).changed!=1)throw new AssertionError();
        byte[] corrupt=full(-1);corrupt[32]=0;
        try {FrameDelta.parse(corrupt,4);throw new AssertionError();}catch(IOException expected){}
        byte[] duplicate=full(-1);duplicate[9]=0;
        try {FrameDelta.parse(duplicate,4);throw new AssertionError();}catch(IOException expected){}
        System.out.println("PASS: only changed indices, sparse final marker/padding, unchanged suppression, skipped-frame baseline and rejection");
    }
}
