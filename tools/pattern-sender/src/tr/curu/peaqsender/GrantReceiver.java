package tr.curu.peaqsender;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;

public final class GrantReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        if (!SenderActivity.GRANT_ACTION.equals(intent.getAction())) return;
        UsbDevice device = intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice.class);
        SenderActivity.onGrant(device, intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false));
    }
}
