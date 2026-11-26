/**
 * BLE transport for the YS / YSTP01 display. Port of protocol/transport.py.
 *
 * BleTransport holds the protocol logic (stop-and-wait ACKs, retries, progress, cancel) and talks to
 * the radio through a small adapter, so the same code runs on:
 *   - iPhone / Android via @capacitor-community/bluetooth-le  -> CapacitorBleAdapter (adapters.js)
 *   - Chrome / Edge on Android and desktop via Web Bluetooth  -> WebBluetoothAdapter (adapters.js)
 *   - tests via any object with the same 6 methods
 *
 * Adapter interface:
 *   async connect(deviceId, onDisconnect)    open the GATT link
 *   async startNotifications(onData)         onData(Uint8Array) for every FFF1 notification
 *   async stopNotifications()
 *   async write(chunk, withResponse)          one GATT write to FFF2
 *   async disconnect()
 *   isConnected (getter), mtu (getter, ATT MTU or null)
 *
 * HARDWARE RULES (CLAUDE.md):
 *   #2 Sliding window MUST stay 1: only stop-and-wait profiles exist here; the Python sliding-window
 *      profiles are simulation-only and are not ported. setProfile() refuses their names.
 *   #5 Always disconnect gracefully: a failed connect() tears the link down before rethrowing.
 */

import {
  CMD_TYPE_GET,
  DEFAULT_BLE_CHUNK_SIZE,
  FLAG_ACK_REQUIRED,
  FLAG_CHECKSUM,
  RESP_TYPE_GET_ACK,
  RESP_TYPE_SET_ACK,
  TLV,
} from './constants.js';
import { bytesOf, concat, pack, readU16LE } from './bytes.js';
import { decodeResponse } from './decoder.js';
import { PacketParser, buildFrame, encodeTlv, splitBleWrites } from './framing.js';

export const BLE_PROFILES = Object.freeze({
  conservative: Object.freeze({
    name: 'conservative',
    bleChunkSize: DEFAULT_BLE_CHUNK_SIZE,
    swndMax: 1,
    writeDelayMs: 15,
    writeWithResponse: false,
    retries: 3,
    estimatedBps: 1950,
    hardwareVerified: true,
    description: '180B chunks, 15ms pacing, stop-and-wait ACK (verified 1953 B/s on EXYC-A)',
  }),
  ys_l_fast: Object.freeze({
    name: 'ys_l_fast',
    bleChunkSize: DEFAULT_BLE_CHUNK_SIZE,
    swndMax: 1,
    writeDelayMs: 2,
    writeWithResponse: false,
    retries: 3,
    estimatedBps: 1850,
    hardwareVerified: true,
    description: '180B chunks, 2ms pacing, stop-and-wait ACK (verified 1800 B/s on EXYC-A)',
  }),
  safe_ack: Object.freeze({
    name: 'safe_ack',
    bleChunkSize: 180,
    swndMax: 1,
    writeDelayMs: 25,
    writeWithResponse: true,
    retries: 4,
    estimatedBps: 2200,
    hardwareVerified: false,
    description: '180B Write-With-Response fallback for strict BLE stacks',
  }),
});

/** Python's swnd > 1 profiles. They wedge the panel's BLE RX buffer, so they are refused by name. */
const REFUSED_SWND_PROFILES = Object.freeze({ ys_l_swnd3: 3, balanced: 5, fast: 10 });

/** Safest fast profile for a device name (never a sliding-window one). */
export function recommendProfile(deviceName = '', version = '') { // eslint-disable-line no-unused-vars
  return (deviceName || '').endsWith('L') ? 'ys_l_fast' : 'conservative';
}

export class DisplayNotAdvertising extends Error {
  constructor(address) {
    super(
      'Display not found over Bluetooth. It is either powered off, or still connected to another app ' +
        '(LOY on your phone, or LOY Studio on your Mac). Close the other app; if it still is not found, ' +
        "unplug the display's USB power for 3 seconds and try again.",
    );
    this.name = 'DisplayNotAdvertising';
    this.address = address;
  }
}

export class TransferCancelled extends Error {
  constructor() {
    super('Transfer cancelled by user');
    this.name = 'TransferCancelled';
  }
}

