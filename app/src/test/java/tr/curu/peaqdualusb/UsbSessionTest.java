package tr.curu.peaqdualusb;

import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class UsbSessionTest {
    private final UsbDevice device = mock(UsbDevice.class);
    private final UsbInterface iface = mock(UsbInterface.class);
    private final UsbManager manager = mock(UsbManager.class);
    private final UsbDeviceConnection connection = mock(UsbDeviceConnection.class);
    private final List<String> events = new ArrayList<>();
    private final UsbSession session = new UsbSession(device, "Panel 1");

    @Test
    public void deniedPermissionDoesNotOpenDevice() {
        assertFalse(session.claim(manager, iface, events::add));
        assertEquals(UsbSession.State.ERROR, session.state);
        verify(manager, never()).openDevice(device);
    }

    @Test
    public void failedClaimClosesConnectionWithoutReleasing() {
        when(manager.hasPermission(device)).thenReturn(true);
        when(manager.openDevice(device)).thenReturn(connection);
        assertFalse(session.claim(manager, iface, events::add));
        assertEquals(UsbSession.State.ERROR, session.state);
        verify(connection).claimInterface(iface, false);
        verify(connection, never()).releaseInterface(iface);
        verify(connection).close();
    }

    @Test
    public void detachingOneConnectionLeavesOtherClaimHeld() {
        UsbDevice secondDevice = mock(UsbDevice.class);
        UsbDeviceConnection secondConnection = mock(UsbDeviceConnection.class);
        UsbSession second = new UsbSession(secondDevice, "Panel 2");
        when(manager.hasPermission(device)).thenReturn(true);
        when(manager.hasPermission(secondDevice)).thenReturn(true);
        when(manager.openDevice(device)).thenReturn(connection);
        when(manager.openDevice(secondDevice)).thenReturn(secondConnection);
        when(connection.claimInterface(iface, false)).thenReturn(true);
        when(secondConnection.claimInterface(iface, false)).thenReturn(true);
        when(connection.releaseInterface(iface)).thenThrow(new IllegalStateException("/private/path"));

        assertTrue(session.claim(manager, iface, events::add));
        assertTrue(second.claim(manager, iface, events::add));
        session.close(events::add, UsbSession.State.DETACHED);
        session.close(events::add, UsbSession.State.DETACHED);

        assertEquals(UsbSession.State.DETACHED, session.state);
        assertEquals(UsbSession.State.CLAIMED, second.state);
        verify(connection).releaseInterface(iface);
        verify(connection).close();
        verify(secondConnection, never()).close();
        assertTrue(events.contains("Panel 1 releaseInterface failed"));
        assertFalse(String.join("\n", events).contains("/private/path"));
        second.close(events::add, UsbSession.State.IDLE);
        verify(secondConnection).close();
    }
}
