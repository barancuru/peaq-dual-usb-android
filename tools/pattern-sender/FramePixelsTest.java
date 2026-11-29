package tr.curu.peaqsender;
import java.nio.ByteBuffer;
import java.io.IOException;
import java.util.Arrays;
public final class FramePixelsTest {
    public static void main(String[] args) throws Exception {
        ByteBuffer padded=ByteBuffer.allocate(32);
        padded.position(2);
        int[] expected={0x123456,0xff0088,0x00ff00,0x010203};
        for(int y=0;y<2;y++) for(int x=0;x<2;x++) {
            int at=2+y*14+x*5,p=expected[y*2+x];
            padded.put(at,(byte)(p>>16));padded.put(at+1,(byte)(p>>8));padded.put(at+2,(byte)p);padded.put(at+3,(byte)255);
        }
        if(!Arrays.equals(FramePixels.rgba(padded,2,2,14,5),expected) || padded.position()!=2) throw new AssertionError();
        for(ByteBuffer words:new ByteBuffer[]{ByteBuffer.allocate(32),ByteBuffer.allocateDirect(32)}) {
            words.position(4);
            for(int y=0;y<2;y++)for(int x=0;x<2;x++) {
                int at=4+y*12+x*4,p=expected[y*2+x];
                words.put(at,(byte)(p>>16));words.put(at+1,(byte)(p>>8));words.put(at+2,(byte)p);words.put(at+3,(byte)255);
            }
            if(!Arrays.equals(FramePixels.rgba(words,2,2,12,4),expected) || words.position()!=4
                || words.order()!=java.nio.ByteOrder.BIG_ENDIAN)throw new AssertionError();
        }
        padded.limit(24);
        try {FramePixels.rgba(padded,2,2,14,5);throw new AssertionError();} catch(IOException expectedError) {}
        try {FramePixels.rgba(ByteBuffer.allocate(16),2,2,7,4);throw new AssertionError();} catch(IOException expectedError) {}
        System.out.println("PASS: RGBA channels, row/pixel padding, buffer position and truncation");
    }
}
