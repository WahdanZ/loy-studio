/**
 * Command builders for the YS / YSTP01 BLE Pixel LED Display Protocol. Port of protocol/commands.py.
 *
 * Argument convention (keeps the port 1:1 with Python):
 *   - Python positional parameters stay positional, in the same order and with the same defaults.
 *   - Python keyword-only parameters (after `*`) go in a trailing options object, camelCased.
 * Colors are [r, g, b] arrays. Every builder returns a Uint8Array frame (or an array of frames).
 */

import { CMD_TYPE_GET, CMD_TYPE_SET, DEFAULT_DATA_CHUNK_SIZE, FLAG_DEFAULT, FLAG_NO_ACK, TLV } from './constants.js';
import { EMPTY, asciiBytes, bytesOf, concat, gbBytes, pack, replaceAll, startsWith } from './bytes.js';
import { buildFrame, encodeTlv } from './framing.js';

/** (R, G, B) as 3 bytes, matching module 7835 rbg_to_color() written LE. */
function rgbBytes(color) {
  const [r, g, b] = color;
  return bytesOf(r & 0xff, g & 0xff, b & 0xff);
}

/** Python int(): truncate toward zero, rejecting non-numeric input. */
function toInt(value) {
  const n = typeof value === 'string' ? Number(value.trim()) : Number(value);
  if (!Number.isFinite(n)) throw new TypeError(`invalid literal for int(): ${value}`);
  return Math.trunc(n);
}

/** Python floor division / modulo semantics for the rotation step. */
function pyMod(a, n) {
  return ((a % n) + n) % n;
}

// ---------------------------------------------------------------------------
// GET / Query commands (cmd_type = 3)
// ---------------------------------------------------------------------------

/** Query dev_info (10), param_dev (27), power (4) and light (6) in one frame (init command). */
export function cmdGetDevInfoAll(sno = 1, devKey = '') {
  const tlv = concat(
    encodeTlv(TLV.DEV_INFO, devKey ? asciiBytes(devKey) : EMPTY),
    encodeTlv(TLV.PARAM_DEV, EMPTY),
    encodeTlv(TLV.POWER, EMPTY),
    encodeTlv(TLV.LIGHT, EMPTY),
  );
  return buildFrame(tlv, sno, CMD_TYPE_GET);
}

export function cmdGetDevInfo(sno = 1, devKey = '') {
  return buildFrame(encodeTlv(TLV.DEV_INFO, asciiBytes(devKey)), sno, CMD_TYPE_GET);
}

export const cmdGetParamDev = (sno = 1) => buildFrame(encodeTlv(TLV.PARAM_DEV, EMPTY), sno, CMD_TYPE_GET);
export const cmdGetPower = (sno = 1) => buildFrame(encodeTlv(TLV.POWER, EMPTY), sno, CMD_TYPE_GET);
export const cmdGetLight = (sno = 1) => buildFrame(encodeTlv(TLV.LIGHT, EMPTY), sno, CMD_TYPE_GET);
export const cmdGetRotate = (sno = 1) => buildFrame(encodeTlv(TLV.ROTATE, EMPTY), sno, CMD_TYPE_GET);
export const cmdGetMirror = (sno = 1) => buildFrame(encodeTlv(TLV.MIRROR, EMPTY), sno, CMD_TYPE_GET);

// ---------------------------------------------------------------------------
// Basic SET commands (cmd_type = 2)
// ---------------------------------------------------------------------------

/** Power display on/off. TLV 0x04. */
export function cmdSetPower(on, sno = 1) {
  return buildFrame(encodeTlv(TLV.POWER, bytesOf(0, on ? 1 : 0)), sno, CMD_TYPE_SET);
}

/** Fixed brightness level, clamped to 1..15. TLV 0x06. */
export function cmdSetBrightness(level, sno = 1) {
  const clamped = Math.max(1, Math.min(15, toInt(level)));
  return buildFrame(encodeTlv(TLV.LIGHT, bytesOf(0, clamped)), sno, CMD_TYPE_SET);
}

/** Hardware time-based brightness schedule. entries: [["08:00", 12], ["22:00", 2]]. TLV 0x06 type=1. */
export function cmdSetBrightnessSchedule(entries, sno = 1) {
  if (!entries || entries.length === 0) {
    throw new Error('entries must contain at least one (HH:MM, level) pair');
  }
  const body = [entries.length & 0xff];
  for (const [hhmm, lvl] of entries) {
    const parts = hhmm.trim().split(':');
    if (parts.length !== 2) throw new Error(`Expected HH:MM, got ${hhmm}`);
    const hh = toInt(parts[0]) & 0xff;
    const mm = toInt(parts[1]) & 0xff;
    body.push(Math.max(1, Math.min(15, toInt(lvl))), hh, mm);
  }
  return buildFrame(encodeTlv(TLV.LIGHT, bytesOf(...body)), sno, CMD_TYPE_SET);
}