export class AckTimeout extends Error {
  constructor(sno) {
    super(`Timed out waiting for ACK on sno=${sno}`);
    this.name = 'AckTimeout';
    this.sno = sno;
  }
}

const sleep = (ms) => (ms > 0 ? new Promise((resolve) => setTimeout(resolve, ms)) : Promise.resolve());
const now = () => (typeof performance !== 'undefined' ? performance.now() : Date.now());
const round = (v, digits) => Math.round(v * 10 ** digits) / 10 ** digits;

function emptyProgress(profile) {
  return {
    active: false,
    label: '',
    profile,
    sent_frames: 0,
    total_frames: 0,
    sent_bytes: 0,
    total_bytes: 0,
    percent: 0,
    elapsed_s: 0,
    eta_s: 0,
    measured_bps: 0,
    cancelled: false,
    error: null,
  };
}

/** Protocol-side transport logic shared by the real and mock transports. */
export class BaseTransport {
  constructor({ profile = 'conservative', retryBackoffMs = 150 } = {}) {
    this._sno = 1;
    this._packetLogCb = null;
    this._progressCb = null;
    this._profile = BLE_PROFILES[profile] || BLE_PROFILES.conservative;
    this._cancelRequested = false;
    this._retryBackoffMs = retryBackoffMs;
    this.transfer = emptyProgress(this._profile.name);
    this.transferErrors = [];
    this.lastMeasuredBps = this._profile.estimatedBps;
    this.negotiatedMtu = null;
  }

  get profile() {
    return this._profile;
  }

  setProfile(name) {
    if (Object.prototype.hasOwnProperty.call(REFUSED_SWND_PROFILES, name)) {
      throw new Error(
        `BLE profile '${name}' uses sliding window ${REFUSED_SWND_PROFILES[name]} > 1, which wedges the ` +
          "display's BLE RX buffer. Use 'ys_l_fast', 'conservative', or 'safe_ack'.",
      );
    }
    if (!Object.prototype.hasOwnProperty.call(BLE_PROFILES, name)) {
      throw new Error(`Unknown BLE profile '${name}'. Choose from: ${Object.keys(BLE_PROFILES).join(', ')}`);
    }
    this._profile = BLE_PROFILES[name];
    this.transfer.profile = name;
    return this._profile;
  }

  estimateTransferSeconds(payloadBytes) {
    const bps = this.lastMeasuredBps > 100 ? this.lastMeasuredBps : this._profile.estimatedBps;
    return round(Math.max(0.05, payloadBytes / Math.max(1, bps)), 2);
  }

  nextSno() {
    const val = this._sno;
    this._sno = (this._sno % 65535) + 1;
    return val;
  }

  setPacketLogger(cb) {
    this._packetLogCb = cb;
  }

  setProgressCallback(cb) {
    this._progressCb = cb;
  }

  /** Request safe cancellation between protocol frames. */
  cancelTransfer() {
    this._cancelRequested = true;
  }

  _emitProgress() {
    if (this._progressCb) this._progressCb({ ...this.transfer });
  }

  _recordError(message) {
    this.transferErrors.push({ ts: round(Date.now() / 1000, 3), error: message });
    if (this.transferErrors.length > 50) this.transferErrors = this.transferErrors.slice(-50);
  }

  _logPacket(direction, raw, decoded = null) {
    if (this._packetLogCb) this._packetLogCb(direction, raw, decoded);
  }

  // Subclasses implement: connect(), disconnect(), isConnected, sendFrame(frame, opts)

  async _sendFrameWithRetry(frame, opts) {
    let lastErr = null;
    const retries = this._profile.retries;
    for (let attempt = 1; attempt <= retries; attempt++) {
      try {
        return await this.sendFrame(frame, opts);
      } catch (err) {
        lastErr = err;
        this._recordError(`Attempt ${attempt}/${retries} failed: ${err.message}`);
        if (!this.isConnected) break; // a dropped link will not come back by retrying the write
        if (attempt < retries) await sleep(this._retryBackoffMs * attempt);
      }
    }
    throw lastErr;
  }

