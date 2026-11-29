package tr.curu.peaqsender;

import java.io.IOException;
import java.util.function.BooleanSupplier;

/** Experimental minimal video setup; no reset, rotation, firmware or ISP commands. */
public final class VideoSetup {
    public interface Control {
        int transfer(int type, int request, int value, int index, byte[] data, int length, int timeout);
    }
    public static void restartVideo(Control control,byte[] tables,BooleanSupplier cancelled)throws IOException {
        check(cancelled);
        if(control.transfer(0x41,0x81,0,0,new byte[4],4,500)!=4)throw new IOException("Video clear resolution incomplete");
        check(cancelled);
        if(control.transfer(0x41,0x81,0,0,new byte[]{(byte)128,7,56,4},4,500)!=4)throw new IOException("Video resolution incomplete");
        initialize(control,tables,cancelled);
    }
    public static void initialize(Control control, byte[] tables, BooleanSupplier cancelled) throws IOException {
        applyTables(control,tables,cancelled);
        check(cancelled);
        byte[] resolution = {(byte)0x80, 0x07, 0x38, 0x04};
        if (control.transfer(0x41, 0x81, 0, 0, resolution, 4, 100) != 4)
            throw new IOException("Resolution transfer incomplete");
        status(control, cancelled);
    }
    /** 0.64 probe: an optional different table for slot 2 (null = same table in all three slots, as before). */
    public static byte[] slot2Tables;
    public static void applyTables(Control control, byte[] tables, BooleanSupplier cancelled) throws IOException {
        if (tables.length != 138) throw new IOException("Table length mismatch");
        for (int offset : new int[]{0, 69}) {
            if ((tables[offset] & 255) != 255 || (tables[offset+1] & 255) != 219
                || tables[offset+2] != 0 || tables[offset+3] != 67
                || tables[offset+4] != offset/69)
                throw new IOException("Unexpected table shape");
        }
        for (int selector = 1; selector <= 3; selector++) {
            check(cancelled);
            byte[] slot = selector == 2 && slot2Tables != null ? slot2Tables : tables;
            if (control.transfer(0x41, 0x83, selector, 0, slot.clone(), 138, 100) != 138)
                throw new IOException("Table transfer incomplete: " + selector);
        }
        status(control, cancelled);
    }
    private static void status(Control control, BooleanSupplier cancelled) throws IOException {
        check(cancelled);
        byte[] value = new byte[2];
        int count = control.transfer(0xc1, 0x40, 0, 0, value, 2, 100);
        if ((count != 1 && count != 2) || value[0] != 0)
            throw new IOException("Unexpected status result: " + count);
    }
    private static void check(BooleanSupplier cancelled) throws IOException {
        if (cancelled.getAsBoolean()) throw new IOException("Cancelled");
    }
}
