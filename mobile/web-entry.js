// Browser entry (dev server, desktop/Android Chrome): Web Bluetooth if available, else simulator only.
import { showStartupError, startLocalApp } from './boot.js';

startLocalApp().catch(showStartupError);
