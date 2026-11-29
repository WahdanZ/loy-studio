// Browser entry (dev server, desktop/Android Chrome): Web Bluetooth if available, else simulator only.
import { showStartupError, startLocalApp } from './boot.js';
import { installPhoneDisplayCard } from './dashboard/card.js';

startLocalApp()
  .then((server) => installPhoneDisplayCard({ server }))
  .catch(showStartupError);
