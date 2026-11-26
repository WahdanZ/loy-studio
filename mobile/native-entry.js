// Capacitor app entry (bundled by scripts/build-www.mjs): BLE through @capacitor-community/bluetooth-le.
import { BleClient } from '@capacitor-community/bluetooth-le';
import { showStartupError, startLocalApp } from './boot.js';

startLocalApp({ BleClient, appVersion: __APP_VERSION__ }).catch(showStartupError);
