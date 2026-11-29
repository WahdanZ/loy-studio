// Local API tests: the phone-side /api server, run against MockTransport and a fake BLE radio.
// Clock uploads are pinned byte for byte to app/server.py (fixtures from tools/gen_mobile_assets.py).

import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { readFileSync } from 'node:fs';

import { createLocalServer, memoryStorage } from '../localapi/server.js';
import { b64decode, b64encode, decodeYstp01 } from '../localapi/util.js';
import { PacketParser, buildFrame } from '../protocol/framing.js';
import { decodeTlvLength } from '../protocol/framing.js';
import { encodeYstp01 } from '../protocol/imageCodec.js';
import { FLAG_CHECKSUM, RESP_TYPE_SET_ACK, TLV } from '../protocol/constants.js';
import { bytesOf } from '../protocol/bytes.js';
import { genFrame } from './inputs.mjs';

const readJson = (rel) => JSON.parse(readFileSync(new URL(rel, import.meta.url), 'utf8'));
const catalog = readJson('../assets/catalog.json');
const hwClockBg = readJson('../assets/hw_clock_bg.json');
const golden = readJson('./fixtures/localapi_golden.json');
const GIF_DIR = new URL('../../gifs/', import.meta.url);

function makeServer(extra = {}) {
  const storage = extra.storage || memoryStorage();
  const server = createLocalServer({
    storage,
    platform: {
      source: 'iPhone',
      appVersion: 'test',
      catalog,
      hwClockBg,
      scan: async () => [{ name: 'YS2214L', address: 'dev-1', rssi: -50, uuids: [] }],
      createAdapter: () => {
        throw new Error('no BLE in this test');
      },
      loadGif: async (name) => {
        try {
          return new Uint8Array(readFileSync(new URL(name, GIF_DIR)));
        } catch {
          return null;
        }
      },
      ...extra.platform,
    },
  });
  return { server, storage };
}

const call = async (server, method, url, body) => {
  const res = await server.request(method, url, body === undefined ? '' : JSON.stringify(body));
  return res;
};

async function connectedMock() {
  const ctx = makeServer();
  const res = await call(ctx.server, 'POST', '/api/connect', { mock: true, name: 'YS-SIM' });
  assert.equal(res.status, 200, JSON.stringify(res.json));
  return { ...ctx, t: ctx.server.state.transport };
}

/** Decode a wire frame into { sno, tlvs: [[tag, Uint8Array]] }. */
function tlvs(frame) {
  const pkt = new PacketParser().feed(frame)[0];
  const out = [];
  let pos = 0;
  while (pos < pkt.payload.length) {
    const tag = pkt.payload[pos++];
    const [len, used] = decodeTlvLength(pkt.payload, pos);
    pos += used;
    out.push([tag, pkt.payload.slice(pos, pos + len)]);
    pos += len;
  }
  return { sno: pkt.sno, tlvs: out };
}
const findTlv = (frame, tag) => tlvs(frame).tlvs.find(([t]) => t === tag)?.[1];

/** The slot switch that follows an upload: [dispatchSlot, pgmPlayIndex]. */
function lastSwitch(t) {
  const frames = t.sentFrames;
  const dispatch = findTlv(frames.at(-2), TLV.DISPATCH);
  const play = findTlv(frames.at(-1), TLV.PGM_PLAY);
  return { dispatchSlot: dispatch[1] + 1, playModel: play[0], playIndex: play[1] };
}

// --- clock uploads match the Mac server byte for byte ---------------------------------------

for (const [shape, expected] of Object.entries(golden.hw_clock_frames)) {
  test(`hw_text_clock ${shape}: frames identical to app/server.py`, async () => {
    const { server, t } = await connectedMock();
    const res = await call(server, 'POST', '/api/hw_text_clock', { shape, sync_first: false });
    assert.equal(res.status, 200, JSON.stringify(res.json));
    const program = t.sentFrames.slice(1, 1 + expected.length);
    assert.equal(t.sentFrames.length, 1 + expected.length + 2, 'dev-info + program + dispatch + pgm_play');
    program.forEach((f, i) => {
      assert.equal(f.length, expected[i].len, `frame ${i} length`);
      assert.equal(createHash('sha256').update(f).digest('hex'), expected[i].sha256, `frame ${i} bytes`);
    });
  });
}

