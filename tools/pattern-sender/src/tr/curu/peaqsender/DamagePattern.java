package tr.curu.peaqsender;
import java.util.Arrays;
public final class DamagePattern {
    public static int[] scene(boolean center) {
        int[] pixels=new int[1920*1080];
        for(int y=0;y<32;y++)Arrays.fill(pixels,y*1920,(y+1)*1920,0x00ff00);
        int x=center?832:96;
        for(int y=416;y<672;y++)Arrays.fill(pixels,y*1920+x,y*1920+x+256,0xffffff);
        return pixels;
    }
}
