package tr.curu.peaqsender;

import java.nio.file.*;
import java.util.*;

/**
 * 0.65 karo başına kalite: sık değişen karo kaba tabloyla (başlık 2), sakinleşince ince tabloyla (başlık 1) yeniden gider;
 * baytlar o tablonun düz kodlamasıyla aynı; arka uç yolu (GPU karşılığı) CPU ile bayt bayt aynı. Argüman: tablolar.
 */
public final class AdaptiveQualityTest {
    static Map<Integer,int[]> headers(byte[] frame){ // karo -> {başlık bitleri, kayıt başlangıcı, uzunluk}
        Map<Integer,int[]> out=new HashMap<>(); int at=0;
        while(true){
            int h=(frame[at]&255)|(frame[at+1]&255)<<8|(frame[at+2]&255)<<16|(frame[at+3]&255)<<24;
            if(h==0xffffd9ff)return out;
            int size=(h&0x3fc)+4; out.put((h>>>10)&0xffff,new int[]{h&3,at+4,size}); at+=4+size;
            if((h&0x08000000)!=0)return out;
        }
    }
    static byte[] scan(byte[] frame,Map<Integer,int[]> hd,int tile){int[] r=hd.get(tile);return Arrays.copyOfRange(frame,r[1],r[1]+r[2]);}
    public static void main(String[] args) throws Exception {
        byte[] dht=Files.readAllBytes(Paths.get(args[0],"video-huffman.bin")),fine=JpegProfiles.fineTables(),coarse=Files.readAllBytes(Paths.get(args[0],"video-tables.bin"));
        int w=1920,h=1080,columns=w/32,tile=10*columns+20,text=10*columns+40; // video karosu (20,10), yazı karosu (40,10)
        Random random=new Random(4); int[] f=new int[w*h]; for(int i=0;i<f.length;i++) f[i]=0xff000000|random.nextInt(1<<24)&0x3f3f3f;
        TileEncoder cpu=new TileEncoder(fine,dht,2); cpu.abgr=true; cpu.budgeted=true; cpu.setCoarseTables(coarse);
        TileEncoder viaBackend=new TileEncoder(fine,dht,1); viaBackend.abgr=true; viaBackend.budgeted=true; viaBackend.setCoarseTables(coarse);
        TileEncoder plainFine=new TileEncoder(fine,dht,1), plainCoarse=new TileEncoder(coarse,dht,1);
        for(TileEncoder e:new TileEncoder[]{plainFine,plainCoarse}){e.abgr=true;e.budgeted=true;}
        viaBackend.backend=fake(false,w,h,columns);
        // 0.77: arka uç tabloyu kendisi seçer (GpuTiles gibi): bit 2 sıcak karoda keskinliğe bakar, seçimi geri yazar
        TileEncoder gpuPick=new TileEncoder(fine,dht,1); gpuPick.abgr=true; gpuPick.budgeted=true; gpuPick.setCoarseTables(coarse);
        gpuPick.backend=fake(true,w,h,columns);
        int changedTo2=-1,backTo1=-1;
        for(int n=0;n<24;n++){
            if(n>=1 && n<=5) for(int y=80;y<88;y++) for(int x=640;x<672;x++) {int v=(x-640)*4+n*9; f[y*w+x]=0xff000000|v<<16|v<<8|v;} // yumuşak, 5 kare değişir
            for(int y=80;y<88;y++) for(int x=1280;x<1312;x++) f[y*w+x]=(((x+n)/2)&1)==0?0xff000000:0xffffffff; // keskin şerit, her kare değişir
            byte[] a=cpu.encode(f,w,h,()->false), b=viaBackend.encode(f,w,h,()->false), c=gpuPick.encode(f,w,h,()->false);
            assert Arrays.equals(a,b) : "arka uç yolu farklı, kare "+n;
            assert Arrays.equals(a,c) : "tablo seçen arka uç farklı, kare "+n;
            Map<Integer,int[]> hd=headers(a); int bits=hd.get(tile)[0];
            byte[] want=(bits==2?plainCoarse:plainFine).encode(f,w,h,()->false);
            assert Arrays.equals(scan(a,hd,tile),scan(want,headers(want),tile)) : "karo baytları tablo kodlamasıyla aynı değil, kare "+n;
            if(n==1) assert bits==1 : "ilk değişim ince olmalı";
            if(n>=2 && n<=5) {assert bits==2 : "sık değişen karo kaba olmalı, kare "+n; if(changedTo2<0)changedTo2=n;}
            if(n>5 && bits==1 && backTo1<0) backTo1=n;
            assert hd.get(0)[0]==1 : "değişmeyen karo ince kalmalı";
            assert hd.get(text)[0]==1 : "yazı benzeri karo sık değişse de ince kalmalı, kare "+n;
        }
        assert changedTo2==2 && backTo1==5+TileEncoder.CALM_FRAMES : "geçiş kareleri: "+changedTo2+" "+backTo1;
        System.out.println("PASS: per-tile quality (coarse from frame "+changedTo2+", fine again at "+backTo1+"), bytes == plain table encode, backend == CPU, backend-picked tables == CPU");
    }
    /** Sahte arka uç; pick: GpuTiles 0.77 gibi bit 2'de tabloyu seçer (shader kuralının Java kopyası) ve denetimi geri yazar. */
    static TileEncoder.Backend fake(boolean pick,int w,int h,int columns){
        return new TileEncoder.Backend(){ int[] prev;
            public boolean picksTables(){return pick;}
            public void encode(int[] rgb,boolean force,int[] co,int[] sizes,byte[][] scans)throws java.io.IOException{
                plainFineFrame=plainFine2.encode(rgb,w,h,()->false); plainCoarseFrame=plainCoarse2.encode(rgb,w,h,()->false);
                Map<Integer,int[]> hf=headers(plainFineFrame),hc=headers(plainCoarseFrame);
                for(int t=0;t<sizes.length;t++){
                    int x=t%columns,y=t/columns; boolean same=prev!=null && !force && (co[t]&2)==0;
                    if(same) for(int r=0;r<8 && same;r++) for(int i=0;i<32;i++) if(rgb[(y*8+r)*w+x*32+i]!=prev[(y*8+r)*w+x*32+i]){same=false;break;}
                    if(same){sizes[t]=SAME;continue;}
                    if(pick && (co[t]&4)!=0) co[t]=(co[t]&~1)|(sharp(rgb,w,x,y)?0:1);
                    byte[] s=(co[t]&1)!=0?scan(plainCoarseFrame,hc,t):scan(plainFineFrame,hf,t); scans[t]=s; sizes[t]=s.length;
                }
                prev=rgb.clone();
            }};
    }
    static boolean sharp(int[] rgb,int width,int x,int y){
        int edges=0;
        for(int row=1;row<8;row+=2){int o=(y*8+row)*width+x*32,last=-1;
            for(int i=0;i<32;i++){int p=rgb[o+i],l=((p&255)+2*((p>>8)&255)+((p>>16)&255))>>2;
                if(last>=0 && Math.abs(l-last)>=TileEncoder.SHARP_STEP && ++edges>=TileEncoder.SHARP_EDGES) return true; last=l;}}
        return false;
    }
    static TileEncoder plainFine2,plainCoarse2; static byte[] plainFineFrame,plainCoarseFrame;
    static { try { byte[] dht=Files.readAllBytes(Paths.get(System.getProperty("tables"),"video-huffman.bin"));
        plainFine2=new TileEncoder(JpegProfiles.fineTables(),dht,1);plainCoarse2=new TileEncoder(Files.readAllBytes(Paths.get(System.getProperty("tables"),"video-tables.bin")),dht,1);
        plainFine2.abgr=plainCoarse2.abgr=true;plainFine2.budgeted=plainCoarse2.budgeted=true;} catch(Exception e){throw new RuntimeException(e);} }
}