  /**
   * Send a multi-frame program stop-and-wait (one frame in flight, swnd = 1), with live progress,
   * ETA and cancellation between frames. Resolves to the decoded ACK of each frame (null if unacked).
   */
  async sendFrames(frames, { waitAck = true, timeoutMs = 5000, label = 'Transfer', progressCb = null } = {}) {
    this._cancelRequested = false;
    const totalFrames = frames.length;
    const totalBytes = frames.reduce((n, f) => n + f.length, 0);
    const t0 = now();

    this.transfer = {
      ...emptyProgress(this._profile.name),
      active: true,
      label,
      total_frames: totalFrames,
      total_bytes: totalBytes,
      eta_s: this.estimateTransferSeconds(totalBytes),
    };
    this._emitProgress();

    const results = new Array(totalFrames).fill(null);
    let sentBytes = 0;
    try {
      for (let idx = 0; idx < totalFrames; idx++) {
        if (this._cancelRequested) {
          this.transfer.cancelled = true;
          throw new TransferCancelled();
        }
        results[idx] = await this._sendFrameWithRetry(frames[idx], { waitAck, timeoutMs });
        sentBytes += frames[idx].length;
        this._updateProgress(t0, idx + 1, totalFrames, sentBytes, totalBytes);
        if (progressCb) progressCb(idx + 1, totalFrames);
      }
      const elapsed = Math.max(0.001, (now() - t0) / 1000);
      this.lastMeasuredBps = totalBytes / elapsed;
      this.transfer.measured_bps = round(this.lastMeasuredBps, 1);
      this.transfer.percent = 100;
      this.transfer.eta_s = 0;
      return results;
    } catch (err) {
      this.transfer.error = err.message;
      throw err;
    } finally {
      this.transfer.active = false;
      this._emitProgress();
    }
  }

  _updateProgress(t0, sentFrames, totalFrames, sentBytes, totalBytes) {
    const elapsed = Math.max(0.001, (now() - t0) / 1000);
    const bps = sentBytes / elapsed;
    Object.assign(this.transfer, {
      sent_frames: sentFrames,
      sent_bytes: sentBytes,
      percent: round((sentFrames / Math.max(1, totalFrames)) * 100, 1),
      elapsed_s: round(elapsed, 2),
      measured_bps: round(bps, 1),
      eta_s: round(Math.max(0, totalBytes - sentBytes) / Math.max(1, bps), 2),
    });
    this._emitProgress();
  }
}

/** Real BLE transport on top of a platform adapter (see adapters.js). */
export class BleTransport extends BaseTransport {
  constructor(
    adapter,
    {
      profile = 'conservative',
      bleChunkSize = null,
      writeDelayMs = null,
      connectSettleMs = 1000,
      notifySettleMs = 250,
      retryBackoffMs = 150,
    } = {},
  ) {
    super({ profile, retryBackoffMs });
    if (!adapter) throw new Error('BleTransport needs a BLE adapter');
    this.adapter = adapter;
    this._chunkOverride = bleChunkSize;
    this._delayOverride = writeDelayMs;
    this._connectSettleMs = connectSettleMs;
    this._notifySettleMs = notifySettleMs;
    this._lastAddress = null;
    this._parser = new PacketParser();
    this._pendingAcks = new Map(); // sno -> { resolve, reject, timer }
    this._writeChain = Promise.resolve();
    this._unsolicitedCb = null;
    this._disconnectCb = null;
  }

  get effectiveChunkSize() {
    const base = this._chunkOverride || this._profile.bleChunkSize;
    const mtu = this.negotiatedMtu;
    return mtu && mtu > 23 ? Math.min(base, Math.max(20, mtu - 3)) : base;
  }

  get effectiveWriteDelayMs() {
    return this._delayOverride != null ? this._delayOverride : this._profile.writeDelayMs;
  }

  get isConnected() {
    return Boolean(this.adapter.isConnected);
  }

  /** Callback for unsolicited device events (RESP_TYPE_UPLOAD) and unmatched ACKs. */
  setUnsolicitedCallback(cb) {
    this._unsolicitedCb = cb;
  }

