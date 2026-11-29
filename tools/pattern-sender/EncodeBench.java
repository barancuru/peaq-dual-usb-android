package tr.curu.peaqsender;

import java.nio.file.*;
import java.util.*;

/** Tek iş parçacığında karo/sn ölçümü (her kare tüm karolar değişir). Argüman: tablolar klasörü. Çıktıyı da özetler. */
public final class EncodeBench {
    public static void main(String[] args) throws Exception {
        byte[] dqt=JpegProfiles.fineTables(),dht=Files.readAllBytes(Paths.get(args[0],"video-huffman.bin"));
        int w=1920,h=1080; Random random=new Random(11);
        int[][] frames=new int[4][w*h];
        for(int f=0;f<4;f++) for(int y=0;y<h;y++) for(int x=0;x<w;x++)
            frames[f][y*w+x]=(((x*5+y*3+f*17)&255)<<16)|(((x^y)+f*9&255)<<8)|((random.nextInt(64)+((x+y)>>2))&255);
        TileEncoder e=new TileEncoder(dqt,dht,1); e.budgeted=true;
        long bytes=0; int n=0; long hash=0;
        for(int i=0;i<6;i++) e.encode(frames[i%4],w,h,()->false); // ısınma
        long t0=System.nanoTime();
        while(System.nanoTime()-t0<6_000_000_000L){byte[] b=e.encode(frames[n%4],w,h,()->false);bytes+=b.length;hash=hash*31+Arrays.hashCode(b);n++;}
        double s=(System.nanoTime()-t0)/1e9;
        System.out.printf(Locale.ROOT,"%.0f karo/sn, %.1f ms/kare, ort %.0f KB/kare, özet %x%n",n*8100/s,s*1000/n,bytes/1024.0/n,hash);
    }
}
