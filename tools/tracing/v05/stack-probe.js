import Java from 'frida-java-bridge';
rpc.exports.inspect = () => new Promise(resolve => Java.perform(() => {
  const result = {};
  try {
    result.fridaFrames = Java.backtrace({limit: 8}).frames.map(f => ({class: f.className, method: f.methodName}));
  } catch (error) {
    result.fridaError = String(error).slice(0, 240);
  }
  try {
    result.javaFrames = Array.from(Java.use('java.lang.Thread').currentThread().getStackTrace()).map(f => ({class: String(f.getClassName()), method: String(f.getMethodName()), native: Boolean(f.isNativeMethod())}));
  } catch (error) {
    result.javaError = String(error).slice(0, 240);
  }
  resolve(result);
}));
