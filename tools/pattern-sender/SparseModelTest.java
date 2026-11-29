package tr.curu.peaqsender;

import java.nio.file.*;
import java.util.*;

/**
 * 0.50 seyrek kare: iki dönüşümlü çerçeve tamponlu panel modeli (paket sıradaki tampona yazılır, o tampon gösterilir).
 * Her pakette gösterilen tamponun tüm karoları, o karenin tam kodlamasıyla bayt bayt aynı olmalı. Argüman: tablolar.
 */
public final class SparseModelTest {
    static Map<Integer,byte[]> parse(byte[] frame,boolean full) {
        Map<Integer,byte[]> records=new LinkedHashMap<>(); int at=0,last=-1;
        assert (frame.length-1)%128==0 : "hizalama "+frame.length;
        assert frame[frame.length-1]==0 : "fazladan bayt";
        while(true) {
            int h=(frame[at]&255)|(frame[at+1]&255)<<8|(frame[at+2]&255)<<16|(frame[at+3]&255)<<24;
            if(h==0xffffd9ff) break;
            assert (h&0xf0000000)==0xd0000000 : "başlık "+Integer.toHexString(h);
            int idx=(h>>>10)&0xffff,size=(h&0x3fc)+4;
            int order=(idx%60)*135+idx/60; // sütun öncelikli (1920/32=60 sütun, 1080/8=135 satır)
            assert order>last : "sıra";
            last=order;
            records.put(idx,Arrays.copyOfRange(frame,at+4,at+4+size)); at+=4+size;
            if((h&0x08000000)!=0){ for(int i=at;i<frame.length-1;i+=4) assert (frame[i]&255)==0xff && (frame[i+1]&255)==0xd9 : "dolgu"; return records; }
        }
        throw new AssertionError("son karo bayrağı yok");
    }
    public static void main(String[] args) throws Exception {
        byte[] dht=Files.readAllBytes(Paths.get(args[0],"video-huffman.bin")),dqt=JpegProfiles.fineTables();
        int w=1920,h=1080,tiles=(w/32)*(h/8); Random random=new Random(21);
        int[] f=new int[w*h]; for(int i=0;i<f.length;i++) f[i]=0xff000000|random.nextInt(1<<24)&0x7f7f7f;
        TileEncoder sparse=new TileEncoder(dqt,dht,3); sparse.budgeted=true; sparse.abgr=true;
        byte[][][] panel=new byte[2][tiles][]; int parity=0; long sparseBytes=0,fullBytes=0;
        for(int n=0;n<40;n++) {
            if(n>0) { // değişiklikler: kayan kutu, bazen hiç değişiklik yok, bazen geniş alan
                int kind=n%5;
                if(kind==1){int x0=(n*131)%(w-400),y0=(n*71)%(h-200);for(int y=y0;y<y0+200;y++)for(int x=x0;x<x0+400;x++)f[y*w+x]^=0x203040;}
                else if(kind==3){for(int i=0;i<f.length/2;i+=7)f[i]^=0x010101;}
                else if(kind==4){f[(n*977)%f.length]^=0xffffff;}
            }
            boolean still=n>1 && n%5==0; // değişiklik yok: 0.60 keep-alive yolu pikselleri okumaz
            byte[] pkt=still?sparse.encodeSparse(null,w,h,parity,16,()->false,true):sparse.encodeSparse(f,w,h,parity,n%3==0?0:16,()->false);
            Map<Integer,byte[]> rec=parse(pkt,false);
            for(Map.Entry<Integer,byte[]> e:rec.entrySet()) panel[parity][e.getKey()]=e.getValue();
            TileEncoder ref=new TileEncoder(dqt,dht,1); ref.budgeted=true; ref.abgr=true;
            byte[] full=ref.encode(f,w,h,()->false); Map<Integer,byte[]> want=parse(full,true);
            assert want.size()==tiles;
            for(int t=0;t<tiles;t++) assert Arrays.equals(panel[parity][t],want.get(t)) : "kare "+n+" tampon "+parity+" karo "+t+(panel[parity][t]==null?" boş":"");
            if(n<2) assert rec.size()==tiles : "ilk iki kare tam olmalı";
            sparseBytes+=pkt.length; fullBytes+=full.length; parity^=1;
        }
        System.out.printf(Locale.ROOT,"PASS: double-buffer panel model, 40 frames, displayed buffer always == full encode; sparse %d KB vs full %d KB%n",sparseBytes/1024,fullBytes/1024);
    }
}
