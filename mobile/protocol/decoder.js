/**
 * Decoder for device -> host BLE notification responses. Port of protocol/decoder.py.
 * Output keeps Python's snake_case keys so it matches the server's JSON shape.
 */

import {
  RESP_TYPE_GET_ACK,
  RESP_TYPE_SET_ACK,
  RESP_TYPE_UPGRADE_ACK,
  RESP_TYPE_UPLOAD,
  TLV,
} from './constants.js';
import { asciiDecodeReplace, readU16LE, toHex } from './bytes.js';
import { decodeTlvLength } from './framing.js';

function decodeTlvValue(tag, value) {
  if (tag === TLV.DEV_INFO) {
    const text = asciiDecodeReplace(value);
    const parts = text.split(',');
    if (parts.length >= 4) {
      const info = {
        id_dev: parts[0],
        version: `${parts[1]}_${parts[2]}`,
        model: parts[3],
        expend: parts.length > 4 ? parts[4] : '',
        cid: parts.length > 5 ? parts[5] : '',
        diy: '',
        other: [],
      };
      for (const extra of parts.slice(6)) {
        if (extra.endsWith(']')) info.diy = extra;
        else info.other.push(extra);
      }
      return { dev_info: info };
    }
    return { dev_info_raw: text };
  }

  if (tag === TLV.PARAM_DEV) {
    if (value.length >= 5) {
      const width = readU16LE(value, 1);
      const height = readU16LE(value, 3);
      if (value[0] === 0 && value.length >= 16) {
        return { param_dev: { width, height, type_color: Math.max(1, value[7]), gray: value[8] - 1 } };
      }
      return { param_dev: { width, height, type_color: null, gray: null } };
    }
    return { param_dev: null };
  }

  if (tag === TLV.POWER) {
    if (value.length >= 2 && value[0] === 0) return { power: { on: Boolean(value[1]), type: value[1] } };
    return { power_raw: toHex(value) };
  }

  if (tag === TLV.LIGHT) {
    if (value.length >= 2 && value[0] === 0) return { light: { level: value[1] } };
    return { light_raw: toHex(value) };
  }

  if (tag === TLV.ROTATE && value.length >= 1) return { rotate: value[0] * 90 };
  if (tag === TLV.MIRROR && value.length >= 1) return { mirror: Boolean(value[0]) };

  if (tag === TLV.PGM_PLAY && value.length >= 2) {
    return {
      pgm_play: { model: value[0], index: value[1], ids_pro: Array.from(value.slice(2), (b) => b + 1) },
    };
  }

  return { [`tlv_${tag}`]: toHex(value) };
}

/** Decode a parsed packet ({ sno, flags, cmdType, payload, raw }) into a plain object. */
export function decodeResponse(pkt) {
  const result = { sno: pkt.sno, cmd_type: pkt.cmdType, raw_hex: toHex(pkt.raw) };

  if (pkt.cmdType === RESP_TYPE_SET_ACK || pkt.cmdType === RESP_TYPE_UPGRADE_ACK) {
    if (pkt.payload.length === 0) {
      result.status = 'failed';
      result.errcode = 255;
    } else if (pkt.payload[0] === 0) {
      result.status = 'ok';
    } else {
      result.status = 'failed';
      result.errcode = pkt.payload[0];
    }
    return result;
  }

  if (pkt.cmdType === RESP_TYPE_GET_ACK || pkt.cmdType === RESP_TYPE_UPLOAD) {
    const payload = pkt.payload;
    const items = {};
    let pos = 0;
    while (pos < payload.length) {
      const tag = payload[pos];
      pos += 1;
      if (pos >= payload.length) break;
      const [length, consumed] = decodeTlvLength(payload, pos);
      pos += consumed;
      const value = payload.slice(pos, pos + length);
      pos += length;
      Object.assign(items, decodeTlvValue(tag, value));
    }
    result.status = 'ok';
    result.data = items;
    if (pkt.cmdType === RESP_TYPE_UPLOAD) result.unsolicited = true;
    return result;
  }

  result.status = 'unknown';
  result.payload_hex = toHex(pkt.payload);
  return result;
}
