/**
 * Dashboard mode: the pure parts (no DOM, no network), so they run in Node tests.
 */

/** Minutes since midnight for "HH:MM", or null. */
export function minutesOf(hhmm) {
  const m = /^(\d{1,2}):(\d{2})$/.exec(String(hhmm || '').trim());
  if (!m) return null;
  const h = Number(m[1]);
  const min = Number(m[2]);
  return h <= 23 && min <= 59 ? h * 60 + min : null;
}

/** True when `date` is inside from..to; a window past midnight (22:00-07:00) works too. */
export function inWindow(from, to, date = new Date()) {
  const f = minutesOf(from);
  const t = minutesOf(to);
  if (f == null || t == null || f === t) return false;
  const n = date.getHours() * 60 + date.getMinutes();
  return f < t ? n >= f && n < t : n >= f || n < t;
}

/**
 * What the calendar line says (same idea as the Mac's calendar clock: keep the meeting in
 * progress, then show the next one). Events: [{title, begin, end, allDay}] in ms.
 * -> { kind: 'now' | 'next' | 'free', event?, minutes? }
 */
export function pickMeeting(events, now = Date.now()) {
  const timed = (events || []).filter((e) => !e.allDay && e.end > now).sort((a, b) => a.begin - b.begin);
  const current = timed.find((e) => e.begin <= now);
  if (current) return { kind: 'now', event: current, minutes: Math.max(0, Math.ceil((current.end - now) / 60000)) };
  const next = timed.find((e) => e.begin > now);
  if (next) return { kind: 'next', event: next, minutes: Math.max(0, Math.ceil((next.begin - now) / 60000)) };
  return { kind: 'free' };
}

/** "in 5 min", "in 1 h 20 min", "in 3 h" */
export function inMinutes(min) {
  if (min < 60) return `in ${min} min`;
  const h = Math.floor(min / 60);
  const m = min % 60;
  return m ? `in ${h} h ${m} min` : `in ${h} h`;
}

/** Port of _wmo_to_kind (app/smart_features.py). */
export function wmoKind(code, isDay = true) {
  if (code === 0) return isDay ? 'clear_day' : 'clear_night';
  if ([1, 2, 3, 45, 48].includes(code)) return 'cloudy';
  if ([71, 73, 75, 77, 85, 86].includes(code)) return 'snow';
  if ([95, 96, 99].includes(code)) return 'storm';
  return 'rain';
}

export const WEATHER_LOOK = Object.freeze({
  clear_day: { icon: '☀️', label: 'Clear' },
  clear_night: { icon: '🌙', label: 'Clear' },
  cloudy: { icon: '☁️', label: 'Cloudy' },
  rain: { icon: '🌧️', label: 'Rain' },
  snow: { icon: '❄️', label: 'Snow' },
  storm: { icon: '⛈️', label: 'Storm' },
});

/**
 * Burn-in protection: a slow drift of the whole dashboard, a few pixels each minute, along a
 * repeating path, so nothing sits on the same pixels for hours. -> {x, y} in px.
 */
export function burnInOffset(minuteOfDay, range = 10) {
  const path = [
    [0, 0], [1, 0], [2, 1], [1, 2], [0, 2], [-1, 1], [-2, 0], [-1, -1], [0, -2], [1, -1],
  ];
  const [x, y] = path[((minuteOfDay % path.length) + path.length) % path.length];
  return { x: (x * range) / 2, y: (y * range) / 2 };
}

/** "14:05" or "2:05" (+ "PM") */
export function clockParts(date, hour12 = false) {
  const m = String(date.getMinutes()).padStart(2, '0');
  if (!hour12) return { time: `${String(date.getHours()).padStart(2, '0')}:${m}`, suffix: '' };
  const h = date.getHours() % 12 || 12;
  return { time: `${h}:${m}`, suffix: date.getHours() < 12 ? 'AM' : 'PM' };
}

export const DASHBOARD_DEFAULTS = Object.freeze({
  city: '',
  hour12: false,
  keepAwake: 'charging', // 'charging' | 'always'
  nightDim: true,
  nightFrom: '22:00',
  nightTo: '07:00',
  openOnLaunch: false,
});
