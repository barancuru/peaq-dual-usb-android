package tr.curu.peaqdualusb;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public final class UsbPermissionReceiver extends BroadcastReceiver {
    public static final String ACTION = "tr.curu.peaqdualusb.USB_PERMISSION";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (ACTION.equals(intent.getAction())) {
            MainActivity.notifyPermissionResult(intent);
        }
    }
}
