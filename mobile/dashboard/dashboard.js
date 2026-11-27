/**
 * Dashboard mode: the phone as an always-on desk display (big clock, next meeting, weather, and
 * the LED panel's status with one-tap controls). Full screen over the normal UI; tap for Exit.
 *
 * Screen care: stays on (always, or only while charging), dims at night, and drifts a few
 * pixels every minute so nothing burns in.
 */
import { DASHBOARD_DEFAULTS, WEATHER_LOOK, burnInOffset, clockParts, inMinutes, inWindow, pickMeeting } from './logic.js';
import { fetchWeather } from './weather.js';

const STORE = 'loy_dashboard';

/** Same modes as the home-screen widget (LoyWidgetProvider.MODES). */
const MODES = [
  { emoji: '💻', label: 'Coding', gif: '10_mode_coding.gif' },
  { emoji: '🔴', label: 'ON AIR', gif: '11_mode_on_air_meeting.gif' },
  { emoji: '🎯', label: 'Focus', gif: '09_mode_deep_focus.gif' },
  { emoji: '☕', label: 'Break', gif: '13_mode_coffee_break.gif' },
];

export function loadDashboardSettings(storage = window.localStorage) {
  try {
    return { ...DASHBOARD_DEFAULTS, ...JSON.parse(storage.getItem(STORE) || '{}') };
  } catch {
    return { ...DASHBOARD_DEFAULTS };
  }
}

export function saveDashboardSettings(patch, storage = window.localStorage) {
  const next = { ...loadDashboardSettings(storage), ...patch };
  try {
    storage.setItem(STORE, JSON.stringify(next));
  } catch {
    /* private mode: keep for this session only */
  }
  return next;
}

const CSS = `
#loyDash{position:fixed;inset:0;z-index:10000;background:#000;color:#e2e8f0;overflow:hidden;
  font-family:var(--font-sans,system-ui,-apple-system,sans-serif);user-select:none;-webkit-user-select:none;
  transition:opacity .6s ease}
#loyDash.night{opacity:.42}
#loyDash .dash{position:absolute;inset:0;padding:max(22px,env(safe-area-inset-top)) max(26px,env(safe-area-inset-right))
  max(22px,env(safe-area-inset-bottom)) max(26px,env(safe-area-inset-left));display:grid;gap:22px;
  grid-template-columns:1.25fr 1fr;grid-template-rows:1fr auto;transition:transform 2s ease}
@media (orientation:portrait){#loyDash .dash{grid-template-columns:1fr;grid-template-rows:1fr auto auto}}
#loyDash .time{font-size:clamp(72px,17vw,190px);font-weight:700;letter-spacing:-.04em;line-height:.9;color:#cbd5e1;
  font-variant-numeric:tabular-nums}
#loyDash .time small{font-size:.28em;font-weight:600;margin-left:.2em;color:#64748b;letter-spacing:0}
#loyDash .date{font-size:clamp(18px,3.2vw,30px);color:#94a3b8;margin-top:10px}
#loyDash .left{display:flex;flex-direction:column;justify-content:center;min-width:0}
#loyDash .line{display:flex;align-items:center;gap:12px;margin-top:22px;font-size:clamp(16px,2.6vw,24px);color:#cbd5e1;min-width:0}
#loyDash .line .ico{font-size:1.3em;flex:none}
#loyDash .line .txt{min-width:0;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
#loyDash .line .sub{color:#64748b;font-size:.8em;margin-left:6px}
#loyDash .line.now .txt{color:#f472b6}
#loyDash .right{display:flex;flex-direction:column;align-items:center;justify-content:center;gap:14px;min-width:0}
#loyDash .bezel{width:min(36vh,34vw,260px);aspect-ratio:1;border-radius:22px;padding:12px;background:#0b0f1a;
  border:1px solid #1e293b;box-shadow:0 0 40px rgba(59,130,246,.08)}
@media (orientation:portrait){#loyDash .bezel{width:min(46vw,240px)}}
#loyDash .bezel img{width:100%;height:100%;border-radius:10px;image-rendering:pixelated;background:#000;object-fit:contain}
#loyDash .panelName{font-size:15px;color:#94a3b8;display:flex;align-items:center;gap:8px;max-width:100%}
#loyDash .panelName .dot{width:9px;height:9px;border-radius:50%;background:#475569;flex:none}
#loyDash .panelName.on .dot{background:#22c55e}
#loyDash .playing{font-size:18px;color:#e2e8f0;max-width:100%;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
#loyDash .controls{grid-column:1/-1;display:flex;gap:10px;justify-content:center;flex-wrap:wrap}
#loyDash button{background:#0f172a;border:1px solid #1e293b;color:#cbd5e1;border-radius:14px;padding:10px 14px;
  font-size:15px;min-width:64px;font-family:inherit;cursor:pointer}
#loyDash button:active{transform:scale(.96)}
#loyDash button.active{border-color:#3b82f6;background:#13254a;color:#fff}
#loyDash button:disabled{opacity:.4}
#loyDash .bar{position:absolute;top:max(12px,env(safe-area-inset-top));right:max(12px,env(safe-area-inset-right));
  display:flex;gap:8px;align-items:center;opacity:0;pointer-events:none;transition:opacity .25s}
#loyDash.showBar .bar{opacity:1;pointer-events:auto}
#loyDash .bar .msg{font-size:13px;color:#94a3b8}
`;

