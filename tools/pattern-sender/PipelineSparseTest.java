package tr.curu.peaqsender;

import java.nio.file.*;
import java.util.*;

/**
 * 0.73 boru hattı: yeni karede paket bir kare geriden gelir (panel N-1'i gösterir), boşaltma çağrısı (pikselsiz) son
 * kareyi getirir; çift tamponlu panel modeli her adımda o karenin tam kodlamasına eşit. Argüman: tablolar klasörü.
 */
public final class PipelineSparseTest {
    public static void main(String[] args) throws Exception {
        byte[] dht=Files.readAllBytes(Paths.get(args[0],"video-huffman.bin")),fine=JpegProfiles.fineTables(),coarse=Files.readAllBytes(Paths.get(args[0],"video-tables.bin"));
        int w=1920,h=1080,columns=w/32,tiles=columns*(h/8);
        TileEncoder plainFine=new TileEncoder(fine,dht,1),plainCoarse=new TileEncoder(coarse,dht,1);
        for(TileEncoder e:new TileEncoder[]{plainFine,plainCoarse}){e.abgr=true;e.budgeted=true;}
        int[][] current=new int[1][];
        TileEncoder.Backend fake=fake(w,h,columns,tiles,plainFine,plainCoarse,()->current[0]);
        // 0.79: ikinci kodlayıcı kareyi arka uçtan alır (sıfır kopya); paketler bayt bayt aynı olmalı
        TileEncoder z=new TileEncoder(fine,dht,1); z.abgr=true; z.budgeted=true; z.setCoarseTables(coarse); z.pipeline=true;
        z.backend=fake(w,h,columns,tiles,plainFine,plainCoarse,()->current[0]);
        TileEncoder e=new TileEncoder(fine,dht,1); e.abgr=true; e.budgeted=true; e.setCoarseTables(coarse); e.backend=fake; e.pipeline=true;
        Random random=new Random(12); int[] f=new int[w*h]; for(int i=0;i<f.length;i++) f[i]=0xff000000|random.nextInt(1<<24)&0x3f3f3f;
        byte[][][] panel=new byte[2][tiles][]; int parity=0; int[] shown=null, last=null;
        for(int n=0;n<40;n++){
            boolean flush=n==6 || n>=13; // 14..39: yalnız canlı tutma; sakin kaba karolar arka uçta inceye döner
            if(!flush){int x0=(n*173)%1500,y0=(n*61)%900;for(int y=y0;y<y0+100;y++)for(int x=x0;x<x0+300;x++){int v=(x+n*7)&255;f[y*w+x]=0xff000000|v<<16|v<<8|v;}}
            if(!flush) for(int y=960;y<1040;y++) for(int x=64;x<320;x++){int v=((x-64)/2+n*5)&255;f[y*w+x]=0xff000000|v<<16|v<<8|v;} // sabit yumuşak video: sıcak, kaba
            byte[] pkt=flush?e.encodeSparse(null,w,h,parity,8,()->false,true):e.encodeSparse(f,w,h,parity,8,()->false);
            current[0]=f.clone();
            byte[] zpkt=flush?z.encodeSparse(null,w,h,parity,8,()->false,true):z.encodeSparseFromBackend(w,h,parity,8,()->false);
            assert Arrays.equals(pkt,zpkt) : "sıfır kopya paketi farklı, kare "+n;
            for(Map.Entry<Integer,byte[]> en:SparseModelTest.parse(pkt,false).entrySet()) panel[parity][en.getKey()]=en.getValue();
            int[] expect=n==0||flush?f.clone():last;                 // ilk kare ve boşaltma güncel; diğerleri bir geriden
            // panel karoları, beklenen karenin o karo kalitesindeki tam kodlamasına eşit olmalı
            Map<Integer,int[]> ph=new HashMap<>();
            byte[] ff=plainFine.encode(expect,w,h,()->false), fc=plainCoarse.encode(expect,w,h,()->false);
            Map<Integer,int[]> hf=AdaptiveQualityTest.headers(ff),hc=AdaptiveQualityTest.headers(fc);
            for(int t=0;t<tiles;t++){
                byte[] got=panel[parity][t];
                assert got!=null : "kare "+n+" karo "+t+" boş";
                assert Arrays.equals(got,AdaptiveQualityTest.scan(ff,hf,t)) || Arrays.equals(got,AdaptiveQualityTest.scan(fc,hc,t)) : "kare "+n+" karo "+t+" beklenen kareyle uyuşmuyor"+(flush?" (boşaltma)":"");
            }
            last=f.clone(); parity^=1;
        }
        assert e.upgradedTiles>0 : "canlı tutmada inceye dönen karo yok";
        System.out.println("PASS: pipelined sparse: one frame behind on new frames, flush shows the latest, panel model consistent, "+e.upgradedTiles+" calm tiles upgraded on the backend; backend-sourced frames == CPU-supplied");
    }

