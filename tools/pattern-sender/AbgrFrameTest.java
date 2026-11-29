package tr.curu.peaqsender;

import java.nio.*;
import java.nio.file.*;
import java.util.*;

/** 0.47: ham RGBA (0xAABBGGRR) yolu eski RGB yoluyla bayt bayt aynı kodlar; abgrInto kopyası doğru. Argüman: tablolar klasörü. */
public final class AbgrFrameTest {
    public static void main(String[] args) throws Exception {
        byte[] dqt=Files.readAllBytes(Paths.get(args[0],"video-tables.bin")),dht=Files.readAllBytes(Paths.get(args[0],"video-huffman.bin"));
        int w=1920,h=1080; Random random=new Random(3);
        ByteBuffer plane=ByteBuffer.allocateDirect(8+h*(w*4+64)); plane.position(8); // hizalı başlangıç + satır dolgusu
        int rowStride=w*4+64;
        int[] rgb=new int[w*h];
        for(int y=0;y<h;y++) for(int x=0;x<w;x++) {
            int r=random.nextInt(256),g=(x+y)&255,b=(x*y)&255;
            rgb[y*w+x]=r<<16|g<<8|b;
            int o=8+y*rowStride+x*4; plane.put(o,(byte)r).put(o+1,(byte)g).put(o+2,(byte)b).put(o+3,(byte)0xff);
        }
        int[] raw=new int[w*h];
        FramePixels.abgrInto(plane,w,h,rowStride,4,raw);
        for(int i=0;i<raw.length;i++){int v=raw[i];assert ((v&255)<<16|(v&0xff00)|((v>>>16)&255))==rgb[i] : "piksel "+i;}
        assert Arrays.equals(FramePixels.rgba(plane,w,h,rowStride,4),rgb) : "eski yol değişti";
        TileEncoder old=new TileEncoder(dqt,dht,1);old.budgeted=true;
        TileEncoder fast=new TileEncoder(dqt,dht,3);fast.budgeted=true;fast.abgr=true;
        assert Arrays.equals(old.encode(rgb,w,h,()->false),fast.encode(raw,w,h,()->false)) : "ABGR kodlaması farklı";
        System.out.println("PASS: abgrInto copy and ABGR encode == RGB encode (1920x1080, padded stride)");
    }
}
