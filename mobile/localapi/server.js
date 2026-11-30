/**
 * LOY Studio local API: the phone-side twin of app/server.py.
 *
 * It answers the same /api routes with the same JSON so app/static/app.js runs unchanged inside the
 * Capacitor app, with no Mac server: shim.js routes the page's fetch() and /ws WebSocket here.
 *
 * HARDWARE RULES kept from the server (CLAUDE.md):
 *   #3 every live upload goes through present(): silent upload to the hidden slot (1 <-> 2), then
 *      dispatch + pgm_play(model=1). RAM Slot 3 is only for the game blank screen.
 *   #5 connect failures disconnect before reporting.
 *   #6 delete_all / repair set active_slot = 2 so the next upload re-creates Slot 1 first.
 *
 * Not ported yet (they answer 501): weather/calendar clocks, schedules, smart automations, procedural
 * effects, image studio, video, LAN auth, the updater. They need Pillow or the Mac.
 */

import {
  BLE_NOTIFY_CHAR_UUID,
  BLE_PROFILES,
  BLE_SERVICE_UUID,
  BLE_WRITE_CHAR_UUID,
  AckTimeout,
  BleTransport,
  MockTransport,
  buildGifProgramFrames,
  buildImageProgramFrames,
  buildMultiRegionHwClockFrames,
  buildTextClockProgramFrames,
  buildTextProgramFrames,
  cmdDeleteAll,
  cmdDeletePrograms,
  cmdDispatchProgram,
  cmdFormatFlash,
  cmdGameAction,
  cmdGameLaunch,
  cmdGetDevInfoAll,
  cmdPgmPlay,
  cmdRtDrawPixels,
  cmdRtDrawRect,
  cmdSetAmbientLight,
  cmdSetBrightness,
  cmdSetBrightnessSchedule,
  cmdSetClockMode,
  cmdSetCountdown,
  cmdSetGlobalAni,
  cmdSetMirror,
  cmdSetMusicSpectrum,
  cmdSetPower,
  cmdSetPowerSchedule,
  cmdSetRotation,
  cmdSetScoreboard,
  cmdSetStopwatch,
  cmdSyncTime,
  encodeSolidColorYstp01,
  encodeYstp01,
  framesToYstp01,
  recommendProfile,
} from '../protocol/index.js';
import { buildHwClockRegions, drawPreviewText, fillTemplate } from './hwClocks.js';
import {
  HttpError,
  Mutex,
  b64decode,
  bmpDataUri,
  clamp,
  decodeYstp01,
  encodeBmp,
  parseHexRgb,
  titleCase,
  toInt,
} from './util.js';

export const LIVE_SLOTS = Object.freeze([1, 2]);
export const ALERT_SLOT = 3;
const MAX_DIM = 128;
const MAX_FRAMES = 120;
const PROFILE_REFUSED = ['ys_l_swnd3', 'balanced', 'fast'];

const GIF_MAGIC = [0x47, 0x49, 0x46];
const isGif = (b) => b.length >= 3 && GIF_MAGIC.every((v, i) => b[i] === v);
const hexSpaced = (b) => Array.from(b, (x) => x.toString(16).padStart(2, '0')).join(' ');
const safeGifName = (name) => String(name || '').split(/[\\/]/).pop();

/** In-memory storage (tests); the app passes a localStorage-backed one (see shim.js). */
export function memoryStorage(initial = {}) {
  const data = { ...initial };
  return {
    get: (k) => (k in data ? JSON.parse(JSON.stringify(data[k])) : null),
    set: (k, v) => {
      data[k] = JSON.parse(JSON.stringify(v));
    },
    dump: () => data,
  };
}

class ControllerState {
  constructor(storage, emit, appVersion) {
    this.storage = storage;
    this.emit = emit;
    this.appVersion = appVersion;
    this.transport = null;
    this.mode = 'disconnected';
    this.address = null;
    this.deviceName = null;
    this.width = 64;
    this.height = 64;
    this.powerOn = true;
    this.brightness = 12;
    this.rotation = 0;
    this.mirror = false;
    this.deviceInfo = {};
    this.packetLog = [];
    this.recentSent = [];
    this.nowPlaying = {
      kind: 'idle',
      title: 'Ready',
      subtitle: 'Pick a mode, clock, or artwork',
      active_pin: '',
      preview_url: '',
      overlay_clock: false,
      source: '',
      ts: 0,
    };
    const np = storage.get('now_playing');
    if (np && np.title) Object.assign(this.nowPlaying, np);
    this.inModalMode = false;
    this.activeSlot = LIVE_SLOTS[0];
    this.tempAlertActive = false;
    const ds = storage.get('display_state') || {};
    if (LIVE_SLOTS.includes(ds.active_slot)) this.activeSlot = ds.active_slot;
    this.inModalMode = Boolean(ds.in_modal_mode);
    this.tempAlertActive = Boolean(ds.temp_alert_active);
    const last = storage.get('last_device') || {};
    this.lastBleAddress = last.address || null;
    this.lastBleName = last.name || null;
  }

  saveDisplayState() {
    this.storage.set('display_state', {
      active_slot: this.activeSlot,
      in_modal_mode: this.inModalMode,
      temp_alert_active: this.tempAlertActive,
    });
  }

  saveLastDevice(address, name) {
    this.lastBleAddress = address;
    this.lastBleName = name;
    this.storage.set('last_device', { address, name });
  }

  /** Hidden back-buffer slot (1 <-> 2). Only call while holding the lock. */
  nextBackSlot() {
    return this.activeSlot === LIVE_SLOTS[0] ? LIVE_SLOTS[1] : LIVE_SLOTS[0];
  }

  get connected() {
    return Boolean(this.transport && this.transport.isConnected);
  }

  attachLogger(transport) {
    transport.setPacketLogger((direction, raw, decoded) => {
      this.packetLog.unshift({
        ts: Math.round(Date.now()) / 1000,
        dir: direction,
        len: raw.length,
        hex: hexSpaced(raw),
        decoded: decoded || null,
      });
      if (this.packetLog.length > 200) this.packetLog.length = 200;
    });
    transport.setProgressCallback((prog) => this.emit('transfer_update', prog));
  }

