package tr.curu.peaqsender;

import java.nio.file.*;
import java.util.Random;

/**
 * Fine tables + per-tile byte budget on synthetic 1920x1080 scenes (no captured images).
 * Usage: TileBudgetTest <assets dir containing video-tables.bin and video-huffman.bin>
 */
public final class TileBudgetTest {
    static void require(boolean value,String what){if(!value)throw new AssertionError(what);}
    static int[] textScene() {
        int[] rgb=new int[1920*1080];java.util.Arrays.fill(rgb,0xffffff);Random random=new Random(1);
        for(int line=0;line<60;line++) for(int x=40;x<1880;) {
            int glyph=6+random.nextInt(6),top=20+line*17;
            for(int y=top;y<top+12;y++) for(int g=0;g<glyph;g++) if(random.nextInt(3)==0)rgb[y*1920+x+g]=0x202020;
            x+=glyph+2+(random.nextInt(8)==0?6:0);
        }
        return rgb;
    }
    static int[] photoScene() {
        int[] rgb=new int[1920*1080];Random random=new Random(2);
        for(int y=0;y<1080;y++) for(int x=0;x<1920;x++) {
            int r=(x*255/1919+random.nextInt(40))&255,g=(y*255/1079+random.nextInt(40))&255,b=((x+y)/12+random.nextInt(40))&255;
            rgb[y*1920+x]=(r<<16)|(g<<8)|b;
        }
        return rgb;
    }
    static int[] noiseScene() {
        int[] rgb=new int[1920*1080];Random random=new Random(3);
        for(int i=0;i<rgb.length;i++)rgb[i]=random.nextInt(0x1000000);
        return rgb;
    }
    public static void main(String[] args)throws Exception {
        Path assets=Paths.get(args[0]);
        byte[] legacy=Files.readAllBytes(assets.resolve("video-tables.bin")),huffman=Files.readAllBytes(assets.resolve("video-huffman.bin"));
        String[] names={"metin/arayüz","fotoğraf benzeri","gürültü (en kötü)"};
        int[][] scenes={textScene(),photoScene(),noiseScene()};
        for(int s=0;s<scenes.length;s++) {
            String legacyResult;
            try{legacyResult=new TileEncoder(legacy,huffman).encode(scenes[s],1920,1080,()->false).length+" B";}
            catch(java.io.IOException error){legacyResult="RED ("+error.getMessage()+")";}
            String plainFine;
            try{plainFine=new TileEncoder(JpegProfiles.fineTables(),huffman).encode(scenes[s],1920,1080,()->false).length+" B";}
            catch(java.io.IOException error){plainFine="RED ("+error.getMessage()+")";}
            long best=Long.MAX_VALUE;int size=0;long limited=0;
            for(int run=0;run<3;run++) {
                TileEncoder fine=new TileEncoder(JpegProfiles.fineTables(),huffman);fine.budgeted=true;
                long at=System.nanoTime();size=fine.encode(scenes[s],1920,1080,()->false).length;best=Math.min(best,System.nanoTime()-at);
                limited=fine.limitedTiles;
            }
            System.out.printf("%-18s üretici=%s | ince bütçesiz=%s | ince+bütçe=%d B, sığdırılan karo %d/8100, kodlama %d ms%n",
                names[s],legacyResult,plainFine,size,limited,best/1_000_000);
        }
        for(int step:new int[]{4,6,8,10,12}) {
            StringBuilder row=new StringBuilder(String.format("tekdüze %2d:",step));
            for(int s=0;s<2;s++) {
                TileEncoder encoder=new TileEncoder(JpegProfiles.uniformTables(step),huffman);encoder.budgeted=true;
                int bytes=encoder.encode(scenes[s],1920,1080,()->false).length;
                row.append(String.format(" %s=%d B (kırpılan %d)",names[s],bytes,encoder.limitedTiles));
            }
            System.out.println(row);
        }
        // Budget must make every scene encodable.
        for(int[] scene:scenes){TileEncoder fine=new TileEncoder(JpegProfiles.fineTables(),huffman);fine.budgeted=true;
            require(fine.encode(scene,1920,1080,()->false).length>0,"scene under budget");}
        // Budget off keeps old behaviour for mirror paths: identical bytes on a scene that fits.
        TileEncoder off=new TileEncoder(JpegProfiles.fineTables(),huffman),on=new TileEncoder(JpegProfiles.fineTables(),huffman);on.budgeted=true;
        int[] text=textScene();
        byte[] a=off.encode(text,1920,1080,()->false),b=on.encode(text,1920,1080,()->false);
        if(on.limitedTiles==0)require(java.util.Arrays.equals(a,b),"identical when nothing trimmed");
        System.out.println("PASS: fine tables with per-tile budget encode every scene; budget off is unchanged");
    }
}
