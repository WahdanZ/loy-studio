/**
 * Platform BLE adapters for BleTransport (see the interface in transport.js).
 *
 *   CapacitorBleAdapter  iPhone app, via @capacitor-community/bluetooth-le (BleClient)
 *   NativeDisplayAdapter Android app: scan via BleClient, link held by the native LoyDisplay service
 *                        (shared with the widget/notifications; see android/.../display/DisplayHub.kt)
 *   WebBluetoothAdapter  Chrome / Edge on Android, macOS, Windows (not iOS: Safari has no Web Bluetooth)
 *
 * Neither adapter imports its platform library: the caller passes BleClient / navigator.bluetooth in,
 * so this file loads in Node tests and in browsers without the plugin.
 */

import { BLE_NOTIFY_CHAR_UUID, BLE_SERVICE_UUID, BLE_WRITE_CHAR_UUID, DEFAULT_DEVICE_PREFIXES } from './constants.js';

const toDataView = (u8) => new DataView(u8.buffer, u8.byteOffset, u8.byteLength);
const fromDataView = (dv) => new Uint8Array(dv.buffer.slice(dv.byteOffset, dv.byteOffset + dv.byteLength));

function bytesToB64(u8) {
  let s = '';
  for (let i = 0; i < u8.length; i++) s += String.fromCharCode(u8[i]);
  return btoa(s);
}

function b64ToBytes(b64) {
  const s = atob(b64);
  const out = new Uint8Array(s.length);
  for (let i = 0; i < s.length; i++) out[i] = s.charCodeAt(i);
  return out;
}

/** True if an advertisement looks like a LOY panel (name prefix YS/TL, or the FFF0 service). */
export function looksLikeDisplay(name, serviceUuids = []) {
  const n = name || '';
  return (
    DEFAULT_DEVICE_PREFIXES.some((p) => n.startsWith(p)) ||
    serviceUuids.map((u) => String(u).toLowerCase()).includes(BLE_SERVICE_UUID)
  );
}

export class CapacitorBleAdapter {
  /** @param BleClient the `BleClient` export of @capacitor-community/bluetooth-le */
  constructor(BleClient, { initTimeoutMs = 5000 } = {}) {
    this.ble = BleClient;
    this.deviceId = null;
    this._connected = false;
    this._mtu = null;
    this._initPromise = null;
    this._initTimeoutMs = initTimeoutMs;
  }

  /**
   * Initialize the plugin and make sure Bluetooth is usable, with a clear message when it is not.
   * On iOS the plugin's initialize() never settles while CoreBluetooth reports "unknown" (e.g. the
   * Simulator), and it RESOLVES when Bluetooth is switched off, so both cases are checked here.
   */
  async _init() {
    if (!this._initPromise) {
      this._initPromise = (async () => {
        let timer;
        const timeout = new Promise((_, reject) => {
          timer = setTimeout(
            () => reject(new Error('Bluetooth is not available on this device. (The iOS Simulator has no Bluetooth: use the 64×64 Simulator.)')),
            this._initTimeoutMs,
          );
        });
        try {
          await Promise.race([this.ble.initialize({ androidNeverForLocation: true }), timeout]);
        } catch (err) {
          const msg = String((err && err.message) || err);
          if (/permission|unauthori[sz]ed|denied/i.test(msg)) {
            throw new Error('Bluetooth permission is off for LOY Studio. Turn it on in Settings → LOY Studio → Bluetooth.');
          }
          if (/unsupported/i.test(msg)) throw new Error('This device does not support Bluetooth LE.');
          throw err;
        } finally {
          clearTimeout(timer);
        }
      })();
      this._initPromise.catch(() => {
        this._initPromise = null; // let the user retry after fixing it
      });
    }
    await this._initPromise;
    if (this.ble.isEnabled && !(await this.ble.isEnabled())) {
      throw new Error('Bluetooth is turned off. Turn it on in Control Center, then scan again.');
    }
  }

  get isConnected() {
    return this._connected;
  }

  get mtu() {
    return this._mtu;
  }

