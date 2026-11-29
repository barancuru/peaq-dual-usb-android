package tr.curu.peaqsender;

/**
 * KVM cursor shared by the input side (KVM screen) and the two encoders. Android draws no pointer on the helper's
 * virtual displays, so the cursor is painted into a copy of the frame just before encoding. Each channel has its own
 * version: moving the cursor on A re-encodes A only; moving it from A to B re-encodes both (to add and remove it).
 */
public final class WorkspaceCursor {
    public static final int WIDTH=1920,HEIGHT=1080;
    /** Arrow sprite: '#' outline (black), '.' fill (white), anything else transparent. Hot spot is the top-left. */
    private static final String[] SPRITE={
        "#",
        "##",
        "#.#",
        "#..#",
        "#...#",
        "#....#",
        "#.....#",
        "#......#",
        "#.......#",
        "#........#",
        "#.........#",
        "#..........#",
        "#......#####",
        "#...#..#",
        "#..##..#",
        "#.#  #..#",
        "##   #..#",
        "#     #..#",
        "      #..#",
        "       ##",
    };
    private static int channel=-1,x,y;
    private static final long[] versions=new long[2];

    public static synchronized void move(int target,int newX,int newY) {
        if(target<0 || target>1)throw new IllegalArgumentException("channel");
        newX=Math.max(0,Math.min(WIDTH-1,newX));newY=Math.max(0,Math.min(HEIGHT-1,newY));
        if(target!=channel){if(channel>=0)versions[channel]++;versions[target]++;channel=target;x=newX;y=newY;return;}
        if(newX!=x || newY!=y){x=newX;y=newY;versions[target]++;}
    }
    public static synchronized void hide(){if(channel>=0){versions[channel]++;channel=-1;}}
    public static synchronized long version(int target){return versions[target];}

    /** Returns {@code source} untouched when the cursor is not on this channel, else {@code scratch} with the cursor drawn. */
    public static int[] compose(int target,int[] source,int[] scratch) {
        int cx,cy;
        synchronized(WorkspaceCursor.class){if(channel!=target)return source;cx=x;cy=y;}
        if(source.length!=WIDTH*HEIGHT || scratch.length!=WIDTH*HEIGHT)throw new IllegalArgumentException("frame size");
        System.arraycopy(source,0,scratch,0,source.length);
        for(int row=0;row<SPRITE.length;row++) {
            int py=cy+row;if(py>=HEIGHT)break;
            String line=SPRITE[row];
            for(int col=0;col<line.length();col++) {
                int px=cx+col;if(px>=WIDTH)break;
                char c=line.charAt(col);
                if(c=='#')scratch[py*WIDTH+px]=0x000000;else if(c=='.')scratch[py*WIDTH+px]=0xffffff;
            }
        }
        return scratch;
    }
    /** Test hook. */
    static synchronized void reset(){channel=-1;x=0;y=0;versions[0]=0;versions[1]=0;}
}
