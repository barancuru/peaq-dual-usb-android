package tr.curu.peaqdualusb;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Typeface;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.UUID;

public final class MainActivity extends Activity {
    private static final int EXPORT_LOG = 1;
    private static WeakReference<MainActivity> currentActivity = new WeakReference<>(null);

    private final LinkedHashMap<String, UsbSession> sessions = new LinkedHashMap<>();
    private final ArrayDeque<UsbSession> permissionQueue = new ArrayDeque<>();
    private final ArrayDeque<String> events = new ArrayDeque<>();
    private UsbManager usbManager;
    private UsbSession pendingSession;
    private PendingIntent pendingPermission;
    private Uri permissionToken;
    private TextView output;
    private int attachmentNumber;
    private String exportSnapshot;

    private final BroadcastReceiver usbEvents = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            UsbDevice device = getDevice(intent);
            if (device != null && UsbManager.ACTION_USB_DEVICE_DETACHED.equals(intent.getAction())) {
                detach(device.getDeviceName());
            }
            refresh();
            requestNextPermission();
            render();
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        currentActivity = new WeakReference<>(this);
        usbManager = getSystemService(UsbManager.class);
        buildUi();
        IntentFilter filter = new IntentFilter(UsbManager.ACTION_USB_DEVICE_ATTACHED);
        filter.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(usbEvents, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(usbEvents, filter);
        }
        if (state != null) exportSnapshot = state.getString("export");
        scan();
    }

    @Override
    protected void onResume() {
        super.onResume();
        scan();
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("export", exportSnapshot);
    }

    @Override
    protected void onDestroy() {
        unregisterReceiver(usbEvents);
        permissionQueue.clear();
        clearPendingPermission();
        closeAll();
        if (currentActivity.get() == this) currentActivity.clear();
        super.onDestroy();
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(24, 24, 24, 24);
        if (Build.VERSION.SDK_INT >= 30) {
            scroll.setOnApplyWindowInsetsListener((view, insets) -> {
                var bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return insets;
            });
        }
        scroll.addView(root);
        TextView title = new TextView(this);
        title.setText("PEAQ Dual USB • Tanılama v0.3");
        title.setTextSize(20);
        root.addView(title);
        addButton(root, "USB aygıtlarını tara", v -> scan());
        addButton(root, "USB erişim izinlerini al", v -> requestPermissions());
        addButton(root, "Bağımsız arayüz erişimini test et", v -> probe());
        addButton(root, "İki arayüzü aynı anda aç ve tut", v -> claimBoth());
        addButton(root, "Bağlantıları kapat", v -> {
            closeAll();
            render();
        });
        addButton(root, "Temizlenmiş günlüğü kopyala", v -> {
            getSystemService(ClipboardManager.class).setPrimaryClip(
                    ClipData.newPlainText("PEAQ USB diagnostic", report(false)));
            Toast.makeText(this, "Günlük kopyalandı", Toast.LENGTH_SHORT).show();
        });
        addButton(root, "Temizlenmiş günlüğü dosyaya kaydet", v -> exportLog());

        output = new TextView(this);
        output.setTextSize(13);
        output.setTypeface(Typeface.MONOSPACE);
        output.setTextIsSelectable(true);
        root.addView(output);
        setContentView(scroll);
    }

    private void addButton(LinearLayout root, String title, View.OnClickListener listener) {
        Button button = new Button(this);
        button.setText(title);
        button.setAllCaps(false);
        button.setOnClickListener(listener);
        root.addView(button);
    }

    private void refresh() {
        var devices = usbManager.getDeviceList();
        for (String path : sessions.keySet().toArray(new String[0])) {
            UsbDevice device = devices.get(path);
            if (device == null || !isTarget(device)) detach(path);
        }
        devices.values().stream().filter(MainActivity::isTarget)
                .sorted(Comparator.comparing(UsbDevice::getDeviceName))
                .forEach(device -> sessions.computeIfAbsent(device.getDeviceName(), path -> {
                    UsbSession session = new UsbSession(device, "Panel " + ++attachmentNumber);
                    log(session.label + " attached");
                    return session;
                }));
    }

    private static boolean isTarget(UsbDevice device) {
        return device.getVendorId() == 0x34C7 && device.getProductId() == 0x2114;
    }

    private void detach(String path) {
        UsbSession session = sessions.remove(path);
        if (session == null) return;
        permissionQueue.remove(session);
        if (pendingSession == session) clearPendingPermission();
        session.close(this::log, UsbSession.State.DETACHED);
        log(session.label + " detached");
    }

    private void scan() {
        refresh();
        requestNextPermission();
        render();
    }

    private void requestPermissions() {
        refresh();
        if (pendingSession == null) {
            for (UsbSession session : sessions.values()) {
                if (!usbManager.hasPermission(session.device)) permissionQueue.add(session);
            }
        }
        requestNextPermission();
        render();
    }

    private void requestNextPermission() {
        while (pendingSession == null && !permissionQueue.isEmpty()) {
            UsbSession session = permissionQueue.remove();
            if (usbManager.hasPermission(session.device)) continue;
            permissionToken = Uri.parse("peaq-usb:permission/" + UUID.randomUUID());
            Intent callback = new Intent(this, UsbPermissionReceiver.class)
                    .setAction(UsbPermissionReceiver.ACTION).setData(permissionToken);
            pendingPermission = PendingIntent.getBroadcast(this, 0, callback,
                    PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_ONE_SHOT);
            pendingSession = session;
            try {
                usbManager.requestPermission(session.device, pendingPermission);
                log(session.label + " permission requested");
            } catch (RuntimeException e) {
                log(session.label + " permission request failed");
                clearPendingPermission();
            }
        }
    }

    private void clearPendingPermission() {
        if (pendingPermission != null) pendingPermission.cancel();
        pendingPermission = null;
        pendingSession = null;
        permissionToken = null;
    }

    static void notifyPermissionResult(Intent intent) {
        MainActivity activity = currentActivity.get();
        if (activity != null) activity.handlePermissionResult(intent);
    }

    private void handlePermissionResult(Intent intent) {
        if (pendingSession == null || !permissionToken.equals(intent.getData())) return;
        UsbSession session = pendingSession;
        clearPendingPermission();
        UsbDevice device = getDevice(intent);
        boolean granted = device != null && device.getDeviceName().equals(session.device.getDeviceName())
                && intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                && usbManager.hasPermission(session.device);
        log(session.label + (granted ? " permission granted" : " permission denied or unavailable"));
        scan();
    }

    @SuppressWarnings("deprecation")
    private static UsbDevice getDevice(Intent intent) {
        if (Build.VERSION.SDK_INT >= 33) {
            return intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice.class);
        }
        return intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
    }

    private void probe() {
        refresh();
        log("Independent interface probe");
        for (UsbSession session : sessions.values()) {
            if (session.state == UsbSession.State.CLAIMED) {
                log(session.label + " already held; close before probing");
                continue;
            }
            // Use a temporary session so a failed interface can be followed by another probe.
            boolean success = true;
            for (int i = 0; i < Math.max(1, session.device.getInterfaceCount()); i++) {
                UsbSession probe = new UsbSession(session.device, session.label);
                if (probe.open(usbManager, this::log) && session.device.getInterfaceCount() > 0) {
                    if (probe.claim(usbManager, session.device.getInterface(i), this::log)) {
                        probe.close(this::log, UsbSession.State.IDLE);
                    }
                } else {
                    probe.close(this::log, UsbSession.State.ERROR);
                }
                success &= probe.state == UsbSession.State.IDLE;
            }
            session.state = success ? UsbSession.State.IDLE : UsbSession.State.ERROR;
        }
        render();
    }

    private void claimBoth() {
        refresh();
        closeAll();
        log("Simultaneous dual claim");
        if (sessions.size() != 2) {
            log("FAIL: expected exactly two panels");
        } else {
            boolean bothClaimed = true;
            for (UsbSession session : sessions.values()) {
                if (session.device.getInterfaceCount() == 0) {
                    session.state = UsbSession.State.ERROR;
                    log(session.label + " has no interface");
                    bothClaimed = false;
                    break;
                }
                if (!session.claim(usbManager, session.device.getInterface(0), this::log)) {
                    bothClaimed = false;
                    break;
                }
            }
            if (bothClaimed) {
                log("PASS: both USB interfaces held simultaneously");
            } else {
                log("FAIL: dual claim rolled back");
                for (UsbSession session : sessions.values()) {
                    if (session.state == UsbSession.State.CLAIMED) {
                        session.close(this::log, UsbSession.State.IDLE);
                    }
                }
            }
        }
        render();
    }

    private void closeAll() {
        for (UsbSession session : sessions.values()) session.close(this::log, UsbSession.State.IDLE);
    }

    private void log(String message) {
        if (events.size() == 120) events.removeFirst();
        events.addLast(message);
    }

    private void render() {
        output.setText(report(true));
    }

    private String report(boolean local) {
        StringBuilder text = new StringBuilder("PEAQ v0.3 | USB 34C7:2114 | API ");
        text.append(Build.VERSION.SDK_INT).append(" | Panels: ").append(sessions.size()).append('\n');
        for (UsbSession session : sessions.values()) {
            UsbDevice device = session.device;
            boolean permission = usbManager.hasPermission(device);
            text.append('\n').append(session.label).append(" | ").append(session.state)
                    .append(" | permission=").append(permission).append('\n');
            if (local) {
                text.append(device.getDeviceName()).append(" | deviceId=").append(device.getDeviceId())
                        .append(" | ").append(device.getManufacturerName()).append(' ')
                        .append(device.getProductName()).append('\n');
                if (permission) {
                    try {
                        text.append("serial=").append(device.getSerialNumber()).append('\n');
                    } catch (SecurityException e) {
                        text.append("serial unavailable\n");
                    }
                }
            }
            for (int i = 0; i < device.getInterfaceCount(); i++) {
                UsbInterface iface = device.getInterface(i);
                text.append("  interface=").append(iface.getId()).append(" alt=")
                        .append(iface.getAlternateSetting()).append(" class=").append(iface.getInterfaceClass())
                        .append(" subclass=").append(iface.getInterfaceSubclass())
                        .append(" protocol=").append(iface.getInterfaceProtocol()).append('\n');
                for (int j = 0; j < iface.getEndpointCount(); j++) {
                    UsbEndpoint ep = iface.getEndpoint(j);
                    text.append("    endpoint=0x").append(Integer.toHexString(ep.getAddress()))
                            .append(ep.getDirection() == UsbConstants.USB_DIR_IN ? " IN" : " OUT")
                            .append(" type=").append(ep.getType()).append(" maxPacket=")
                            .append(ep.getMaxPacketSize()).append(" interval=").append(ep.getInterval())
                            .append('\n');
                }
            }
        }
        text.append("\nSession events\n");
        for (String event : events) text.append(event).append('\n');
        return text.toString();
    }

    private void exportLog() {
        exportSnapshot = report(false);
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("text/plain")
                .putExtra(Intent.EXTRA_TITLE, "peaq-usb-diagnostics.txt");
        try {
            startActivityForResult(intent, EXPORT_LOG);
        } catch (ActivityNotFoundException e) {
            exportSnapshot = null;
            Toast.makeText(this, "Dosya seçici bulunamadı", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != EXPORT_LOG) return;
        String snapshot = exportSnapshot;
        exportSnapshot = null;
        if (result != RESULT_OK || data == null || data.getData() == null || snapshot == null) return;
        try (OutputStream stream = getContentResolver().openOutputStream(data.getData())) {
            if (stream == null) throw new IOException("No output stream");
            stream.write(snapshot.getBytes(StandardCharsets.UTF_8));
        } catch (IOException | RuntimeException e) {
            Toast.makeText(this, "Günlük kaydedilemedi", Toast.LENGTH_SHORT).show();
            return;
        }
        Toast.makeText(this, "Günlük kaydedildi", Toast.LENGTH_SHORT).show();
    }
}
