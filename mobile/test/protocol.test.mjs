// Byte-for-byte parity tests: JS protocol port vs the Python reference (fixtures from
// tools/gen_js_fixtures.py). Every fixture case must have a twin here, and vice versa.

import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { readFileSync } from 'node:fs';

import * as c from '../protocol/commands.js';
import { encodeSolidColorYstp01, encodeYstp01, framesToYstp01 } from '../protocol/imageCodec.js';
import { PacketParser, buildFrame, encodeTlv, splitBleWrites, verifyChecksum } from '../protocol/framing.js';
import { decodeResponse } from '../protocol/decoder.js';
import { fromHex, toHex } from '../protocol/bytes.js';
import { fakeGif, genFrame, genSource } from './inputs.mjs';

const golden = JSON.parse(readFileSync(new URL('./fixtures/protocol_golden.json', import.meta.url), 'utf8'));

function assertBlob(actual, expected, name) {
  if (expected.hex !== undefined) {
    assert.equal(toHex(actual), expected.hex, `${name}: bytes differ from Python`);
  } else {
    assert.equal(actual.length, expected.len, `${name}: length differs from Python`);
    const sha = createHash('sha256').update(actual).digest('hex');
    assert.equal(sha, expected.sha256, `${name}: sha256 differs from Python`);
  }
}

function runCases(group, cases, check) {
  const expectedNames = Object.keys(golden[group]).sort();
  test(`${group}: every Python case has a JS twin`, () => {
    assert.deepEqual(Object.keys(cases).sort(), expectedNames);
  });
  for (const name of expectedNames) {
    test(`${group}: ${name}`, () => check(cases[name](), golden[group][name], name));
  }
}

// --- commands ----------------------------------------------------------------------------

const period = () =>
  c.encodePeriodProTlv(['08:00-12:00', '13:30-18:00'], {
    weekdays: [1, 3, 5],
    startDate: '2026-02-03',
    endDate: '2027-12-31',
  });

runCases(
  'commands',
  {
    get_dev_info_all: () => c.cmdGetDevInfoAll(7),
    get_dev_info_all_key: () => c.cmdGetDevInfoAll(8, 'abc123'),
    get_dev_info: () => c.cmdGetDevInfo(2, 'k'),
    get_param_dev: () => c.cmdGetParamDev(3),
    get_power: () => c.cmdGetPower(4),
    get_light: () => c.cmdGetLight(5),
    get_rotate: () => c.cmdGetRotate(6),
    get_mirror: () => c.cmdGetMirror(65535),
    set_power_on: () => c.cmdSetPower(true, 9),
    set_power_off: () => c.cmdSetPower(false),
    brightness_0: () => c.cmdSetBrightness(0),
    brightness_7: () => c.cmdSetBrightness(7, 300),
    brightness_99: () => c.cmdSetBrightness(99),
    brightness_schedule: () => c.cmdSetBrightnessSchedule([['08:00', 12], ['22:30', 2], [' 6:05 ', 20]]),
    power_schedule: () => c.cmdSetPowerSchedule(['08:00-23:00', '01:15-02:45'], 12),
    rotation_0: () => c.cmdSetRotation(0),
    rotation_90: () => c.cmdSetRotation(90),
    rotation_270: () => c.cmdSetRotation(270),
    rotation_neg90: () => c.cmdSetRotation(-90),
    rotation_450: () => c.cmdSetRotation(450),
    mirror_on: () => c.cmdSetMirror(true, 13),
    sync_time: () => c.cmdSyncTime(new Date(2026, 10, 26, 14, 5, 9, 123), 14),
    delete_all: () => c.cmdDeleteAll(),
    format_flash: () => c.cmdFormatFlash(15),
    delete_programs: () => c.cmdDeletePrograms([1, 2, 9]),
    dispatch_default: () => c.cmdDispatchProgram(2),
    dispatch_fixed: () => c.cmdDispatchProgram(3, { playFixedTime: 30, sno: 16 }),
    dispatch_loop: () => c.cmdDispatchProgram(1, { playLoop: 5, ignorePgmCmd: 1 }),
    pgm_play_single: () => c.cmdPgmPlay(1, 1, null, 17),
    pgm_play_custom: () => c.cmdPgmPlay(2, 0, [1, 3, 4]),
    rt_draw_rect: () => c.cmdRtDrawRect(0, 0, 63, 63, [255, 0, 128], { sno: 11, unack: true }),
    rt_draw_pixels: () => c.cmdRtDrawPixels([[3, 4], [10, 4], [5, 9], [17, 20]], [1, 2, 3]),
    rt_draw_pixel_one: () => c.cmdRtDrawPixels([[0, 0]], [9, 9, 9], { unack: true }),
    clock_mode_plain: () => c.cmdSetClockMode(1),
    clock_mode_styled: () => c.cmdSetClockMode(0, { clockStyle: 2, dateStyle: 1, color: [9, 8, 7], sno: 18 }),
    countdown: () => c.cmdSetCountdown(1, 2, 3, 1),
    scoreboard: () => c.cmdSetScoreboard(300, 7, 0),
    stopwatch: () => c.cmdSetStopwatch(1),
    spectrum_mic: () => c.cmdSetMusicSpectrum(3),
    spectrum_bars: () => c.cmdSetMusicSpectrum(2, { useDeviceMic: false, bars: [0, 100, 300, -5, 255], unack: true }),
    spectrum_default_bars: () => c.cmdSetMusicSpectrum(1, { useDeviceMic: false }),
    ambient_dynamic: () => c.cmdSetAmbientLight(0, 3, { colors: [[1, 2, 3], [4, 5, 6]], speed: 200 }),
    ambient_solid: () => c.cmdSetAmbientLight(1, 0, { color: [10, 20, 30] }),
    ambient_plain: () => c.cmdSetAmbientLight(0, 1),
    game_launch: () => c.cmdGameLaunch(3),
    game_left: () => c.cmdGameAction('LEFT'),
    game_start_unack: () => c.cmdGameAction('start', 1, true),
    global_ani_default: () => c.cmdSetGlobalAni(),
    global_ani_disable: () => c.cmdSetGlobalAni(0, 9, 3, { disable: true }),
    global_ani_partial: () => c.cmdSetGlobalAni(-1, 5, -1),
    ble_pwd_set: () => c.cmdSetBlePassword(1, '1234'),
    ble_pwd_clear: () => c.cmdSetBlePassword(2, 'ignored'),
    ble_pwd_query: () => c.cmdSetBlePassword(3),
    period_pro: period,
    period_pro_all_days: () => c.encodePeriodProTlv(['00:00-23:59'], { weekdays: [] }),
    text_clock_placeholders: () => c.encodeTextClockPlaceholders('{hh}:{mm}:{ss} {w} {YYYY}-{MM}-{DD} {YY}'),
  },
  assertBlob,
);

