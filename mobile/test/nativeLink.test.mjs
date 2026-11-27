// Android path: the BLE link lives in the native LoyDisplay service and is shared with native jobs.
// A fake plugin stands in for android/.../display/LoyDisplayPlugin.kt and answers like the panel.
import { test } from 'node:test';
import assert from 'node:assert/strict';

import { createLocalServer, memoryStorage } from '../localapi/server.js';
import { NativeDisplayAdapter, nativeDisplaySession } from '../protocol/adapters.js';
import { BleTransport } from '../protocol/transport.js';
import { PacketParser, buildFrame } from '../protocol/framing.js';
import { FLAG_CHECKSUM, RESP_TYPE_SET_ACK, TLV } from '../protocol/constants.js';
import { bytesOf } from '../protocol/bytes.js';
import * as c from '../protocol/commands.js';

const tick = () => new Promise((r) => setTimeout(r, 0));
const fastBle = { connectSettleMs: 0, notifySettleMs: 0, retryBackoffMs: 0 };
const b64 = (u8) => Buffer.from(u8).toString('base64');
const unb64 = (s) => new Uint8Array(Buffer.from(s, 'base64'));

const fakeBleClient = () => ({
  initialize: async () => {},
  isEnabled: async () => true,
  requestLEScan: async (_o, cb) => cb({ device: { deviceId: 'AA:BB', name: 'YS2214L' }, rssi: -60 }),
  stopLEScan: async () => {},
});

/** Fake LoyDisplay plugin: one session holder at a time, ACKs every complete frame. */
function fakeLoyDisplay({ autoAck = true } = {}) {
  const listeners = {};
  const log = [];
  const parser = new PacketParser();
  const p = {
    log,
    nativeState: { connected: false, activeSlot: null },
    holder: null,
    frames: [],
    emit: (event, data) => listeners[event] && listeners[event](data),
    addListener: async (event, cb) => {
      listeners[event] = cb;
      return { remove() {} };
    },
    connect: async ({ deviceId }) => {
      log.push(['connect', deviceId]);
      p.nativeState.connected = true;
      p.nativeState.deviceId = deviceId;
      return { mtu: 247, alreadyConnected: false };
    },
    disconnect: async () => {
      log.push(['disconnect']);
      p.nativeState.connected = false;
    },
    write: async ({ value }) => {
      if (p.holder === 'native') throw new Error('The display is busy with another action.');
      for (const pkt of parser.feed(unb64(value))) {
        p.frames.push(pkt.raw);
        if (!autoAck) continue;
        const ack = buildFrame(bytesOf(0), pkt.sno, RESP_TYPE_SET_ACK, FLAG_CHECKSUM | 1);
        setTimeout(() => p.emit('notify', { value: b64(ack) }), 0);
      }
    },
    acquireSession: async () => {
      assert.equal(p.holder, null, 'session acquired twice');
      p.holder = 'js';
      log.push(['acquire']);
      return { sessionId: '7', state: { ...p.nativeState } };
    },
    releaseSession: async ({ sessionId, state }) => {
      assert.equal(sessionId, '7');
      p.holder = null;
      log.push(['release', state || null]);
      if (state) Object.assign(p.nativeState, state);
    },
    publishState: async ({ state }) => log.push(['publish', state]),
    status: async () => ({ ...p.nativeState }),
  };
  return p;
}

test('NativeDisplayAdapter: connects through the service and round-trips an ACK via notify events', async () => {
  const plugin = fakeLoyDisplay();
  const t = new BleTransport(new NativeDisplayAdapter(fakeBleClient(), plugin), fastBle);
  await t.connect('AA:BB');
  assert.deepEqual(plugin.log[0], ['connect', 'AA:BB']);
  assert.equal(t.negotiatedMtu, 247);
  assert.equal(t.effectiveChunkSize, 180);
  const ack = await t.sendFrame(c.cmdSetPower(true, 42));
  assert.equal(ack.status, 'ok');
  assert.equal(ack.sno, 42);
  assert.deepEqual([...plugin.frames[0]], [...c.cmdSetPower(true, 42)]);
  await t.disconnect();
  assert.deepEqual(plugin.log.at(-1), ['disconnect']);
});

