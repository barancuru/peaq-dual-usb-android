package tr.curu.peaqsender;

import java.nio.file.*;
import java.util.*;

/** 0.54: TileEncoder.Backend yolu (GPU yerine sahte arka uç) tam ve seyrek kipte CPU yoluyla bayt bayt aynı; OVERFLOW CPU'ya düşer. */
public final class BackendSeamTest {
    public static void main(String[] args) throws Exception {
        byte[] dht=Files.readAllBytes(Paths.get(args[0],"video-huffman.bin")),dqt=JpegProfiles.fineTables();
        int w=1920,h=1080,columns=w/32,tiles=columns*(h/8);
        // Sahte GPU: önceki kareyle karşılaştırır, değişen karoyu tek karoluk CPU kodlamasından alır; her 7. karo OVERFLOW.
        java.util.function.Supplier<TileEncoder.Backend> fakes=()->new TileEncoder.Backend(){
            int[] prev; TileEncoder single;
            public void encode(int[] rgb,boolean force,int[] coarse,int[] sizes,byte[][] scans)throws java.io.IOException{
                if(single==null){single=new TileEncoder(dqt,dht,1);single.abgr=true;single.budgeted=true;}
                byte[] full=single.encode(rgb,w,h,()->false);
                Map<Integer,byte[]> rec=SparseModelTest.parse(full,true);
                for(int t=0;t<tiles;t++){
                    int x=t%columns,y=t/columns; boolean same=prev!=null && !force;
                    if(same) for(int r=0;r<8 && same;r++) for(int i=0;i<32;i++) if(rgb[(y*8+r)*w+x*32+i]!=prev[(y*8+r)*w+x*32+i]){same=false;break;}
                    if(same){sizes[t]=SAME;continue;}
                    if(t%7==0){sizes[t]=OVERFLOW;continue;}
                    byte[] s=rec.get(t); scans[t]=s; sizes[t]=s.length;
                }
                prev=rgb.clone();
            }};
        Random random=new Random(8); int[] f=new int[w*h]; for(int i=0;i<f.length;i++) f[i]=0xff000000|random.nextInt(1<<24)&0x3f7f3f;
        TileEncoder cpu=new TileEncoder(dqt,dht,2);cpu.abgr=true;cpu.budgeted=true;
        TileEncoder gpu=new TileEncoder(dqt,dht,1);gpu.abgr=true;gpu.budgeted=true;gpu.backend=fakes.get();
        TileEncoder cpuS=new TileEncoder(dqt,dht,2);cpuS.abgr=true;cpuS.budgeted=true;
        TileEncoder gpuS=new TileEncoder(dqt,dht,1);gpuS.abgr=true;gpuS.budgeted=true;gpuS.backend=fakes.get();
        for(int n=0;n<6;n++){
            if(n>0){int x0=(n*211)%1500,y0=(n*97)%800;for(int y=y0;y<y0+120;y++)for(int x=x0;x<x0+300;x++)f[y*w+x]^=0x102030;}
            assert Arrays.equals(cpu.encode(f,w,h,()->false),gpu.encode(f,w,h,()->false)) : "tam kip kare "+n;
            assert Arrays.equals(cpuS.encodeSparse(f,w,h,n&1,8,()->false),gpuS.encodeSparse(f,w,h,n&1,8,()->false)) : "seyrek kip kare "+n;
        }
        System.out.println("PASS: backend seam == CPU (full and sparse mode, 6 frames, OVERFLOW tiles via CPU)");
    }
}