/** Hardware auto power on/off schedule. periods: ["08:00-23:00"]. TLV 0x04. */
export function cmdSetPowerSchedule(periods, sno = 1) {
  if (!periods || periods.length === 0) {
    throw new Error('periods must contain at least one HH:MM-HH:MM window');
  }
  const body = [periods.length & 0xff, 127]; // 127 = all 7 days of week
  for (const p of periods) {
    if (p.length !== 11 || p[2] !== ':' || p[5] !== '-' || p[8] !== ':') {
      throw new Error(`Expected HH:MM-HH:MM, got ${p}`);
    }
    body.push(toInt(p.slice(0, 2)), toInt(p.slice(3, 5)), toInt(p.slice(6, 8)), toInt(p.slice(9, 11)));
  }
  return buildFrame(encodeTlv(TLV.POWER, bytesOf(...body)), sno, CMD_TYPE_SET);
}

/** Screen rotation (0/90/180/270). TLV 0x2F. */
export function cmdSetRotation(degrees, sno = 1) {
  const step = pyMod(Math.floor(toInt(degrees) / 90), 4);
  return buildFrame(encodeTlv(TLV.ROTATE, bytesOf(step)), sno, CMD_TYPE_SET);
}

/** Horizontal mirror. TLV 0x3A. */
export function cmdSetMirror(enabled, sno = 1) {
  return buildFrame(encodeTlv(TLV.MIRROR, bytesOf(enabled ? 1 : 0)), sno, CMD_TYPE_SET);
}

/** Synchronize display RTC to host local time. TLV 0x05. */
export function cmdSyncTime(date = null, sno = 1) {
  const now = date || new Date();
  const payload = pack(
    'HBBBBBH',
    Math.max(0, now.getFullYear() - 2000),
    now.getMonth() + 1,
    now.getDate(),
    now.getHours(),
    now.getMinutes(),
    now.getSeconds(),
    now.getMilliseconds(),
  );
  return buildFrame(encodeTlv(TLV.TIMING, payload), sno, CMD_TYPE_SET);
}

/** Delete all stored programs. TLV 0x08. */
export function cmdDeleteAll(sno = 1) {
  return buildFrame(encodeTlv(TLV.DELETE, bytesOf(0, 0xff)), sno, CMD_TYPE_SET);
}

/** Erase every stored program (vendor "format flash"): TLV 0x08 value 03, a normal SET frame. */
export function cmdFormatFlash(sno = 1) {
  return buildFrame(encodeTlv(TLV.DELETE, bytesOf(3)), sno, CMD_TYPE_SET);
}

/** Delete specific 1-based program IDs. TLV 0x08. */
export function cmdDeletePrograms(programIds1Based, sno = 1) {
  const ids = programIds1Based.map((p) => (p - 1) & 0xff);
  return buildFrame(encodeTlv(TLV.DELETE, bytesOf(0, ...ids)), sno, CMD_TYPE_SET);
}

/** Switch display to a stored program (1-based ID). TLV 0x18. */
export function cmdDispatchProgram(programId, { playFixedTime = null, playLoop = null, ignorePgmCmd = 0, sno = 1 } = {}) {
  let tail;
  if (playFixedTime != null) tail = concat(bytesOf(1), pack('H', playFixedTime));
  else if (playLoop != null) tail = concat(bytesOf(0), pack('H', playLoop));
  else tail = bytesOf(0xff);
  const body = concat(bytesOf(2, (programId - 1) & 0xff, ignorePgmCmd & 0xff), tail);
  return buildFrame(encodeTlv(TLV.DISPATCH, body), sno, CMD_TYPE_SET);
}

/**
 * Playlist playback mode (0=sequence, 1=single, 2=custom). TLV 0x36.
 * HARDWARE NOTE: model=1 `index` is the LIST POSITION, not the slot id (CLAUDE.md constraint 6).
 */
