/**
 * JS port of the LOY Studio `protocol/` package, for the Capacitor app and Web Bluetooth PWA.
 * Byte-for-byte parity with Python is pinned by mobile/test/protocol.test.mjs.
 */

export * from './constants.js';
export {
  FORBIDDEN_CMD_TYPES,
  PacketParser,
  buildFrame,
  computeChecksum,
  decodeTlvLength,
  encodeTlv,
  encodeTlvLength,
  splitBleWrites,
  verifyChecksum,
} from './framing.js';
export * from './commands.js';
export * from './imageCodec.js';
export { decodeResponse } from './decoder.js';
export {
  AckTimeout,
  BLE_PROFILES,
  BaseTransport,
  BleTransport,
  DisplayNotAdvertising,
  MockTransport,
  TransferCancelled,
  recommendProfile,
} from './transport.js';
export {
  CapacitorBleAdapter,
  NativeDisplayAdapter,
  WebBluetoothAdapter,
  looksLikeDisplay,
  nativeDisplaySession,
} from './adapters.js';
export { fromHex, toHex } from './bytes.js';
