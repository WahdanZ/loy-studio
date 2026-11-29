/**
 * "Phone alerts" card for the Device tab of the phone app (added from here, so app/static stays the
 * same UI as the Mac). It replaces the Mac-only Wi-Fi pairing card.
 *
 *   Android  phone notifications -> display, drink-water reminders (phone + display),
 *            "display disconnected" alert. Settings live in the native service (LoyDisplay plugin),
 *            which runs them with the app closed.
 *   iPhone   drink-water reminders as local notifications (iOS lets no app read other apps'
 *            notifications, and the display link stops when the app is in the background).
 */

const IOS_STORE = 'loy_phone_alerts';
const IOS_BASE_ID = 5100; // our local-notification ids: 5100..5199

/** Reminder times between `from` and `to` (HH:MM), every `everyMin` minutes: [{hour, minute}]. */
export function reminderTimes(from, to, everyMin) {
  const parse = (s) => {
    const m = /^(\d{1,2}):(\d{2})$/.exec(String(s || '').trim());
    if (!m) return null;
    const h = Number(m[1]);
    const min = Number(m[2]);
    return h <= 23 && min <= 59 ? h * 60 + min : null;
  };
  const start = parse(from);
  const end = parse(to);
  const step = Math.max(15, Math.min(240, Number(everyMin) || 60));
  if (start == null || end == null) return [];
  const out = [];
  const span = end > start ? end - start : end + 1440 - start; // a window past midnight works too
  for (let t = step; t <= span && out.length < 60; t += step) {
    const m = (start + t) % 1440;
    out.push({ hour: Math.floor(m / 60), minute: m % 60 });
  }
  return out;
}

const DEFAULT_HYDRATION = { enabled: false, everyMin: 60, from: '09:00', to: '18:00', flashPanel: true };

function el(html) {
  const t = document.createElement('template');
  t.innerHTML = html.trim();
  return t.content.firstElementChild;
}

const esc = (s) => String(s).replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c]);

function cardHtml(android) {
  return `
<div class="card" id="phoneAlertsCard" style="margin-bottom:14px;">
  <div class="card-header">
    <h2><svg class="ico"><use href="#i-bell"/></svg> Phone alerts</h2>
    <span id="paStatus" class="badge"></span>
  </div>
  ${android ? `
  <h3>Show phone notifications on the display</h3>
  <p class="muted" id="paAccessHint" style="font-size:12.5px;"></p>
  <div class="inline"><button id="paAccess" class="btn sm primary">Allow notification access</button></div>
  <div class="row"><label class="muted" for="paNotifyOn">Show notifications on the display</label><input id="paNotifyOn" type="checkbox" /></div>
  <div class="row"><label class="muted" for="paSender">Show who it's from</label><input id="paSender" type="checkbox" /></div>
  <div class="row"><label class="muted" for="paDuration">Show for</label>
    <select id="paDuration"><option value="5">5 s</option><option value="8">8 s</option><option value="15">15 s</option><option value="30">30 s</option></select></div>
  <div class="row"><label class="muted" for="paQuiet">Quiet hours</label>
    <span class="inline" style="gap:6px;"><input id="paQuietFrom" type="time" /> – <input id="paQuietTo" type="time" /><input id="paQuiet" type="checkbox" /></span></div>
  <div class="row"><label class="muted" for="paAllApps">All apps</label><input id="paAllApps" type="checkbox" /></div>
  <div id="paApps" style="display:flex;flex-direction:column;gap:6px;"></div>
  <div class="inline"><button id="paTest" class="btn sm">Send a test to the display</button></div>
  <p class="muted" style="font-size:11.5px;">Only the app name and the sender reach the display, never the message. Nothing leaves your phone. The display must be connected.</p>
  <hr style="border:none;border-top:1px solid var(--border);" />` : ''}
  <h3><svg class="ico sm"><use href="#i-droplet"/></svg> Drink-water reminders</h3>
  <div class="row"><label class="muted" for="paWater">Remind me</label><input id="paWater" type="checkbox" /></div>
  <div class="row"><label class="muted" for="paWaterEvery">Every</label>
    <select id="paWaterEvery"><option value="30">30 min</option><option value="45">45 min</option><option value="60">1 hour</option><option value="90">1.5 hours</option><option value="120">2 hours</option></select></div>
  <div class="row"><label class="muted">Between</label>
    <span class="inline" style="gap:6px;"><input id="paWaterFrom" type="time" /> – <input id="paWaterTo" type="time" /></span></div>
  ${android ? `<div class="row"><label class="muted" for="paWaterPanel">Also show it on the display</label><input id="paWaterPanel" type="checkbox" /></div>` : ''}
  <div class="inline"><button id="paWaterTest" class="btn sm">Try it now</button></div>
  ${android ? `
  <hr style="border:none;border-top:1px solid var(--border);" />
  <div class="row"><label class="muted" for="paDisconnect">Tell me when the display disconnects</label><input id="paDisconnect" type="checkbox" /></div>` : ''}
</div>`;
}

