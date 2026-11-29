/**
 * Byte helpers for the JS port of `protocol/`.
 *
 * They mirror the Python primitives the protocol uses, so every builder can be ported line by line:
 *   bytesOf(...)  -> bytes([...])          (throws on values outside 0..255, like Python)
 *   pack(fmt,...) -> struct.pack("<fmt")    ('B' = uint8, 'H' = uint16 LE; throws when out of range)
 */

export const EMPTY = new Uint8Array(0);

/** Python `bytes([...])`: every value must already be an integer in 0..255. */
export function bytesOf(...values) {
  const out = new Uint8Array(values.length);
  for (let i = 0; i < values.length; i++) {
    const v = values[i];
    if (!Number.isInteger(v) || v < 0 || v > 0xff) {
      throw new RangeError(`bytes must be in range(0, 256), got ${v}`);
    }
    out[i] = v;
  }
  return out;
}

export function concat(...parts) {
  let total = 0;
  for (const p of parts) total += p.length;
  const out = new Uint8Array(total);
  let off = 0;
  for (const p of parts) {
    out.set(p, off);
    off += p.length;
  }
  return out;
}

/** Little-endian `struct.pack("<" + fmt, ...values)` for the 'B' and 'H' codes. */
export function pack(fmt, ...values) {
  if (fmt.length !== values.length) {
    throw new Error(`pack('${fmt}') expects ${fmt.length} values, got ${values.length}`);
  }
  let size = 0;
  for (const code of fmt) size += code === 'H' ? 2 : 1;
  const out = new Uint8Array(size);
  let off = 0;
  for (let i = 0; i < fmt.length; i++) {
    const v = values[i];
    const code = fmt[i];
    const max = code === 'H' ? 0xffff : code === 'B' ? 0xff : -1;
    if (max < 0) throw new Error(`pack: unsupported format code '${code}'`);
    if (!Number.isInteger(v) || v < 0 || v > max) {
      throw new RangeError(`pack('${fmt}'): value ${v} out of range for '${code}'`);
    }
    out[off++] = v & 0xff;
    if (code === 'H') out[off++] = (v >> 8) & 0xff;
  }
  return out;
}

export function readU16LE(buf, offset) {
  return buf[offset] | (buf[offset + 1] << 8);
}

export function toHex(bytes) {
  let s = '';
  for (let i = 0; i < bytes.length; i++) s += bytes[i].toString(16).padStart(2, '0');
  return s;
}

export function fromHex(hex) {
  if (hex.length % 2 !== 0) throw new Error('hex string has odd length');
  const out = new Uint8Array(hex.length / 2);
  for (let i = 0; i < out.length; i++) out[i] = parseInt(hex.substr(i * 2, 2), 16);
  return out;
}

/** Python `str.encode("ascii")`: throws on any non-ASCII character. */
export function asciiBytes(text) {
  const out = new Uint8Array(text.length);
  for (let i = 0; i < text.length; i++) {
    const c = text.charCodeAt(i);
    if (c > 0x7f) throw new RangeError(`'ascii' codec can't encode character at position ${i}`);
    out[i] = c;
  }
  return out;
}

/** Python `bytes.decode("ascii", errors="replace")`. */
export function asciiDecodeReplace(bytes) {
  let s = '';
  for (let i = 0; i < bytes.length; i++) s += bytes[i] < 0x80 ? String.fromCharCode(bytes[i]) : '�';
  return s;
}

/**
 * Text encoding for hardware text / text_clock programs.
 *
 * Python uses `str.encode("gb18030")`. GB18030 is identical to ASCII for code points < 0x80,
 * which is all the panel's built-in font renders for Latin text. Encoding CJK would need the
 * full GB18030 table (~100 KB), so non-ASCII characters become '?' (0x3F) here.
 * KNOWN DIFFERENCE vs Python: Chinese text is not supported in the JS port.
 */
export function gbBytes(text) {
  const out = [];
  for (const ch of text) {
    const cp = ch.codePointAt(0);
    out.push(cp < 0x80 ? cp : 0x3f);
  }
  return Uint8Array.from(out);
}

export function startsWith(bytes, prefix) {
  if (bytes.length < prefix.length) return false;
  for (let i = 0; i < prefix.length; i++) if (bytes[i] !== prefix[i]) return false;
  return true;
}

function indexOfSeq(hay, needle, from) {
  outer: for (let i = from; i <= hay.length - needle.length; i++) {
    for (let j = 0; j < needle.length; j++) if (hay[i + j] !== needle[j]) continue outer;
    return i;
  }
  return -1;
}

/** Python `bytes.replace(needle, replacement)` (non-overlapping, left to right). */
export function replaceAll(hay, needle, replacement) {
  const parts = [];
  let pos = 0;
  for (;;) {
    const idx = indexOfSeq(hay, needle, pos);
    if (idx < 0) break;
    parts.push(hay.subarray(pos, idx), replacement);
    pos = idx + needle.length;
  }
  parts.push(hay.subarray(pos));
  return concat(...parts);
}
