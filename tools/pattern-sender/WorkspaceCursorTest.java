package tr.curu.peaqsender;

public final class WorkspaceCursorTest {
    static void require(boolean value){if(!value)throw new AssertionError();}
    public static void main(String[] args) {
        WorkspaceCursor.reset();
        int[] frame=new int[1920*1080],scratch=new int[1920*1080];
        java.util.Arrays.fill(frame,0x123456);
        // Hidden: source returned untouched, nothing copied.
        require(WorkspaceCursor.compose(0,frame,scratch)==frame);
        WorkspaceCursor.move(0,100,200);
        require(WorkspaceCursor.version(0)==1 && WorkspaceCursor.version(1)==0);
        int[] out=WorkspaceCursor.compose(0,frame,scratch);
        require(out==scratch && out[200*1920+100]==0x000000 && out[202*1920+101]==0xffffff && out[200*1920+99]==0x123456);
        require(frame[200*1920+100]==0x123456); // Source never modified.
        require(WorkspaceCursor.compose(1,frame,scratch)==frame);
        // Same position: no new version. Moving within A bumps A only.
        WorkspaceCursor.move(0,100,200);require(WorkspaceCursor.version(0)==1);
        WorkspaceCursor.move(0,101,200);require(WorkspaceCursor.version(0)==2 && WorkspaceCursor.version(1)==0);
        // Switching to B bumps both (remove from A, draw on B).
        WorkspaceCursor.move(1,5,5);require(WorkspaceCursor.version(0)==3 && WorkspaceCursor.version(1)==1);
        require(WorkspaceCursor.compose(0,frame,scratch)==frame);
        // Clamped at the bottom-right corner; sprite is cut, no exception.
        WorkspaceCursor.move(1,5000,5000);out=WorkspaceCursor.compose(1,frame,scratch);require(out[1079*1920+1919]==0x000000);
        WorkspaceCursor.hide();require(WorkspaceCursor.version(1)==3 && WorkspaceCursor.compose(1,frame,scratch)==frame);
        System.out.println("PASS: cursor compose, per-channel versions, channel switch, clamping, hide");
    }
}