// --- double buffering (CLAUDE.md constraint 3 and 6) ----------------------------------------

test('uploads ping-pong Slot 2 -> 1 -> 2, each switched with dispatch + pgm_play(model=1, index=slot-1)', async () => {
  const { server, t, storage } = await connectedMock();
  const slots = [];
  for (const text of ['one', 'two', 'three']) {
    const before = t.sentFrames.length;
    const res = await call(server, 'POST', '/api/send_text', { text });
    assert.equal(res.status, 200, JSON.stringify(res.json));
    const program = t.sentFrames.slice(before, -2);
    // silent upload: no DISPATCH inside the program frames, and it is a Flash program (DATA_SAVE value 1)
    assert.ok(program.every((f) => !findTlv(f, TLV.DISPATCH)));
    assert.equal(findTlv(program[0], TLV.DATA_SAVE)[0], 1);
    const sw = lastSwitch(t);
    assert.equal(sw.dispatchSlot, res.json.slot);
    assert.deepEqual([sw.playModel, sw.playIndex], [1, res.json.slot - 1]);
    slots.push(res.json.slot);
  }
  assert.deepEqual(slots, [2, 1, 2]);
  assert.equal(storage.get('display_state').active_slot, 2);
});

test('delete_all makes the next upload re-create Slot 1 first', async () => {
  const { server } = await connectedMock();
  assert.equal((await call(server, 'POST', '/api/send_text', { text: 'a' })).json.slot, 2);
  await call(server, 'POST', '/api/send_text', { text: 'b' }); // now on slot 1
  assert.equal((await call(server, 'POST', '/api/control', { action: 'delete_all' })).status, 200);
  assert.equal((await call(server, 'POST', '/api/send_text', { text: 'c' })).json.slot, 1);
});

test('slot state survives an app restart (stored display state)', async () => {
  const { server, storage } = await connectedMock();
  await call(server, 'POST', '/api/send_text', { text: 'a' }); // slot 2 visible
  const again = makeServer({ storage });
  await call(again.server, 'POST', '/api/connect', { mock: true });
  assert.equal((await call(again.server, 'POST', '/api/send_text', { text: 'b' })).json.slot, 1);
});

test('game launch blanks the screen in RAM Slot 3; exit restores the live slot and deletes Slot 3', async () => {
  const { server, t } = await connectedMock();
  await call(server, 'POST', '/api/send_text', { text: 'live' }); // slot 2 visible
  const before = t.sentFrames.length;
  const res = await call(server, 'POST', '/api/control', { action: 'game_launch', game_id: 0 });
  assert.equal(res.status, 200, JSON.stringify(res.json));
  const sent = t.sentFrames.slice(before);
  assert.deepEqual([...findTlv(sent[0], TLV.DELETE)], [0, 2]); // delete Slot 3 first
  assert.equal(findTlv(sent[1], TLV.DATA_SAVE)[0], 0); // RAM program (data_save=1 -> value 0)
  assert.equal(findTlv(sent[1], TLV.ID_PRO)[0], 2); // Slot 3
  assert.equal(res.json.status.now_playing.title, 'Game · Snake');

  const before2 = t.sentFrames.length;
  await call(server, 'POST', '/api/control', { action: 'game_opt', opt: 'exit' });
  const exit = t.sentFrames.slice(before2);
  assert.equal(findTlv(exit[1], TLV.DISPATCH)[1] + 1, 2); // back to the live slot...
  assert.deepEqual([...findTlv(exit[2], TLV.PGM_PLAY)], [1, 1]);
  assert.deepEqual([...findTlv(exit[3], TLV.DELETE)], [0, 2]); // ...then Slot 3 is removed
  assert.equal(server.state.tempAlertActive, false);
});

