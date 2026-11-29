package tr.curu.peaqsender;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.io.*;

/** Original text fixture; compare independently decoded pixel errors outside this test. */
public final class QualityEncoderTest {
    public static void main(String[] args)throws Exception {
        Path assets=Paths.get(args[0]),output=Paths.get(args[1]);Files.createDirectories(output);
        byte[] original=Files.readAllBytes(assets.resolve("video-tables.bin"));
        byte[] huffman=Files.readAllBytes(assets.resolve("video-huffman.bin"));
        byte[] fine=JpegProfiles.fineTables();
        BufferedImage image=new BufferedImage(256,128,BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics=image.createGraphics();
        graphics.setColor(Color.WHITE);graphics.fillRect(0,0,256,128);
        graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        graphics.setColor(Color.BLACK);
        for(int size:new int[]{12,18,24}) {
            graphics.setFont(new Font("SansSerif",Font.PLAIN,size));
            graphics.drawString("Aa Bb 0123456789",9,size==12?22:size==18?52:88);
        }
        graphics.setColor(Color.RED);graphics.drawString("Red green blue",9,118);graphics.dispose();
        int[] rgb=image.getRGB(0,0,256,128,null,0,256);
        Files.write(output.resolve("legacy.bin"),new TileEncoder(original,huffman).encode(rgb,256,128,()->false));
        Files.write(output.resolve("fine.bin"),new TileEncoder(fine,huffman).encode(rgb,256,128,()->false));
        Files.write(output.resolve("fine-tables.bin"),fine);
        try(OutputStream out=new BufferedOutputStream(Files.newOutputStream(output.resolve("text.rgb")))) {
            for(int value:rgb){out.write(value>>16);out.write(value>>8);out.write(value);}
        }
        System.out.println("PASS: original text encoded with both supplied and fine profiles; independent decoder comparison required");
    }
}
