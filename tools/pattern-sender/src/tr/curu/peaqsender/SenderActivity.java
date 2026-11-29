package tr.curu.peaqsender;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.Intent;
import android.hardware.usb.*;
import android.os.Bundle;
import android.widget.*;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.security.MessageDigest;
import java.util.concurrent.atomic.AtomicBoolean;

public final class SenderActivity extends Activity {
    static final String GRANT_ACTION = "tr.curu.peaqsender.USB_PERMISSION";
    private static WeakReference<SenderActivity> current = new WeakReference<>(null);
    private static final String FRAME_HASH = "241d9854d73afe66e5c77bda818d0ab7f4ae8a4c8d9a7d7f44af0b66f0e9fbdd";
    private UsbManager manager;
    private UsbDevice target;
    private Button permission, send;
    private TextView output;
    private byte[] frame;
    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private boolean running;
    private boolean initialize;
    private byte[] tables;
    private boolean rightPattern;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        current = new WeakReference<>(this);
        manager = getSystemService(UsbManager.class);
        initialize = getIntent().getBooleanExtra("initialize", false);
        rightPattern = "right".equals(getIntent().getStringExtra("pattern"));
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(28, 90, 28, 36);
        TextView title = new TextView(this);
        title.setText("PEAQ • Kendi kodlayıcımız: merkez kare");
        title.setTextSize(22);
        layout.addView(title);
        output = new TextView(this);
        output.setTextSize(15);
        layout.addView(output);
        permission = new Button(this);
        permission.setText("USB erişim iznini iste");
        permission.setOnClickListener(v -> requestPermission());
        layout.addView(permission);
        send = new Button(this);
        send.setText("Merkezdeki kareyi BİR KEZ gönder");
        send.setEnabled(false);
        send.setOnClickListener(v -> sendOnce());
        layout.addView(send);
        setContentView(layout);
        try {
            frame = readFrame();
            if (rightPattern) {
                title.setText("PEAQ • Bağımsız panel testi: sağdaki kare");
                send.setText("Sağdaki kareyi BİR KEZ gönder");
                if (initialize) throw new IOException("Sağ kare testi yalnızca hazır panelde çalışır");
            }
            if (initialize) {
                try (InputStream input = getAssets().open("video-tables.bin")) {
                    ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                    byte[] chunk = new byte[256];
                    int count;
                    while ((count = input.read(chunk)) != -1) {
                        buffer.write(chunk, 0, count);
                        if (buffer.size() > 138) throw new IOException("Table asset too large");
                    }
                    tables = buffer.toByteArray();
                }
                StringBuilder digest = new StringBuilder();
                for (byte item : MessageDigest.getInstance("SHA-256").digest(tables))
                    digest.append(String.format(java.util.Locale.ROOT, "%02x", item & 255));
                if (tables.length != 138 || !digest.toString().equals(
                    "a2460869e9c72f2f36b34a2788d10eb02caf8828b6234923ccd074017ce3472d"))
                    throw new IOException("Video table asset mismatch");
                title.setText("PEAQ • İkinci paneli başlat ve merkez kareyi gönder");
                send.setText("İkinci paneli başlat ve BİR KEZ gönder");
            }
            String path = getIntent().getStringExtra("target");
            for (UsbDevice device : manager.getDeviceList().values()) {
                if (device.getDeviceName().equals(path) && device.getVendorId() == 0x34c7
                    && device.getProductId() == 0x2114) target = device;
            }
            if (target == null) throw new IOException("Seçilen canlı USB aygıtı bulunamadı");
            log("Hedef: " + target.getDeviceName() + " • 34C7:2114\n"
                + "Kendi kodlayıcımızın " + (rightPattern ? "sağda" : "merkezde") + " beyaz kare görüntüsü: 129665 bayt.\n"
                + "Kayıtlı vendor paketi tekrar oynatılmıyor; çevrimdışı piksel doğrulaması geçti.\n"
                + (initialize ? "Önce EDID kontrolü; ardından video tabloları, çözünürlük ve durum komutları.\n"
                    + "Deneysel başlatma; firmware/reset komutu yok.\n"
                    : "Yalnızca bulk OUT 0x01; kontrol/firmware komutu yok.\n"
                    + "Bu test mevcut başlatılmış panel durumunu kullanır.\n")
                + "Gönderim kendiliğinden başlamaz; önce izin, sonra gönder düğmesi.\n");
            permission.setEnabled(!manager.hasPermission(target));
            send.setEnabled(manager.hasPermission(target));
        } catch (Exception error) {
            log("Hazırlık durdu: " + error.getMessage());
            permission.setEnabled(false);
        }
    }

    private byte[] readFrame() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (InputStream input = getAssets().open(rightPattern ? "own-right-frame.bin" : "own-center-frame.bin")) {
            byte[] chunk = new byte[4096];
            int count;
            while ((count = input.read(chunk)) != -1) {
                bytes.write(chunk, 0, count);
                if (bytes.size() > 256 * 1024) throw new IOException("Asset too large");
            }
        }
        byte[] value = bytes.toByteArray();
        StringBuilder hash = new StringBuilder();
        for (byte item : MessageDigest.getInstance("SHA-256").digest(value))
            hash.append(String.format(java.util.Locale.ROOT, "%02x", item & 255));
        String expected = rightPattern ? "83e1abc1a17c5f21a2cb7d7bf6b8966b7d8777e9db16e889447f516eebbfd590" : FRAME_HASH;
        if (value.length != 129665 || !expected.equals(hash.toString()))
            throw new IOException("Doğrulanmış test paketi eşleşmiyor");
        return value;
    }

    private void requestPermission() {
        if (target == null || running) return;
        Intent intent = new Intent(this, GrantReceiver.class).setAction(GRANT_ACTION);
        PendingIntent grant = PendingIntent.getBroadcast(this, 1, intent,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);
        manager.requestPermission(target, grant);
    }

    static void onGrant(UsbDevice device, boolean granted) {
        SenderActivity activity = current.get();
        if (activity == null || activity.target == null || device == null
            || !device.getDeviceName().equals(activity.target.getDeviceName())) return;
        boolean verified = granted && activity.manager.hasPermission(activity.target);
        activity.log(verified ? "USB izni alındı. Henüz veri gönderilmedi.\n" : "USB izni verilmedi.\n");
        activity.send.setEnabled(verified && !activity.running);
        activity.permission.setEnabled(!verified);
    }

    private void sendOnce() {
        if (running || target == null || !manager.hasPermission(target)) return;
        running = true;
        permission.setEnabled(false);
        send.setEnabled(false);
        log("Gönderim hazırlanıyor...\n");
        new Thread(() -> {
            UsbDeviceConnection connection = null;
            UsbInterface claimed = null;
            try {
                UsbDevice live = manager.getDeviceList().get(target.getDeviceName());
                if (live == null || live.getVendorId() != 0x34c7 || live.getProductId() != 0x2114)
                    throw new IOException("USB bağlantısı değişti; yeniden seçim gerekli");
                UsbEndpoint endpoint = null;
                UsbInterface selected = null;
                for (int i = 0; i < live.getInterfaceCount(); i++) {
                    UsbInterface candidate = live.getInterface(i);
                    for (int e = 0; e < candidate.getEndpointCount(); e++) {
                        UsbEndpoint found = candidate.getEndpoint(e);
                        if (found.getAddress() == 1 && found.getType() == UsbConstants.USB_ENDPOINT_XFER_BULK
                            && found.getDirection() == UsbConstants.USB_DIR_OUT) {
                            if (endpoint != null) throw new IOException("Belirsiz bulk uç noktası");
                            selected = candidate;
                            endpoint = found;
                        }
                    }
                }
                if (endpoint == null) throw new IOException("Beklenen OUT 0x01 yok");
                connection = manager.openDevice(live);
                if (connection == null) throw new IOException("USB açılamadı");
                if (!connection.claimInterface(selected, false))
                    throw new IOException("Arayüz başka uygulamada; zorla alınmadı");
                claimed = selected;
                final UsbDeviceConnection active = connection;
                final UsbEndpoint out = endpoint;
                if (initialize) {
                    if (live.getInterfaceCount() != 1 || selected.getId() != 0)
                        throw new IOException("Beklenmeyen arayüz");
                    EdidProbe.Report report = EdidProbe.read(
                        (t,r,v,i,d,n,ms) -> active.controlTransfer(t,r,v,i,d,n,ms), 0);
                    if (!report.fullHdDetailedTiming || report.width != 1920 || report.height != 1080)
                        throw new IOException("1920×1080 modu doğrulanmadı");
                    VideoSetup.initialize(
                        (t,r,v,i,d,n,ms) -> active.controlTransfer(t,r,v,i,d,n,ms), tables, cancelled::get);
                    log("Video tabloları ve 1920×1080 çözünürlük gönderildi; iki durum yanıtı sıfır.\n");
                }
                BulkWriter.Result result = BulkWriter.send(frame,
                    (data, offset, length, timeout) -> active.bulkTransfer(out, data, offset, length, timeout),
                    cancelled::get);
                log("Gönderildi: " + result.bytes + " bayt, " + result.calls + " bulk çağrısı.\n"
                    + "Pozitif dönüş, fiziksel görüntü doğrulaması yerine geçmez.\n");
            } catch (Exception error) {
                log("Test durdu: " + error.getMessage() + "\n");
            } finally {
                if (connection != null) {
                    if (claimed != null) connection.releaseInterface(claimed);
                    connection.close();
                }
                log("USB arayüzü kapatıldı. Tek seferlik test sona erdi.\n");
            }
        }, "peaq-one-shot").start();
    }

    private void log(String text) { runOnUiThread(() -> output.append(text)); }

    @Override protected void onDestroy() {
        cancelled.set(true);
        if (current.get() == this) current.clear();
        super.onDestroy();
    }
}