test('a new upload during a game exits the game and cleans up Slot 3 after switching', async () => {
  const { server, t } = await connectedMock();
  await call(server, 'POST', '/api/control', { action: 'game_launch', game_id: 1 });
  const before = t.sentFrames.length;
  const res = await call(server, 'POST', '/api/send_text', { text: 'back to work' });
  const sent = t.sentFrames.slice(before);
  assert.equal(findTlv(sent[0], TLV.GAME)[0], 101); // exit the built-in game first
  assert.deepEqual([...findTlv(sent.at(-1), TLV.DELETE)], [0, 2]); // Slot 3 deleted last
  assert.equal(res.json.slot, 2);
  assert.equal(server.state.tempAlertActive, false);
});

// --- endpoints ------------------------------------------------------------------------------

test('GIF pack: list from the catalog, send a bundled GIF', async () => {
  const { server, t } = await connectedMock();
  const list = (await call(server, 'GET', '/api/gif_pack')).json;
  assert.ok(list.gifs.length >= 30);
  assert.ok(list.gifs.every((g) => g.url === `/gifs/${g.file}` && g.size > 0 && g.label));
  assert.deepEqual(list.categories.map((c) => c.id), ['work', 'chill', 'fun', 'seasonal']);

  const res = await call(server, 'POST', '/api/gif_pack/send', { file: '10_mode_coding.gif' });
  assert.equal(res.status, 200, JSON.stringify(res.json));
  assert.equal(res.json.status, undefined);
  assert.equal(server.state.nowPlaying.active_pin, 'pinCoding');
  assert.equal(server.state.nowPlaying.preview_url, '/gifs/10_mode_coding.gif');
  assert.ok(t.sentFrames.length > 5);

  assert.equal((await call(server, 'POST', '/api/gif_pack/send', { file: '../../etc/passwd' })).status, 404);
  assert.equal((await call(server, 'POST', '/api/gif_pack/send', {})).status, 400);
});

test('upload_frames: canvas upload, BMP preview, frame size checked', async () => {
  const { server } = await connectedMock();
  const frame = genFrame(64, 64, 0, 16);
  const ok = await call(server, 'POST', '/api/upload_frames', { width: 64, height: 64, frames: [b64encode(frame)] });
  assert.equal(ok.status, 200, JSON.stringify(ok.json));
  assert.equal(ok.json.ystp_bytes, encodeYstp01([frame], 64, 64).length);
  assert.match(server.state.nowPlaying.preview_url, /^data:image\/bmp;base64,/);

  const bad = await call(server, 'POST', '/api/upload_frames', { width: 64, height: 64, frames: [b64encode(new Uint8Array(10))] });
  assert.equal(bad.status, 500);
  assert.match(bad.json.error, /expected 12288/);
});

test('library: save, list newest first, delete, and broadcast library_update', async () => {
  const { server } = makeServer();
  const events = [];
  server.subscribe((event, data) => events.push([event, data]));
  const frame = b64encode(new Uint8Array(8 * 8 * 3));
  await call(server, 'POST', '/api/library', { id: 'a', name: 'First', width: 8, height: 8, frames: [frame] });
  await call(server, 'POST', '/api/library', { id: 'b', name: 'Second', width: 8, height: 8, frames: [frame] });
  assert.deepEqual((await call(server, 'GET', '/api/library')).json.items.map((i) => i.id), ['b', 'a']);
  await call(server, 'DELETE', '/api/library/a');
  assert.deepEqual((await call(server, 'GET', '/api/library')).json.items.map((i) => i.id), ['b']);
  assert.deepEqual(events.filter(([e]) => e === 'library_update').map(([, d]) => d.count), [1, 2, 1]);
});

test('control: brightness, power, rotation update the status everyone sees', async () => {
  const { server } = await connectedMock();
  const events = [];
  server.subscribe((event, data) => events.push(event));
  let res = await call(server, 'POST', '/api/control', { action: 'brightness', value: 99 });
  assert.equal(res.json.status.brightness, 15);
  res = await call(server, 'POST', '/api/control', { action: 'power', on: false });
  assert.equal(res.json.status.power_on, false);
  res = await call(server, 'POST', '/api/control', { action: 'rotate', degrees: 180 });
  assert.equal(server.state.transport.rotation, 180);
  assert.ok(events.filter((e) => e === 'status_update').length >= 3);
  assert.equal((await call(server, 'POST', '/api/control', { action: 'brightness' })).status, 400);
  assert.equal((await call(server, 'POST', '/api/control', { action: 'nope' })).status, 400);
  assert.equal((await call(server, 'POST', '/api/control', { action: 'ble_password', pwd_type: 1 })).status, 403);
});

