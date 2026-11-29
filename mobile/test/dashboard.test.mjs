import { test } from 'node:test';
import assert from 'node:assert/strict';
import { burnInOffset, clockParts, inMinutes, inWindow, pickMeeting, wmoKind } from '../dashboard/logic.js';
import { clearWeatherCache, fetchWeather } from '../dashboard/weather.js';

const at = (h, m) => new Date(2026, 10, 27, h, m);
const min = 60000;

test('pickMeeting keeps the meeting in progress, then shows the next one (like the Mac calendar clock)', () => {
  const now = at(14, 50).getTime();
  const events = [
    { title: 'All hands day', begin: now - 6 * 3600000, end: now + 6 * 3600000, allDay: true },
    { title: 'Done', begin: now - 60 * min, end: now - 10 * min },
    { title: 'Standup', begin: now - 5 * min, end: now + 10 * min },
    { title: 'Review', begin: now + 40 * min, end: now + 70 * min },
  ];
  assert.deepEqual(pickMeeting(events, now), { kind: 'now', event: events[2], minutes: 10 });
  assert.deepEqual(pickMeeting(events.slice(3), now), { kind: 'next', event: events[3], minutes: 40 });
  assert.deepEqual(pickMeeting([events[0], events[1]], now), { kind: 'free' }, 'all-day and finished events do not count');
  assert.deepEqual(pickMeeting(null, now), { kind: 'free' });
});

test('inMinutes reads naturally', () => {
  assert.equal(inMinutes(5), 'in 5 min');
  assert.equal(inMinutes(80), 'in 1 h 20 min');
  assert.equal(inMinutes(180), 'in 3 h');
});

test('night window works across midnight, and an empty window is never night', () => {
  assert.equal(inWindow('22:00', '07:00', at(23, 30)), true);
  assert.equal(inWindow('22:00', '07:00', at(6, 59)), true);
  assert.equal(inWindow('22:00', '07:00', at(7, 0)), false);
  assert.equal(inWindow('22:00', '07:00', at(14, 0)), false);
  assert.equal(inWindow('13:00', '14:00', at(13, 30)), true);
  assert.equal(inWindow('08:00', '08:00', at(8, 0)), false);
  assert.equal(inWindow('bad', '07:00', at(1, 0)), false);
});

test('burn-in drift moves every minute, stays within range, and repeats', () => {
  const offs = Array.from({ length: 10 }, (_, i) => burnInOffset(i, 10));
  assert.equal(new Set(offs.map((o) => `${o.x},${o.y}`)).size, 10, 'each minute of the cycle is a different place');
  for (const o of offs) assert.ok(Math.abs(o.x) <= 10 && Math.abs(o.y) <= 10);
  assert.deepEqual(burnInOffset(10, 10), burnInOffset(0, 10));
});

test('clock: 24 h and 12 h', () => {
  assert.deepEqual(clockParts(at(9, 5)), { time: '09:05', suffix: '' });
  assert.deepEqual(clockParts(at(0, 7), true), { time: '12:07', suffix: 'AM' });
  assert.deepEqual(clockParts(at(15, 30), true), { time: '3:30', suffix: 'PM' });
});

test('wmoKind matches _wmo_to_kind in app/smart_features.py', () => {
  assert.equal(wmoKind(0, true), 'clear_day');
  assert.equal(wmoKind(0, false), 'clear_night');
  assert.equal(wmoKind(3), 'cloudy');
  assert.equal(wmoKind(75), 'snow');
  assert.equal(wmoKind(95), 'storm');
  assert.equal(wmoKind(61), 'rain');
});

test('fetchWeather: same two Open-Meteo calls as the Mac, cached for 30 min, opt-in', async () => {
  clearWeatherCache();
  const calls = [];
  const fake = async (url) => {
    calls.push(url);
    const body = url.includes('geocoding')
      ? { results: [{ name: 'Amsterdam', latitude: 52.37, longitude: 4.89 }] }
      : { current: { temperature_2m: 6.6, weather_code: 3, is_day: 1 } };
    return { json: async () => body };
  };
  assert.equal(await fetchWeather('', { fetchFn: fake }), null);
  assert.equal(calls.length, 0, 'no city: no request');
  const w = await fetchWeather('Amsterdam', { fetchFn: fake, now: 1000 });
  assert.deepEqual(w, { city: 'Amsterdam', tempC: 7, code: 3, kind: 'cloudy' });
  assert.match(calls[0], /geocoding-api\.open-meteo\.com\/v1\/search\?name=Amsterdam&count=1/);
  assert.match(calls[1], /api\.open-meteo\.com\/v1\/forecast\?latitude=52\.37&longitude=4\.89&current=temperature_2m,weather_code,is_day/);
  await fetchWeather('Amsterdam', { fetchFn: fake, now: 1000 + 10 * 60000 });
  assert.equal(calls.length, 2, 'cached');
  await fetchWeather('Amsterdam', { fetchFn: fake, now: 1000 + 31 * 60000 });
  assert.equal(calls.length, 4, 'refreshed after 30 min');
  await assert.rejects(fetchWeather('Nowhere', { fetchFn: async () => ({ json: async () => ({}) }) }), /City not found/);
});