export function cmdPgmPlay(model = 0, index = 0, idsPro = null, sno = 1) {
  const body = [model & 0xff, index & 0xff];
  if (idsPro && idsPro.length) for (const pid of idsPro) body.push((pid - 1) & 0xff);
  return buildFrame(encodeTlv(TLV.PGM_PLAY, bytesOf(...body)), sno, CMD_TYPE_SET);
}

// ---------------------------------------------------------------------------
// Real-time drawing (TLV 0x32)
// ---------------------------------------------------------------------------

/** Fill a rectangle (inclusive x0..x1, y0..y1) in real time. TLV 0x32 type=1. */
export function cmdRtDrawRect(x0, y0, x1, y1, color, { sno = 1, unack = false } = {}) {
  const payload = concat(bytesOf(1), rgbBytes(color), bytesOf(0), pack('HHHH', x0, y0, x1, y1));
  return buildFrame(encodeTlv(TLV.RT_DRAW, payload), sno, CMD_TYPE_SET, unack ? FLAG_NO_ACK : FLAG_DEFAULT);
}

/** Draw [x, y] pixels in one color: bounding box + 1-bit MSB-first bitmap. TLV 0x32 type=16. */
export function cmdRtDrawPixels(pixels, color, { sno = 1, unack = false } = {}) {
  const pts = Array.from(pixels);
  if (pts.length === 0) throw new Error('pixels must not be empty');
  let x0 = Infinity, y0 = Infinity, x1 = -Infinity, y1 = -Infinity;
  for (const [x, y] of pts) {
    if (x < x0) x0 = x;
    if (y < y0) y0 = y;
    if (x > x1) x1 = x;
    if (y > y1) y1 = y;
  }
  const w = x1 - x0 + 1;
  const h = y1 - y0 + 1;
  const grid = new Uint8Array(w * h);
  for (const [x, y] of pts) grid[(y - y0) * w + (x - x0)] = 1;

  const bitmap = [];
  for (let row = 0; row < h; row++) {
    let acc = 0;
    let bit = 7;
    const base = row * w;
    for (let col = 0; col < w; col++) {
      acc += grid[base + col] << bit;
      if (bit === 0) {
        bitmap.push(acc);
        acc = 0;
        bit = 7;
      } else {
        bit -= 1;
      }
    }
    if (bit < 7) bitmap.push(acc);
  }

  const payload = concat(bytesOf(0), rgbBytes(color), pack('HHHH', x0, y0, x1, y1), Uint8Array.from(bitmap));
  return buildFrame(encodeTlv(TLV.RT_DRAW, payload), sno, CMD_TYPE_SET, unack ? FLAG_NO_ACK : FLAG_DEFAULT);
}

// ---------------------------------------------------------------------------
// Built-in modes: Clock, Countdown, Scoreboard, Spectrum, Ambient (TLV 0x33)
// ---------------------------------------------------------------------------

/** Built-in clock mode (TLV 0x33 type=0). */
export function cmdSetClockMode(fmt = 0, { clockStyle = null, dateStyle = null, color = null, sno = 1 } = {}) {
  let body = bytesOf(0, fmt & 0xff);
  if (clockStyle != null && dateStyle != null && color != null) {
    body = concat(body, bytesOf(clockStyle & 0xff, dateStyle & 0xff), rgbBytes(color));
  }
  return buildFrame(encodeTlv(TLV.ANI_NUM, body), sno, CMD_TYPE_SET);
}

/** Built-in countdown timer (TLV 0x33 type=1). */
export function cmdSetCountdown(hours, minutes, seconds, fmt = 0, sno = 1) {
  const body = bytesOf(1, fmt & 0xff, hours & 0xff, minutes & 0xff, seconds & 0xff);
  return buildFrame(encodeTlv(TLV.ANI_NUM, body), sno, CMD_TYPE_SET);
}

/** Built-in scoreboard (TLV 0x33 type=3). */
export function cmdSetScoreboard(scoreRed, scoreBlue, fmt = 0, sno = 1) {
  const body = pack('BBHH', 3, fmt & 0xff, scoreRed & 0xffff, scoreBlue & 0xffff);
  return buildFrame(encodeTlv(TLV.ANI_NUM, body), sno, CMD_TYPE_SET);
}

/** Built-in stopwatch (TLV 0x33 type=2). */
export function cmdSetStopwatch(fmt = 0, sno = 1) {
  return buildFrame(encodeTlv(TLV.ANI_NUM, bytesOf(2, fmt & 0xff)), sno, CMD_TYPE_SET);
}

