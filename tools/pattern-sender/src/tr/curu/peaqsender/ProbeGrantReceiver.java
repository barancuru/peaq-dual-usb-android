package tr.curu.peaqsender;
import android.content.*;
import android.hardware.usb.*;

public final class ProbeGrantReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        if (!ProbeActivity.GRANT_ACTION.equals(intent.getAction())) return;
        ProbeActivity.onGrant(intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice.class),
            intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false));
    }
}
