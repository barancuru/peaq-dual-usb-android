package tr.curu.peaqsender;

/** Original fine-quantization test profile. Huffman definitions remain caller-supplied. */
public final class JpegProfiles {
    public static byte[] fineTables(){return uniformTables(4);}
    /** Two DQT segments (luma, chroma) with every coefficient equal to {@code step} (1..255). */
    public static byte[] uniformTables(int step) {
        if(step<1 || step>255)throw new IllegalArgumentException("step");
        byte[] tables=new byte[138];
        for(int table=0;table<2;table++) {
            int o=table*69;
            tables[o]=(byte)255;tables[o+1]=(byte)219;tables[o+3]=67;tables[o+4]=(byte)table;
            java.util.Arrays.fill(tables,o+5,o+69,(byte)step);
        }
        return tables;
    }
}
