package tr.curu.peaqsender;

import java.io.*;
import java.nio.*;
import java.nio.file.*;

/** GPU doğrulaması için: ham ABGR kareyi (LE int, 1920x1080) Java kodlayıcıyla kodlar, karo başına (doğal sıra) uzunluk+bayt yazar. */
public final class DumpScans {
    public static void main(String[] a) throws Exception {
        byte[] dht=Files.readAllBytes(Paths.get(a[0],"video-huffman.bin"));
        int w=1920,h=1080,columns=w/32,tiles=columns*(h/8);
        IntBuffer ib=ByteBuffer.wrap(Files.readAllBytes(Paths.get(a[1]))).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer();
        int[] f=new int[w*h]; ib.get(f);
        byte[] dqt=a.length>3 && a[3].equals("coarse")?Files.readAllBytes(Paths.get(a[0],"video-tables.bin")):JpegProfiles.fineTables();
        TileEncoder e=new TileEncoder(dqt,dht,1); e.budgeted=true; e.abgr=true;
        byte[] frame=e.encode(f,w,h,()->false);
        byte[][] scans=new byte[tiles][]; int at=0;
        for(int n=0;n<tiles;n++){
            int hd=(frame[at]&255)|(frame[at+1]&255)<<8|(frame[at+2]&255)<<16|(frame[at+3]&255)<<24;
            int idx=(hd>>>10)&0xffff,size=(hd&0x3fc)+4; scans[idx]=java.util.Arrays.copyOfRange(frame,at+4,at+4+size); at+=4+size;
        }
        try(DataOutputStream out=new DataOutputStream(new BufferedOutputStream(new FileOutputStream(a[2])))){
            for(byte[] s:scans){out.writeInt(s.length);out.write(s);}
        }
        System.out.println("kırpılan karo "+e.limitedTiles);
    }
}
