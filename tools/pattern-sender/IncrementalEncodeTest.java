package tr.curu.peaqsender;

import java.nio.file.*;
import java.util.*;

/** 0.44 konum önbelleği: artımlı kodlama, sıfırdan kodlamayla bayt bayt aynı. Argüman: tabloların klasörü (video-*.bin). */
public final class IncrementalEncodeTest {
    public static void main(String[] args) throws Exception {
        byte[] dqt=Files.readAllBytes(Paths.get(args[0],"video-tables.bin")),dht=Files.readAllBytes(Paths.get(args[0],"video-huffman.bin"));
        int w=1920,h=1080; Random random=new Random(7);
        int[] a=new int[w*h];
        for(int y=0;y<h;y++) for(int x=0;x<w;x++) a[y*w+x]=((x*7+y*3)&255)<<16|((x^y)&255)<<8|(random.nextInt(48)+((x+y)&127)); // fotoğraf benzeri
        TileEncoder inc=new TileEncoder(dqt,dht,4); inc.budgeted=true; // paralel (4) vs tek iş parçacıklı sıfırdan
        byte[] first=inc.encode(a,w,h,()->false);
        assert inc.reusedTiles==0;
        assert Arrays.equals(first,fresh(dqt,dht,a,w,h)) : "ilk kare farklı";
        byte[] same=inc.encode(a.clone(),w,h,()->false);
        assert inc.reusedTiles==(w/32)*(h/8) : "aynı kare tamamen önbellekten gelmeli: "+inc.reusedTiles;
        assert Arrays.equals(first,same);
        int[] b=a.clone(); for(int y=500;y<524;y++) for(int x=900;x<916;x++) b[y*w+x]=0xffffff; // imleç kadar bir değişiklik
        byte[] moved=inc.encode(b,w,h,()->false);
        int changed=inc.reusedTiles;
        assert Arrays.equals(moved,fresh(dqt,dht,b,w,h)) : "artımlı kare sıfırdan kodlamadan farklı";
        assert (w/32)*(h/8)-changed<=8 : "yalnız birkaç karo yeniden kodlanmalı: "+((w/32)*(h/8)-changed);
        // Yarıda iptal: sonraki kodlama yine doğru olmalı.
        int[] c=b.clone(); for(int i=0;i<c.length;i+=3) c[i]^=0x010101;
        int[] calls={0};
        try{inc.encode(c,w,h,()->++calls[0]>3000);assert false:"iptal bekleniyordu";}catch(java.io.IOException expected){}
        assert Arrays.equals(inc.encode(c,w,h,()->false),fresh(dqt,dht,c,w,h)) : "iptal sonrası kare bozuk";
        System.out.println("PASS: parallel incremental == single-thread full encode (first, identical, cursor-sized change "+((w/32)*(h/8)-changed)+" tiles, after cancel)");
    }
    static byte[] fresh(byte[] dqt,byte[] dht,int[] rgb,int w,int h)throws Exception{TileEncoder e=new TileEncoder(dqt,dht);e.budgeted=true;return e.encode(rgb,w,h,()->false);}
}
