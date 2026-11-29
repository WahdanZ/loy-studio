// Transport tests: stop-and-wait ACKs (swnd = 1), retries, disconnect handling, cancel, and the
// Capacitor / Web Bluetooth adapters, all against fake radios (no hardware needed).

import { test } from 'node:test';
import assert from 'node:assert/strict';

import {
  BLE_NOTIFY_CHAR_UUID,
  BLE_SERVICE_UUID,
  BLE_WRITE_CHAR_UUID,
  FLAG_CHECKSUM,
  RESP_TYPE_SET_ACK,
} from '../protocol/constants.js';
import { PacketParser, buildFrame } from '../protocol/framing.js';
import { bytesOf, concat } from '../protocol/bytes.js';
import * as c from '../protocol/commands.js';
import {
  AckTimeout,
  BleTransport,
  MockTransport,
  TransferCancelled,
  recommendProfile,
} from '../protocol/transport.js';
import { CapacitorBleAdapter, WebBluetoothAdapter, looksLikeDisplay } from '../protocol/adapters.js';
import { fakeGif } from './inputs.mjs';

const tick = () => new Promise((r) => setTimeout(r, 0));

/** Fake panel behind the adapter interface: reassembles writes, ACKs each frame in 20-byte notifications. */
class FakePanelAdapter {
  constructor({ ackDelayMs = 1, dropAcks = false, dropLinkAfterFrames = Infinity, failConnect = null, mtu = null } = {}) {
    Object.assign(this, { ackDelayMs, dropAcks, dropLinkAfterFrames, failConnect, mtu });
    this.connected = false;
    this.writes = [];
    this.frames = [];
    this.unacked = 0;
    this.maxUnacked = 0;
    this.calls = [];
    this._parser = new PacketParser();
  }

  get isConnected() {
    return this.connected;
  }

  async connect(id, onDisconnect) {
    this.calls.push('connect');
    if (this.failConnect) throw this.failConnect;
    this.connected = true;
    this._onDisconnect = onDisconnect;
  }

  async startNotifications(onData) {
    this.calls.push('startNotifications');
    this._onData = onData;
  }

  async stopNotifications() {
    this.calls.push('stopNotifications');
  }

  async disconnect() {
    this.calls.push('disconnect');
    this.connected = false;
  }

  async write(chunk, withResponse) {
    if (!this.connected) throw new Error('not connected');
    this.writes.push({ len: chunk.length, withResponse });
    for (const pkt of this._parser.feed(chunk)) {
      this.frames.push(pkt);
      this.unacked += 1;
      this.maxUnacked = Math.max(this.maxUnacked, this.unacked);
      if (this.frames.length >= this.dropLinkAfterFrames) {
        setTimeout(() => {
          this.connected = false;
          this._onDisconnect();
        }, 1);
        continue;
      }
      if (this.dropAcks || !(pkt.flags & 0x40)) {
        if (!(pkt.flags & 0x40)) this.unacked -= 1;
        continue;
      }
      const ack = buildFrame(bytesOf(0), pkt.sno, RESP_TYPE_SET_ACK, FLAG_CHECKSUM | 1);
      setTimeout(() => {
        this.unacked -= 1;
        for (let i = 0; i < ack.length; i += 20) this._onData(ack.slice(i, i + 20));
      }, this.ackDelayMs);
    }
  }
}

const fastOpts = { connectSettleMs: 0, notifySettleMs: 0, retryBackoffMs: 0 };

test('multi-frame upload is stop-and-wait: never more than one frame in flight (swnd = 1)', async () => {
  const radio = new FakePanelAdapter();
  const t = new BleTransport(radio, { ...fastOpts, profile: 'ys_l_fast' });
  await t.connect('panel');
  const frames = c.buildGifProgramFrames(fakeGif(6000), 64, 64, { startSno: t.nextSno() });
  assert.ok(frames.length > 5);

  const progress = [];
  const results = await t.sendFrames(frames, { label: 'GIF', progressCb: (n, total) => progress.push([n, total]) });

  assert.equal(radio.maxUnacked, 1);
  assert.equal(radio.frames.length, frames.length);
  assert.ok(results.every((r) => r.status === 'ok'));
  assert.deepEqual(progress.at(-1), [frames.length, frames.length]);
  assert.ok(radio.writes.every((w) => w.len <= 180 && w.withResponse === false));
  assert.equal(t.transfer.percent, 100);
  assert.equal(t.transfer.active, false);
});

test('connect enables FFF1 notifications after connecting', async () => {
  const radio = new FakePanelAdapter();
  await new BleTransport(radio, fastOpts).connect('panel');
  assert.deepEqual(radio.calls, ['connect', 'startNotifications']);
});

