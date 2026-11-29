package tr.curu.peaqsender;
import java.nio.file.*;
import java.util.*;
/** Original fixture generator for independent decoding; no captured user image. */
public final class DeltaScene {
    public static int[] scene(boolean center) {
        return DamagePattern.scene(center);
    }
    public static void main(String[] args)throws Exception {
        Path assets=Paths.get(args[0]),out=Paths.get(args[1]);Files.createDirectories(out);
        TileEncoder encoder=new TileEncoder(JpegProfiles.fineTables(),Files.readAllBytes(assets.resolve("video-huffman.bin")));
        byte[] first=encoder.encode(scene(false),1920,1080,()->false),next=encoder.encode(scene(true),1920,1080,()->false);
        FrameDelta.Update update=FrameDelta.between(FrameDelta.parse(first,8100),FrameDelta.parse(next,8100));
        if(update.changed!=512 || update.data.length>=next.length)throw new AssertionError();
        Files.write(out.resolve("base.bin"),first);Files.write(out.resolve("next.bin"),next);Files.write(out.resolve("delta.bin"),update.data);
        Files.write(out.resolve("fine-tables.bin"),JpegProfiles.fineTables());
        System.out.println("PASS: full "+first.length+" -> sparse "+update.data.length+" bytes, 512 changed tiles; independent reconstruction required");
    }
}