/** Music spectrum (TLV 0x33 type=4). Device mic, or up to 100 host-supplied bar bytes. */
export function cmdSetMusicSpectrum(style = 0, { bars = null, useDeviceMic = true, sno = 1, unack = false } = {}) {
  const styleByte = (style & 0x7f) | (useDeviceMic ? 0x80 : 0);
  const body = [4, styleByte];
  if (!useDeviceMic) {
    const vals = bars != null ? Array.from(bars).slice(0, 100) : new Array(20).fill(0);
    for (const v of vals) body.push(Math.max(0, Math.min(255, toInt(v))));
  }
  return buildFrame(encodeTlv(TLV.ANI_NUM, bytesOf(...body)), sno, CMD_TYPE_SET, unack ? FLAG_NO_ACK : FLAG_DEFAULT);
}

/** Ambient / mood light (TLV 0x33 type=5). styleLight 0 = dynamic, 1 = solid color. */
export function cmdSetAmbientLight(
  styleLight = 0,
  styleVal = 0,
  { color = [255, 255, 255], colors = null, speed = 128, sno = 1 } = {},
) {
  const sl = styleLight === 1 ? 1 : 0;
  const parts = [bytesOf(5, sl, styleVal & 0xff)];
  if (sl === 0) {
    parts.push(bytesOf(speed & 0xff));
    if (colors && colors.length) for (const rgb of colors.slice(0, 8)) parts.push(rgbBytes(rgb));
  } else {
    parts.push(rgbBytes(color));
  }
  return buildFrame(encodeTlv(TLV.ANI_NUM, concat(...parts)), sno, CMD_TYPE_SET);
}

const GAME_OPT_CODES = Object.freeze({
  left: 37,
  up: 38,
  right: 39,
  down: 40,
  start: 115,
  pause: 112,
  done: 100,
  exit: 101,
});

/** Launch a built-in hardware game by ID (TLV 0x30: id + 128). */
export function cmdGameLaunch(gameId, sno = 1) {
  return buildFrame(encodeTlv(TLV.GAME, bytesOf((toInt(gameId) + 128) & 0xff)), sno, CMD_TYPE_SET);
}

/** D-pad / control input for a running built-in game (TLV 0x30). */
export function cmdGameAction(opt, sno = 1, unack = false) {
  const code = GAME_OPT_CODES[String(opt).toLowerCase()];
  if (code === undefined) {
    throw new Error(`Unknown game opt '${opt}'. Valid: ${Object.keys(GAME_OPT_CODES).sort().join(', ')}`);
  }
  return buildFrame(encodeTlv(TLV.GAME, bytesOf(code)), sno, CMD_TYPE_SET, unack ? FLAG_NO_ACK : FLAG_DEFAULT);
}

/** Global transition animation (TLV 0x38). */
export function cmdSetGlobalAni(val = 0, speed = 9, timeStay = 3, { disable = false, sno = 1 } = {}) {
  if (disable) return buildFrame(encodeTlv(TLV.GLOBAL_ANI, bytesOf(0)), sno, CMD_TYPE_SET);
  let mask = 0, bVal = 0, bSpd = 0, bStay = 0;
  if (val >= 0) { mask |= 1; bVal = val & 0xff; }
  if (speed >= 0) { mask |= 2; bSpd = speed & 0xff; }
  if (timeStay >= 0) { mask |= 4; bStay = timeStay & 0xff; }
  return buildFrame(encodeTlv(TLV.GLOBAL_ANI, bytesOf(mask, bVal, bSpd, bStay)), sno, CMD_TYPE_SET);
}

/** BLE hardware password (TLV 0x37). pwdType: 0=verify, 1=set, 2=clear, 3=query. */
export function cmdSetBlePassword(pwdType, password = '', sno = 1) {
  if (pwdType < 0 || pwdType > 3) throw new RangeError('pwd_type must be 0..3');
  const body = concat(bytesOf(pwdType), pwdType < 2 ? asciiBytes(password) : EMPTY);
  return buildFrame(encodeTlv(TLV.PWD, body), sno, CMD_TYPE_SET);
}

// ---------------------------------------------------------------------------
// Multi-frame program uploads (YSTP01 images, native GIFs, text)
// ---------------------------------------------------------------------------

/**
 * TLV 0x16 (PERIOD_PRO): date/weekday/time schedule stored in the panel's flash.
 * weekdays: 1=Mon .. 7=Sun. timeWindows: ["HH:MM-HH:MM", ...].
 */