test('a failed connect disconnects before rethrowing (no half-open link)', async () => {
  const radio = new FakePanelAdapter({ failConnect: new Error('GATT error 133') });
  await assert.rejects(new BleTransport(radio, fastOpts).connect('panel'), /GATT error 133/);
  assert.ok(radio.calls.includes('disconnect'));
});

test('a missing ACK retries the frame, then fails with AckTimeout', async () => {
  const radio = new FakePanelAdapter({ dropAcks: true });
  const t = new BleTransport(radio, fastOpts);
  await t.connect('panel');
  await assert.rejects(t.sendFrames([c.cmdSetPower(true, 1)], { timeoutMs: 20 }), AckTimeout);
  assert.equal(radio.frames.length, t.profile.retries);
  assert.equal(t.transferErrors.length, t.profile.retries);
});

test('a dropped link fails the pending ACK at once instead of waiting for the timeout', async () => {
  const radio = new FakePanelAdapter({ dropLinkAfterFrames: 2 });
  const t = new BleTransport(radio, fastOpts);
  let dropped = false;
  t.setDisconnectCallback(() => (dropped = true));
  await t.connect('panel');
  const frames = c.buildGifProgramFrames(fakeGif(5000), 64, 64);
  const started = Date.now();
  await assert.rejects(t.sendFrames(frames, { timeoutMs: 10000 }), /BLE link dropped/);
  assert.ok(Date.now() - started < 2000);
  assert.ok(dropped);
  assert.equal(radio.frames.length, 2); // no retries on a dead link
});

test('cancelTransfer stops between frames', async () => {
  const radio = new FakePanelAdapter();
  const t = new BleTransport(radio, fastOpts);
  await t.connect('panel');
  const frames = c.buildGifProgramFrames(fakeGif(6000), 64, 64);
  const run = t.sendFrames(frames, { progressCb: (n) => n === 2 && t.cancelTransfer() });
  await assert.rejects(run, TransferCancelled);
  assert.equal(radio.frames.length, 2);
  assert.equal(t.transfer.cancelled, true);
});

test('unacked frames (FLAG_NO_ACK) resolve without waiting', async () => {
  const radio = new FakePanelAdapter({ dropAcks: true });
  const t = new BleTransport(radio, fastOpts);
  await t.connect('panel');
  const res = await t.sendFrame(c.cmdRtDrawRect(0, 0, 1, 1, [1, 2, 3], { unack: true }), { timeoutMs: 20 });
  assert.equal(res, null);
});

test('unsolicited device events reach the unsolicited callback', async () => {
  const radio = new FakePanelAdapter();
  const t = new BleTransport(radio, fastOpts);
  const events = [];
  t.setUnsolicitedCallback((e) => events.push(e));
  await t.connect('panel');
  radio._onData(buildFrame(concat(bytesOf(4, 2, 0, 0)), 999, 6, FLAG_CHECKSUM | 1));
  assert.equal(events.length, 1);
  assert.equal(events[0].unsolicited, true);
  assert.deepEqual(events[0].data.power, { on: false, type: 0 });
});

test('MTU caps the chunk size; safe_ack writes with response', async () => {
  const radio = new FakePanelAdapter({ mtu: 100 });
  radio.connect = async function connect(id, onDis) {
    this.connected = true;
    this._onDisconnect = onDis;
  };
  Object.defineProperty(radio, 'mtu', { value: 100 });
  const t = new BleTransport(radio, { ...fastOpts, profile: 'safe_ack' });
  await t.connect('panel');
  assert.equal(t.effectiveChunkSize, 97);
  await t.sendFrame(c.buildGifProgramFrames(fakeGif(500), 64, 64)[0]);
  assert.ok(radio.writes.every((w) => w.len <= 97 && w.withResponse === true));
});

test('setProfile refuses sliding-window profiles (CLAUDE.md constraint 2)', () => {
  const t = new BleTransport(new FakePanelAdapter(), fastOpts);
  for (const name of ['ys_l_swnd3', 'balanced', 'fast']) assert.throws(() => t.setProfile(name), /sliding window/);
  assert.throws(() => t.setProfile('nope'), /Unknown BLE profile/);
  assert.equal(t.setProfile('ys_l_fast').swndMax, 1);
});

test('recommendProfile never picks a sliding-window profile', () => {
  assert.equal(recommendProfile('YS2214L'), 'ys_l_fast');
  assert.equal(recommendProfile('EXYS-AS1234'), 'conservative');
  assert.equal(recommendProfile(''), 'conservative');
});

