package tr.curu.peaqsender;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;

/** Stride-aware RGBA_8888 plane copy; no image persistence. */
public final class FramePixels {
    /**
     * 0.47: copies the plane into {@code into} without reordering channels: each int is the little-endian RGBA word,
     * i.e. 0xAABBGGRR (TileEncoder.abgr reads it). No per-pixel loop on the common stride; no allocation.
     */
    public static void abgrInto(ByteBuffer buffer,int width,int height,int rowStride,int pixelStride,int[] into) throws IOException {
        if(width<=0 || height<=0 || (long)width*height>3840L*2160 || pixelStride<4
                || rowStride<(long)width*pixelStride || into.length!=width*height) throw new IOException("Invalid RGBA geometry");
        int base=buffer.position();
        long required=(long)base+(height-1L)*rowStride+(width-1L)*pixelStride+4;
        if(required>buffer.limit()) throw new IOException("Truncated RGBA plane");
        if(pixelStride==4 && rowStride%4==0) {
            IntBuffer words=buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN).asIntBuffer(); // view starts at position
            for(int y=0;y<height;y++) {words.position(y*(rowStride/4));words.get(into,y*width,width);}
            return;
        }
        for(int y=0;y<height;y++) for(int x=0;x<width;x++) {
            int offset=base+y*rowStride+x*pixelStride;
            into[y*width+x]=0xff000000|((buffer.get(offset+2)&255)<<16)|((buffer.get(offset+1)&255)<<8)|(buffer.get(offset)&255);
        }
    }
    public static int[] rgba(ByteBuffer buffer,int width,int height,int rowStride,int pixelStride) throws IOException {
        if(width<=0 || height<=0 || (long)width*height>3840L*2160 || pixelStride<4
                || rowStride<(long)width*pixelStride) throw new IOException("Invalid RGBA geometry");
        int base=buffer.position();
        long required=(long)base+(height-1L)*rowStride+(width-1L)*pixelStride+4;
        if(required>buffer.limit()) throw new IOException("Truncated RGBA plane");
        int[] rgb=new int[width*height];
        if(pixelStride==4 && rowStride%4==0) {
            IntBuffer words=buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN).asIntBuffer();
            for(int y=0;y<height;y++) {
                words.position(y*(rowStride/4));words.get(rgb,y*width,width);
            }
            for(int i=0;i<rgb.length;i++) {
                int value=rgb[i];rgb[i]=((value&255)<<16)|(value&0xff00)|((value>>>16)&255);
            }
            return rgb;
        }
        for(int y=0;y<height;y++) for(int x=0;x<width;x++) {
            int offset=base+y*rowStride+x*pixelStride;
            rgb[y*width+x]=((buffer.get(offset)&255)<<16)|((buffer.get(offset+1)&255)<<8)|(buffer.get(offset+2)&255);
        }
        return rgb;
    }
}
