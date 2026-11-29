/**
 * Phone app entry: start the in-page local API, install the shim, then load the unchanged UI.
 *
 * Page layout (dev server and the Capacitor bundle use the same URLs):
 *   /static/...   app/static (UI)        /gifs/...   bundled GIF pack
 *   /mobile/...   this folder            index.html loads an entry module instead of /static/app.js
 *
 * Entries: web-entry.js (dev server / browsers) and native-entry.js (Capacitor app, bundled with BleClient).
 * BLE: pass a BleClient (@capacitor-community/bluetooth-le) to startLocalApp() in the native app;
 * in a desktop/Android browser it falls back to Web Bluetooth; otherwise only the simulator works.
 */

import { createLocalServer } from './localapi/server.js';
import { installLocalApi, localStorageStorage } from './localapi/shim.js';
import {
  CapacitorBleAdapter,
  NativeDisplayAdapter,
  WebBluetoothAdapter,
  nativeDisplaySession,
} from './protocol/adapters.js';
import { rgbaToRgb } from './protocol/imageCodec.js';

const APP_SCRIPT = '/static/app.js?v=24';

async function fetchJson(url) {
  const res = await fetch(url);
  if (!res.ok) throw new Error(`${url}: HTTP ${res.status}`);
  return res.json();
}

function blePlatform(BleClient, LoyDisplay) {
  if (BleClient && LoyDisplay) {
    // Android: the link lives in the native foreground service, shared with the widget/notifications.
    const adapter = new NativeDisplayAdapter(BleClient, LoyDisplay);
    return {
      kind: 'android-service',
      scan: async ({ timeoutMs, includeAll }) =>
        (await adapter.scan({ timeoutMs, includeAll })).map((d) => ({ name: d.name, address: d.deviceId, rssi: d.rssi, uuids: [] })),
      createAdapter: () => adapter,
      session: nativeDisplaySession(LoyDisplay),
      keepLinkOnShutdown: true,
    };
  }
  if (BleClient) {
    const adapter = new CapacitorBleAdapter(BleClient);
    return {
      kind: 'capacitor',
      scan: async ({ timeoutMs, includeAll }) =>
        (await adapter.scan({ timeoutMs, includeAll })).map((d) => ({ name: d.name, address: d.deviceId, rssi: d.rssi, uuids: [] })),
      createAdapter: () => adapter,
    };
  }
  if (typeof navigator !== 'undefined' && navigator.bluetooth) {
    // Web Bluetooth can only connect to the device the user picked, so scan and connect share one adapter.
    const adapter = new WebBluetoothAdapter(navigator.bluetooth);
    return {
      kind: 'web-bluetooth',
      scan: async () => {
        const d = await adapter.requestDevice();
        return [{ name: d.name, address: d.deviceId, rssi: 0, uuids: [] }];
      },
      createAdapter: () => adapter,
    };
  }
  const unavailable = () => {
    throw new Error('Bluetooth is not available here. Use the 64×64 Simulator, or open LOY Studio in the phone app.');
  };
  return { kind: 'none', scan: async () => unavailable(), createAdapter: unavailable };
}

async function decodeImage(bytes) {
  const bitmap = await createImageBitmap(new Blob([bytes]));
  const canvas = document.createElement('canvas');
  canvas.width = bitmap.width;
  canvas.height = bitmap.height;
  const ctx = canvas.getContext('2d');
  ctx.drawImage(bitmap, 0, 0);
  const { data } = ctx.getImageData(0, 0, bitmap.width, bitmap.height);
  return [{ rgb: rgbaToRgb(data), width: bitmap.width, height: bitmap.height }];
}

function detectSource() {
  const ua = (navigator.userAgent || '').toLowerCase();
  if (ua.includes('iphone') || ua.includes('ipad')) return 'iPhone';
  if (ua.includes('android')) return 'Android';
  return 'Phone App';
}

/** Android: if the service kept the panel connected while the app was closed, take it over. */
async function adoptNativeLink(server, session) {
  const st = await session.status();
  if (!st.connected || !st.deviceId || server.state.connected) return;
  const body = { address: st.deviceId, name: st.name || st.deviceId };
  const res = await server.request('POST', '/api/connect', JSON.stringify(body));
  console.info(`[LOY] adopted the service's link to ${body.name}: HTTP ${res.status}`);
  if (res.status === 200) server.applyNativeState(st); // e.g. a mode picked on the widget while closed
}

export async function startLocalApp({ BleClient = null, LoyDisplay = null, appVersion = 'mobile' } = {}) {
  const [catalog, hwClockBg, alertAssets] = await Promise.all([
    fetchJson('/mobile/assets/catalog.json'),
    fetchJson('/mobile/assets/hw_clock_bg.json'),
    fetchJson('/mobile/assets/alerts.json'),
  ]);
  const ble = blePlatform(BleClient, LoyDisplay);
  const server = createLocalServer({
    storage: localStorageStorage(window),
    platform: {
      source: detectSource(),
      appVersion,
      catalog,
      hwClockBg,
      alertAssets,
      scan: ble.scan,
      createAdapter: ble.createAdapter,
      session: ble.session,
      keepLinkOnShutdown: Boolean(ble.keepLinkOnShutdown),
      decodeImage,
      loadGif: async (name) => {
        const res = await fetch(`/gifs/${encodeURIComponent(name)}`);
        return res.ok ? new Uint8Array(await res.arrayBuffer()) : null;
      },
    },
  });
  installLocalApi(server, { win: window });
  window.__loyLocal = { server, ble: ble.kind }; // for debugging from the console
  console.info(`[LOY] local API ready · BLE: ${ble.kind} · page ${location.href}`);

  await new Promise((resolve, reject) => {
    const s = document.createElement('script');
    s.src = APP_SCRIPT;
    s.onload = resolve;
    s.onerror = () => reject(new Error(`Could not load ${APP_SCRIPT}`));
    document.body.appendChild(s);
  });
  if (ble.session) {
    // The widget or a notification button changed the panel while the app is open: show it now.
    LoyDisplay.addListener('state', (ns) => {
      if (ns && ns.nativeChange) server.applyNativeState(ns);
    });
    adoptNativeLink(server, ble.session).catch((err) => console.warn('[LOY] could not adopt the link:', err));
  }
  return server;
}

/** Show a startup failure on screen (there is no console on a phone). */
export function showStartupError(err) {
  const pre = document.createElement('pre');
  pre.style.cssText = 'color:#f87171;padding:16px;white-space:pre-wrap;position:relative;z-index:9999';
  pre.textContent = `LOY Studio failed to start: ${String((err && err.message) || err)}`;
  document.body.prepend(pre);
}
