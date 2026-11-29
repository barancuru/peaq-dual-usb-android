// Run with node. Simulates the two platform overloads without Frida or USB.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const display = 'com.racertech.usbdisp.UsbVirtualDisplay';
let caller = { className: display, methodName: 'bulkTransfer' };
let expected;
let answer;
let calls = 0;
let backtraceError;
let clock = 0;
let pendingCall;
let threadId = 7;
let backtraceCalls = 0;
const wrapperHooks = Object.fromEntries(['controlTransfer', 'bulkTransfer', 'F', 'k'].map(name => [name, {
  call(receiver, ...args) { return pendingCall(); }
}]));
function invoke(overload) {
  const call = () => overload.implementation.apply(platform, expected);
  if (caller.className !== display) return call();
  pendingCall = call;
  return wrapperHooks[caller.methodName].implementation.call(platform);
}
const platform = {
  call(receiver, ...args) {
    assert.equal(receiver, platform);
    assert.deepEqual(args, expected);
    calls++;
    if (answer instanceof Error) throw answer;
    if (caller.methodName === 'controlTransfer') args[4][0] = 0x12;
    return answer;
  }
};
const control = { call: platform.call };
const bulk = { call: platform.call };
const otherControl = { call: platform.call };
const otherBulk = { call: platform.call };
const rpc = {};
const Java = {
  use(name) {
    if (name === 'android.os.SystemClock') return { elapsedRealtime: () => ++clock };
    if (name === display) return Object.fromEntries(Object.entries(wrapperHooks).map(([name, hook]) => [name, {overload: () => hook}]));
    return {
      controlTransfer: { overload: (...args) => args.length === 7 ? control : otherControl },
      bulkTransfer: { overload: (...args) => args.length === 5 ? bulk : otherBulk }
    };
  },
  perform(callback) { callback(); },
  backtrace() {
    backtraceCalls++;
    if (backtraceError) throw backtraceError;
    return { frames: [caller] };
  }
};
const source = fs.readFileSync(path.join(__dirname, 'usb_trace.js'), 'utf8');
vm.runInNewContext(source.replace("import Java from 'frida-java-bridge';", ''),
  { Java, rpc, Process: {getCurrentThreadId: () => threadId}, setTimeout() {} });

const endpoint = { getDirection: () => 0, getAddress: () => 1 };
const buffer = [0x11, 0x22, 0x33, 0x44];
expected = [endpoint, buffer, 1, 3, 100];
answer = 2;
assert.equal(invoke(bulk), 2);
assert.equal(rpc.exports.stop(), null);

rpc.exports.start('metadata');
assert.equal(invoke(bulk), 2);
const metadata = rpc.exports.stop();
assert.equal(metadata.records[0].hex, undefined);
assert.equal(metadata.bytes, 0);
const bulkSignature = 'bulkTransfer(android.hardware.usb.UsbEndpoint,[B,int,int,int)';
assert.equal(metadata.diagnostics.overloads[bulkSignature].intercepted, 1);
assert.equal(metadata.diagnostics.overloads[bulkSignature].matched, 1);
assert.equal(Object.keys(rpc.exports.hooks()).length, 4);
rpc.exports.start('control');
assert.equal(invoke(bulk), 2);
assert.equal(rpc.exports.stop().records[0].hex, undefined);

rpc.exports.start('test-image');
assert.equal(invoke(bulk), 2);
assert.deepEqual(buffer, [0x11, 0x22, 0x33, 0x44]);
caller = { className: display, methodName: 'controlTransfer' };
expected = [0xc1, 0x40, 0, 0, [0, 0], 2, 100];
answer = 1;
assert.equal(invoke(control), 1);
expected = [0xc1, 0x41, 1, 0, [0, 0], 2, 100];
assert.equal(invoke(control), 1);
const trace = rpc.exports.stop();
assert.equal(trace.records.length, 3);
assert.equal(trace.records[0].hex, '2233');
assert.equal(trace.records[1].hex, '12');
assert.equal(trace.records[2].hex, undefined);
assert.ok(trace.records.every(record => record.exit_ms >= record.enter_ms));
assert.ok(trace.records.every(record => record.buffer === undefined));