test('countdown enters built-in mode; the next upload exits it first', async () => {
  const { server, t } = await connectedMock();
  const res = await call(server, 'POST', '/api/control', { action: 'countdown', minutes: 25 });
  assert.equal(res.json.status.now_playing.title, 'Timer 25:00');
  const before = t.sentFrames.length;
  await call(server, 'POST', '/api/send_text', { text: 'done' });
  assert.equal(findTlv(t.sentFrames[before], TLV.GAME)[0], 101);
});

test('uploads emit transfer_update progress events', async () => {
  const { server } = await connectedMock();
  const progress = [];
  server.subscribe((event, data) => event === 'transfer_update' && progress.push(data));
  await call(server, 'POST', '/api/gif_pack/send', { file: '03_matrix_rain.gif' });
  assert.ok(progress.length > 2);
  assert.equal(progress[0].active, true);
  assert.equal(progress.at(-1).active, false);
  assert.equal(progress.at(-1).percent, 100);
});

test('not connected: uploads and controls answer 400', async () => {
  const { server } = makeServer();
  assert.equal((await call(server, 'POST', '/api/send_text', { text: 'x' })).status, 400);
  assert.equal((await call(server, 'POST', '/api/control', { action: 'power', on: true })).status, 400);
  assert.equal((await call(server, 'POST', '/api/send_text', { text: '' })).status, 400);
});

test('Mac-only features answer 501 with a readable message; unknown paths 404; bad JSON 400', async () => {
  const { server } = makeServer();
  const r = await call(server, 'GET', '/api/work_schedule');
  assert.equal(r.status, 501);
  assert.match(r.json.error, /not available in the phone app/);
  assert.equal((await call(server, 'GET', '/api/update/check')).status, 501);
  assert.equal((await call(server, 'GET', '/api/nope')).status, 404);
  assert.equal((await server.request('POST', '/api/send_text', '{oops')).status, 400);
  assert.equal((await call(server, 'GET', '/api/auth/status')).json.authenticated, true);
});

test('ble_profile refuses sliding-window profiles', async () => {
  const { server } = await connectedMock();
  const get = (await call(server, 'GET', '/api/ble_profile')).json;
  assert.ok(Object.values(get.profiles).every((p) => p.swnd_max === 1));
  assert.equal((await call(server, 'POST', '/api/ble_profile', { profile: 'fast' })).status, 400);
  assert.equal((await call(server, 'POST', '/api/ble_profile', { profile: 'ys_l_fast' })).json.current, 'ys_l_fast');
});

test('hw_clock_preview returns a 64x64 BMP with the clock text drawn in', async () => {
  const { server } = makeServer();
  const res = await call(server, 'GET', '/api/hw_clock_preview/hw_neon_ring?color=%23ffffff');
  assert.equal(res.contentType, 'image/bmp');
  assert.equal(res.bytes.length, 54 + 64 * 64 * 3);
  assert.equal(String.fromCharCode(res.bytes[0], res.bytes[1]), 'BM');
  const white = [];
  for (let i = 54; i < res.bytes.length; i += 3) if (res.bytes[i] === 255 && res.bytes[i + 1] === 255 && res.bytes[i + 2] === 255) white.push(i);
  assert.ok(white.length > 20, 'time digits drawn in the requested color');
});

test('decodeYstp01 inverts encodeYstp01 for palette and 24-bit images', () => {
  for (const k of [2, 16, 200, 0]) {
    const frames = [genFrame(13, 7, 0, k), genFrame(13, 7, 1, k)];
    const back = decodeYstp01(encodeYstp01(frames, 13, 7));
    assert.deepEqual(back.frames.map((f) => [...f]), frames.map((f) => [...f]));
  }
});

