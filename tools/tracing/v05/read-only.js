import Java from 'frida-java-bridge';
rpc.exports.inspect = () => new Promise((resolve, reject) => Java.perform(() => {
  try {
    const application = Java.use('android.app.ActivityThread').currentApplication();
    const manager = Java.cast(application.getSystemService('usb'), Java.use('android.hardware.usb.UsbManager'));
    const iterator = manager.getDeviceList().values().iterator();
    const devices = [];
    while (iterator.hasNext()) {
      const device = Java.cast(iterator.next(), Java.use('android.hardware.usb.UsbDevice'));
      devices.push({ vid: device.getVendorId(), pid: device.getProductId(),
        interfaces: device.getInterfaceCount(), permission: manager.hasPermission.overload('android.hardware.usb.UsbDevice').call(manager, device) });
    }
    const connection = Java.use('android.hardware.usb.UsbDeviceConnection');
    const overloads = Object.fromEntries(['controlTransfer', 'bulkTransfer'].map(method =>
      [method, connection[method].overloads.map(item => item.argumentTypes.map(type => type.className))]));
    const index = Java.use('android.app.ActivityManager$RunningServiceInfo');
    const activityManager = Java.cast(application.getSystemService('activity'), Java.use('android.app.ActivityManager'));
    const services = activityManager.getRunningServices(100);
    let mirroringService = null;
    for (let n = 0; n < services.size(); n++) {
      const service = Java.cast(services.get(n), index);
      if (String(service.service.value.getClassName()) === 'com.racertech.usbdisp.jxService') {
        mirroringService = { foreground: service.foreground.value };
      }
    }
    resolve({ package: String(application.getPackageName()), devices, overloads, mirroringService });
  } catch (error) { reject(error); }
}));
