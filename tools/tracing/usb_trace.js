/* Loaded only into the user's diagnostic copy. Capture starts disarmed. */
import Java from 'frida-java-bridge';

let clock;
let ready = false;
let active = null;
let completed = null;
const MAX_RECORDS = 4096;
const MAX_BYTES = 512 * 1024;
const MAX_MS = 15000;
const MODES = ['metadata', 'control', 'test-image'];
const DISPLAY = 'com.racertech.usbdisp.UsbVirtualDisplay';
const CONNECTION = 'android.hardware.usb.UsbDeviceConnection';
const ENDPOINT = 'android.hardware.usb.UsbEndpoint';
const installed = {};
const contexts = new Map();
const contextHooks = {};

rpc.exports = {
  status() {
    return { ready, state: active ? 'active' : completed ? 'awaiting-stop' : 'idle' };
  },
  hooks() {
    return installed;
  },
  contexts() {
    return contextHooks;
  },
  start(mode) {
    if (!ready || active || completed) throw new Error('tracer is not idle and ready');
    if (!MODES.includes(mode)) throw new Error('invalid capture mode');
    const capture = { mode, records: [], bytes: 0, started: clock.elapsedRealtime(), reason: null, pending: 0 };
    if (mode === 'metadata') {
      capture.diagnostics = {
        overloads: Object.fromEntries(Object.entries(installed).map(([name, hook]) => [
          name, { installed: hook.installed, intercepted: 0, matched: 0, unmatched: 0, exceptions: 0 }
        ])),
        unmatched_stacks: [],
        observer_errors: { deadline: 0, backtrace: 0, context: 0, describe: 0, result: 0 }
      };
      capture.diagnostics.call_site_tracking = 'reviewed-wrapper-context';
      capture.diagnostics.stack_sampling = false;
    }
    active = capture;
    setTimeout(() => {
      if (active === capture) seal(capture, 'time-limit');
    }, MAX_MS);
  },
  stop() {
    if (active) seal(active, active.pending ? 'stop-during-transfer' : 'user-stop');
    if (completed && completed.pending) throw new Error('transfer still in flight, retry stop');
    const result = completed;
    completed = null;
    return result;
  }
};

function seal(capture, reason) {
  capture.reason = reason;
  completed = capture;
  active = null;
}

function allowedControlBytes(event) {
  // EDID data and version strings can identify the device. Keep setup metadata only.
  if (event.type === 0xc1) {
    return event.value === 0 && event.length === 2 && [0x40, 0x41, 0x44].includes(event.request);
  }
  if (event.type !== 0x41) return false;
  switch (event.request) {
    case 0x81: return event.value === 0 && event.length === 4;
    case 0x82:
    case 0x8b: return event.length === 2;
    case 0x83: return [1, 2, 3].includes(event.value) && event.length === 138;
    default: return false;
  }
}

function snapshot(buffer, offset, length, budget) {
  if (length === 0) return '';
  if (length > budget || !buffer || offset < 0 || length < 0 || offset + length > buffer.length) {
    return null;
  }
  const hex = [];
  for (let i = offset; i < offset + length; i++) {
    hex.push((buffer[i] & 0xff).toString(16).padStart(2, '0'));
  }
  return hex.join('');
}