// --- multi-frame programs ------------------------------------------------------------------

const solid = () => encodeSolidColorYstp01(64, 64, 255, 0, 0);
const regions = [
  { template: '{hh}:{mm}', x: 0, y: 0, w: 64, h: 32, color: [255, 0, 0], font_size: 16 },
  {
    template: '{DD}/{MM} {w}',
    x: 0,
    y: 32,
    w: 64,
    h: 32,
    scroll: 'left',
    align_h: 'left',
    align_v: 'bottom',
    bg_color: [0, 0, 40],
  },
];
const weekendPeriod = () => c.encodePeriodProTlv(['08:00-12:00'], { weekdays: [6, 7] });

runCases(
  'programs',
  {
    image_solid: () => c.buildImageProgramFrames(solid(), 64, 64, { programId: 1, startSno: 10, showNow: false }),
    image_gradient: () =>
      c.buildImageProgramFrames(encodeYstp01([genFrame(64, 64, 0, 0)], 64, 64), 64, 64, {
        programId: 2,
        playFixedTime: 15,
        startSno: 65530,
      }),
    gif_ram: () => c.buildGifProgramFrames(fakeGif(5000), 64, 64, { programId: 3, dataSave: 1, startSno: 100 }),
    gif_period: () =>
      c.buildGifProgramFrames(fakeGif(300), 64, 64, { programId: 4, periodProTlv: weekendPeriod(), showNow: false }),
    gif_small_chunks: () => c.buildGifProgramFrames(fakeGif(700), 64, 64, { chunkSize: 200, timeStay: 5, speed: 3 }),
    text_up: () => c.buildTextProgramFrames('Hello LOY', 64, 64, { color: [255, 0, 0], scroll: 'up', programId: 3 }),
    text_default: () => c.buildTextProgramFrames('Hi', 64, 32),
    text_long: () => c.buildTextProgramFrames('A'.repeat(1200), 64, 64, { scroll: 'unknown', fontSize: 12, startSno: 40 }),
    text_clock_plain: () => c.buildTextClockProgramFrames('{hh}:{mm}', 64, 64, { startSno: 5 }),
    text_clock_mask: () =>
      c.buildTextClockProgramFrames('{hh}:{mm}:{ss}', 64, 64, {
        backgroundResource: fakeGif(1500),
        bgMode: 'mask',
        scroll: 'right',
        alignH: 'left',
        alignV: 'top',
        programId: 2,
        color: [1, 2, 3],
        fontSize: 24,
      }),
    text_clock_behind: () =>
      c.buildTextClockProgramFrames('{w}', 64, 64, {
        backgroundResource: solid(),
        scroll: 'up',
        dataSave: 1,
        showNow: false,
      }),
    multi_region: () => c.buildMultiRegionHwClockFrames(regions, 64, 64, { programId: 2, startSno: 20 }),
    multi_region_bg: () =>
      c.buildMultiRegionHwClockFrames(regions, 64, 64, {
        backgroundResource: fakeGif(2500),
        bgMode: 'mask',
        periodProTlv: weekendPeriod(),
      }),
  },
  (actual, expected, name) => {
    assert.equal(actual.length, expected.length, `${name}: frame count differs from Python`);
    actual.forEach((frame, i) => assertBlob(frame, expected[i], `${name}[${i}]`));
  },
);