export function encodePeriodProTlv(
  timeWindows,
  { weekdays = [1, 2, 3, 4, 5, 6, 7], startDate = '2026-01-01', endDate = '2099-12-31', typePeriod = 0 } = {},
) {
  const [sy, sm, sd] = startDate.split('-').map(toInt);
  const [ey, em, ed] = endDate.split('-').map(toInt);
  let weekMask = 0;
  for (const d of weekdays) {
    const day = toInt(d);
    if (day >= 1 && day <= 7) weekMask |= 1 << (day - 1);
  }
  if (weekMask === 0) weekMask = 0x7f;
  const parts = [bytesOf(typePeriod & 0xff), pack('HBBHBBBB', sy, sm, sd, ey, em, ed, weekMask, timeWindows.length & 0xff)];
  for (const win of timeWindows) {
    const [sPart, ePart] = win.trim().split('-');
    const [sh, smin] = sPart.split(':').map(toInt);
    const [eh, emin] = ePart.split(':').map(toInt);
    parts.push(bytesOf(sh & 0xff, smin & 0xff, eh & 0xff, emin & 0xff));
  }
  return encodeTlv(TLV.PERIOD_PRO, concat(...parts));
}

/** Program header TLV bundle (module a829 ce() + re()). */
function buildProgramHeaderTlv(
  idPro0,
  width,
  height,
  { dataSave = 0, cover = true, playLoop = 1, playFixedTime = null, typeBg = 0, periodProTlv = null } = {},
) {
  const parts = [];
  if (idPro0 !== 0xff) parts.push(encodeTlv(cover ? TLV.COVER_PRO : TLV.DELETE, bytesOf(0, idPro0)));
  parts.push(encodeTlv(TLV.DATA_SAVE, bytesOf(1 - dataSave)));
  parts.push(encodeTlv(TLV.ID_PRO, bytesOf(idPro0)));
  const fixed = playFixedTime != null && playFixedTime > 0;
  parts.push(encodeTlv(TLV.PRO_PROP, pack('BBHH', typeBg & 0xff, fixed ? 1 : 0, fixed ? playFixedTime : playLoop, 3)));
  if (periodProTlv && periodProTlv.length) parts.push(periodProTlv);
  parts.push(encodeTlv(TLV.ID_RECT, bytesOf(0)));
  parts.push(encodeTlv(TLV.RECT_POS, pack('HHHHB', 0, 0, width, height, 0)));
  return concat(...parts);
}

/** Split a resource payload into TLV 0x12 + 0x13 chunk bundles (module a829 R()). */
function buildDataChunkTlvs(rawData, idPro0, idRect0, idItem0, { dataSave = 0, chunkSize = DEFAULT_DATA_CHUNK_SIZE } = {}) {
  const totalChunks = Math.max(1, Math.ceil(rawData.length / chunkSize));
  const prefix = concat(
    encodeTlv(TLV.DATA_SAVE, bytesOf(1 - dataSave)),
    encodeTlv(TLV.ID_PRO, bytesOf(idPro0)),
    encodeTlv(TLV.ID_RECT, bytesOf(idRect0)),
    encodeTlv(TLV.ID_ITEM, bytesOf(idItem0)),
  );
  const bundles = [];
  for (let idx = 0; idx < totalChunks; idx++) {
    const chunk = rawData.slice(idx * chunkSize, (idx + 1) * chunkSize);
    const meta = encodeTlv(TLV.DATA_META, pack('HHHB', totalChunks, idx, chunkSize, 0));
    bundles.push(concat(prefix, meta, encodeTlv(TLV.DATA_CHUNK, chunk)));
  }
  return bundles;
}

/**
 * Wrap TLV bundles into wire frames (module a829 de()): one frame if the total fits in
 * maxSinglePktTlv bytes, otherwise one frame per bundle with incrementing sno.
 */
function wrapProgramBundles(bundles, startSno, maxSinglePktTlv = 997) {
  const totalLen = bundles.reduce((n, b) => n + b.length, 0);
  if (totalLen <= maxSinglePktTlv) return [buildFrame(concat(...bundles), startSno, CMD_TYPE_SET)];
  const frames = [];
  let sno = startSno;
  for (const bundle of bundles) {
    frames.push(buildFrame(bundle, sno, CMD_TYPE_SET));
    sno = (sno + 1) & 0xffff;
  }
  return frames;
}