  /** Callback fired when the link drops without disconnect() being called. */
  setDisconnectCallback(cb) {
    this._disconnectCb = cb;
  }

  _onNotify(data) {
    for (const pkt of this._parser.feed(data)) {
      const decoded = decodeResponse(pkt);
      this._logPacket('RX', pkt.raw, decoded);
      const pending = this._pendingAcks.get(pkt.sno);
      if (pending) {
        this._pendingAcks.delete(pkt.sno);
        clearTimeout(pending.timer);
        pending.resolve(decoded);
      } else if (this._unsolicitedCb) {
        this._unsolicitedCb(decoded);
      }
    }
  }

  _failPendingAcks(err) {
    for (const pending of this._pendingAcks.values()) {
      clearTimeout(pending.timer);
      pending.reject(err);
    }
    this._pendingAcks.clear();
  }

  _onDisconnected() {
    // Fail ACK waits immediately instead of letting each one time out.
    this._failPendingAcks(new Error('BLE link dropped'));
    if (this._disconnectCb) this._disconnectCb(this._lastAddress);
  }

  async connect(address) {
    this._parser.reset();
    this._failPendingAcks(new Error('Reconnecting'));
    this._lastAddress = address;
    try {
      await this.adapter.connect(address, () => this._onDisconnected());
      this.negotiatedMtu = this.adapter.mtu || null;
      await sleep(this._connectSettleMs);
      await this.adapter.startNotifications((data) => this._onNotify(data));
      await sleep(this._notifySettleMs);
    } catch (err) {
      // Never leave a half-open link behind (CLAUDE.md constraint 5)
      try {
        await this.disconnect();
      } catch {
        /* the original error is the useful one */
      }
      if (err && /not found|no device|device not available/i.test(err.message || '')) {
        throw new DisplayNotAdvertising(address);
      }
      throw err;
    }
  }

  async reconnect() {
    if (!this._lastAddress) throw new Error('No previous BLE address to reconnect to');
    await this.disconnect();
    await sleep(400);
    await this.connect(this._lastAddress);
  }

  /** Graceful disconnect. Each step is isolated so a failed stopNotifications never skips disconnect. */
  async disconnect() {
    const withTimeout = (promise, ms) =>
      Promise.race([promise, new Promise((_, reject) => setTimeout(() => reject(new Error('timeout')), ms))]);
    if (this.adapter.isConnected) {
      try {
        await withTimeout(this.adapter.stopNotifications(), 2000);
      } catch {
        /* keep going: the disconnect below matters more */
      }
    }
    try {
      await withTimeout(this.adapter.disconnect(), 5000);
    } catch {
      /* already gone */
    }
    this._failPendingAcks(new Error('Disconnected'));
  }

  async sendFrame(frame, { waitAck = true, timeoutMs = 5000 } = {}) {
    if (!this.isConnected) throw new Error('Not connected to BLE display');

    const sno = readU16LE(frame, 6);
    const expectsAck = waitAck && (frame[8] & FLAG_ACK_REQUIRED) !== 0;

    let ackPromise = null;
    if (expectsAck) {
      ackPromise = new Promise((resolve, reject) => {
        const timer = setTimeout(() => {
          this._pendingAcks.delete(sno);
          reject(new AckTimeout(sno));
        }, timeoutMs);
        this._pendingAcks.set(sno, { resolve, reject, timer });
      });
      ackPromise.catch(() => {}); // handled by the await below; avoid unhandled-rejection noise
    }

    this._logPacket('TX', frame, { sno, cmd_type: frame[9], len: frame.length });

    const chunks = splitBleWrites(frame, this.effectiveChunkSize);
    const delay = this.effectiveWriteDelayMs;
    const withResponse = this._profile.writeWithResponse;
    const writeAll = async () => {
      for (let i = 0; i < chunks.length; i++) {
        await this.adapter.write(chunks[i], withResponse);
        if (i + 1 < chunks.length && delay > 0) await sleep(delay);
      }
    };
    // Serialize writes so two frames never interleave their chunks on the wire.
    const run = this._writeChain.then(writeAll, writeAll);
    this._writeChain = run.catch(() => {});
    try {
      await run;
    } catch (err) {
      const pending = this._pendingAcks.get(sno);
      if (pending) {
        clearTimeout(pending.timer);
        this._pendingAcks.delete(sno);
      }
      throw err;
    }

    return ackPromise ? ackPromise : null;
  }
}