// --- YSTP01 image codec ----------------------------------------------------------------------

const enc = (specs, w, h, opts) => encodeYstp01(specs.map(([f, k]) => genFrame(w, h, f, k)), w, h, opts);
const imageCases = {
  ystp_2colors: () => enc([[0, 2]], 16, 8),
  ystp_3colors: () => enc([[0, 3]], 13, 5),
  ystp_4colors_2frames: () => enc([[0, 4], [1, 4]], 10, 6),
  ystp_16colors: () => enc([[0, 16]], 17, 9),
  ystp_200colors: () => enc([[0, 200]], 64, 64),
  ystp_256colors_3frames: () => enc([[0, 256], [1, 256], [2, 256]], 32, 32),
  ystp_gradient_24: () => enc([[0, 0]], 64, 64),
  ystp_palette_overflow_across_frames: () => enc([[0, 200], [1, 0]], 20, 20),
  ystp_gamma: () => enc([[0, 16]], 16, 16, { gamma: 2.2 }),
  ystp_gamma_24: () => enc([[0, 0]], 16, 16, { gamma: 0.8 }),
  ystp_len_valid: () => enc([[0, 4]], 8, 8, { lenValid: 3 }),
  ystp_force24: () => enc([[0, 2]], 8, 4, { forceRgb24: true }),
  solid: () => encodeSolidColorYstp01(64, 64, 12, 34, 56),
  solid_gamma: () => encodeSolidColorYstp01(8, 8, 200, 100, 50, 2.2),
};
for (const [w, h] of [[37, 23], [100, 100], [640, 480], [7, 3], [64, 64], [333, 777], [99, 101], [2, 200]]) {
  const frames = () => [{ rgb: genSource(w, h), width: w, height: h }];
  imageCases[`pil_${w}x${h}_stretch`] = () => framesToYstp01(frames(), 64, 64);
  imageCases[`pil_${w}x${h}_aspect`] = () => framesToYstp01(frames(), 64, 64, { keepAspect: true });
}
runCases('images', imageCases, assertBlob);

// --- decoder & streaming parser ------------------------------------------------------------

for (const [name, { raw, decoded }] of Object.entries(golden.decoder)) {
  test(`decoder: ${name}`, () => {
    const pkts = new PacketParser().feed(fromHex(raw));
    assert.deepEqual(pkts.map(decodeResponse), decoded);
  });
}

test('parser: fragmented stream with garbage, bad checksum and bad length', () => {
  const { chunks, decoded, leftover } = golden.parser_stream;
  const parser = new PacketParser();
  const got = [];
  for (const hex of chunks) got.push(...parser.feed(fromHex(hex)).map(decodeResponse));
  assert.deepEqual(got, decoded);
  assert.equal(toHex(parser._buf), leftover);
});

// --- safety guards (CLAUDE.md constraint 7) -------------------------------------------------

test('buildFrame refuses OTA cmd_type 4', () => {
  assert.throws(() => buildFrame(new Uint8Array([0]), 1, 4), /OTA/);
  assert.throws(() => buildFrame(new Uint8Array([0]), 1, 0x104), /OTA/);
});

test('splitBleWrites: 180-byte chunks that rejoin to the frame', () => {
  const frame = c.buildGifProgramFrames(fakeGif(900), 64, 64)[0];
  const chunks = splitBleWrites(frame);
  assert.ok(chunks.every((ch, i) => ch.length === (i < chunks.length - 1 ? 180 : frame.length % 180 || 180)));
  assert.equal(toHex(Uint8Array.from(chunks.flatMap((ch) => [...ch]))), toHex(frame));
  assert.ok(verifyChecksum(frame));
});

test('encodeTlv uses the 2- and 3-byte length forms', () => {
  assert.equal(toHex(encodeTlv(1, new Uint8Array(200)).subarray(0, 3)), '0181c8');
  assert.equal(toHex(encodeTlv(1, new Uint8Array(300)).subarray(0, 4)), '01822c01');
});

test('text with non-ASCII characters becomes "?" (known GB18030 gap)', () => {
  const frames = c.buildTextProgramFrames('é', 64, 64);
  const ascii = c.buildTextProgramFrames('?', 64, 64);
  assert.equal(toHex(frames[0]), toHex(ascii[0]));
});
