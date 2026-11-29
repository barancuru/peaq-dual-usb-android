package tr.curu.peaqsender;
import java.nio.file.*;import java.util.*;
/** Sabit 4 karenin kodlanmış baytlarının özeti (eski/yeni kodlayıcı karşılaştırması için). */
public final class EncodeSame {
    public static void main(String[] args) throws Exception {
        byte[] dht=Files.readAllBytes(Paths.get(args[0],"video-huffman.bin"));
        int w=1920,h=1080; Random random=new Random(11); long hash=0;
        for(byte[] dqt:new byte[][]{JpegProfiles.fineTables(),Files.readAllBytes(Paths.get(args[0],"video-tables.bin"))}) {
            TileEncoder e=new TileEncoder(dqt,dht); e.budgeted=true;
            for(int f=0;f<4;f++){int[] a=new int[w*h];
                for(int y=0;y<h;y++) for(int x=0;x<w;x++) a[y*w+x]=(((x*5+y*3+f*17)&255)<<16)|(((x^y)+f*9&255)<<8)|((random.nextInt(f==3?2:64)+((x+y)>>2))&255);
                hash=hash*31+Arrays.hashCode(e.encode(a,w,h,()->false));}
        }
        System.out.printf("özet %x%n",hash);
    }
}
