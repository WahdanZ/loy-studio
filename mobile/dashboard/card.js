/**
 * "Phone as display" card in the Device tab: open the dashboard and set it up.
 * (Panel mode joins this card later as the second choice.)
 */
import { closeDashboard, loadDashboardSettings, openDashboard, saveDashboardSettings } from './dashboard.js';
import { clearWeatherCache } from './weather.js';

const esc = (s) => String(s).replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c]);

export function installPhoneDisplayCard({ server, LoyDisplay = null, doc = document } = {}) {
  const device = doc.getElementById('wsDevice');
  if (!device || doc.getElementById('phoneDisplayCard')) return null;
  const s = loadDashboardSettings();
  const card = doc.createElement('div');
  card.className = 'card';
  card.id = 'phoneDisplayCard';
  card.style.marginBottom = '14px';
  card.innerHTML = `
  <div class="card-header">
    <h2><svg class="ico"><use href="#i-smartphone"/></svg> Phone as display</h2>
    <button id="pdOpen" class="btn sm primary"><svg class="ico sm"><use href="#i-maximize"/></svg> Open dashboard</button>
  </div>
  <p class="muted" style="font-size:12.5px;">Turns this phone into a desk screen: big clock, next meeting, weather, and your LED display with one-tap modes. Tap the dashboard, then Exit, to come back.</p>
  <div class="row"><label class="muted" for="pdCity">Weather city</label>
    <input id="pdCity" type="text" placeholder="e.g. Amsterdam (empty = no weather)" value="${esc(s.city)}" style="flex:1;max-width:240px;" /></div>
  <div class="row"><label class="muted" for="pdH12">12-hour clock</label><input id="pdH12" type="checkbox" ${s.hour12 ? 'checked' : ''} /></div>
  ${LoyDisplay ? `<div class="row"><label class="muted" for="pdAwake">Keep the screen on</label>
    <select id="pdAwake"><option value="charging">While charging</option><option value="always">Always</option></select></div>` : ''}
  <div class="row"><label class="muted" for="pdNight">Dim at night</label>
    <span class="inline" style="gap:6px;"><input id="pdNightFrom" type="time" value="${esc(s.nightFrom)}" /> – <input id="pdNightTo" type="time" value="${esc(s.nightTo)}" /><input id="pdNight" type="checkbox" ${s.nightDim ? 'checked' : ''} /></span></div>
  <div class="row"><label class="muted" for="pdLaunch">Open the dashboard when the app starts</label><input id="pdLaunch" type="checkbox" ${s.openOnLaunch ? 'checked' : ''} /></div>
  <p class="muted" style="font-size:11.5px;">Weather comes from Open-Meteo (only the city name is sent). ${LoyDisplay ? "Meetings come from this phone's calendar and stay on the phone." : ''}</p>`;
  const after = doc.getElementById('phoneAlertsCard');
  if (after) after.after(card);
  else device.appendChild(card);

  const $ = (id) => card.querySelector(`#${id}`);
  if ($('pdAwake')) {
    $('pdAwake').value = s.keepAwake;
    $('pdAwake').onchange = (e) => saveDashboardSettings({ keepAwake: e.target.value });
  }
  $('pdCity').onchange = (e) => {
    clearWeatherCache();
    saveDashboardSettings({ city: e.target.value.trim().slice(0, 60) });
  };
  $('pdH12').onchange = (e) => saveDashboardSettings({ hour12: e.target.checked });
  $('pdNight').onchange = (e) => saveDashboardSettings({ nightDim: e.target.checked });
  $('pdNightFrom').onchange = (e) => saveDashboardSettings({ nightFrom: e.target.value });
  $('pdNightTo').onchange = (e) => saveDashboardSettings({ nightTo: e.target.value });
  $('pdLaunch').onchange = (e) => saveDashboardSettings({ openOnLaunch: e.target.checked });
  $('pdOpen').onclick = () => {
    closeDashboard();
    openDashboard({ server, LoyDisplay });
  };

  if (s.openOnLaunch) openDashboard({ server, LoyDisplay });
  return card;
}
