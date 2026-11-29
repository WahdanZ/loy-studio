/** Binary framing, TLV encoding, and 16-bit checksum. Port of protocol/framing.py. */

import {
  DEFAULT_BLE_CHUNK_SIZE,
  FLAG_CHECKSUM,
  FLAG_DEFAULT,
  PACKET_MAGIC,
  PACKET_TARGET_BROADCAST,
} from './constants.js';
import { EMPTY, bytesOf, concat, pack, readU16LE } from './bytes.js';

/** cmd_type 4 = firmware UPGRADE/OTA. Never sent: it can permanently brick the panel. */
export const FORBIDDEN_CMD_TYPES = new Set([4]);

/** Encode TLV length using the protocol's 1/2/3-byte scheme (module a829 D()). */
export function encodeTlvLength(length) {
  if (!Number.isInteger(length) || length < 0) {
    throw new RangeError(`TLV length must be non-negative, got ${length}`);
  }
  if (length < 128) return bytesOf(length);
  if (length < 256) return bytesOf(0x81, length);
  if (length <= 0xffff) return bytesOf(0x82, length & 0xff, (length >> 8) & 0xff);
  throw new RangeError(`TLV length exceeds 65535: ${length}`);
}

/** Decode TLV length at offset. Returns [length, bytesConsumed]. */
export function decodeTlvLength(data, offset = 0) {
  if (offset >= data.length) throw new RangeError('Truncated TLV length');
  const first = data[offset];
  if (first === 0x81) {
    if (offset + 1 >= data.length) throw new RangeError('Truncated 2-byte TLV length');
    return [data[offset + 1], 2];
  }
  if (first === 0x82) {
    if (offset + 2 >= data.length) throw new RangeError('Truncated 3-byte TLV length');
    return [readU16LE(data, offset + 1), 3];
  }
  return [first, 1];
}

/** Encode a single TLV element: [tag:1][len:1..3][value]. */
export function encodeTlv(tag, value = EMPTY) {
  return concat(bytesOf(tag & 0xff), encodeTlvLength(value.length), value);
}

/** 16-bit additive checksum modulo 65536 (module a829 $e() / 3341 u()). */
export function computeChecksum(bytes) {
  let sum = 0;
  for (let i = 0; i < bytes.length; i++) sum += bytes[i];
  return sum & 0xffff;
}

/** Verify the trailing 16-bit little-endian checksum of a complete frame. */
export function verifyChecksum(frame) {
  if (frame.length < 12) return false;
  return readU16LE(frame, frame.length - 2) === computeChecksum(frame.subarray(0, frame.length - 2));
}

/**
 * Wrap a TLV payload in a complete YS wire frame:
 *   [0..1] 0xAA 0x55 | [2..3] target | [4..5] body_len | [6..7] sno | [8] flags | [9] cmd_type
 *   [10..] tlv_payload | [-2..] checksum (uint16 LE, if flags & 0x80)
 */
export function buildFrame(tlvPayload, sno, cmdType, flags = FLAG_DEFAULT, target = PACKET_TARGET_BROADCAST) {
  if (FORBIDDEN_CMD_TYPES.has(cmdType & 0xff)) {
    throw new Error('Refusing to build an OTA/firmware-upgrade frame (cmd_type 4): risk of bricking the panel');
  }
  const hasChecksum = (flags & FLAG_CHECKSUM) !== 0;
  const bodyLen = tlvPayload.length + (hasChecksum ? 2 : 0) + 4;
  const header = pack(
    'HHHHBB',
    PACKET_MAGIC,
    target & 0xffff,
    bodyLen & 0xffff,
    sno & 0xffff,
    flags & 0xff,
    cmdType & 0xff,
  );
  const frame = concat(header, tlvPayload);
  if (!hasChecksum) return frame;
  return concat(frame, pack('H', computeChecksum(frame)));
}

/** Split a wire frame into BLE GATT write chunks (default 180 bytes). */
export function splitBleWrites(frame, mtuPayload = DEFAULT_BLE_CHUNK_SIZE) {
  if (!(mtuPayload > 0)) throw new RangeError('mtuPayload must be > 0');
  const chunks = [];
  for (let i = 0; i < frame.length; i += mtuPayload) chunks.push(frame.slice(i, i + mtuPayload));
  return chunks;
}

function findMagic(buf) {
  for (let i = 0; i + 1 < buf.length; i++) if (buf[i] === 0xaa && buf[i + 1] === 0x55) return i;
  return -1;
}

/**
 * Streaming reassembly buffer for FFF1 BLE notifications.
 * Returns packets as { sno, flags, cmdType, payload, raw }.
 */
export class PacketParser {
  constructor() {
    this._buf = EMPTY;
  }

  reset() {
    this._buf = EMPTY;
  }

  feed(chunk) {
    const packets = [];
    if (!chunk || chunk.length === 0) return packets;
    this._buf = concat(this._buf, chunk);

    while (this._buf.length >= 10) {
      const idx = findMagic(this._buf);
      if (idx < 0) {
        // Keep a trailing 0xAA in case the magic is split across notifications
        this._buf = this._buf[this._buf.length - 1] === 0xaa ? bytesOf(0xaa) : EMPTY;
        break;
      }
      if (idx > 0) this._buf = this._buf.slice(idx);
      if (this._buf.length < 10) break;

      const totalLen = readU16LE(this._buf, 4) + 6;
      if (totalLen < 10 || totalLen > 4096) {
        this._buf = this._buf.slice(2); // invalid length: skip past this magic
        continue;
      }
      if (this._buf.length < totalLen) break; // wait for more notification fragments

      const raw = this._buf.slice(0, totalLen);
      const flags = raw[8];
      const hasChecksum = (flags & FLAG_CHECKSUM) !== 0;
      if (hasChecksum && !verifyChecksum(raw)) {
        this._buf = this._buf.slice(2); // checksum mismatch: resync past magic
        continue;
      }

      this._buf = this._buf.slice(totalLen);
      packets.push({
        sno: readU16LE(raw, 6),
        flags,
        cmdType: raw[9],
        payload: hasChecksum ? raw.slice(10, raw.length - 2) : raw.slice(10),
        raw,
      });
    }

    // Prevent unbounded buffer growth if the stream is corrupt
    if (this._buf.length > 4096) this._buf = EMPTY;
    return packets;
  }
}