test('nextSno wraps 65535 -> 1', () => {
  const t = new MockTransport();
  t._sno = 65535;
  assert.equal(t.nextSno(), 65535);
  assert.equal(t.nextSno(), 1);
});

test('MockTransport answers GET and tracks SET state', async () => {
  const t = new MockTransport();
  await t.connect();
  await t.sendFrame(c.cmdSetBrightness(5));
  await t.sendFrame(c.cmdSetRotation(180));
  const info = await t.sendFrame(c.cmdGetDevInfoAll(2));
  assert.equal(info.data.dev_info.id_dev, 'YS00000001');
  assert.deepEqual(info.data.param_dev, { width: 64, height: 64, type_color: null, gray: null });
  assert.deepEqual(info.data.light, { level: 5 });
  assert.equal(t.rotation, 180);
});

// --- adapters --------------------------------------------------------------------------------

test('looksLikeDisplay matches name prefixes or the FFF0 service', () => {
  assert.ok(looksLikeDisplay('YS2214L'));
  assert.ok(looksLikeDisplay('TL-1'));
  assert.ok(looksLikeDisplay('', ['0000FFF0-0000-1000-8000-00805F9B34FB']));
  assert.ok(!looksLikeDisplay('AirPods'));
});

function fakeBleClient() {
  const log = [];
  const client = {
    log,
    initialize: async (opts) => log.push(['initialize', opts]),
    requestLEScan: async (_opts, cb) => {
      log.push(['scan']);
      cb({ device: { deviceId: 'A', name: 'YS1L' }, rssi: -70 });
      cb({ device: { deviceId: 'B', name: 'Speaker' }, rssi: -40 });
      cb({ device: { deviceId: 'C' }, localName: 'TL9', rssi: -50 });
    },
    stopLEScan: async () => log.push(['stopScan']),
    connect: async (id, onDis) => {
      log.push(['connect', id]);
      client.drop = onDis;
    },
    getMtu: async () => 185,
    startNotifications: async (id, svc, chr, cb) => {
      log.push(['notify', id, svc, chr]);
      client.emit = (bytes) => cb(new DataView(Uint8Array.from(bytes).buffer));
    },
    stopNotifications: async (id, svc, chr) => log.push(['stopNotify', id, svc, chr]),
    write: async (id, svc, chr, dv) => log.push(['write', id, svc, chr, new Uint8Array(dv.buffer, dv.byteOffset, dv.byteLength)]),
    writeWithoutResponse: async (id, svc, chr, dv) =>
      log.push(['writeNR', id, svc, chr, new Uint8Array(dv.buffer, dv.byteOffset, dv.byteLength)]),
    disconnect: async (id) => log.push(['disconnect', id]),
  };
  return client;
}

test('CapacitorBleAdapter: scan filters panels, talks FFF0/FFF1/FFF2 and round-trips an ACK', async () => {
  const ble = fakeBleClient();
  const adapter = new CapacitorBleAdapter(ble);
  const found = await adapter.scan({ timeoutMs: 1 });
  assert.deepEqual(found.map((d) => d.deviceId), ['C', 'A']);

  const t = new BleTransport(adapter, fastOpts);
  await t.connect('A');
  assert.equal(t.negotiatedMtu, 185);
  assert.equal(t.effectiveChunkSize, 180);
  assert.deepEqual(ble.log.find((l) => l[0] === 'notify'), ['notify', 'A', BLE_SERVICE_UUID, BLE_NOTIFY_CHAR_UUID]);

  const frame = c.cmdSetPower(true, 42);
  const pending = t.sendFrame(frame);
  await tick();
  const write = ble.log.find((l) => l[0] === 'writeNR');
  assert.equal(write[3], BLE_WRITE_CHAR_UUID);
  assert.deepEqual([...write[4]], [...frame]);
  ble.emit(buildFrame(bytesOf(0), 42, RESP_TYPE_SET_ACK, FLAG_CHECKSUM | 1));
  assert.equal((await pending).status, 'ok');

  await t.disconnect();
  assert.deepEqual(ble.log.slice(-2).map((l) => l[0]), ['stopNotify', 'disconnect']);
});

test('CapacitorBleAdapter: a native disconnect fails the in-flight ACK', async () => {
  const ble = fakeBleClient();
  const t = new BleTransport(new CapacitorBleAdapter(ble), fastOpts);
  await t.connect('A');
  const pending = t.sendFrame(c.cmdSetPower(true, 7), { timeoutMs: 10000 });
  await tick();
  ble.drop('A');
  await assert.rejects(pending, /BLE link dropped/);
  assert.equal(t.isConnected, false);
});