/**
 * Simulated display for tests and demos without a panel. Mirrors protocol/transport.py MockTransport:
 * validates frames and answers SET/GET with protocol-accurate ACK frames.
 */
export class MockTransport extends BaseTransport {
  constructor({ width = 64, height = 64, deviceId = 'YS00000001', profile = 'conservative', latencyMs = 0 } = {}) {
    super({ profile, retryBackoffMs: 0 });
    this.width = width;
    this.height = height;
    this.deviceId = deviceId;
    this.model = `YS-${width}x${height}`;
    this.connected = false;
    this.powerOn = true;
    this.brightness = 12;
    this.rotation = 0;
    this.mirror = false;
    this.negotiatedMtu = 512;
    this.latencyMs = latencyMs;
    this.sentFrames = [];
  }

  async connect() {
    this.connected = true;
  }

  async disconnect() {
    this.connected = false;
  }

  get isConnected() {
    return this.connected;
  }

  async sendFrame(frame, { waitAck = true } = {}) {
    if (!this.connected) throw new Error('MockTransport is not connected');
    await sleep(this.latencyMs);

    const pkts = new PacketParser().feed(frame);
    if (pkts.length === 0) throw new Error('Invalid YS frame sent to MockTransport');
    const pkt = pkts[0];
    this.sentFrames.push(frame);
    this._logPacket('TX', frame, { sno: pkt.sno, cmd_type: pkt.cmdType, len: frame.length });

    if (!(waitAck && pkt.flags & FLAG_ACK_REQUIRED)) return null;

    let respFrame;
    const p = pkt.payload;
    if (pkt.cmdType === CMD_TYPE_GET) {
      const parts = [];
      let pos = 0;
      while (pos < p.length) {
        const tag = p[pos];
        pos += 2 + p[pos + 1];
        if (tag === TLV.DEV_INFO) {
          const info = `${this.deviceId},EXYS,V2.8.9#V25,${this.model},0,MOCKCID`;
          parts.push(encodeTlv(TLV.DEV_INFO, Uint8Array.from(info, (ch) => ch.charCodeAt(0))));
        } else if (tag === TLV.PARAM_DEV) {
          parts.push(encodeTlv(TLV.PARAM_DEV, pack('BHH', 1, this.width, this.height)));
        } else if (tag === TLV.POWER) {
          parts.push(encodeTlv(TLV.POWER, bytesOf(0, this.powerOn ? 1 : 0)));
        } else if (tag === TLV.LIGHT) {
          parts.push(encodeTlv(TLV.LIGHT, bytesOf(0, this.brightness)));
        } else if (tag === TLV.ROTATE) {
          parts.push(encodeTlv(TLV.ROTATE, bytesOf(this.rotation / 90)));
        } else if (tag === TLV.MIRROR) {
          parts.push(encodeTlv(TLV.MIRROR, bytesOf(this.mirror ? 1 : 0)));
        }
      }
      respFrame = buildFrame(concat(...parts), pkt.sno, RESP_TYPE_GET_ACK, FLAG_CHECKSUM | 1);
    } else {
      if (p.length >= 4 && p[0] === TLV.POWER) this.powerOn = Boolean(p[3]);
      else if (p.length >= 4 && p[0] === TLV.LIGHT) this.brightness = p[3];
      else if (p.length >= 3 && p[0] === TLV.ROTATE) this.rotation = (p[2] % 4) * 90;
      else if (p.length >= 3 && p[0] === TLV.MIRROR) this.mirror = Boolean(p[2]);
      respFrame = buildFrame(bytesOf(0), pkt.sno, RESP_TYPE_SET_ACK, FLAG_CHECKSUM | 1);
    }

    const decoded = decodeResponse(new PacketParser().feed(respFrame)[0]);
    this._logPacket('RX', respFrame, decoded);
    return decoded;
  }
}
