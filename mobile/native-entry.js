// Capacitor app entry (bundled by scripts/build-www.mjs).
// iPhone: BLE through @capacitor-community/bluetooth-le. Android: scan through it too, but the link is
// held by the app's own LoyDisplay foreground service (android/.../display/), shared with native jobs.
import { Capacitor, registerPlugin } from '@capacitor/core';
import { BleClient } from '@capacitor-community/bluetooth-le';
import { LocalNotifications } from '@capacitor/local-notifications';
import { showStartupError, startLocalApp } from './boot.js';
import { installPhoneAlertsCard } from './phoneAlerts.js';

const platform = Capacitor.getPlatform();
const LoyDisplay = platform === 'android' ? registerPlugin('LoyDisplay') : null;

startLocalApp({ BleClient, LoyDisplay, appVersion: __APP_VERSION__ })
  .then(() => {
    // Phone alerts card in the Device tab: native service on Android, local notifications on iPhone.
    installPhoneAlertsCard(platform === 'android' ? { LoyDisplay } : platform === 'ios' ? { LocalNotifications } : {});
  })
  .catch(showStartupError);