/** Mount the card into the Device tab. `LoyDisplay` (Android) or `LocalNotifications` (iPhone). */
export function installPhoneAlertsCard({ LoyDisplay = null, LocalNotifications = null, doc = document, storage = window.localStorage } = {}) {
  const android = Boolean(LoyDisplay);
  if (!android && !LocalNotifications) return null;
  const device = doc.getElementById('wsDevice');
  if (!device || doc.getElementById('phoneAlertsCard')) return null;

  // The Wi-Fi pairing card is for the Mac app; the phone talks to the display directly.
  const lanCard = doc.getElementById('lanStatusBadge') && doc.getElementById('lanStatusBadge').closest('.card');
  const card = el(cardHtml(android));
  if (lanCard) {
    lanCard.replaceWith(card);
  } else {
    device.appendChild(card);
  }
  const $ = (id) => card.querySelector(`#${id}`);
  const status = (text, tone = '') => {
    $('paStatus').textContent = text;
    $('paStatus').className = `badge ${tone}`;
  };

  // ---------------------------------------------------------------------------------------------
  if (android) {
    let settings = null;
    const save = async (patch) => {
      try {
        settings = (await LoyDisplay.setAlertSettings(patch)).settings;
        status('Saved', 'green');
      } catch (err) {
        status(String(err.message || err), 'amber');
      }
    };
    const render = (res) => {
      settings = res.settings;
      const n = settings.notify;
      const h = settings.hydration;
      $('paAccessHint').textContent = res.notificationAccess
        ? 'Notification access is on.'
        : 'Allow LOY Studio to read notifications: tap the button, then switch LOY Studio on.';
      $('paAccess').classList.toggle('hidden', res.notificationAccess);
      $('paNotifyOn').checked = n.enabled;
      $('paNotifyOn').disabled = !res.notificationAccess;
      $('paSender').checked = n.showSender;
      $('paDuration').value = String(n.durationS);
      $('paQuiet').checked = n.quietEnabled;
      $('paQuietFrom').value = n.quietFrom;
      $('paQuietTo').value = n.quietTo;
      $('paAllApps').checked = n.allApps;
      const picked = new Set(n.apps);
      const seen = settings.seenApps || [];
      $('paApps').classList.toggle('hidden', n.allApps);
      $('paApps').innerHTML = seen.length
        ? seen
            .map(
              (a) => `<div class="row"><label class="muted" for="paApp_${esc(a.pkg)}">${esc(a.label)}</label>
                <input type="checkbox" id="paApp_${esc(a.pkg)}" data-pkg="${esc(a.pkg)}" ${picked.has(a.pkg) ? 'checked' : ''} /></div>`,
            )
            .join('')
        : '<p class="muted" style="font-size:12px;">Apps appear here after they send a notification. WhatsApp, Messages, Phone, Telegram, Signal, Teams and Slack are already on.</p>';
      $('paWater').checked = h.enabled;
      $('paWaterEvery').value = String(h.everyMin);
      $('paWaterFrom').value = h.from;
      $('paWaterTo').value = h.to;
      $('paWaterPanel').checked = h.flashPanel;
      $('paDisconnect').checked = settings.disconnectAlert;
      const on = [n.enabled && res.notificationAccess && 'notifications', h.enabled && 'water'].filter(Boolean);
      status(on.length ? `On: ${on.join(' + ')}` : 'Off', on.length ? 'green' : '');
      if (!res.notificationsAllowed) status('Phone notifications are blocked for LOY Studio', 'amber');
    };
    const refresh = async () => render(await LoyDisplay.getAlertSettings());

    $('paAccess').onclick = () => LoyDisplay.openNotificationAccess();
    $('paNotifyOn').onchange = (e) => save({ notify: { enabled: e.target.checked } });
    $('paSender').onchange = (e) => save({ notify: { showSender: e.target.checked } });
    $('paDuration').onchange = (e) => save({ notify: { durationS: Number(e.target.value) } });
    $('paQuiet').onchange = (e) => save({ notify: { quietEnabled: e.target.checked } });
    $('paQuietFrom').onchange = (e) => save({ notify: { quietFrom: e.target.value } });
    $('paQuietTo').onchange = (e) => save({ notify: { quietTo: e.target.value } });
    $('paAllApps').onchange = async (e) => {
      await save({ notify: { allApps: e.target.checked } });
      $('paApps').classList.toggle('hidden', e.target.checked);
    };
    $('paApps').onchange = (e) => {
      const pkg = e.target.dataset && e.target.dataset.pkg;
      if (!pkg || !settings) return;
      const apps = new Set(settings.notify.apps);
      if (e.target.checked) apps.add(pkg);
      else apps.delete(pkg);
      save({ notify: { apps: [...apps] } });
    };
    $('paTest').onclick = async () => {
      try {
        await LoyDisplay.testAlert({ title: 'LOY', subtitle: 'TEST', style: 'info' });
        status('Sent to the display', 'green');
      } catch (err) {
        status(String(err.message || err), 'amber');
      }
    };
    $('paWater').onchange = (e) => save({ hydration: { enabled: e.target.checked } });
    $('paWaterEvery').onchange = (e) => save({ hydration: { everyMin: Number(e.target.value) } });
    $('paWaterFrom').onchange = (e) => save({ hydration: { from: e.target.value } });
    $('paWaterTo').onchange = (e) => save({ hydration: { to: e.target.value } });
    $('paWaterPanel').onchange = (e) => save({ hydration: { flashPanel: e.target.checked } });
    $('paWaterTest').onclick = () => LoyDisplay.testReminder();
    $('paDisconnect').onchange = (e) => save({ disconnectAlert: e.target.checked });

    // Coming back from Settings (notification access) or a new app sending something: re-read.
    doc.addEventListener('visibilitychange', () => {
      if (doc.visibilityState === 'visible') refresh().catch(() => {});
    });
    refresh().catch((err) => status(String(err.message || err), 'amber'));
    return card;
  }

  // --------------------------------------------------------------------------------------------- iPhone
  const load = () => {
    try {
      return { ...DEFAULT_HYDRATION, ...(JSON.parse(storage.getItem(IOS_STORE) || '{}').hydration || {}) };
    } catch {
      return { ...DEFAULT_HYDRATION };
    }
  };
  let h = load();
  const reschedule = async () => {
    const pending = await LocalNotifications.getPending();
    const ours = pending.notifications.filter((n) => n.id >= IOS_BASE_ID && n.id < IOS_BASE_ID + 100);
    if (ours.length) await LocalNotifications.cancel({ notifications: ours.map((n) => ({ id: n.id })) });
    if (!h.enabled) return 0;
    const perm = await LocalNotifications.requestPermissions();
    if (perm.display !== 'granted') throw new Error('Allow notifications for LOY Studio in Settings');
    const times = reminderTimes(h.from, h.to, h.everyMin);
    await LocalNotifications.schedule({
      notifications: times.map((t, i) => ({
        id: IOS_BASE_ID + i,
        title: '💧 Time to drink water',
        body: 'A glass now keeps you sharp.',
        schedule: { on: { hour: t.hour, minute: t.minute } }, // every day at this time
      })),
    });
    return times.length;
  };
  const save = async (patch) => {
    h = { ...h, ...patch };
    try {
      storage.setItem(IOS_STORE, JSON.stringify({ hydration: h }));
    } catch {
      /* private mode: settings last for this session */
    }
    try {
      const n = await reschedule();
      status(h.enabled ? `${n} reminders a day` : 'Off', h.enabled ? 'green' : '');
    } catch (err) {
      status(String(err.message || err), 'amber');
    }
  };
  $('paWater').checked = h.enabled;
  $('paWaterEvery').value = String(h.everyMin);
  $('paWaterFrom').value = h.from;
  $('paWaterTo').value = h.to;
  status(h.enabled ? `${reminderTimes(h.from, h.to, h.everyMin).length} reminders a day` : 'Off', h.enabled ? 'green' : '');
  $('paWater').onchange = (e) => save({ enabled: e.target.checked });
  $('paWaterEvery').onchange = (e) => save({ everyMin: Number(e.target.value) });
  $('paWaterFrom').onchange = (e) => save({ from: e.target.value });
  $('paWaterTo').onchange = (e) => save({ to: e.target.value });
  $('paWaterTest').onclick = async () => {
    try {
      const perm = await LocalNotifications.requestPermissions();
      if (perm.display !== 'granted') throw new Error('Allow notifications for LOY Studio in Settings');
      await LocalNotifications.schedule({
        notifications: [{ id: IOS_BASE_ID + 99, title: '💧 Time to drink water', body: 'A glass now keeps you sharp.', schedule: { at: new Date(Date.now() + 3000) } }],
      });
      status('Coming in 3 s', 'green');
    } catch (err) {
      status(String(err.message || err), 'amber');
    }
  };
  return card;
}