test('b64 helpers round-trip and match Buffer', () => {
  for (const n of [0, 1, 2, 3, 4, 100]) {
    const bytes = Uint8Array.from({ length: n }, (_, i) => (i * 37) & 0xff);
    assert.equal(b64encode(bytes), Buffer.from(bytes).toString('base64'));
    assert.deepEqual([...b64decode(b64encode(bytes))], [...bytes]);
  }
});

// --- real BLE path through a fake radio ----------------------------------------------------

class AckingRadio {
  constructor({ failConnect = false } = {}) {
    this.failConnect = failConnect;
    this.connected = false;
    this.calls = [];
    this.parser = new PacketParser();
  }
  get isConnected() {
    return this.connected;
  }
  get mtu() {
    return 185;
  }
  async connect(_id, onDisconnect) {
    this.calls.push('connect');
    if (this.failConnect) throw new Error('GATT error 133');
    this.connected = true;
    this.onDisconnect = onDisconnect;
  }
  async startNotifications(onData) {
    this.onData = onData;
  }
  async stopNotifications() {}
  async disconnect() {
    this.calls.push('disconnect');
    this.connected = false;
  }
  async write(chunk) {
    for (const pkt of this.parser.feed(chunk)) {
      if (!(pkt.flags & 0x40)) continue;
      const ack = buildFrame(bytesOf(0), pkt.sno, RESP_TYPE_SET_ACK, FLAG_CHECKSUM | 1);
      setTimeout(() => this.onData(ack), 0);
    }
  }
}

const fastBle = { connectSettleMs: 0, notifySettleMs: 0, retryBackoffMs: 0 };

test('BLE connect: picks the YS*L profile, remembers the device, uploads over the radio', async () => {
  const radio = new AckingRadio();
  const { server, storage } = makeServer({ platform: { createAdapter: () => radio, transportOptions: fastBle } });
  const scan = await call(server, 'GET', '/api/scan?timeout=1');
  assert.equal(scan.json.devices[0].name, 'YS2214L');
  const res = await call(server, 'POST', '/api/connect', { address: 'dev-1', name: 'YS2214L' });
  assert.equal(res.status, 200, JSON.stringify(res.json));
  assert.equal(res.json.mode, 'ble');
  assert.equal(server.state.transport.profile.name, 'ys_l_fast');
  assert.deepEqual(storage.get('last_device'), { address: 'dev-1', name: 'YS2214L' });
  assert.equal((await call(server, 'POST', '/api/send_text', { text: 'hello' })).status, 200);
  await server.shutdown();
  assert.equal(radio.calls.at(-1), 'disconnect');
});

test('BLE connect failure: 500 and the link is torn down (CLAUDE.md #5)', async () => {
  const radio = new AckingRadio({ failConnect: true });
  const { server } = makeServer({ platform: { createAdapter: () => radio, transportOptions: fastBle } });
  const res = await call(server, 'POST', '/api/connect', { address: 'dev-1', name: 'YS2214L' });
  assert.equal(res.status, 500);
  assert.match(res.json.error, /GATT error 133/);
  assert.ok(radio.calls.includes('disconnect'));
  assert.equal(server.state.mode, 'disconnected');
});

test('concurrent uploads from two screens never share a slot', async () => {
  const { server } = await connectedMock();
  const results = await Promise.all(['a', 'b', 'c', 'd'].map((text) => call(server, 'POST', '/api/send_text', { text })));
  assert.deepEqual(results.map((r) => r.json.slot), [2, 1, 2, 1]);
});

// --- shim URL matching (Capacitor serves the page from capacitor://localhost) ---------------

import { isLocalSocket } from '../localapi/shim.js';

test('isLocalSocket: matches ws://<host>/ws for http and capacitor pages, nothing else', () => {
  const page = (href) => ({ location: new URL(href) });
  const cap = page('capacitor://localhost/');
  assert.ok(isLocalSocket(cap, 'ws://localhost/ws'));
  assert.ok(isLocalSocket(cap, 'ws://localhost/ws?token=abc'));
  assert.ok(isLocalSocket(page('http://127.0.0.1:18431/'), 'ws://127.0.0.1:18431/ws'));
  assert.ok(isLocalSocket(page('https://loy.local/'), 'wss://loy.local/ws'));
  assert.ok(!isLocalSocket(cap, 'ws://example.com/ws'));
  assert.ok(!isLocalSocket(cap, 'ws://localhost/other'));
  assert.ok(!isLocalSocket(page('http://127.0.0.1:18431/'), 'ws://127.0.0.1:9999/ws'));
});