function itemHeader(dataSave, idPro0, idRect, typeAni, speed, timeStay, itemCtrl) {
  return concat(
    encodeTlv(TLV.DATA_SAVE, bytesOf(1 - dataSave)),
    encodeTlv(TLV.ID_PRO, bytesOf(idPro0)),
    encodeTlv(TLV.ID_RECT, bytesOf(idRect)),
    encodeTlv(TLV.ID_ITEM, bytesOf(0)),
    encodeTlv(TLV.ANIMATE, bytesOf(typeAni & 0xff, speed & 0xff, timeStay & 0xff)),
    encodeTlv(TLV.ITEM_CTRL, itemCtrl),
  );
}

/**
 * Frames to upload a graphic resource (YSTP01 container or raw GIF bytes).
 * HARDWARE NOTE: live uploads write show_now=false to the inactive slot, then switch
 * (CLAUDE.md constraint 3); that orchestration lives above this layer.
 */
export function buildGraphicProgramFrames(
  resourceBytes,
  width,
  height,
  {
    programId = 1,
    startSno = 1,
    speed = 9,
    timeStay = 3,
    typeAni = 1,
    playLoop = 1,
    playFixedTime = null,
    showNow = true,
    dataSave = 0,
    chunkSize = DEFAULT_DATA_CHUNK_SIZE,
    periodProTlv = null,
  } = {},
) {
  const idPro0 = (programId - 1) & 0xff;
  const fixed = playFixedTime != null && playFixedTime > 0;
  const bundles = [
    buildProgramHeaderTlv(idPro0, width, height, { dataSave, playLoop, playFixedTime, periodProTlv }),
  ];

  // play mode, uint16 loop/fixed-time, item_type=10 (graphic)
  const itemCtrl = concat(bytesOf(fixed ? 1 : 0), pack('H', fixed ? playFixedTime : playLoop), bytesOf(10));
  bundles.push(itemHeader(dataSave, idPro0, 0, typeAni, speed, timeStay, itemCtrl));
  bundles.push(...buildDataChunkTlvs(resourceBytes, idPro0, 0, 0, { dataSave, chunkSize }));

  if (showNow) {
    const disp = fixed ? pack('BBBBH', 2, idPro0, 0, 1, playFixedTime) : pack('BBBB', 2, idPro0, 0, 0xff);
    bundles.push(encodeTlv(TLV.DISPATCH, disp));
  }
  return wrapProgramBundles(bundles, startSno);
}

const YSTP01_MAGIC = Uint8Array.from([0x59, 0x53, 0x54, 0x50, 0x30, 0x31]); // "YSTP01"
const GIF_MAGIC = Uint8Array.from([0x47, 0x49, 0x46]); // "GIF"

export function buildImageProgramFrames(ystp01Bytes, width, height, options = {}) {
  if (!startsWith(ystp01Bytes, YSTP01_MAGIC)) throw new Error('Payload does not start with YSTP01 magic');
  return buildGraphicProgramFrames(ystp01Bytes, width, height, options);
}

/** Upload a raw GIF using the hardware's native GIF passthrough (timeStay defaults to 0). */
export function buildGifProgramFrames(gifBytes, width, height, options = {}) {
  if (!startsWith(gifBytes, GIF_MAGIC)) throw new Error('Payload does not start with GIF header');
  return buildGraphicProgramFrames(gifBytes, width, height, { timeStay: 0, ...options });
}

const enc = (s) => Uint8Array.from(s, (c) => c.charCodeAt(0));
const CLOCK_PLACEHOLDERS = [
  [enc('{YYYY}'), bytesOf(6, 4, 0)],
  [enc('{YY}'), bytesOf(6, 2, 0)],
  [enc('{MM}'), bytesOf(6, 2, 1)],
  [enc('{DD}'), bytesOf(6, 2, 2)],
  [enc('{hh}'), bytesOf(6, 2, 3)],
  [enc('{mm}'), bytesOf(6, 2, 4)],
  [enc('{ss}'), bytesOf(6, 2, 5)],
  [enc('{w}'), bytesOf(6, 0, 6, 2, 7, 210, 187, 182, 254, 200, 253, 203, 196, 206, 229, 193, 249, 200, 213)],
];

/** Encode a text_clock template with live firmware RTC opcodes (module a829 lines 316-340). */
export function encodeTextClockPlaceholders(template) {
  let raw = gbBytes(template);
  for (const [token, opcode] of CLOCK_PLACEHOLDERS) raw = replaceAll(raw, token, opcode);
  return raw;
}