  setNowPlaying(kind, title, { subtitle = '', activePin = '', previewUrl = '', overlayClock = false, source = 'App', record = true } = {}) {
    this.nowPlaying = {
      kind,
      title,
      subtitle,
      active_pin: activePin,
      preview_url: previewUrl,
      overlay_clock: overlayClock,
      source,
      ts: Math.round(Date.now() / 100) / 10,
    };
    // data: previews can be large; keep the stored copy small
    this.storage.set('now_playing', { ...this.nowPlaying, preview_url: previewUrl.startsWith('data:') ? '' : previewUrl });
    if (record) {
      const t = new Date();
      const time = [t.getHours(), t.getMinutes(), t.getSeconds()].map((n) => String(n).padStart(2, '0')).join(':');
      this.recentSent.unshift({ time, title, source });
      if (this.recentSent.length > 12) this.recentSent.length = 12;
    }
    this.emit('status_update', this.status());
  }

  status() {
    return {
      connected: this.connected,
      app_version: this.appVersion,
      mode: this.mode,
      address: this.address,
      device_name: this.deviceName,
      width: this.width,
      height: this.height,
      power_on: this.powerOn,
      brightness: this.brightness,
      rotation: this.rotation,
      mirror: this.mirror,
      device_info: this.deviceInfo,
      now_playing: this.nowPlaying,
      recent_sent: [...this.recentSent],
      auto_cycle_enabled: false,
      schedule_summary: {
        enabled: false,
        active: null,
        next: null,
        flashed_at: null,
        flashed_count: 0,
        device_mode: false,
        device_schedule_active: false,
      },
      capabilities: {
        mac_context: false,
        calendar_eventkit: false,
        device_schedule: false,
        pillow: false,
        ffmpeg: false,
        lan: false,
        updater: false,
        matter: false,
      },
    };
  }
}

/** Not available on the phone: answered with 501 and a clear message. */
const NOT_ON_PHONE = {
  '/api/upload_sequence': 'Image sequences',
  '/api/process_image': 'Image Studio',
  '/api/upload_video': 'Video import',
  '/api/extract_palette': 'Palette extraction',
  '/api/procedural': 'Procedural effects',
  '/api/avatar': 'Avatars',
  '/api/system_stats': 'Mac system stats',
  '/api/widget_frame': 'Widgets',
  '/api/export_gif': 'GIF export',
  '/api/custom_clock': 'Custom pixel clocks',
  '/api/qrcode': 'QR codes',
  '/api/gif_search': 'Online GIF search',
  '/api/gif_fetch_send': 'Online GIFs',
  '/api/work_schedule': 'The 24h schedule',
  '/api/notify': 'Notifications',
  '/api/weather_clock': 'The weather clock',
  '/api/calendar_clock': 'The calendar clock',
  '/api/auto_cycle': 'Auto-cycle',
  '/api/calendars': 'macOS calendars',
  '/api/smart_config': 'Smart automations',
  '/api/update': 'In-app updates',
  '/api/benchmark': 'The throughput benchmark',
  '/api/phone_connect': 'Phone pairing',
  '/api/auth/login': 'Wi-Fi passwords',
  '/api/auth/set_password': 'Wi-Fi passwords',
  '/api/auth/sessions': 'Wi-Fi sessions',
  '/api/auth/logout': 'Wi-Fi sessions',
};

/**
 * @param storage  { get(key), set(key, value) } JSON storage
 * @param platform {
 *   source:           label for "Now Playing" (e.g. "iPhone")
 *   appVersion:       shown in status
 *   scan({ timeoutMs, includeAll }) -> [{ name, address, rssi, uuids }]
 *   createAdapter()   -> BLE adapter for BleTransport (protocol/adapters.js)
 *   loadGif(name)     -> Uint8Array | null   (bundled GIF pack)
 *   decodeImage?(bytes) -> [{ rgb, width, height }]  (PNG/JPG import; optional)
 *   catalog:          mobile/assets/catalog.json
 *   hwClockBg:        mobile/assets/hw_clock_bg.json
 *   transportOptions: extra BleTransport options
 *   alertAssets?:     mobile/assets/alerts.json (hydration GIF for /api/hydration_now)
 *   session?:         display session shared with native jobs (Android; protocol/adapters.js
 *                     nativeDisplaySession): { acquire() -> {id, state}, release(id, snapshot), publish(snapshot) }
 *   keepLinkOnShutdown?: true when the link belongs to a native service that outlives the page
 * }
 */

/** What the native side needs to know about the panel (DisplayState.kt keys). */
export function nativeSnapshot(state) {
  return {
    name: state.deviceName || '',
    width: state.width,
    height: state.height,
    activeSlot: state.activeSlot,
    tempAlertActive: state.tempAlertActive,
    inModalMode: state.inModalMode,
    powerOn: state.powerOn,
    brightness: state.brightness,
    nowPlaying: (state.nowPlaying && state.nowPlaying.title) || '',
    nowPlayingKind: (state.nowPlaying && state.nowPlaying.kind) || '',
    // data: previews are big and only the app can show them; the widget matches /gifs/ paths.
    nowPlayingPreview: state.nowPlaying && !String(state.nowPlaying.preview_url || '').startsWith('data:') ? state.nowPlaying.preview_url || '' : '',
    nowPlayingSource: (state.nowPlaying && state.nowPlaying.source) || '',
  };
}

/**
 * The server lock, also holding the native display session (Android) so native jobs (widget,
 * notification buttons) never interleave frames with an upload. Native jobs may have switched the
 * live slot while the app was closed, so the slot is taken from the native state first (CLAUDE.md #3).
 */