    static TileEncoder.Backend fake(int w,int h,int columns,int tiles,TileEncoder plainFine,TileEncoder plainCoarse,java.util.function.Supplier<int[]> source){
        final int SAME=TileEncoder.Backend.SAME;
        // Sahte boru hattı arka ucu: submit anında sonucu hesaplar, collect sırayla verir.
        return new TileEncoder.Backend(){
            int[] prev,lastPixels; ArrayDeque<Object[]> q=new ArrayDeque<>();
            public boolean pixelsOnBackend(){return true;}
            public boolean picksTables(){return true;}
            public void readTile(int tile,int[] into){int x=tile%columns,y=tile/columns;for(int r=0;r<8;r++)System.arraycopy(lastPixels,(y*8+r)*w+x*32,into,r*32,32);}
            public void reencode(int[] co,int[] sizes,byte[][] scans)throws java.io.IOException{
                assert q.isEmpty() : "yeniden kodlama boş hat ister";
                byte[] ff=plainFine.encode(lastPixels,w,h,()->false); Map<Integer,int[]> hf=AdaptiveQualityTest.headers(ff);
                for(int t=0;t<tiles;t++){ if((co[t]&2)==0){sizes[t]=SAME;continue;} byte[] s=AdaptiveQualityTest.scan(ff,hf,t); scans[t]=s; sizes[t]=s.length; }
            }
            public void encode(int[] rgb,boolean force,int[] co,int[] sizes,byte[][] scans)throws java.io.IOException{submit(rgb,force,co);collect(sizes,scans,co);}
            public boolean pipelined(){return true;}
            public void submit(int[] rgb,boolean force,int[] co)throws java.io.IOException{
                assert q.size()<2 : "en çok iki kare";
                if(rgb==null) rgb=source.get(); // 0.79: kare arka ucun kendi kaynağından (SurfaceTexture gibi)
                int[] mine=co.clone(); // GpuTiles gibi: denetimler gönderimde kopyalanır, seçim collect'te geri döner
                byte[] ff=plainFine.encode(rgb,w,h,()->false), fc=plainCoarse.encode(rgb,w,h,()->false);
                Map<Integer,int[]> hf=AdaptiveQualityTest.headers(ff),hc=AdaptiveQualityTest.headers(fc);
                int[] sizes=new int[tiles]; byte[][] scans=new byte[tiles][];
                for(int t=0;t<tiles;t++){
                    int x=t%columns,y=t/columns; boolean same=prev!=null && !force && (co[t]&2)==0;
                    if(same) for(int r=0;r<8 && same;r++) for(int i=0;i<32;i++) if(rgb[(y*8+r)*w+x*32+i]!=prev[(y*8+r)*w+x*32+i]){same=false;break;}
                    if(same){sizes[t]=SAME;continue;}
                    if((mine[t]&4)!=0) mine[t]=(mine[t]&~1)|(AdaptiveQualityTest.sharp(rgb,w,x,y)?0:1);
                    byte[] s=(mine[t]&1)!=0?AdaptiveQualityTest.scan(fc,hc,t):AdaptiveQualityTest.scan(ff,hf,t); scans[t]=s; sizes[t]=s.length;
                }
                prev=rgb.clone(); q.add(new Object[]{sizes,scans,prev,mine});
            }
            public void collect(int[] sizes,byte[][] scans,int[] ctl){collect(sizes,scans);if(ctl!=null)System.arraycopy((int[])lastCtl,0,ctl,0,tiles);}
            int[] lastCtl;
            public void collect(int[] sizes,byte[][] scans){Object[] r=q.poll();lastCtl=(int[])r[3];lastPixels=(int[])r[2];System.arraycopy((int[])r[0],0,sizes,0,tiles);System.arraycopy((byte[][])r[1],0,scans,0,tiles);}
        };
    }
}