test('NativeDisplayAdapter: a link drop reported by the service fails the in-flight ACK at once', async () => {
  const plugin = fakeLoyDisplay({ autoAck: false });
  const t = new BleTransport(new NativeDisplayAdapter(fakeBleClient(), plugin), fastBle);
  await t.connect('AA:BB');
  const pending = t.sendFrame(c.cmdSetPower(true, 7), { timeoutMs: 10000 });
  await tick();
  plugin.emit('disconnected', {});
  await assert.rejects(pending, /BLE link dropped/);
  assert.equal(t.isConnected, false);
});

function androidServer(plugin, storage = memoryStorage()) {
  const adapter = new NativeDisplayAdapter(fakeBleClient(), plugin);
  const server = createLocalServer({
    storage,
    platform: {
      source: 'Android',
      catalog: { categories: [], gifs: {} },
      hwClockBg: {},
      scan: async () => [],
      createAdapter: () => adapter,
      transportOptions: fastBle,
      session: nativeDisplaySession(plugin),
      keepLinkOnShutdown: true,
      loadGif: async () => null,
    },
  });
  return server;
}

const call = (server, method, url, body) => server.request(method, url, body === undefined ? '' : JSON.stringify(body));

/** 1-based slot of the last dispatch frame the panel received. */
function lastDispatchSlot(frames) {
  for (let i = frames.length - 1; i >= 0; i--) {
    const f = frames[i];
    if (f[10] === TLV.DISPATCH) return f[13] + 1;
  }
  return null;
}

test('every locked operation holds the native session, and hands the panel state back on release', async () => {
  const plugin = fakeLoyDisplay();
  const server = androidServer(plugin);
  const res = await call(server, 'POST', '/api/connect', { address: 'AA:BB', name: 'YS2214L' });
  assert.equal(res.status, 200, JSON.stringify(res.json));
  assert.deepEqual(plugin.log.slice(0, 2), [['acquire'], ['connect', 'AA:BB']]);
  const rel = plugin.log.find((l) => l[0] === 'release');
  assert.equal(rel[1].name, 'YS2214L');
  assert.equal(plugin.holder, null);

  const up = await call(server, 'POST', '/api/send_text', { text: 'hi' });
  assert.equal(up.status, 200, JSON.stringify(up.json));
  const lastRelease = plugin.log.filter((l) => l[0] === 'release').at(-1)[1];
  assert.equal(lastRelease.activeSlot, up.json.slot);
  // The notification learns what is playing.
  assert.ok(plugin.log.some((l) => l[0] === 'publish' && l[1].nowPlaying));
});

test('a slot switched by a native job (widget) is picked up: the next upload goes to the hidden slot', async () => {
  const plugin = fakeLoyDisplay();
  const server = androidServer(plugin);
  await call(server, 'POST', '/api/connect', { address: 'AA:BB', name: 'YS2214L' });
  const first = await call(server, 'POST', '/api/send_text', { text: 'a' });
  assert.equal(first.json.slot, 2);
  // While the app was closed the widget uploaded to Slot 1 and switched to it.
  plugin.nativeState.activeSlot = 1;
  const next = await call(server, 'POST', '/api/send_text', { text: 'b' });
  assert.equal(next.json.slot, 2, 'Slot 1 is live, so the upload must go to Slot 2');
  assert.equal(lastDispatchSlot(plugin.frames), 2);
});

test('closing the page keeps the native link (the service owns it)', async () => {
  const plugin = fakeLoyDisplay();
  const server = androidServer(plugin);
  await call(server, 'POST', '/api/connect', { address: 'AA:BB', name: 'YS2214L' });
  await server.shutdown();
  assert.ok(!plugin.log.some((l) => l[0] === 'disconnect'));
});

