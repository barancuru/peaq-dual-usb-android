package tr.curu.peaqsender;

import android.app.*;
import android.content.Intent;
import android.hardware.usb.*;
import android.os.Bundle;
import android.widget.*;
import java.io.IOException;
import java.lang.ref.WeakReference;

/** Reads only the selected attachment's EDID. No display initialization or bulk writes. */
public final class ProbeActivity extends Activity {
    static final String GRANT_ACTION = "tr.curu.peaqsender.PROBE_PERMISSION";
    private static WeakReference<ProbeActivity> current = new WeakReference<>(null);
    private UsbManager manager;
    private UsbDevice target;
    private TextView output;
    private Button permission;
    private boolean started;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        current = new WeakReference<>(this);
        manager = getSystemService(UsbManager.class);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(28, 90, 28, 36);
        TextView title = new TextView(this);
        title.setText("PEAQ • İkinci panel: yalnızca ekran bilgisi oku");
        title.setTextSize(22);
        layout.addView(title);
        output = new TextView(this);
        output.setTextSize(16);
        layout.addView(output);
        permission = new Button(this);
        permission.setText("USB izni ver ve yalnızca panel bilgisini oku");
        permission.setOnClickListener(v -> requestPermission());
        layout.addView(permission);
        setContentView(layout);
        String path = getIntent().getStringExtra("target");
        for (UsbDevice device : manager.getDeviceList().values()) {
            if (device.getDeviceName().equals(path) && device.getVendorId() == 0x34c7
                && device.getProductId() == 0x2114) target = device;
        }
        if (target == null) {
            log("Seçilen USB bağlantısı yok; okuma yapılmadı.\n");
            permission.setEnabled(false);
            return;
        }
        log("Hedef: " + target.getDeviceName() + "\n"
            + "İzin sonrası yalnızca EDID boyutu ve temel bloğu okunur.\n"
            + "Görüntü, firmware, başlatma veya bulk yazımı yok.\n"
            + "Üretici/seri bilgileri kaydedilmez veya gösterilmez.\n");
        if (manager.hasPermission(target)) probe();
    }
    private void requestPermission() {
        if (target == null || started) return;
        Intent intent = new Intent(this, ProbeGrantReceiver.class).setAction(GRANT_ACTION);
        manager.requestPermission(target, PendingIntent.getBroadcast(this, 2, intent,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE));
    }
    static void onGrant(UsbDevice device, boolean granted) {
        ProbeActivity activity = current.get();
        if (activity == null || activity.target == null || device == null
            || !device.getDeviceName().equals(activity.target.getDeviceName())) return;
        if (granted && activity.manager.hasPermission(activity.target)) activity.probe();
        else activity.log("USB izni verilmedi; okuma yapılmadı.\n");
    }
    private void probe() {
        if (started) return;
        started = true;
        permission.setEnabled(false);
        new Thread(() -> {
            UsbDeviceConnection connection = null;
            UsbInterface claimed = null;
            try {
                UsbDevice live = manager.getDeviceList().get(target.getDeviceName());
                if (live == null || live.getVendorId() != 0x34c7 || live.getProductId() != 0x2114
                    || live.getInterfaceCount() != 1 || live.getInterface(0).getId() != 0)
                    throw new IOException("Beklenen aygıt/arayüz değişti");
                UsbInterface selected = live.getInterface(0);
                connection = manager.openDevice(live);
                if (connection == null || !connection.claimInterface(selected, false))
                    throw new IOException("Arayüz açılamadı; zorla alınmadı");
                claimed = selected;
                final UsbDeviceConnection active = connection;
                EdidProbe.Report report = EdidProbe.read(
                    (type, request, value, index, data, length, timeout) ->
                        active.controlTransfer(type, request, value, index, data, length, timeout), selected.getId());
                log("EDID sağlama toplamı doğru. Bildirilen boyut: " + report.declaredBytes + " bayt.\n"
                    + "Tercih edilen ayrıntılı mod: " + report.width + "×" + report.height + "\n"
                    + "Temel blokta 1920×1080: " + (report.fullHdDetailedTiming ? "EVET" : "DOĞRULANMADI") + "\n");
            } catch (Exception error) {
                log("Okuma durdu: " + error.getMessage() + "\n");
            } finally {
                if (connection != null) {
                    if (claimed != null) connection.releaseInterface(claimed);
                    connection.close();
                }
                log("USB kapatıldı. Görüntü gönderilmedi.\n");
            }
        }, "peaq-edid-only").start();
    }
    private void log(String text) { runOnUiThread(() -> output.append(text)); }
    @Override protected void onDestroy() {
        if (current.get() == this) current.clear();
        super.onDestroy();
    }
}
