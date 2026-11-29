package tr.curu.peaqsender;

import java.io.IOException;
import java.util.Arrays;

/** Only the statically reviewed vendor IN EDID-size and EDID-data requests. */
public final class EdidProbe {
    public interface Control {
        int read(int type, int request, int value, int index, byte[] data, int length, int timeout);
    }
    public static final class Report {
        public final int declaredBytes, width, height;
        public final boolean fullHdDetailedTiming;
        Report(int bytes, int width, int height, boolean fhd) {
            this.declaredBytes = bytes; this.width = width; this.height = height;
            this.fullHdDetailedTiming = fhd;
        }
    }
    public static Report read(Control control, int interfaceId) throws IOException {
        byte[] size = new byte[2];
        if (control.read(0xc1, 0x41, 0, interfaceId, size, 2, 100) != 2)
            throw new IOException("EDID boyutu iki tam bayt olarak okunamadı");
        int declared = (size[0] & 255) | ((size[1] & 255) << 8);
        if (declared < 128 || declared > 4096)
            throw new IOException("Beklenmeyen EDID boyutu: " + declared);
        byte[] edid = new byte[128];
        if (control.read(0xc1, 0x41, 1, interfaceId, edid, 128, 100) != 128)
            throw new IOException("EDID temel bloğu tam okunamadı");
        return parse(edid, declared);
    }
    static Report parse(byte[] edid, int declared) throws IOException {
        byte[] header = {0, (byte)255, (byte)255, (byte)255, (byte)255, (byte)255, (byte)255, 0};
        if (edid.length != 128 || !Arrays.equals(Arrays.copyOf(edid, 8), header))
            throw new IOException("EDID başlığı geçersiz");
        int sum = 0;
        for (byte value : edid) sum += value & 255;
        if ((sum & 255) != 0) throw new IOException("EDID sağlama toplamı geçersiz");
        int width = 0, height = 0;
        boolean fhd = false;
        for (int offset = 54; offset <= 108; offset += 18) {
            if ((edid[offset] | edid[offset + 1]) == 0) continue;
            int w = (edid[offset + 2] & 255) | ((edid[offset + 4] & 0xf0) << 4);
            int h = (edid[offset + 5] & 255) | ((edid[offset + 7] & 0xf0) << 4);
            if (width == 0 && w > 0 && h > 0) { width = w; height = h; }
            if (w == 1920 && h == 1080) fhd = true;
        }
        if (width == 0 || height == 0) throw new IOException("Temel EDID bloğunda ayrıntılı zamanlama yok");
        return new Report(declared, width, height, fhd);
    }
}
