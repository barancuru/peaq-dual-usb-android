package tr.curu.peaqsender;

import java.nio.file.*;
import java.util.*;

/** Az değişen kareler (~700 karo/kare) için kare başına süre; sabit yükü ölçer. Argüman: tablolar klasörü, iş parçacığı. */
public final class FrameOverheadBench {
    public static void main(String[] args) throws Exception {
        byte[] dht=Files.readAllBytes(Paths.get(args[0],"video-huffman.bin"));
        int threads=args.length>1?Integer.parseInt(args[1]):1;
        int w=1920,h=1080; Random random=new Random(9);
        int[] base=new int[w*h];
        for(int i=0;i<base.length;i++) base[i]=0xff000000|random.nextInt(0x1000000)&0x3f3f3f|((i%w)<<8&0xc0c0c0);
        TileEncoder e=new TileEncoder(JpegProfiles.fineTables(),dht,threads); e.budgeted=true; e.abgr=true;
        int[] f=base.clone(); e.encode(f,w,h,()->false);
        int n=0; long changed=0,bytes=0; long t0=System.nanoTime();
        while(System.nanoTime()-t0<5_000_000_000L) {
            int x0=(n*97)%(w-640), y0=(n*53)%(h-280); // 640x280 kutu ≈ 700 karo değişir (Instagram benzeri)
            for(int y=y0;y<y0+280;y++) for(int x=x0;x<x0+640;x++) f[y*w+x]^=0x010203*(1+(n&7));
            byte[] b=e.encode(f,w,h,()->false); bytes+=b.length; changed+=8100-e.reusedTiles; n++;
        }
        double s=(System.nanoTime()-t0)/1e9;
        System.out.printf(Locale.ROOT,"%d iş parçacığı: %.1f ms/kare, %d karo/kare, %.0f KB/kare%n",threads,s*1000/n,changed/n,bytes/1024.0/n);
    }
}
