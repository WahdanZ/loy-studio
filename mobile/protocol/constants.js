/** Protocol constants for YS / YSTP01 BLE Pixel LED Displays. Port of protocol/constants.py. */

// BLE GATT UUIDs (VERIFIED STATIC: module 29a0)
export const BLE_SERVICE_UUID = '0000fff0-0000-1000-8000-00805f9b34fb';
export const BLE_NOTIFY_CHAR_UUID = '0000fff1-0000-1000-8000-00805f9b34fb';
export const BLE_WRITE_CHAR_UUID = '0000fff2-0000-1000-8000-00805f9b34fb';

// Default advertised name prefixes (VERIFIED STATIC: module 29a0)
export const DEFAULT_DEVICE_PREFIXES = Object.freeze(['YS', 'TL']);

// Frame header constants (VERIFIED STATIC: module a829, 3341)
export const PACKET_MAGIC = 0x55aa; // Written little-endian on wire: 0xAA, 0x55
export const PACKET_TARGET_BROADCAST = 0xffff;

// Frame flags byte (byte 8)
export const FLAG_CHECKSUM = 0x80;
export const FLAG_ACK_REQUIRED = 0x40;
export const FLAG_VERSION_BIT = 0x01;
export const FLAG_DEFAULT = FLAG_CHECKSUM | FLAG_ACK_REQUIRED | FLAG_VERSION_BIT; // 0xC1
export const FLAG_NO_ACK = FLAG_CHECKSUM | FLAG_VERSION_BIT; // 0x81

// Command types (byte 9)
export const CMD_TYPE_SET = 2;
export const CMD_TYPE_GET = 3;
export const CMD_TYPE_UPGRADE = 4; // OTA: never built (see FORBIDDEN_CMD_TYPES in framing.js)
export const CMD_TYPE_DOWNLOAD = 7;

// Device response types (byte 9 in device -> host frames)
export const RESP_TYPE_SET_ACK = 130;
export const RESP_TYPE_GET_ACK = 131;
export const RESP_TYPE_UPGRADE_ACK = 132;
export const RESP_TYPE_UPLOAD = 6;

// Chunk sizes (VERIFIED STATIC: modules 29a0, aa14, a829, 4156)
export const DEFAULT_BLE_CHUNK_SIZE = 180;
export const DEFAULT_DATA_CHUNK_SIZE = 960;

/** TLV tag identifiers recovered from modules a829 & 3341. */
export const TLV = Object.freeze({
  POWER: 4,
  TIMING: 5,
  LIGHT: 6,
  DELETE: 8,
  DATA_SAVE: 9,
  DEV_INFO: 10,
  ID_PRO: 12,
  ID_RECT: 13,
  ID_ITEM: 14,
  ITEM_CTRL: 17,
  DATA_META: 18,
  DATA_CHUNK: 19,
  ANIMATE: 20,
  BORDER: 21,
  PERIOD_PRO: 22,
  PARAM_IO: 23,
  DISPATCH: 24,
  COVER_PRO: 25,
  PARAM_DEV: 27,
  PRO_PROP: 28,
  RECT_POS: 29,
  DOWNLOAD: 34,
  SYNC: 37,
  CANCEL_ALARM: 38,
  CANCEL_PLAYLIST: 39,
  SHOW_DEV: 41,
  PGM_FLICKER: 45,
  ROTATE: 47,
  GAME: 48,
  RT_DRAW: 50,
  ANI_NUM: 51,
  BLUETOOTH_CFG: 52,
  PGM_KEY: 53,
  PGM_PLAY: 54,
  PWD: 55,
  GLOBAL_ANI: 56,
  CHANNEL_COLOR: 57,
  MIRROR: 58,
  SENSOR: 62,
  DEV_INFO_EX: 63,
});