function el(tag, cls, text) {
  const e = document.createElement(tag);
  if (cls) e.className = cls;
  if (text != null) e.textContent = text;
  return e;
}

let current = null;

/** Open the dashboard. `server` is the in-page local API; `LoyDisplay` the Android plugin (optional). */
export function openDashboard({ server, LoyDisplay = null } = {}) {
  if (current) return current;
  const settings = loadDashboardSettings();
  if (!document.getElementById('loyDashCss')) {
    const style = el('style');
    style.id = 'loyDashCss';
    style.textContent = CSS;
    document.head.appendChild(style);
  }

  const root = el('div');
  root.id = 'loyDash';
  const dash = el('div', 'dash');
  const left = el('div', 'left');
  const time = el('div', 'time');
  const date = el('div', 'date');
  const meet = el('div', 'line');
  const weather = el('div', 'line');
  left.append(time, date, meet, weather);

  const right = el('div', 'right');
  const bezel = el('div', 'bezel');
  const preview = el('img');
  preview.alt = '';
  bezel.appendChild(preview);
  const panelName = el('div', 'panelName');
  const playing = el('div', 'playing');
  right.append(bezel, panelName, playing);

  const controls = el('div', 'controls');
  const modeButtons = MODES.map((m) => {
    const b = el('button', '', `${m.emoji} ${m.label}`);
    b.onclick = (e) => {
      e.stopPropagation();
      run(() => server.request('POST', '/api/gif_pack/send', JSON.stringify({ filename: m.gif })), `${m.label}…`);
    };
    return b;
  });
  const power = el('button');
  power.title = 'Screen on/off';
  // An SVG icon: Android's WebView font has no ⏻ glyph (it shows an empty box).
  power.innerHTML = '<svg viewBox="0 0 24 24" width="20" height="20" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" style="vertical-align:middle"><path d="M12 3v8"/><path d="M7.05 6.05a7 7 0 1 0 9.9 0"/></svg>';
  power.onclick = (e) => {
    e.stopPropagation();
    run(() => server.request('POST', '/api/control', JSON.stringify({ action: 'power', on: !server.state.powerOn })), 'Screen…');
  };
  const dimmer = el('button', '', '☀ −');
  const brighter = el('button', '', '☀ +');
  const bright = (d) => (e) => {
    e.stopPropagation();
    const level = Math.max(1, Math.min(15, (server.state.brightness || 12) + d));
    run(() => server.request('POST', '/api/control', JSON.stringify({ action: 'brightness', level })), `Brightness ${level}`);
  };
  dimmer.onclick = bright(-2);
  brighter.onclick = bright(2);
  controls.append(...modeButtons, power, dimmer, brighter);

  const bar = el('div', 'bar');
  const msg = el('span', 'msg');
  const exit = el('button', '', 'Exit');
  exit.onclick = (e) => {
    e.stopPropagation();
    closeDashboard();
  };
  bar.append(msg, exit);

  dash.append(left, right, controls);
  root.append(dash, bar);
  document.body.appendChild(root);

  // --- behaviour --------------------------------------------------------------------------
  let barTimer = null;
  root.onclick = () => {
    root.classList.add('showBar');
    clearTimeout(barTimer);
    barTimer = setTimeout(() => root.classList.remove('showBar'), 5000);
  };
  const say = (text) => {
    msg.textContent = text;
    root.classList.add('showBar');
    clearTimeout(barTimer);
    barTimer = setTimeout(() => root.classList.remove('showBar'), 4000);
  };
  async function run(fn, label) {
    say(label);
    try {
      const res = await fn();
      if (res && res.status >= 400) say((res.json && res.json.error) || 'Failed');
      else say('Done');
    } catch (err) {
      say(String(err.message || err));
    }
    renderPanel();
  }

  function renderPanel() {
    const st = server.state;
    const np = st.nowPlaying || {};
    panelName.className = `panelName ${st.connected ? 'on' : ''}`;
    panelName.replaceChildren(el('span', 'dot'), el('span', '', st.connected ? st.deviceName || 'LOY display' : 'Display not connected'));
    playing.textContent = st.connected ? (st.powerOn ? `▶ ${np.title || '—'}` : 'Screen off') : 'Open the app to connect';
    if (np.preview_url && preview.getAttribute('src') !== np.preview_url) preview.setAttribute('src', np.preview_url);
    if (!np.preview_url) preview.removeAttribute('src');
    for (const [i, b] of modeButtons.entries()) {
      b.disabled = !st.connected;
      b.classList.toggle('active', st.connected && np.preview_url === `/gifs/${MODES[i].gif}`);
    }
    for (const b of [power, dimmer, brighter]) b.disabled = !st.connected;
  }

  function renderClock() {
    const now = new Date();
    const { time: t, suffix } = clockParts(now, settings.hour12);
    time.replaceChildren(document.createTextNode(t), ...(suffix ? [el('small', '', suffix)] : []));
    date.textContent = now.toLocaleDateString(undefined, { weekday: 'long', day: 'numeric', month: 'long' });
    // Screen care: drift, and dim at night.
    const off = burnInOffset(now.getHours() * 60 + now.getMinutes());
    dash.style.transform = `translate(${off.x}px, ${off.y}px)`;
    const night = settings.nightDim && inWindow(settings.nightFrom, settings.nightTo, now);
    if (night !== root.classList.contains('night')) {
      root.classList.toggle('night', night);
      if (LoyDisplay) LoyDisplay.setScreenBrightness({ level: night ? 0.02 : -1 }).catch(() => {});
    }
  }

  let events = [];
  async function loadEvents() {
    if (!LoyDisplay) return;
    try {
      const res = await LoyDisplay.upcomingEvents({ hours: 24 });
      events = res.denied ? null : res.events;
    } catch {
      events = [];
    }
    renderMeeting();
  }
  function renderMeeting() {
    if (events === null) {
      meet.replaceChildren(el('span', 'ico', '📅'), el('span', 'txt', 'Calendar access is off'));
      return;
    }
    if (!LoyDisplay) {
      meet.replaceChildren();
      return;
    }
    const m = pickMeeting(events, Date.now());
    meet.className = `line ${m.kind === 'now' ? 'now' : ''}`;
    if (m.kind === 'free') {
      meet.replaceChildren(el('span', 'ico', '📅'), el('span', 'txt', 'No more meetings today'));
      return;
    }
    const when = m.kind === 'now' ? `ends ${inMinutes(m.minutes)}` : inMinutes(m.minutes);
    const txt = el('span', 'txt', m.event.title);
    txt.appendChild(el('span', 'sub', when));
    meet.replaceChildren(el('span', 'ico', m.kind === 'now' ? '🔴' : '📅'), txt);
  }

  async function loadWeather() {
    if (!settings.city) {
      weather.replaceChildren();
      return;
    }
    try {
      const w = await fetchWeather(settings.city);
      const look = WEATHER_LOOK[w.kind] || WEATHER_LOOK.cloudy;
      const txt = el('span', 'txt', `${w.tempC}°C ${look.label}`);
      txt.appendChild(el('span', 'sub', w.city));
      weather.replaceChildren(el('span', 'ico', look.icon), txt);
    } catch {
      weather.replaceChildren(el('span', 'ico', '☁️'), el('span', 'txt', 'Weather unavailable'));
    }
  }

  // Keep the screen on: always, or only while charging (Battery Status API when available).
  let battery = null;
  const applyAwake = () => {
    if (!LoyDisplay) return;
    const on = settings.keepAwake === 'always' || !battery || battery.charging;
    LoyDisplay.setKeepAwake({ on }).catch(() => {});
  };
  const onCharging = () => applyAwake();
  if (navigator.getBattery) {
    navigator.getBattery().then((b) => {
      battery = b;
      b.addEventListener('chargingchange', onCharging);
      applyAwake();
    }).catch(applyAwake);
  } else {
    applyAwake();
  }
  if (LoyDisplay) LoyDisplay.setFullscreen({ on: true }).catch(() => {});

  const unsubscribe = server.subscribe((event) => {
    if (event === 'status_update') renderPanel();
  });
  renderClock();
  renderPanel();
  loadEvents();
  loadWeather();
  const tick = setInterval(() => {
    renderClock();
    renderMeeting();
  }, 1000 * 15);
  const slow = setInterval(() => {
    loadEvents();
    loadWeather();
  }, 5 * 60 * 1000);
  const onVisible = () => {
    if (document.visibilityState === 'visible') {
      renderClock();
      loadEvents();
      applyAwake();
    }
  };
  document.addEventListener('visibilitychange', onVisible);

  current = {
    root,
    close() {
      clearInterval(tick);
      clearInterval(slow);
      clearTimeout(barTimer);
      unsubscribe();
      document.removeEventListener('visibilitychange', onVisible);
      if (battery) battery.removeEventListener('chargingchange', onCharging);
      if (LoyDisplay) {
        LoyDisplay.setKeepAwake({ on: false }).catch(() => {});
        LoyDisplay.setFullscreen({ on: false }).catch(() => {});
        LoyDisplay.setScreenBrightness({ level: -1 }).catch(() => {});
      }
      root.remove();
    },
  };
  return current;
}

export function closeDashboard() {
  if (!current) return;
  const c = current;
  current = null;
  c.close();
}