function hook(name, overload, describe, sites) {
  overload.implementation = function (...args) {
    const capture = active;
    const diagnostics = capture?.diagnostics;
    const counts = diagnostics?.overloads[name];
    let event;
    let before;
    let buffer;
    let phase = 'deadline';
    try {
      if (capture && clock.elapsedRealtime() - capture.started >= MAX_MS) seal(capture, 'time-limit');
      if (active && active === capture && (describe || diagnostics)) {
        if (counts) counts.intercepted++;
        phase = 'context';
        const caller = contexts.get(Process.getCurrentThreadId());
        const site = describe && caller && sites[caller];
        if (counts) {
          if (site) {
            counts.matched++;
          } else {
            counts.unmatched++;
          }
        }
        phase = 'describe';
        if (site) {
          if (capture.records.length === MAX_RECORDS) {
            seal(capture, 'record-limit');
          } else {
            event = describe(args);
            buffer = event.buffer;
            delete event.buffer;
            event.site = site;
            event.sequence = capture.records.length;
            event.enter_ms = clock.elapsedRealtime();
            capture.records.push(event);
            capture.pending++;
            const collectPayload = event.kind === 'bulk'
              ? capture.mode === 'test-image' && event.direction === 'out'
              : capture.mode !== 'metadata' && allowedControlBytes(event);
            if (collectPayload) {
              if (event.direction === 'out') {
                before = snapshot(buffer, event.offset, event.length, MAX_BYTES - capture.bytes);
              }
              event.payload_requested = true;
            }
          }
        }
      }
    } catch (_) {
      if (diagnostics) diagnostics.observer_errors[phase]++;
      if (active === capture && capture) seal(capture, 'observer-error');
    }

    try {
      const result = overload.call(this, ...args);
      if (event) {
        try {
          event.result = result;
          event.exit_ms = clock.elapsedRealtime();
          if (event.payload_requested && active === capture && result > 0) {
            const length = Math.min(result, event.length);
            const hex = event.direction === 'in'
              ? snapshot(buffer, event.offset, length, MAX_BYTES - capture.bytes)
              : (before == null ? null : before.slice(0, length * 2));
            if (hex === null || capture.bytes + hex.length / 2 > MAX_BYTES) {
              seal(capture, 'payload-unavailable-or-limit');
            } else {
              event.hex = hex;
              capture.bytes += hex.length / 2;
            }
          }
        } catch (_) {
          if (diagnostics) diagnostics.observer_errors.result++;
          if (active === capture) seal(capture, 'observer-error');
        }
      }
      return result;
    } catch (error) {
      if (counts && active === capture) counts.exceptions++;
      if (event) {
        event.threw = true;
        if (active === capture) seal(capture, 'transfer-exception');
      }
      throw error;
    } finally {
      if (event && event.sequence !== undefined) capture.pending--;
    }
  };
}

function install(usb, method, args, describe = null, sites = {}) {
  const name = method + '(' + args.join(',') + ')';
  try {
    hook(name, usb[method].overload(...args), describe, sites);
    installed[name] = { installed: true, records: describe !== null };
    return true;
  } catch (_) {
    installed[name] = { installed: false, records: describe !== null, error: 'hook-install-failed' };
    return false;
  }
}

function installContext(display, method, args) {
  const name = DISPLAY + '.' + method;
  try {
    const overload = display[method].overload(...args);
    overload.implementation = function (...values) {
      const thread = Process.getCurrentThreadId();
      const previous = contexts.get(thread);
      contexts.set(thread, name);
      try {
        return overload.call(this, ...values);
      } finally {
        if (previous === undefined) contexts.delete(thread);
        else contexts.set(thread, previous);
      }
    };
    contextHooks[name] = { installed: true };
    return true;
  } catch (_) {
    contextHooks[name] = { installed: false, error: 'context-hook-install-failed' };
    return false;
  }
}

Java.perform(() => {
  const usb = Java.use(CONNECTION);
  clock = Java.use('android.os.SystemClock');
  const display = Java.use(DISPLAY);
  const contextReady = [
    installContext(display, 'controlTransfer', ['int', 'int', 'int', 'int', '[B', 'int', 'int']),
    installContext(display, 'bulkTransfer', ['[B', 'int', 'int']),
    installContext(display, 'F', ['int', 'int']),
    installContext(display, 'k', [CONNECTION, ENDPOINT])
  ].every(Boolean);
  const control = install(usb, 'controlTransfer', ['int', 'int', 'int', 'int', '[B', 'int', 'int'],
    ([type, request, value, index, buffer, length, timeout_ms]) => ({
      kind: 'control', direction: type & 0x80 ? 'in' : 'out',
      type, request, value, index, buffer, offset: 0, length, timeout_ms
    }), {
      [DISPLAY + '.controlTransfer']: 'display-control-wrapper',
      [DISPLAY + '.F']: 'direct-resolution',
      [DISPLAY + '.k']: 'endpoint-recovery'
    });
  const bulk = install(usb, 'bulkTransfer', [ENDPOINT, '[B', 'int', 'int', 'int'],
    ([endpoint, buffer, offset, length, timeout_ms]) => ({
      kind: 'bulk', direction: endpoint.getDirection() === 0 ? 'out' : 'in',
      endpoint: endpoint.getAddress(), buffer, offset, length, timeout_ms
    }), { [DISPLAY + '.bulkTransfer']: 'display-bulk-wrapper' });
  // Overloads can delegate to one another. Report separate invocation counts
  // and leave transfer records to the reviewed sites.
  install(usb, 'controlTransfer', ['int', 'int', 'int', 'int', '[B', 'int', 'int', 'int']);
  install(usb, 'bulkTransfer', [ENDPOINT, '[B', 'int', 'int']);
  ready = control && bulk && contextReady;
});