// --- temporary alerts in RAM Slot 3 (port of _flash_temporary_gif) ---------------------------

const alertAssets = readJson('../assets/alerts.json');

test('Drink Water: RAM Slot 3 alert, then back to the live slot and Slot 3 deleted', async () => {
  const { server, storage } = makeServer({ platform: { alertAssets } });
  await call(server, 'POST', '/api/connect', { mock: true, name: 'YS-SIM' });
  const t = server.state.transport;
  await call(server, 'POST', '/api/send_text', { text: 'live' }); // Slot 2 visible
  await call(server, 'POST', '/api/control', { action: 'power', on: false });
  const mark = t.sentFrames.length;

  const res = await call(server, 'POST', '/api/hydration_now', { duration_s: 1 });
  assert.equal(res.status, 200, JSON.stringify(res.json));
  const shown = t.sentFrames.slice(mark).map((f) => tlvs(f).tlvs[0][0]);
  assert.deepEqual(shown.slice(0, 2), [TLV.POWER, TLV.DELETE], 'screen on, then clear Slot 3 (never RAM over Flash)');
  assert.deepEqual(shown.slice(-2), [TLV.DISPATCH, TLV.PGM_PLAY]);
  const sw = lastSwitch(t);
  assert.deepEqual([sw.dispatchSlot, sw.playModel, sw.playIndex], [3, 1, 2]);
  // The upload is the Mac's own hydration GIF, saved to RAM (data_save=1 -> DATA_SAVE value 0).
  const upload = t.sentFrames.slice(mark + 2, -2);
  assert.equal(findTlv(upload[0], TLV.DATA_SAVE)[0], 0);
  assert.equal(server.state.tempAlertActive, true);
  assert.equal(server.state.powerOn, true);
  assert.equal(storage.get('display_state').temp_alert_active, true);

  await new Promise((r) => setTimeout(r, 1200));
  const restore = t.sentFrames.slice(-3).map((f) => tlvs(f).tlvs[0][0]);
  assert.deepEqual(restore, [TLV.DISPATCH, TLV.PGM_PLAY, TLV.DELETE], 'switch back first, then delete Slot 3');
  assert.equal(findTlv(t.sentFrames.at(-3), TLV.DISPATCH)[1] + 1, 2);
  assert.equal(server.state.tempAlertActive, false);
});

test('an upload during an alert ends it, and the old restore timer does nothing later', async () => {
  const { server } = makeServer({ platform: { alertAssets } });
  await call(server, 'POST', '/api/connect', { mock: true, name: 'YS-SIM' });
  const t = server.state.transport;
  await call(server, 'POST', '/api/hydration_now', { duration_s: 1 });
  const up = await call(server, 'POST', '/api/send_text', { text: 'new' });
  assert.equal(server.state.tempAlertActive, false);
  const count = t.sentFrames.length;
  await new Promise((r) => setTimeout(r, 1200));
  assert.equal(t.sentFrames.length, count, 'no late restore over the new upload');
  assert.equal(server.state.activeSlot, up.json.slot);
});

test('a game launched during an alert keeps its blank screen (pending restore cancelled)', async () => {
  const { server } = makeServer({ platform: { alertAssets } });
  await call(server, 'POST', '/api/connect', { mock: true, name: 'YS-SIM' });
  const t = server.state.transport;
  await call(server, 'POST', '/api/hydration_now', { duration_s: 1 });
  await call(server, 'POST', '/api/control', { action: 'game_launch', game_id: 0 });
  const count = t.sentFrames.length;
  await new Promise((r) => setTimeout(r, 1200));
  assert.equal(t.sentFrames.length, count);
  assert.equal(server.state.tempAlertActive, true);
});
