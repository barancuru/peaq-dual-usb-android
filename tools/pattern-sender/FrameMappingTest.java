package tr.curu.peaqsender;
import java.util.Arrays;
public final class FrameMappingTest {
    static void same(int[] actual,int... expected){if(!Arrays.equals(actual,expected))throw new AssertionError(Arrays.toString(actual));}
    public static void main(String[] args) {
        int[] source={1,2,3,4,5,6,7,8};
        same(FrameMapping.crop(source,4,2,2,2),2,3,6,7);
        same(FrameMapping.crop(new int[]{0x123456},1,1,3,3),0,0,0,0,0x123456,0,0,0,0);
        same(FrameMapping.fit(source,4,2,4,2),source);
        same(FrameMapping.fit(new int[]{0xff0000,0x0000ff},2,1,1,1),0x800080);
        same(FrameMapping.fit(new int[]{0xffffff,0xffffff},2,1,2,3),0,0,0xffffff,0xffffff,0,0);
        try {FrameMapping.crop(source,3,2,2,2);throw new AssertionError();}catch(IllegalArgumentException expected){}
        System.out.println("PASS: native crop indices, exact identity, padding, bilinear RGB and aspect bars");
    }
}
