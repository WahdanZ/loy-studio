// Capacitor app entry (bundled by scripts/build-www.mjs).
// iPhone: BLE through @capacitor-community/bluetooth-le. Android: scan through it too, but the link is
// held by the app's own LoyDisplay foreground service (android/.../display/), shared with native jobs.
import { Capacitor, registerPlugin } from '@capacitor/core';
import { BleClient } from '@capacitor-community/bluetooth-le';
import { showStartupError, startLocalApp } from './boot.js';

const LoyDisplay = Capacitor.getPlatform() === 'android' ? registerPlugin('LoyDisplay') : null;

startLocalApp({ BleClient, LoyDisplay, appVersion: __APP_VERSION__ }).catch(showStartupError);