const ANI_MAP = { left: 0, static: 1, up: 4, right: 27 };
const H_MAP = { left: 0, center: 1, right: 2 };
const V_MAP = { top: 0, center: 1, bottom: 2 };
const lookup = (map, key, fallback) => (Object.prototype.hasOwnProperty.call(map, key) ? map[key] : fallback);

function textStream(alignV, alignH, color, bgColor, fontSize, encodedText) {
  return concat(
    bytesOf(3, 0, lookup(V_MAP, alignV, 1), 3, 1, lookup(H_MAP, alignH, 1)),
    bytesOf(0),
    rgbBytes(color),
    rgbBytes(bgColor),
    bytesOf(1, 1, 0, fontSize & 0xff),
    encodedText,
  );
}

/** Text item ITEM_CTRL ("<BHBBBBBH"): loop mode, loop=1, item_type=6, code=1, font=0, size, rotate, interval. */
const textItemCtrl = (fontSize, interval) => pack('BHBBBBBH', 0, 1, 6, 1, 0, fontSize & 0xff, 0, interval & 0xffff);

/**
 * Standalone hardware-ticking text_clock program (module a829 se() + te(s.text_clock)).
 * Optional background resource: bgMode "behind" (type_bg=4) or "mask" (type_bg=1).
 * Note: like the Python original, periodProTlv is accepted but not written.
 */
export function buildTextClockProgramFrames(
  template,
  width,
  height,
  {
    color = [5, 217, 232],
    bgColor = [0, 0, 0],
    fontSize = 16,
    scroll = 'static',
    speed = 9,
    timeStay = 3,
    alignH = 'center',
    alignV = 'center',
    programId = 1,
    startSno = 1,
    showNow = true,
    dataSave = 0,
    backgroundResource = null,
    bgMode = 'behind',
    chunkSize = DEFAULT_DATA_CHUNK_SIZE,
    periodProTlv = null, // eslint-disable-line no-unused-vars
  } = {},
) {
  const typeAni = lookup(ANI_MAP, scroll, 1);
  const interval = typeAni === 4 ? height : width;
  const hasBg = backgroundResource != null;
  const isMask = hasBg && bgMode === 'mask';
  const effColor = isMask ? [255, 255, 255] : color;
  const clockStream = textStream(alignV, alignH, effColor, bgColor, fontSize, encodeTextClockPlaceholders(template));

  const idPro0 = (programId - 1) & 0xff;
  const effTypeBg = hasBg ? (isMask ? 1 : 4) : 0;
  let progHdr = buildProgramHeaderTlv(idPro0, width, height, { dataSave, typeBg: effTypeBg });
  if (hasBg) {
    progHdr = concat(progHdr, encodeTlv(TLV.ID_RECT, bytesOf(1)), encodeTlv(TLV.RECT_POS, pack('HHHHB', 0, 0, width, height, 1)));
  }
  const bundles = [progHdr];

  bundles.push(itemHeader(dataSave, idPro0, 0, typeAni, speed, timeStay, textItemCtrl(fontSize, interval)));
  bundles.push(...buildDataChunkTlvs(clockStream, idPro0, 0, 0, { dataSave, chunkSize }));

  if (hasBg) {
    bundles.push(itemHeader(dataSave, idPro0, 1, 1, speed, 0, bytesOf(0, 1, 0, 10)));
    bundles.push(...buildDataChunkTlvs(backgroundResource, idPro0, 1, 0, { dataSave, chunkSize }));
  }
  if (showNow) bundles.push(encodeTlv(TLV.DISPATCH, pack('BBBB', 2, idPro0, 0, 0xff)));
  return wrapProgramBundles(bundles, startSno);
}

/**
 * Multi-region hardware-ticking clock program. Each region:
 *   { template, x, y, w, h, color, bg_color, font_size, scroll, align_h, align_v }
 * (snake_case keys, same as the server's JSON, so stored configs can be passed straight through).
 */