test('WebBluetoothAdapter: picker filters and GATT wiring', async () => {
  const listeners = {};
  const writes = [];
  const notifyChar = {
    addEventListener: (ev, fn) => (listeners[ev] = fn),
    removeEventListener: () => {},
    startNotifications: async () => {},
    stopNotifications: async () => {},
  };
  const writeChar = {
    writeValueWithoutResponse: async (v) => writes.push(['nr', v]),
    writeValueWithResponse: async (v) => writes.push(['r', v]),
  };
  const gatt = {
    connected: false,
    connect: async () => {
      gatt.connected = true;
      return {
        getPrimaryService: async (uuid) => {
          assert.equal(uuid, BLE_SERVICE_UUID);
          return { getCharacteristic: async (u) => (u === BLE_WRITE_CHAR_UUID ? writeChar : notifyChar) };
        },
      };
    },
    disconnect: () => (gatt.connected = false),
  };
  let requestOpts;
  const device = { id: 'dev1', name: 'YS1L', gatt, addEventListener: () => {}, removeEventListener: () => {} };
  const bluetooth = { requestDevice: async (opts) => ((requestOpts = opts), device) };

  const adapter = new WebBluetoothAdapter(bluetooth);
  assert.deepEqual(await adapter.requestDevice(), { deviceId: 'dev1', name: 'YS1L' });
  assert.deepEqual(requestOpts.filters, [{ namePrefix: 'YS' }, { namePrefix: 'TL' }, { services: [BLE_SERVICE_UUID] }]);

  const t = new BleTransport(adapter, fastOpts);
  await t.connect('dev1');
  const pending = t.sendFrame(c.cmdSetMirror(true, 5));
  await tick();
  assert.equal(writes[0][0], 'nr');
  const ack = buildFrame(bytesOf(0), 5, RESP_TYPE_SET_ACK, FLAG_CHECKSUM | 1);
  listeners.characteristicvaluechanged({ target: { value: new DataView(ack.buffer) } });
  assert.equal((await pending).status, 'ok');
  await t.disconnect();
  assert.equal(gatt.connected, false);
});

test('WebBluetoothAdapter: clear error when the browser has no Web Bluetooth', () => {
  assert.throws(() => new WebBluetoothAdapter(undefined), /not available/);
});

// --- CapacitorBleAdapter start-up failures (iOS plugin quirks) ---------------------------------

test('CapacitorBleAdapter: initialize that never settles (iOS Simulator) fails fast with a clear message', async () => {
  const ble = { ...fakeBleClient(), initialize: () => new Promise(() => {}) };
  const adapter = new CapacitorBleAdapter(ble, { initTimeoutMs: 20 });
  await assert.rejects(adapter.scan({ timeoutMs: 1 }), /Bluetooth is not available/);
});

test('CapacitorBleAdapter: Bluetooth switched off is reported, and a retry works once it is on', async () => {
  let on = false;
  const ble = { ...fakeBleClient(), isEnabled: async () => on };
  const adapter = new CapacitorBleAdapter(ble);
  await assert.rejects(adapter.scan({ timeoutMs: 1 }), /Bluetooth is turned off/);
  on = true;
  assert.equal((await adapter.scan({ timeoutMs: 1 })).length, 2);
});

test('CapacitorBleAdapter: denied permission gets a Settings hint; init can be retried', async () => {
  let calls = 0;
  const ble = {
    ...fakeBleClient(),
    initialize: async () => {
      calls += 1;
      if (calls === 1) throw new Error('BLE permission denied');
    },
  };
  const adapter = new CapacitorBleAdapter(ble);
  await assert.rejects(adapter.scan({ timeoutMs: 1 }), /Settings → LOY Studio → Bluetooth/);
  assert.equal((await adapter.scan({ timeoutMs: 1 })).length, 2);
  assert.equal(calls, 2);
});

test('CapacitorBleAdapter: a panel whose name only arrives in a later report is still found', async () => {
  const ble = fakeBleClient();
  ble.requestLEScan = async (opts, cb) => {
    assert.equal(opts.allowDuplicates, true);
    cb({ device: { deviceId: 'P' }, rssi: -61 }); // advertisement without the name yet
    cb({ device: { deviceId: 'P' }, localName: 'YS6200000000L', rssi: -60 }); // scan response
    cb({ device: { deviceId: 'P' }, rssi: -58 }); // later report without the name: keep it
    cb({ device: { deviceId: 'Q' }, rssi: -40 }); // never named: not a panel
  };
  const found = await new CapacitorBleAdapter(ble).scan({ timeoutMs: 1 });
  assert.deepEqual(found, [{ deviceId: 'P', name: 'YS6200000000L', rssi: -58 }]);
});