  /**
   * Scan for panels for `timeoutMs`. Filters in JS (name prefix OR FFF0 service), like the Python scan,
   * because many panels do not advertise FFF0. Returns [{ deviceId, name, rssi }] strongest first.
   */
  async scan({ timeoutMs = 5000, includeAll = false } = {}) {
    await this._init();
    const found = new Map();
    // allowDuplicates: the first report of a device often comes before its scan response, so it has
    // no name yet; with duplicates off (Android) a YS panel would be filtered out for good.
    await this.ble.requestLEScan({ allowDuplicates: true }, (result) => {
      const id = result.device.deviceId;
      const prev = found.get(id);
      const name = result.localName || (result.device && result.device.name) || (prev && prev.name !== '(unnamed)' ? prev.name : '');
      if (!includeAll && !looksLikeDisplay(name, result.uuids || [])) return;
      found.set(id, {
        deviceId: id,
        name: name || '(unnamed)',
        rssi: typeof result.rssi === 'number' ? result.rssi : prev ? prev.rssi : -100,
      });
    });
    try {
      await new Promise((resolve) => setTimeout(resolve, timeoutMs));
    } finally {
      await this.ble.stopLEScan().catch(() => {});
    }
    return [...found.values()].sort((a, b) => b.rssi - a.rssi);
  }

  async connect(deviceId, onDisconnect) {
    await this._init();
    this.deviceId = deviceId;
    await this.ble.connect(deviceId, () => {
      this._connected = false;
      if (onDisconnect) onDisconnect();
    });
    this._connected = true;
    try {
      this._mtu = await this.ble.getMtu(deviceId);
    } catch {
      this._mtu = null; // not available on every platform/plugin version; 180-byte chunks still fit
    }
  }

  async startNotifications(onData) {
    await this.ble.startNotifications(this.deviceId, BLE_SERVICE_UUID, BLE_NOTIFY_CHAR_UUID, (value) =>
      onData(fromDataView(value)),
    );
  }

  async stopNotifications() {
    await this.ble.stopNotifications(this.deviceId, BLE_SERVICE_UUID, BLE_NOTIFY_CHAR_UUID);
  }

  async write(chunk, withResponse) {
    const fn = withResponse ? this.ble.write : this.ble.writeWithoutResponse;
    await fn.call(this.ble, this.deviceId, BLE_SERVICE_UUID, BLE_WRITE_CHAR_UUID, toDataView(chunk));
  }

  async disconnect() {
    if (!this.deviceId) return;
    try {
      await this.ble.disconnect(this.deviceId);
    } finally {
      this._connected = false;
    }
  }
}

/**
 * Android: the BLE link lives in the native foreground service (LoyDisplay plugin), so it survives
 * the app closing and is shared with native jobs. JS keeps the whole protocol (BleTransport); this
 * adapter only moves bytes. Scanning and the Bluetooth permission still go through BleClient.
 */
export class NativeDisplayAdapter extends CapacitorBleAdapter {
  /** @param LoyDisplay the registered `LoyDisplay` Capacitor plugin */
  constructor(BleClient, LoyDisplay, options = {}) {
    super(BleClient, options);
    this.native = LoyDisplay;
    this._onData = null;
    this._onDisconnect = null;
    this._listening = null;
  }

  _listen() {
    if (!this._listening) {
      this._listening = Promise.all([
        this.native.addListener('notify', (e) => {
          if (this._onData) this._onData(b64ToBytes(e.value));
        }),
        this.native.addListener('disconnected', () => {
          const was = this._connected;
          this._connected = false;
          if (was && this._onDisconnect) this._onDisconnect();
        }),
      ]);
    }
    return this._listening;
  }

  async connect(deviceId, onDisconnect) {
    await this._init(); // Bluetooth permission + "is Bluetooth on" checks
    await this._listen();
    this.deviceId = deviceId;
    this._onDisconnect = onDisconnect;
    const res = await this.native.connect({ deviceId });
    this._connected = true;
    this._mtu = typeof res.mtu === 'number' ? res.mtu : null;
  }

