package tr.curu.peaqsender;

import java.util.Arrays;

/** Fresh original RGB content, deliberately crossing the 32x8 tile boundaries. */
public final class SyntheticFrames {
    public static final int WIDTH=1920, HEIGHT=1080;
    public static void draw(int[] rgb,int channel,int index) {
        if(rgb.length!=WIDTH*HEIGHT || channel<0 || channel>1 || index<0) throw new IllegalArgumentException();
        Arrays.fill(rgb,0);
        int x=32+(index*37)%(WIDTH-288);
        if(channel==1) x=WIDTH-256-x;
        int y=400+(index%13);
        int color=channel==0?0xffffff:(index/8)%2==0?0x00ffff:0xffff00;
        for(int row=y;row<y+256;row++) Arrays.fill(rgb,row*WIDTH+x,row*WIDTH+x+256,color);
    }
}
