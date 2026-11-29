/** Small helpers for the local API (no DOM, no Node-only APIs: runs in the app and in tests). */

/** HTTP-style error: the router turns it into { error } with this status. */
export class HttpError extends Error {
  constructor(status, message) {
    super(message);
    this.status = status;
  }
}

/** Single-holder async lock: the JS twin of the server's `state.lock`. */
export class Mutex {
  constructor() {
    this._tail = Promise.resolve();
  }

  run(fn) {
    const result = this._tail.then(() => fn());
    this._tail = result.catch(() => {});
    return result;
  }
}

/** Python `_parse_hex_rgb`: "#rrggbb" -> [r, g, b]. */
export function parseHexRgb(hex) {
  const c = String(hex).trim().replace(/^#+/, '');
  if (c.length !== 6 || !/^[0-9a-fA-F]{6}$/.test(c)) throw new HttpError(500, `Invalid hex color: ${hex}`);
  return [parseInt(c.slice(0, 2), 16), parseInt(c.slice(2, 4), 16), parseInt(c.slice(4, 6), 16)];
}

/** Python int(): accepts numbers and numeric strings, truncates toward zero. */
export function toInt(value, name = 'value') {
  const n = typeof value === 'string' ? Number(value.trim()) : Number(value);
  if (value === null || value === undefined || value === '' || !Number.isFinite(n)) {
    throw new HttpError(500, `invalid literal for int(): ${name}=${value}`);
  }
  return Math.trunc(n);
}

export const clamp = (v, lo, hi) => Math.max(lo, Math.min(hi, v));

/** Python str.title() for ASCII words. */
export function titleCase(s) {
  return s.toLowerCase().replace(/(^|[^a-z])([a-z])/g, (_m, pre, ch) => pre + ch.toUpperCase());
}

const B64 = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/';

export function b64encode(bytes) {
  let out = '';
  let i = 0;
  for (; i + 2 < bytes.length; i += 3) {
    const n = (bytes[i] << 16) | (bytes[i + 1] << 8) | bytes[i + 2];
    out += B64[n >> 18] + B64[(n >> 12) & 63] + B64[(n >> 6) & 63] + B64[n & 63];
  }
  if (i < bytes.length) {
    const n = (bytes[i] << 16) | ((bytes[i + 1] || 0) << 8);
    out += B64[n >> 18] + B64[(n >> 12) & 63] + (i + 1 < bytes.length ? B64[(n >> 6) & 63] : '=') + '=';
  }
  return out;
}

const B64_INDEX = (() => {
  const t = new Int16Array(256).fill(-1);
  for (let i = 0; i < B64.length; i++) t[B64.charCodeAt(i)] = i;
  t['-'.charCodeAt(0)] = 62; // urlsafe, like Python's lenient decoder for our inputs
  t['_'.charCodeAt(0)] = 63;
  return t;
})();

/** Base64 -> bytes. Ignores whitespace; rejects other junk. */
export function b64decode(text) {
  const s = String(text).replace(/\s+/g, '').replace(/=+$/, '');
  const out = new Uint8Array(Math.floor((s.length * 3) / 4));
  let buf = 0;
  let bits = 0;
  let o = 0;
  for (let i = 0; i < s.length; i++) {
    const v = B64_INDEX[s.charCodeAt(i)];
    if (v < 0) throw new HttpError(500, 'Invalid base64 data');
    buf = (buf << 6) | v;
    bits += 6;
    if (bits >= 8) {
      bits -= 8;
      out[o++] = (buf >> bits) & 0xff;
    }
  }
  return out.subarray(0, o);
}

/** Encode top-down RGB24 as a 24-bit BMP: every browser shows it, and it needs no zlib (unlike PNG). */
export function encodeBmp(rgb, width, height) {
  const rowStride = (width * 3 + 3) & ~3;
  const dataSize = rowStride * height;
  const out = new Uint8Array(54 + dataSize);
  const dv = new DataView(out.buffer);
  out[0] = 0x42; // "BM"
  out[1] = 0x4d;
  dv.setUint32(2, out.length, true);
  dv.setUint32(10, 54, true);
  dv.setUint32(14, 40, true);
  dv.setInt32(18, width, true);
  dv.setInt32(22, -height, true); // negative height = top-down rows
  dv.setUint16(26, 1, true);
  dv.setUint16(28, 24, true);
  dv.setUint32(34, dataSize, true);
  for (let y = 0; y < height; y++) {
    for (let x = 0; x < width; x++) {
      const s = (y * width + x) * 3;
      const d = 54 + y * rowStride + x * 3;
      out[d] = rgb[s + 2];
      out[d + 1] = rgb[s + 1];
      out[d + 2] = rgb[s];
    }
  }
  return out;
}

export const bmpDataUri = (rgb, w, h) => `data:image/bmp;base64,${b64encode(encodeBmp(rgb, w, h))}`;

/** Decode a YSTP01 container back to RGB24 frames (inverse of encodeYstp01). */
export function decodeYstp01(bytes) {
  const dv = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
  const width = dv.getUint16(6, true);
  const height = dv.getUint16(8, true);
  const frameCount = dv.getUint16(10, true);
  const bpp = bytes[14];
  const paletteLen = bpp <= 8 ? 3 * (1 << bpp) : 0;
  const rowStride = bpp === 24 ? width * 3 : Math.ceil((width * bpp) / 8);
  const frames = [];
  let pos = 15 + paletteLen;
  for (let f = 0; f < frameCount; f++) {
    const rgb = new Uint8Array(width * height * 3);
    for (let y = 0; y < height; y++) {
      for (let x = 0; x < width; x++) {
        const o = (y * width + x) * 3;
        if (bpp === 24) {
          rgb.set(bytes.subarray(pos + x * 3, pos + x * 3 + 3), o);
        } else {
          const bit = x * bpp;
          const idx = (bytes[pos + (bit >> 3)] >> (bit & 7)) & ((1 << bpp) - 1);
          rgb.set(bytes.subarray(15 + idx * 3, 15 + idx * 3 + 3), o);
        }
      }
      pos += rowStride;
    }
    frames.push(rgb);
  }
  return { width, height, frames };
}