  async startNotifications(onData) {
    this._onData = onData; // the service subscribed to FFF1 when it connected
  }

  async stopNotifications() {
    this._onData = null;
  }

  async write(chunk, withResponse) {
    await this.native.write({ value: bytesToB64(chunk), withResponse: Boolean(withResponse) });
  }

  async disconnect() {
    this._onData = null;
    this._connected = false;
    await this.native.disconnect();
  }
}

/**
 * The display session shared with native jobs (platform.session in localapi/server.js): every locked
 * server operation holds it, so the widget never cuts into an upload, and the UI picks up slot
 * changes native jobs made (CLAUDE.md #3).
 */
export function nativeDisplaySession(LoyDisplay) {
  return {
    async acquire() {
      const res = await LoyDisplay.acquireSession({ timeoutMs: 90000 });
      return { id: res.sessionId, state: res.state || {} };
    },
    async release(id, snapshot) {
      await LoyDisplay.releaseSession(snapshot ? { sessionId: id, state: snapshot } : { sessionId: id });
    },
    async publish(snapshot) {
      await LoyDisplay.publishState({ state: snapshot });
    },
    async status() {
      return LoyDisplay.status();
    },
  };
}

export class WebBluetoothAdapter {
  /** @param bluetooth `navigator.bluetooth` */
  constructor(bluetooth = typeof navigator !== 'undefined' ? navigator.bluetooth : undefined) {
    if (!bluetooth) throw new Error('Web Bluetooth is not available in this browser (iOS Safari has none)');
    this.bluetooth = bluetooth;
    this.device = null;
    this._writeChar = null;
    this._notifyChar = null;
    this._notifyHandler = null;
    this._disconnectHandler = null;
  }

  get isConnected() {
    return Boolean(this.device && this.device.gatt && this.device.gatt.connected);
  }

  /** Web Bluetooth does not expose the ATT MTU; BleTransport then uses 180-byte chunks. */
  get mtu() {
    return null;
  }

  /** Opens the browser's device picker (must run from a user gesture). Returns { deviceId, name }. */
  async requestDevice() {
    this.device = await this.bluetooth.requestDevice({
      filters: [...DEFAULT_DEVICE_PREFIXES.map((namePrefix) => ({ namePrefix })), { services: [BLE_SERVICE_UUID] }],
      optionalServices: [BLE_SERVICE_UUID],
    });
    return { deviceId: this.device.id, name: this.device.name || '(unnamed)' };
  }

  async connect(deviceId, onDisconnect) {
    if (!this.device || this.device.id !== deviceId) {
      throw new Error('Call requestDevice() first: Web Bluetooth can only connect to a device the user picked');
    }
    if (this._disconnectHandler) this.device.removeEventListener('gattserverdisconnected', this._disconnectHandler);
    this._disconnectHandler = () => onDisconnect && onDisconnect();
    this.device.addEventListener('gattserverdisconnected', this._disconnectHandler);
    const server = await this.device.gatt.connect();
    const service = await server.getPrimaryService(BLE_SERVICE_UUID);
    this._writeChar = await service.getCharacteristic(BLE_WRITE_CHAR_UUID);
    this._notifyChar = await service.getCharacteristic(BLE_NOTIFY_CHAR_UUID);
  }

  async startNotifications(onData) {
    this._notifyHandler = (event) => onData(fromDataView(event.target.value));
    this._notifyChar.addEventListener('characteristicvaluechanged', this._notifyHandler);
    await this._notifyChar.startNotifications();
  }

  async stopNotifications() {
    if (!this._notifyChar) return;
    if (this._notifyHandler) this._notifyChar.removeEventListener('characteristicvaluechanged', this._notifyHandler);
    await this._notifyChar.stopNotifications();
  }

  async write(chunk, withResponse) {
    if (withResponse) await this._writeChar.writeValueWithResponse(chunk);
    else await this._writeChar.writeValueWithoutResponse(chunk);
  }

  async disconnect() {
    if (this.device && this.device.gatt.connected) this.device.gatt.disconnect();
  }
}
