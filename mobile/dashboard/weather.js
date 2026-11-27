/**
 * Current weather for a city from the keyless Open-Meteo API (same calls as
 * fetch_open_meteo_weather in app/smart_features.py). Opt-in: no city, no request.
 */
import { wmoKind } from './logic.js';

const TTL_MS = 30 * 60 * 1000;
let cache = null; // { city, at, value }

export async function fetchWeather(city, { fetchFn = fetch, now = Date.now() } = {}) {
  const name = String(city || '').trim();
  if (!name) return null;
  if (cache && cache.city === name && now - cache.at < TTL_MS) return cache.value;

  const geoUrl = `https://geocoding-api.open-meteo.com/v1/search?name=${encodeURIComponent(name)}&count=1&language=en&format=json`;
  const geo = await (await fetchFn(geoUrl)).json();
  const loc = geo && geo.results && geo.results[0];
  if (!loc) throw new Error(`City not found: ${name}`);

  const wxUrl = `https://api.open-meteo.com/v1/forecast?latitude=${loc.latitude}&longitude=${loc.longitude}&current=temperature_2m,weather_code,is_day`;
  const wx = await (await fetchFn(wxUrl)).json();
  const cur = (wx && wx.current) || {};
  const code = Number(cur.weather_code ?? 0);
  const isDay = Boolean(cur.is_day ?? 1);
  const value = {
    city: loc.name || name,
    tempC: Math.round(Number(cur.temperature_2m ?? 20)),
    code,
    kind: wmoKind(code, isDay),
  };
  cache = { city: name, at: now, value };
  return value;
}

export function clearWeatherCache() {
  cache = null;
}