rpc.exports.start('control');
expected = [0xc1, 0x41, 0, 0, [0, 0], 2, 100];
assert.equal(invoke(control), 1);
expected = [0xc1, 0x41, 0, 0, [0, 0, 0], 3, 100];
assert.equal(invoke(control), 1);
const controlTrace = rpc.exports.stop();
assert.equal(controlTrace.records[0].site, 'display-control-wrapper');
assert.equal(controlTrace.records[0].hex, '12');
assert.equal(controlTrace.records[1].hex, undefined);

rpc.exports.start('metadata');
answer = new Error('original transfer threw');
assert.throws(() => invoke(control), error => error === answer);
assert.equal(rpc.exports.stop().reason, 'transfer-exception');
assert.equal(calls, 9);

rpc.exports.start('metadata');
caller = { className: 'example.NativeCaller', methodName: 'run', methodFlags: 0x100 };
expected = [endpoint, buffer, 3, 100];
answer = 2;
assert.equal(invoke(otherBulk), 2);
assert.equal(invoke(otherBulk), 2);
const filtered = rpc.exports.stop();
const shortBulk = 'bulkTransfer(android.hardware.usb.UsbEndpoint,[B,int,int)';
assert.equal(filtered.records.length, 0);
assert.equal(filtered.diagnostics.overloads[shortBulk].unmatched, 2);
assert.equal(filtered.diagnostics.unmatched_stacks.length, 0);
assert.equal(filtered.diagnostics.stack_sampling, false);

rpc.exports.start('metadata');
backtraceError = new Error('backtrace unavailable');
assert.equal(invoke(otherBulk), 2);
const failed = rpc.exports.stop();
assert.equal(failed.reason, 'user-stop');
assert.equal(failed.diagnostics.observer_errors.backtrace, 0);
assert.equal(failed.diagnostics.overloads[shortBulk].intercepted, 1);
assert.equal(failed.records.length, 0);
assert.equal(backtraceCalls, 0);
assert.ok(Object.values(rpc.exports.contexts()).every(hook => hook.installed));

// A throwing wrapper must not tag subsequent unrelated calls on its thread.
caller = {className: display, methodName: 'bulkTransfer'};
answer = new Error('wrapper propagation');
assert.throws(() => invoke(bulk), error => error === answer);
caller = {className: 'example.Other', methodName: 'run'};
answer = 2;
rpc.exports.start('metadata');
assert.equal(invoke(bulk), 2);
const afterThrow = rpc.exports.stop();
assert.equal(afterThrow.records.length, 0);
assert.equal(afterThrow.diagnostics.overloads[bulkSignature].unmatched, 1);

// Nested wrapper contexts restore their parent and do not leak across threads.
expected = [endpoint, buffer, 0, 4, 100];
answer = 4;
rpc.exports.start('metadata');
pendingCall = () => {
  threadId = 8;
  assert.equal(bulk.implementation.apply(platform, expected), 4);
  threadId = 7;
  const outerCall = pendingCall;
  pendingCall = () => bulk.implementation.apply(platform, expected);
  assert.equal(wrapperHooks.bulkTransfer.implementation.call(platform), 4);
  pendingCall = outerCall;
  // Outer controlTransfer context must be restored; a bulk call there is out of scope.
  assert.equal(bulk.implementation.apply(platform, expected), 4);
  return 99;
};
assert.equal(wrapperHooks.controlTransfer.implementation.call(platform), 99);
const nested = rpc.exports.stop();
assert.equal(nested.records.length, 1);
assert.equal(nested.records[0].site, 'display-bulk-wrapper');
assert.equal(nested.diagnostics.overloads[bulkSignature].matched, 1);
assert.equal(nested.diagnostics.overloads[bulkSignature].unmatched, 2);
console.log('USB observer smoke test passed');
