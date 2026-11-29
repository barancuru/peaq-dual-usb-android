package tr.curu.peaqsender;

import java.nio.file.*;
import java.io.*;
import java.util.*;

/** Private caller-supplied profile; generated synthetic files never belong in Git. */
public final class TileEncoderTest {
    public static void main(String[] args) throws Exception {
        Path assets=Paths.get(args[0]), output=Paths.get(args[1]); Files.createDirectories(output);
        byte[] quant=Files.readAllBytes(assets.resolve("video-tables.bin"));
        byte[] huffman=Files.readAllBytes(assets.resolve("video-huffman.bin"));
        TileEncoder encoder=new TileEncoder(quant,huffman);
        for(String name:new String[]{"black","center","edge","colors","gradient","dynamicA","dynamicB"}) {
            int width=name.equals("gradient")?96:1920, height=name.equals("gradient")?32:1080;
            int[] rgb=new int[width*height];
            for(int y=0;y<height;y++) for(int x=0;x<width;x++) {
                int pixel=0;
                if(name.equals("center") && x>=832 && x<1088 && y>=416 && y<672) pixel=0xffffff;
                if(name.equals("edge") && x>=837 && x<1093 && y>=419 && y<675) pixel=0xffffff;
                if(name.equals("colors")) pixel=x<640?0xff0000:x<1280?0x00ff00:0x0000ff;
                if(name.equals("gradient")) pixel=(x*255/(width-1)<<16)|(y*255/(height-1)<<8)|((x+y)*255/(width+height-2));
                rgb[y*width+x]=pixel;
            }
            if(name.equals("dynamicA") || name.equals("dynamicB")) SyntheticFrames.draw(rgb,name.equals("dynamicA")?0:1,13);
            long started=System.nanoTime(); byte[] frame=encoder.encode(rgb,width,height,()->false);
            Files.write(output.resolve(name+".bin"),frame);
            try(OutputStream stream=new BufferedOutputStream(Files.newOutputStream(output.resolve(name+".rgb")))) {
                for(int pixel:rgb) {stream.write(pixel>>16);stream.write(pixel>>8);stream.write(pixel);}
            }
            System.out.println(name+": "+frame.length+" bytes, "+(System.nanoTime()-started)/1_000_000+" ms incl RGB export");
        }
        try {encoder.encode(new int[256],32,8,()->true);throw new AssertionError("Cancellation ignored");}
        catch(IOException expected) {}
        try {encoder.encode(new int[257],32,8,()->false);throw new AssertionError("Geometry accepted");}
        catch(IOException expected) {}
        byte[] bad=quant.clone();bad[5]=0;
        try {new TileEncoder(bad,huffman);throw new AssertionError("Zero quantizer accepted");}
        catch(IOException expected) {}
        try {new TileEncoder(quant,Arrays.copyOf(huffman,huffman.length-1));throw new AssertionError("Truncated Huffman accepted");}
        catch(IOException expected) {}
        System.out.println("PASS: generated profiles, geometry, cancellation and malformed tables; external pixel validation required");
    }
}