function sharedLock(mutex, session, state) {
  return {
    run(fn) {
      return mutex.run(async () => {
        const lease = await session.acquire();
        try {
          const ns = lease.state || {};
          if (ns.connected && LIVE_SLOTS.includes(ns.activeSlot)) {
            // A native job may have switched slots, shown an alert, or ended one.
            state.activeSlot = ns.activeSlot;
            state.tempAlertActive = Boolean(ns.tempAlertActive);
            state.inModalMode = Boolean(ns.inModalMode);
            state.saveDisplayState();
          }
          return await fn();
        } finally {
          const snapshot = state.mode === 'ble' ? nativeSnapshot(state) : null;
          await session.release(lease.id, snapshot).catch(() => {});
        }
      });
    },
  };
}
export function createLocalServer({ storage = memoryStorage(), platform }) {
  const listeners = new Set();
  const emit = (event, data) => {
    for (const fn of listeners) {
      try {
        fn(event, data);
      } catch {
        /* a broken listener must not break the API */
      }
    }
  };
  const source = platform.source || 'Phone';
  const state = new ControllerState(storage, emit, platform.appVersion || 'mobile');
  const lock = platform.session ? sharedLock(new Mutex(), platform.session, state) : new Mutex();
  if (platform.session && platform.session.publish) {
    // Keep the native notification/widget's "now playing" and screen state current.
    listeners.add((event) => {
      if (event === 'status_update' && state.mode === 'ble') platform.session.publish(nativeSnapshot(state)).catch(() => {});
    });
  }
  let scanning = false;

  const requireTransport = () => {
    if (!state.connected) throw new HttpError(400, 'Not connected to display');
    return state.transport;
  };

  const reserveSnos = (t, frames) => {
    for (let i = 0; i < frames.length - 1; i++) t.nextSno();
  };

  async function exitModalMode() {
    const t = state.transport;
    if (state.inModalMode && t && t.isConnected) {
      try {
        await t.sendFrame(cmdGameAction('exit', t.nextSno()));
      } catch {
        /* leaving the built-in mode is best effort */
      }
      state.inModalMode = false;
      state.saveDisplayState();
    }
  }

  // Pending auto-restore of a temporary alert (Python: state.notify_restore_task).
  let alertRestore = null;
  function cancelAlertRestore() {
    if (alertRestore) clearTimeout(alertRestore.timer);
    alertRestore = null;
  }

  /** End the RAM Slot 3 screen (alert or game blank). Switch back first, then delete Slot 3: no flicker. */
  async function endTempAlert({ restorePrevious }) {
    cancelAlertRestore();
    if (!state.tempAlertActive) return;
    const t = state.transport;
    if (!t || !t.isConnected) return;
    try {
      if (restorePrevious) {
        await t.sendFrame(cmdDispatchProgram(state.activeSlot, { sno: t.nextSno() }));
        await t.sendFrame(cmdPgmPlay(1, (state.activeSlot - 1) & 0xff, null, t.nextSno()));
      }
      await t.sendFrame(cmdDeletePrograms([ALERT_SLOT], t.nextSno()));
    } catch {
      /* the flag still clears; the next upload switches slots anyway */
    }
    state.tempAlertActive = false;
    state.saveDisplayState();
  }

  /**
   * The single path for new content (CLAUDE.md constraint 3): upload silently to the hidden slot,
   * then switch atomically with dispatch + pgm_play(model=1, index=slot-1).
   * `builder({ programId, startSno, showNow, dataSave })` returns the wire frames.
   */
  /**
   * Port of _flash_temporary_gif (app/server.py): show a GIF from RAM Slot 3 and switch back to the
   * live slot after `durationS` (<= 0 keeps it until the next upload). Live slots are never touched.
   * CLAUDE.md #6: Slot 3 is cleared first unless it already holds our RAM alert (never RAM over Flash).
   */
  async function flashTemporaryGif(gif, { label, durationS = 10 }) {
    requireTransport();
    let duration = Number(durationS);
    if (!Number.isFinite(duration)) duration = 10;
    if (duration > 0) duration = Math.max(1, Math.min(3600, duration));
    return lock.run(async () => {
      const t = requireTransport();
      cancelAlertRestore();
      await exitModalMode();
      if (!state.powerOn) {
        await t.sendFrame(cmdSetPower(true, t.nextSno()));
        state.powerOn = true;
      }
      if (!state.tempAlertActive) await t.sendFrame(cmdDeletePrograms([ALERT_SLOT], t.nextSno()));
      const frames = buildGifProgramFrames(gif, state.width, state.height, {
        programId: ALERT_SLOT,
        startSno: t.nextSno(),
        showNow: false,
        dataSave: 1,
      });
      reserveSnos(t, frames);
      const acks = await t.sendFrames(frames, { label });
      await t.sendFrame(cmdDispatchProgram(ALERT_SLOT, { sno: t.nextSno() }));
      await t.sendFrame(cmdPgmPlay(1, (ALERT_SLOT - 1) & 0xff, null, t.nextSno()));
      state.tempAlertActive = true;
      state.saveDisplayState();
      if (duration > 0) {
        const me = {};
        me.timer = setTimeout(() => {
          lock
            .run(async () => {
              if (alertRestore !== me) return; // superseded by a newer alert or an upload
              alertRestore = null;
              await endTempAlert({ restorePrevious: true });
            })
            .then(() => emit('status_update', state.status()))
            .catch(() => {});
        }, duration * 1000);
        alertRestore = me;
      }
      return { ok: true, wire_frames: frames.length, duration_s: duration, last_ack: acks.length ? acks[acks.length - 1] : null };
    });
  }

  async function hydrationNow(body) {
    const b64 = platform.alertAssets && platform.alertAssets.hydration_gif;
    if (!b64) throw new HttpError(501, 'Hydration alerts are not available in the phone app yet.');
    return flashTemporaryGif(b64decode(b64), { label: 'Hydration Reminder', durationS: body.duration_s ?? 12 });
  }

  async function present(builder, { label, persist = true, syncTime = false, nowPlaying = null }) {
    requireTransport();
    const res = await lock.run(async () => {
      const t = requireTransport();
      const alertWasActive = state.tempAlertActive;
      await exitModalMode();
      const slot = state.nextBackSlot();
      let frames;
      let acks;
      try {
        if (syncTime) await t.sendFrame(cmdSyncTime(null, t.nextSno()));
        frames = builder({ programId: slot, startSno: t.nextSno(), showNow: false, dataSave: persist ? 0 : 1 });
        reserveSnos(t, frames);
        acks = await t.sendFrames(frames, { label });
        await t.sendFrame(cmdDispatchProgram(slot, { sno: t.nextSno() }));
        await t.sendFrame(cmdPgmPlay(1, (slot - 1) & 0xff, null, t.nextSno()));
      } catch (err) {
        if (alertWasActive) await endTempAlert({ restorePrevious: true }).catch(() => {});
        throw err;
      }
      state.activeSlot = slot;
      if (alertWasActive) await endTempAlert({ restorePrevious: false });
      state.saveDisplayState();
      return { ok: true, slot, wire_frames: frames.length, last_ack: acks.length ? acks[acks.length - 1] : null };
    });
    if (nowPlaying) {
      const { kind, title, ...rest } = nowPlaying;
      state.setNowPlaying(kind, title, { source, ...rest });
    }
    return res;
  }

  const clampDims = (body) => [
    clamp(toInt(body.width ?? state.width, 'width'), 8, MAX_DIM),
    clamp(toInt(body.height ?? state.height, 'height'), 8, MAX_DIM),
  ];

  function decodeFrames(framesB64, width, height) {
    if (!Array.isArray(framesB64) || framesB64.length === 0) throw new HttpError(500, 'No frames provided');
    if (framesB64.length > MAX_FRAMES) throw new HttpError(500, `Too many frames (${framesB64.length} > ${MAX_FRAMES})`);
    const expected = width * height * 3;
    return framesB64.map((b64) => {
      const raw = b64decode(b64);
      if (raw.length !== expected) {
        throw new HttpError(500, `Frame is ${raw.length} bytes; expected ${expected} for ${width}x${height} RGB`);
      }
      return raw;
    });
  }

  function clockBezel(shape) {
    const b64 = platform.hwClockBg && platform.hwClockBg.shapes ? platform.hwClockBg.shapes[shape] : null;
    if (!b64 || state.width !== platform.hwClockBg.width || state.height !== platform.hwClockBg.height) return null;
    return b64decode(b64);
  }

  // ----------------------------------------------------------------------------------------
  // Handlers
  // ----------------------------------------------------------------------------------------

  async function connect(body) {
    const mock = Boolean(body.mock);
    const address = body.address || '';
    const name = body.name ?? (mock ? 'Mock Display' : address);
    const width = toInt(body.width ?? 64, 'width');
    const height = toInt(body.height ?? 64, 'height');

    return lock.run(async () => {
      if (state.transport && state.transport.isConnected) await state.transport.disconnect();
      const transport = mock
        ? new MockTransport({ width, height })
        : new BleTransport(platform.createAdapter(), platform.transportOptions || {});
      state.attachLogger(transport);
      try {
        await transport.connect(address || 'MOCK-DISPLAY');
        state.transport = transport;
        state.mode = mock ? 'mock' : 'ble';
        state.address = address || 'MOCK-DISPLAY';
        state.deviceName = name;

        let resp = null;
        for (let attempt = 0; attempt < 2; attempt++) {
          try {
            resp = await transport.sendFrame(cmdGetDevInfoAll(transport.nextSno()), { timeoutMs: 4000 });
            break;
          } catch (err) {
            if (!(err instanceof AckTimeout)) throw err;
            await new Promise((r) => setTimeout(r, 600));
          }
        }
        const data = resp && resp.data;
        if (data) {
          if (data.dev_info) state.deviceInfo = data.dev_info;
          if (data.param_dev) {
            state.width = data.param_dev.width;
            state.height = data.param_dev.height;
          }
          if (data.power) state.powerOn = data.power.on !== false;
          if (data.light) state.brightness = toInt(data.light.level ?? 12);
        }
        if (!mock) {
          transport.setProfile(recommendProfile(name, state.deviceInfo.version || ''));
          state.saveLastDevice(address, name);
        }
        if (state.tempAlertActive) await endTempAlert({ restorePrevious: true });
        emit('status_update', state.status());
        return state.status();
      } catch (err) {
        // Never leave a half-open BLE link if the handshake failed (CLAUDE.md #5)
        try {
          await transport.disconnect();
        } catch {
          /* keep the original error */
        }
        state.transport = null;
        state.mode = 'disconnected';
        throw new HttpError(500, err.message);
      }
    });
  }

  async function disconnect() {
    return lock.run(async () => {
      if (state.transport) await state.transport.disconnect();
      state.transport = null;
      state.mode = 'disconnected';
      state.address = null;
      state.deviceName = null;
      state.deviceInfo = {};
      emit('status_update', state.status());
      return state.status();
    });
  }

  async function control(body) {
    if (!state.connected) throw new HttpError(400, 'Not connected');
    const action = body.action;
    return lock.run(async () => {
      const t = state.transport;
      const sno = () => t.nextSno();
      let res;
      try {
        switch (action) {
          case 'power': {
            const on = Boolean(body.on);
            res = await t.sendFrame(cmdSetPower(on, sno()));
            state.powerOn = on;
            break;
          }
          case 'power_schedule':
            await t.sendFrame(cmdSyncTime(null, sno()));
            res = await t.sendFrame(cmdSetPowerSchedule(body.periods && body.periods.length ? body.periods : ['08:00-23:00'], sno()));
            break;
          case 'brightness': {
            const raw = body.level ?? body.value;
            if (raw === undefined || raw === null) throw new HttpError(400, "Missing brightness 'level' (1-15)");
            const lvl = clamp(toInt(raw, 'level'), 1, 15);
            res = await t.sendFrame(cmdSetBrightness(lvl, sno()));
            state.brightness = lvl;
            break;
          }
          case 'brightness_schedule': {
            const entries = body.entries.map((e) => [String(e.time), toInt(e.level, 'level')]);
            await t.sendFrame(cmdSyncTime(null, sno()));
            res = await t.sendFrame(cmdSetBrightnessSchedule(entries, sno()));
            break;
          }
          case 'rotate': {
            const deg = toInt(body.degrees, 'degrees');
            res = await t.sendFrame(cmdSetRotation(deg, sno()));
            state.rotation = deg;
            break;
          }
          case 'mirror': {
            const en = Boolean(body.enabled);
            res = await t.sendFrame(cmdSetMirror(en, sno()));
            state.mirror = en;
            break;
          }
          case 'sync_time':
            res = await t.sendFrame(cmdSyncTime(null, sno()));
            break;
          case 'clock': {
            if (body.sync_first ?? true) await t.sendFrame(cmdSyncTime(null, sno()));
            const fmt = toInt(body.style ?? 0, 'style');
            const styled = body.clock_style != null && body.date_style != null && body.color;
            res = await t.sendFrame(
              styled
                ? cmdSetClockMode(fmt, {
                    clockStyle: toInt(body.clock_style),
                    dateStyle: toInt(body.date_style),
                    color: parseHexRgb(body.color),
                    sno: sno(),
                  })
                : cmdSetClockMode(fmt, { sno: sno() }),
            );
            state.inModalMode = true;
            state.saveDisplayState();
            break;
          }
          case 'countdown': {
            const h = clamp(toInt(body.hours ?? 0), 0, 99);
            const m = clamp(toInt(body.minutes ?? 5), 0, 59);
            const s = clamp(toInt(body.seconds ?? 0), 0, 59);
            res = await t.sendFrame(cmdSetCountdown(h, m, s, 0, sno()));
            state.inModalMode = true;
            state.saveDisplayState();
            const p2 = (n) => String(n).padStart(2, '0');
            const lbl = h ? `${p2(h)}:${p2(m)}:${p2(s)}` : `${p2(m)}:${p2(s)}`;
            state.setNowPlaying('timer', `Timer ${lbl}`, { subtitle: 'Live hardware countdown', source });
            break;
          }
          case 'scoreboard':
            res = await t.sendFrame(cmdSetScoreboard(toInt(body.red ?? 0), toInt(body.blue ?? 0), 0, sno()));
            state.inModalMode = true;
            state.saveDisplayState();
            break;
          case 'delete_all':
            cancelAlertRestore();
            res = await t.sendFrame(cmdDeleteAll(sno()));
            // pgm_play selects by list position: the next upload must re-create Slot 1 first.
            state.activeSlot = LIVE_SLOTS[1];
            state.tempAlertActive = false;
            state.saveDisplayState();
            state.setNowPlaying('idle', 'Display cleared', { subtitle: 'All programs deleted', record: false, source });
            break;
          case 'delete_slots': {
            const ids = body.slots.map((x) => toInt(x)).filter((x) => x >= 1 && x <= 255);
            res = await t.sendFrame(cmdDeletePrograms(ids, sno()));
            if (ids.includes(state.activeSlot)) {
              state.setNowPlaying('idle', 'Slot deleted', { subtitle: `Slot ${state.activeSlot} was removed`, record: false, source });
            }
            break;
          }
          case 'dispatch_slot': {
            const slotN = toInt(body.slot, 'slot');
            if (slotN < 1 || slotN > 255) throw new HttpError(400, 'slot must be 1..255');
            res = await t.sendFrame(cmdDispatchProgram(slotN, { sno: sno() }));
            if (LIVE_SLOTS.includes(slotN)) {
              state.activeSlot = slotN;
              state.saveDisplayState();
            }
            break;
          }
          case 'pgm_play': {
            const ids = body.slots && body.slots.length ? body.slots.map((x) => toInt(x)) : null;
            res = await t.sendFrame(cmdPgmPlay(toInt(body.model ?? 0), toInt(body.index ?? 0), ids, sno()));
            break;
          }
          case 'stopwatch':
            res = await t.sendFrame(cmdSetStopwatch(toInt(body.fmt ?? 0), sno()));
            break;
          case 'game_launch': {
            // Blank the background in RAM Slot 3 so the built-in game never draws over a clock/GIF.
            cancelAlertRestore(); // a pending alert restore must not end the game blank
            await exitModalMode();
            await t.sendFrame(cmdDeletePrograms([ALERT_SLOT], sno()));
            const black = encodeSolidColorYstp01(state.width, state.height, 0, 0, 0);
            const blank = buildImageProgramFrames(black, state.width, state.height, {
              programId: ALERT_SLOT,
              startSno: sno(),
              showNow: false,
              dataSave: 1,
            });
            reserveSnos(t, blank);
            await t.sendFrames(blank, { label: 'Clear screen for game' });
            await t.sendFrame(cmdDispatchProgram(ALERT_SLOT, { sno: sno() }));
            await t.sendFrame(cmdPgmPlay(1, (ALERT_SLOT - 1) & 0xff, null, sno()));
            state.tempAlertActive = true;
            const gid = toInt(body.game_id, 'game_id');
            res = await t.sendFrame(cmdGameLaunch(gid, sno()));
            state.inModalMode = true;
            state.saveDisplayState();
            const names = { 0: 'Snake', 1: 'Blocks', 2: 'Breakout', 3: 'Arcade' };
            state.setNowPlaying('game', `Game · ${names[gid] || `#${gid}`}`, { subtitle: 'Hardware Arcade', source });
            break;
          }
          case 'game_opt':
            res = await t.sendFrame(cmdGameAction(body.opt, sno(), false));
            if (body.opt === 'exit') {
              state.inModalMode = false;
              await endTempAlert({ restorePrevious: true });
            }
            break;
          case 'music_spectrum': {
            const useMic = body.use_device_mic ?? true;
            res = await t.sendFrame(
              cmdSetMusicSpectrum(toInt(body.style ?? 0), {
                bars: body.bars ?? null,
                useDeviceMic: Boolean(useMic),
                sno: sno(),
                unack: !useMic,
              }),
              { waitAck: Boolean(useMic) },
            );
            break;
          }
          case 'ambient_light':
            res = await t.sendFrame(
              cmdSetAmbientLight(toInt(body.style_light ?? 0), toInt(body.style_val ?? 0), {
                color: parseHexRgb(body.color ?? '#05d9e8'),
                colors: body.colors && body.colors.length ? body.colors.map(parseHexRgb) : null,
                speed: toInt(body.speed ?? 128),
                sno: sno(),
              }),
            );
            break;
          case 'global_ani':
            res = await t.sendFrame(
              cmdSetGlobalAni(toInt(body.val ?? 0), toInt(body.speed ?? 9), toInt(body.time_stay ?? 3), {
                disable: Boolean(body.disable),
                sno: sno(),
              }),
            );
            break;
          case 'ble_password':
            // A wrong panel password locks every other app out; keep this a Mac-only action.
            throw new HttpError(403, 'BLE password can only be changed on the Mac.');
          case 'rt_pixel': {
            const pts = body.pixels.map((p) => [toInt(p[0]), toInt(p[1])]);
            res = await t.sendFrame(cmdRtDrawPixels(pts, parseHexRgb(body.color), { sno: sno(), unack: true }), { waitAck: false });
            break;
          }
          case 'rt_rect':
            res = await t.sendFrame(
              cmdRtDrawRect(toInt(body.x0), toInt(body.y0), toInt(body.x1), toInt(body.y1), parseHexRgb(body.color), {
                sno: sno(),
              }),
            );
            break;
          default:
            throw new HttpError(400, `Unknown action: ${action}`);
        }
      } catch (err) {
        if (err instanceof HttpError) throw err;
        throw new HttpError(500, err.message);
      }
      emit('status_update', state.status());
      return { ok: true, result: res, status: state.status() };
    });
  }

  async function repair() {
    requireTransport();
    await lock.run(async () => {
      const t = requireTransport();
      cancelAlertRestore();
      await exitModalMode();
      const res = await t.sendFrame(cmdFormatFlash(t.nextSno()), { timeoutMs: 30000 });
      if (!res || res.status !== 'ok') throw new HttpError(502, 'The display did not confirm the repair. Try again.');
      state.activeSlot = LIVE_SLOTS[1]; // next upload writes Slot 1 first (position order)
      state.tempAlertActive = false;
      state.saveDisplayState();
    });
    state.setNowPlaying('idle', 'Display repaired', { subtitle: 'Stored programs erased · pick something to show', source });
    return { ok: true };
  }

  async function uploadFrames(body) {
    const [width, height] = clampDims(body);
    const speed = toInt(body.speed ?? 9, 'speed');
    const frames = decodeFrames(body.frames, width, height);
    const ystp = encodeYstp01(frames, width, height);
    const builder = (o) =>
      buildImageProgramFrames(ystp, width, height, { speed, timeStay: frames.length > 1 ? 0 : 3, ...o });
    const res = await present(builder, {
      label: `Canvas (${frames.length}f)`,
      nowPlaying: {
        kind: 'canvas',
        title: `Custom Pixel Art (${frames.length}f)`,
        subtitle: `64×64 Canvas · via ${source}`,
        previewUrl: bmpDataUri(frames[0], width, height),
      },
    });
    return { ystp_bytes: ystp.length, ...res };
  }

  async function uploadMedia(body) {
    const raw = b64decode(body.data_b64);
    const passthrough = body.passthrough_gif ?? true;
    const w = state.width;
    const h = state.height;
    let builder;
    let preview = '';
    if (passthrough && isGif(raw)) {
      builder = (o) => buildGifProgramFrames(raw, w, h, o);
    } else {
      if (!platform.decodeImage) throw new HttpError(501, 'Image import is not available in the phone app yet.');
      const ystp = framesToYstp01(await platform.decodeImage(raw), w, h);
      builder = (o) => buildImageProgramFrames(ystp, w, h, o);
    }
    if (isGif(raw)) preview = `data:image/gif;base64,${body.data_b64}`;
    return present(builder, {
      label: 'Imported media',
      nowPlaying: { kind: 'canvas', title: 'Imported Media', subtitle: `via ${source}`, previewUrl: preview },
    });
  }

  async function sendText(body) {
    const msg = String(body.text ?? '').trim();
    if (!msg) throw new HttpError(400, 'Text cannot be empty');
    if (msg.length > 500) throw new HttpError(400, 'Text is too long (max 500 characters)');
    const opts = {
      color: parseHexRgb(body.color ?? '#ffffff'),
      bgColor: parseHexRgb(body.bg ?? '#000000'),
      fontSize: toInt(body.size ?? 16, 'size'),
      scroll: body.scroll ?? 'left',
      speed: toInt(body.speed ?? 9, 'speed'),
    };
    return present((o) => buildTextProgramFrames(msg, state.width, state.height, { ...opts, ...o }), {
      label: 'Text',
      nowPlaying: { kind: 'text', title: msg.slice(0, 40), subtitle: `Scrolling text · via ${source}` },
    });
  }

  const loadLibrary = () => (storage.get('library') || []).filter((x) => x && typeof x === 'object' && 'id' in x);

  async function librarySave(body) {
    const [width, height] = clampDims(body);
    decodeFrames(body.frames, width, height); // validate before persisting
    const item = {
      id: String(body.id || `art_${Date.now()}`).slice(0, 64),
      name: String(body.name ?? 'Untitled').slice(0, 80),
      width,
      height,
      favorite: Boolean(body.favorite),
      frames: body.frames,
    };
    const items = [item, ...loadLibrary().filter((x) => x.id !== item.id)];
    storage.set('library', items);
    emit('library_update', { count: items.length });
    return { ok: true, item };
  }

  function libraryDelete(id) {
    const items = loadLibrary().filter((x) => x.id !== id);
    storage.set('library', items);
    emit('library_update', { count: items.length });
    return { ok: true };
  }

  function gifPackList() {
    const cat = platform.catalog || { categories: [], gifs: {} };
    const gifs = Object.entries(cat.gifs || {}).map(([file, meta]) => ({
      file,
      url: `/gifs/${file}`,
      size: meta.size || 0,
      user: false,
      label: meta.label,
      emoji: meta.emoji,
      category: meta.category,
      blurb: meta.blurb,
    }));
    return { gifs, categories: cat.categories || [] };
  }

  async function gifPackSend(body) {
    const rawName = body.file || body.filename || '';
    if (!rawName) throw new HttpError(400, 'Missing file/filename');
    const filename = safeGifName(rawName);
    const raw = filename ? await platform.loadGif(filename) : null;
    if (!raw) throw new HttpError(404, `GIF not found: ${filename}`);
    const meta = (platform.catalog && platform.catalog.gifs && platform.catalog.gifs[filename]) || {};
    const pretty = meta.label || filename;
    const pin = filename.includes('on_air') ? 'pinOnAir' : filename.includes('coding') ? 'pinCoding' : '';
    const res = await present((o) => buildGifProgramFrames(raw, state.width, state.height, o), {
      label: `GIF: ${pretty}`,
      nowPlaying: {
        kind: 'gif',
        title: pretty,
        subtitle: `64×64 Animated Mode · via ${source}`,
        activePin: pin,
        previewUrl: `/gifs/${filename}`,
      },
    });
    return { file: filename, label: pretty, ...res };
  }

  async function hwTextClock(body) {
    const shape = String(body.shape ?? 'custom');
    const template = String(body.template || '{hh}:{mm}:{ss}').trim().slice(0, 64);
    const fg = parseHexRgb(body.color ?? '#05d9e8');
    const accent = parseHexRgb(body.accent ?? '#ff2a6d');
    const bg = parseHexRgb(body.bg ?? '#000000');
    const fontSize = toInt(body.size ?? 16, 'size');
    const scroll = body.scroll ?? 'static';
    const bgMode = String(body.bg_mode ?? 'behind');
    const w = state.width;
    const h = state.height;

    let bgResource = body.bg_gif ? await platform.loadGif(safeGifName(body.bg_gif)) : null;
    // KNOWN GAP: bezels are pre-rendered with the default colors (Pillow is not in the app).
    if (!bgResource) bgResource = clockBezel(shape);

    const regions = buildHwClockRegions(shape, w, h, fg, accent, bg);
    const builder = regions
      ? (o) => buildMultiRegionHwClockFrames(regions, w, h, { backgroundResource: bgResource, bgMode, ...o })
      : (o) =>
          buildTextClockProgramFrames(template, w, h, {
            color: fg,
            bgColor: bg,
            fontSize,
            scroll,
            backgroundResource: bgResource,
            bgMode,
            ...o,
          });
    const colQ = encodeURIComponent(String(body.color ?? '#05d9e8'));
    const accQ = encodeURIComponent(String(body.accent ?? '#ff2a6d'));
    const res = await present(builder, {
      label: `Clock: ${shape}`,
      syncTime: Boolean(body.sync_first ?? true),
      nowPlaying: {
        kind: 'clock',
        title: `${titleCase(shape.replace('hw_', '').replaceAll('_', ' '))} Clock`,
        subtitle: `Hardware RTC · via ${source}`,
        previewUrl: `/api/hw_clock_preview/${encodeURIComponent(shape)}?color=${colQ}&accent=${accQ}`,
      },
    });
    return { shape, ...res };
  }

  function hwClockPreview(shape, query) {
    const fg = parseHexRgb(query.get('color') || '#38bdf8');
    const accent = parseHexRgb(query.get('accent') || '#f43f5e');
    const bg = parseHexRgb(query.get('bg') || '#000000');
    const w = 64;
    const h = 64;
    const b64 = platform.hwClockBg && platform.hwClockBg.shapes ? platform.hwClockBg.shapes[shape] : null;
    let rgb;
    if (b64) {
      rgb = decodeYstp01(b64decode(b64)).frames[0];
    } else {
      rgb = new Uint8Array(w * h * 3);
      for (let i = 0; i < rgb.length; i += 3) rgb.set(bg, i);
    }
    const regions = buildHwClockRegions(shape, w, h, fg, accent, bg) || [
      { template: '{hh}:{mm}', x: 0, y: 0, w, h, color: fg, font_size: 16 },
    ];
    const now = new Date();
    for (const r of regions) {
      drawPreviewText(rgb, w, h, fillTemplate(r.template, now), r.x ?? 0, r.y ?? 0, r.w ?? w, r.h ?? h, r.color || fg, r.font_size ?? 16);
    }
    return encodeBmp(rgb, w, h);
  }

  function bleProfile(method, body) {
    if (method === 'GET') {
      const profiles = {};
      for (const [k, p] of Object.entries(BLE_PROFILES)) {
        profiles[k] = {
          name: p.name,
          ble_chunk_size: p.bleChunkSize,
          swnd_max: p.swndMax,
          write_delay_s: p.writeDelayMs / 1000,
          write_with_response: p.writeWithResponse,
          estimated_bps: p.estimatedBps,
          hardware_verified: p.hardwareVerified,
          description: p.description,
          blocked_on_hardware: false,
        };
      }
      return { current: state.transport ? state.transport.profile.name : 'conservative', profiles };
    }
    const name = String(body.profile ?? 'conservative');
    if (PROFILE_REFUSED.includes(name)) {
      throw new HttpError(400, `Profile '${name}' uses a sliding window > 1 and is blocked on real hardware.`);
    }
    if (!BLE_PROFILES[name]) throw new HttpError(400, `Unknown profile: ${name}`);
    if (state.transport) state.transport.setProfile(name);
    return { ok: true, current: name };
  }

  function diagnostics() {
    const t = state.transport;
    return {
      status: state.status(),
      uuids: { service: BLE_SERVICE_UUID, notify: BLE_NOTIFY_CHAR_UUID, write: BLE_WRITE_CHAR_UUID },
      profile: t ? t.profile.name : 'conservative',
      negotiated_mtu: t ? t.negotiatedMtu : null,
      last_rssi: null,
      last_measured_bps: t ? Math.round(t.lastMeasuredBps * 10) / 10 : null,
      transfer: t ? t.transfer : null,
      transfer_errors: t ? t.transferErrors : [],
      recent_packets: state.packetLog.slice(0, 40),
    };
  }

  async function scan(query) {
    if (scanning) throw new HttpError(409, 'A scan is already running');
    if (state.transport && state.transport.transfer.active) {
      throw new HttpError(409, 'Wait for the current upload to finish before scanning');
    }
    const timeoutS = clamp(Number(query.get('timeout') || 4), 1, 15);
    scanning = true;
    try {
      const devices = await platform.scan({ timeoutMs: timeoutS * 1000, includeAll: query.get('all') === '1' });
      return { devices };
    } finally {
      scanning = false;
    }
  }

  // ----------------------------------------------------------------------------------------
  // Router
  // ----------------------------------------------------------------------------------------

  const routes = [
    ['GET', /^\/api\/auth\/status$/, () => ({
      authenticated: true,
      is_local: true,
      password_enabled: false,
      password_set: false,
      setup_required: false,
      is_default_password: false,
    })],
    ['GET', /^\/api\/status$/, () => state.status()],
    ['GET', /^\/api\/packets$/, () => ({ packets: state.packetLog })],
    ['GET', /^\/api\/scan$/, (_m, _b, q) => scan(q)],
    ['POST', /^\/api\/connect$/, (_m, b) => connect(b)],
    ['POST', /^\/api\/disconnect$/, () => disconnect()],
    ['POST', /^\/api\/control$/, (_m, b) => control(b)],
    ['POST', /^\/api\/display\/repair$/, () => repair()],
    ['POST', /^\/api\/upload_frames$/, (_m, b) => uploadFrames(b)],
    ['POST', /^\/api\/upload_media$/, (_m, b) => uploadMedia(b)],
    ['POST', /^\/api\/send_text$/, (_m, b) => sendText(b)],
    ['GET', /^\/api\/library$/, () => ({ items: loadLibrary() })],
    ['POST', /^\/api\/library$/, (_m, b) => librarySave(b)],
    ['DELETE', /^\/api\/library\/([^/]+)$/, (m) => libraryDelete(decodeURIComponent(m[1]))],
    ['GET', /^\/api\/gif_pack$/, () => gifPackList()],
    ['POST', /^\/api\/gif_pack\/send$/, (_m, b) => gifPackSend(b)],
    ['POST', /^\/api\/hydration_now$/, (_m, b) => hydrationNow(b)],
    ['POST', /^\/api\/hw_text_clock$/, (_m, b) => hwTextClock(b)],
    ['GET', /^\/api\/hw_clock_preview\/([^/]+)$/, (m, _b, q) => ({
      __bytes: hwClockPreview(decodeURIComponent(m[1]), q),
      contentType: 'image/bmp',
    })],
    ['GET', /^\/api\/transfer$/, () => ({
      transfer: state.transport ? state.transport.transfer : { active: false, percent: 0 },
    })],
    ['POST', /^\/api\/transfer\/cancel$/, () => {
      if (state.transport) state.transport.cancelTransfer();
      return { ok: true };
    }],
    ['GET', /^\/api\/ble_profile$/, () => bleProfile('GET')],
    ['POST', /^\/api\/ble_profile$/, (_m, b) => bleProfile('POST', b)],
    ['GET', /^\/api\/diagnostics$/, () => diagnostics()],
  ];

  /**
   * Handle one request. Returns { status, json } or { status, bytes, contentType }.
   * Never throws: errors become { status, json: { error } } like the aiohttp server.
   */
  async function request(method, url, bodyText = '') {
    const u = new URL(url, 'http://loy.local');
    const path = u.pathname;
    method = String(method || 'GET').toUpperCase();
    try {
      let body = {};
      if (bodyText) {
        try {
          body = JSON.parse(bodyText);
        } catch {
          throw new HttpError(400, 'Invalid JSON body');
        }
      }
      for (const [m, re, handler] of routes) {
        if (m !== method) continue;
        const match = path.match(re);
        if (!match) continue;
        const out = await handler(match, body || {}, u.searchParams);
        if (out && out.__bytes) return { status: 200, bytes: out.__bytes, contentType: out.contentType };
        return { status: 200, json: out };
      }
      const feature = Object.keys(NOT_ON_PHONE).find((p) => path === p || path.startsWith(`${p}/`));
      if (feature) return { status: 501, json: { error: `${NOT_ON_PHONE[feature]} is not available in the phone app yet.` } };
      return { status: 404, json: { error: `Not found: ${method} ${path}` } };
    } catch (err) {
      const status = err instanceof HttpError ? err.status : 500;
      return { status, json: { error: err.message || String(err) } };
    }
  }

  return {
    request,
    state,
    subscribe(fn) {
      listeners.add(fn);
      return () => listeners.delete(fn);
    },
    /**
     * A native job (home-screen widget, notification button) changed the panel: show it in the UI.
     * `ns` is the native DisplayState (DisplayState.kt keys). Only applied to a real BLE link.
     */
    applyNativeState(ns) {
      if (!ns || state.mode !== 'ble') return;
      if (LIVE_SLOTS.includes(ns.activeSlot)) {
        state.activeSlot = ns.activeSlot;
        state.tempAlertActive = Boolean(ns.tempAlertActive);
        state.inModalMode = Boolean(ns.inModalMode);
        state.saveDisplayState();
      }
      if (typeof ns.powerOn === 'boolean') state.powerOn = ns.powerOn;
      if (Number.isInteger(ns.brightness)) state.brightness = ns.brightness;
      if (ns.nowPlaying && ns.nowPlayingSource === 'Widget' && ns.nowPlaying !== state.nowPlaying.title) {
        state.setNowPlaying(ns.nowPlayingKind || 'gif', ns.nowPlaying, {
          subtitle: '64×64 Animated Mode · via Widget',
          previewUrl: ns.nowPlayingPreview || '',
          source: 'Widget',
        });
      } else {
        emit('status_update', state.status());
      }
    },
    /** Graceful BLE disconnect, e.g. when the app goes to the background (CLAUDE.md #5). */
    async shutdown() {
      if (platform.keepLinkOnShutdown) return; // the native service keeps the panel connected
      if (state.transport) await disconnect();
    },
  };
}