test('the simulator does not push its fake panel state to the native service', async () => {
  const plugin = fakeLoyDisplay();
  const server = androidServer(plugin);
  await call(server, 'POST', '/api/connect', { mock: true, name: 'YS-SIM' });
  await call(server, 'POST', '/api/send_text', { text: 'x' });
  assert.ok(plugin.log.filter((l) => l[0] === 'release').every((l) => l[1] === null));
  assert.ok(!plugin.log.some((l) => l[0] === 'publish'));
});

test('the native session is released even when the operation fails', async () => {
  const plugin = fakeLoyDisplay();
  const server = androidServer(plugin);
  await call(server, 'POST', '/api/connect', { address: 'AA:BB', name: 'YS2214L' });
  plugin.holder = null;
  plugin.write = async () => {
    throw new Error('The display is busy with another action.');
  };
  const res = await call(server, 'POST', '/api/control', { action: 'power', on: false });
  assert.equal(res.status >= 400, true);
  assert.equal(plugin.holder, null);
});

test('a mode picked on the widget shows in the open app, and the next upload uses the other slot', async () => {
  const plugin = fakeLoyDisplay();
  const server = androidServer(plugin);
  await call(server, 'POST', '/api/connect', { address: 'AA:BB', name: 'YS2214L' });
  const events = [];
  server.subscribe((event, data) => events.push([event, data]));
  assert.equal((await call(server, 'POST', '/api/send_text', { text: 'a' })).json.slot, 2);

  // The widget showed Coding in Slot 1 (DisplayHub.presentBundledGif), stored it, and broadcast its state.
  plugin.nativeState.activeSlot = 1;
  server.applyNativeState({
    connected: true, nativeChange: true, activeSlot: 1, tempAlertActive: false, inModalMode: false,
    powerOn: true, brightness: 7, nowPlaying: 'Coding', nowPlayingKind: 'gif',
    nowPlayingPreview: '/gifs/10_mode_coding.gif', nowPlayingSource: 'Widget',
  });
  assert.equal(server.state.activeSlot, 1);
  assert.equal(server.state.brightness, 7);
  assert.equal(server.state.nowPlaying.title, 'Coding');
  assert.equal(server.state.nowPlaying.preview_url, '/gifs/10_mode_coding.gif');
  assert.equal(server.state.nowPlaying.source, 'Widget');
  assert.ok(events.some(([e, d]) => e === 'status_update' && d.now_playing && d.now_playing.title === 'Coding'));

  const next = await call(server, 'POST', '/api/send_text', { text: 'b' });
  assert.equal(next.json.slot, 2, 'the widget made Slot 1 live, so the app uploads to Slot 2');
});

test('the snapshot sent to the native side carries what the widget needs', async () => {
  const plugin = fakeLoyDisplay();
  const server = androidServer(plugin);
  await call(server, 'POST', '/api/connect', { address: 'AA:BB', name: 'YS2214L' });
  await call(server, 'POST', '/api/send_text', { text: 'hello' });
  const snap = plugin.log.filter((l) => l[0] === 'release').at(-1)[1];
  for (const key of ['name', 'activeSlot', 'tempAlertActive', 'inModalMode', 'powerOn', 'brightness', 'nowPlaying', 'nowPlayingKind', 'nowPlayingPreview', 'nowPlayingSource']) {
    assert.ok(key in snap, `missing ${key}`);
  }
  assert.ok(!snap.nowPlayingPreview.startsWith('data:'), 'no big data: previews over the bridge');
});

test('native state never touches the simulator', async () => {
  const plugin = fakeLoyDisplay();
  const server = androidServer(plugin);
  await call(server, 'POST', '/api/connect', { mock: true, name: 'YS-SIM' });
  const before = server.state.activeSlot;
  server.applyNativeState({ activeSlot: before === 1 ? 2 : 1, nowPlaying: 'Coding', nowPlayingSource: 'Widget' });
  assert.equal(server.state.activeSlot, before);
  assert.notEqual(server.state.nowPlaying.title, 'Coding');
});
