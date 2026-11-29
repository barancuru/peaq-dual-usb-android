package tr.curu.peaqdualusb;

import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;

import java.util.function.Consumer;

/** One attachment and its optional claim. All operations run on the activity thread. */
final class UsbSession {
    enum State { IDLE, OPEN, CLAIMED, ERROR, DETACHED }

    final UsbDevice device;
    final String label;
    State state = State.IDLE;
    private UsbDeviceConnection connection;
    private UsbInterface claimed;

    UsbSession(UsbDevice device, String label) {
        this.device = device;
        this.label = label;
    }

    boolean claim(UsbManager manager, UsbInterface iface, Consumer<String> log) {
        if (connection == null && !open(manager, log)) return false;
        try {
            if (connection.claimInterface(iface, false)) {
                claimed = iface;
                state = State.CLAIMED;
                log.accept(label + " claimInterface(" + iface.getId() + ", force=false)=true");
                return true;
            }
            log.accept(label + " claimInterface(" + iface.getId() + ", force=false)=false");
        } catch (RuntimeException e) {
            log.accept(label + " claimInterface error");
        }
        close(log, State.ERROR);
        return false;
    }

    boolean open(UsbManager manager, Consumer<String> log) {
        try {
            if (!manager.hasPermission(device)) {
                log.accept(label + " USB permission missing");
            } else {
                connection = manager.openDevice(device);
                if (connection != null) {
                    state = State.OPEN;
                    byte[] descriptors = connection.getRawDescriptors();
                    log.accept(label + " openDevice=OK, descriptor bytes="
                            + (descriptors == null ? "unavailable" : descriptors.length));
                    return true;
                }
                log.accept(label + " openDevice returned null");
            }
        } catch (RuntimeException e) {
            log.accept(label + " openDevice or descriptor read error");
        }
        close(log, State.ERROR);
        return false;
    }

    boolean release(Consumer<String> log) {
        if (claimed == null) return true;
        UsbInterface iface = claimed;
        claimed = null;
        state = State.OPEN;
        try {
            if (connection.releaseInterface(iface)) {
                log.accept(label + " interface released");
                return true;
            }
        } catch (RuntimeException e) {
            // Closing the connection also relinquishes the interface.
        }
        log.accept(label + " releaseInterface failed");
        return false;
    }

    void close(Consumer<String> log, State next) {
        if (connection != null) {
            if (!release(log) && next == State.IDLE) next = State.ERROR;
            UsbDeviceConnection closing = connection;
            connection = null;
            try {
                closing.close();
                log.accept(label + " connection closed");
            } catch (RuntimeException e) {
                log.accept(label + " close error");
                if (next == State.IDLE) next = State.ERROR;
            }
        }
        state = next;
    }
}