export function buildMultiRegionHwClockFrames(
  regions,
  width,
  height,
  {
    programId = 1,
    startSno = 1,
    showNow = true,
    dataSave = 0,
    backgroundResource = null,
    bgMode = 'behind',
    chunkSize = DEFAULT_DATA_CHUNK_SIZE,
    periodProTlv = null,
  } = {},
) {
  if (!regions || regions.length === 0) throw new Error('regions must contain at least one region');
  const get = (reg, key, fallback) => (reg[key] !== undefined ? reg[key] : fallback);
  const idPro0 = (programId - 1) & 0xff;
  const hasBg = backgroundResource != null;
  const isMask = hasBg && bgMode === 'mask';

  const hdr = [];
  if (idPro0 !== 0xff) hdr.push(encodeTlv(TLV.COVER_PRO, bytesOf(0, idPro0)));
  hdr.push(encodeTlv(TLV.DATA_SAVE, bytesOf(1 - dataSave)));
  hdr.push(encodeTlv(TLV.ID_PRO, bytesOf(idPro0)));
  const typeBg = hasBg ? (isMask ? 1 : 4) : 0;
  hdr.push(encodeTlv(TLV.PRO_PROP, pack('BBHH', typeBg, 0, 1, 3)));
  if (periodProTlv && periodProTlv.length) hdr.push(periodProTlv);

  regions.forEach((reg, rIdx) => {
    const rx = toInt(get(reg, 'x', 0));
    const ry = toInt(get(reg, 'y', 0));
    const rw = toInt(get(reg, 'w', width));
    const rh = toInt(get(reg, 'h', height));
    hdr.push(encodeTlv(TLV.ID_RECT, bytesOf(rIdx)));
    hdr.push(encodeTlv(TLV.RECT_POS, pack('HHHHB', rx, ry, rw, rh, 0)));
  });

  const bgRectIdx = regions.length;
  if (hasBg) {
    hdr.push(encodeTlv(TLV.ID_RECT, bytesOf(bgRectIdx)));
    hdr.push(encodeTlv(TLV.RECT_POS, pack('HHHHB', 0, 0, width, height, 1)));
  }
  const bundles = [concat(...hdr)];

  regions.forEach((reg, rIdx) => {
    const rw = toInt(get(reg, 'w', width));
    const rh = toInt(get(reg, 'h', height));
    const typeAni = lookup(ANI_MAP, get(reg, 'scroll', 'static'), 1);
    const interval = typeAni === 4 ? rh : rw;
    const fontSize = toInt(get(reg, 'font_size', 16));
    const color = isMask ? [255, 255, 255] : get(reg, 'color', [5, 217, 232]);
    const bgColor = get(reg, 'bg_color', [0, 0, 0]);
    if (reg.template === undefined) throw new Error(`region ${rIdx} is missing 'template'`);
    const stream = textStream(
      get(reg, 'align_v', 'center'),
      get(reg, 'align_h', 'center'),
      color,
      bgColor,
      fontSize,
      encodeTextClockPlaceholders(reg.template),
    );
    bundles.push(itemHeader(dataSave, idPro0, rIdx, typeAni, 9, 3, textItemCtrl(fontSize, interval)));
    bundles.push(...buildDataChunkTlvs(stream, idPro0, rIdx, 0, { dataSave, chunkSize }));
  });

  if (hasBg) {
    bundles.push(itemHeader(dataSave, idPro0, bgRectIdx, 1, 9, 0, bytesOf(0, 1, 0, 10)));
    bundles.push(...buildDataChunkTlvs(backgroundResource, idPro0, bgRectIdx, 0, { dataSave, chunkSize }));
  }
  if (showNow) bundles.push(encodeTlv(TLV.DISPATCH, pack('BBBB', 2, idPro0, 0, 0xff)));
  return wrapProgramBundles(bundles, startSno);
}

/** Hardware-rendered text program (module a829 se()). scroll: static/left/up/right. */
export function buildTextProgramFrames(
  text,
  width,
  height,
  {
    color = [255, 255, 255],
    bgColor = [0, 0, 0],
    fontSize = 16,
    scroll = 'left',
    speed = 9,
    timeStay = 3,
    programId = 1,
    startSno = 1,
    showNow = true,
    dataSave = 0,
    chunkSize = DEFAULT_DATA_CHUNK_SIZE,
  } = {},
) {
  const typeAni = lookup(ANI_MAP, scroll, 0);
  const interval = typeAni === 4 ? height : width;
  const stream = textStream('center', 'center', color, bgColor, fontSize, gbBytes(text));

  const idPro0 = (programId - 1) & 0xff;
  const bundles = [buildProgramHeaderTlv(idPro0, width, height, { dataSave })];
  bundles.push(itemHeader(dataSave, idPro0, 0, typeAni, speed, timeStay, textItemCtrl(fontSize, interval)));
  bundles.push(...buildDataChunkTlvs(stream, idPro0, 0, 0, { dataSave, chunkSize }));
  if (showNow) bundles.push(encodeTlv(TLV.DISPATCH, pack('BBBB', 2, idPro0, 0, 0xff)));
  return wrapProgramBundles(bundles, startSno);
}
