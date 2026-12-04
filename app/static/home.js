/* LOY Studio Home Desk Overview & Shared Desk Store (P3-03, P3-06).
 * Vanilla JS, built on window.LOYUI and tokens.css.
 */
(() => {
  "use strict";

  const listeners = new Set();
  let deskState = null;
  let ledState = null;
  let deskAvailable = true;
  let pollId = null;
  let pollStopped = false;
  let busyGuard = () => false;

  function stopPolling() {
    pollStopped = true;
    if (pollId) {
      clearInterval(pollId);
      pollId = null;
    }
  }

  /** Desk settings live only on the Mac running LOY Studio: on phones and other LAN clients, hide Screens. */
  function hideDeskOnlyNav() {
    document.querySelectorAll('[data-route="screens"], [data-ws="wsDesk"]').forEach((el) => el.classList.add("hidden"));
    const route = (window.LOYRouter && window.LOYRouter.current && window.LOYRouter.current()) || "";
    const hash = (window.location.hash || "").replace(/^#\/?/, "");
    const onScreens = [route, hash].some((r) => /^(screens|wsDesk)(\/|$)/.test(r));
    if (onScreens && window.LOYRouter) window.LOYRouter.go("home");
  }

  /** Child-index path from `root` down to `el`, e.g. [0, 2, 1]. */
  function pathFrom(root, el) {
    const path = [];
    for (let node = el; node && node !== root; node = node.parentElement) {
      if (!node.parentElement) return null;
      path.unshift(Array.prototype.indexOf.call(node.parentElement.children, node));
    }
    return path;
  }

  /**
   * Re-render `mount` without dropping keyboard focus. An element with a data-focus-key is found again by
   * its key; any other focused control (switch, button) by its position, if the same kind of element is
   * still there. Position can drift when the list above it changes; keys cover the lists that do.
   */
  function preserveFocus(mount, renderFn) {
    const active = document.activeElement;
    const inside = Boolean(active && mount && active !== mount && mount.contains(active));
    const focusKey = inside && active.dataset ? active.dataset.focusKey || null : null;
    const path = inside && !focusKey ? pathFrom(mount, active) : null;
    const tag = inside ? active.tagName : "";
    const role = inside ? active.getAttribute("role") : null;
    renderFn();
    if (!inside || !mount.isConnected) return;
    let next = null;
    if (focusKey) {
      next = mount.querySelector(`[data-focus-key="${CSS.escape(focusKey)}"]`);
    } else if (path) {
      next = mount;
      for (const i of path) {
        next = next && next.children[i];
      }
      if (next && (next.tagName !== tag || next.getAttribute("role") !== role)) next = null;
    }
    if (next && next !== document.activeElement && typeof next.focus === "function") {
      next.focus({ preventScroll: true });
    }
  }

  async function apiJson(path, method = "GET", body) {
    const res = await fetch(path, {
      method,
      headers: { "Content-Type": "application/json" },
      body: body === undefined ? undefined : JSON.stringify(body),
    });
    let data = {};
    try { data = await res.json(); } catch (_) { /* empty */ }
    if (!res.ok) {
      const err = new Error(data.error || `HTTP ${res.status}`);
      err.status = res.status;
      throw err;
    }
    return data;
  }

  function notify() {
    updateJoinBadges();
    for (const fn of listeners) {
      try { fn(deskState, ledState, deskAvailable); } catch (_) { /* keep others rendering */ }
    }
  }

  function updateJoinBadges() {
    const count = deskState && Array.isArray(deskState.joins) ? deskState.joins.length : 0;
    document.querySelectorAll('[data-route="screens"]').forEach((btn) => {
      let badge = btn.querySelector(".nav-count");
      if (count > 0) {
        if (!badge) {
          badge = document.createElement("span");
          badge.className = "nav-count";
          btn.appendChild(badge);
        }
        badge.textContent = String(count);
      } else if (badge) {
        badge.remove();
      }
    });
  }

  async function refresh() {
    if (pollStopped) return;
    try {
      const [d, s] = await Promise.all([
        apiJson("/api/desk/admin/state"),
        apiJson("/api/status").catch(() => null),
      ]);
      deskState = d;
      if (s) ledState = s;
      deskAvailable = true;
    } catch (err) {
      if ([403, 404, 501].includes(err.status) || /only available on the Mac|Not available/i.test(err.message)) {
        deskAvailable = false;
        stopPolling();
        hideDeskOnlyNav();
      }
    }
    notify();
  }

  async function post(path, body, okMsg) {
    try {
      deskState = await apiJson(path, "POST", body);
      const s = await apiJson("/api/status").catch(() => null);
      if (s) ledState = s;
      notify();
      if (okMsg && window.LOYUI) window.LOYUI.toast(okMsg);
      return deskState;
    } catch (err) {
      if (window.LOYUI) window.LOYUI.toast(err.message);
      throw err;
    }
  }

  async function del(path, okMsg) {
    try {
      deskState = await apiJson(path, "DELETE");
      notify();
      if (okMsg && window.LOYUI) window.LOYUI.toast(okMsg);
      return deskState;
    } catch (err) {
      if (window.LOYUI) window.LOYUI.toast(err.message);
      throw err;
    }
  }

  function formatLastSeen(tsMs) {
    if (!tsMs) return "Never connected";
    const diff = Math.max(0, Math.round((Date.now() - tsMs) / 1000));
    if (diff < 60) return "Just now";
    if (diff < 3600) return `${Math.floor(diff / 60)}m ago`;
    if (diff < 86400) return `${Math.floor(diff / 3600)}h ago`;
    return `${Math.floor(diff / 86400)}d ago`;
  }

  function miniGrid(items, sceneColor = "#3b82f6", labelMap = {}) {
    const { h } = window.LOYUI;
    return h(
      "div",
      { class: "mini-grid", "aria-hidden": "true" },
      ...(items || []).slice(0, 8).map((it) => {
        const isScene = it.card === "mode" || it.card === "scene";
        return h(
          "div",
          {
            class: `mini-tile${isScene ? " scene" : ""}`,
            style: `grid-column:span ${Math.min(4, it.w || 1)};grid-row:span ${Math.min(3, it.h || 1)};${isScene ? `background:${sceneColor}44;` : ""}`,
          },
          labelMap[it.card] || it.card,
        );
      }),
    );
  }

  function openAddScreenSheet(s) {
    if (!window.LOYUI) return;
    const { h } = window.LOYUI;
    const url = (s && s.lanUrl) || `${window.location.origin}/display`;
    window.LOYUI.sheet({
      title: "Add a screen to your desk",
      content: h("div", { class: "stack" },
        h("p", { class: "ui-dialog-body" }, "Open this address in a browser on any tablet, spare monitor, or phone — or open the LOY Desk Android app on the same Wi-Fi:"),
        h("div", { class: "callout attention", style: "justify-content:space-between;" },
          h("code", { style: "font-family:var(--font-mono);font-size:13px;user-select:all;word-break:break-all;" }, url),
          h("button", {
            type: "button",
            class: "btn sm primary",
            onclick: () => {
              navigator.clipboard?.writeText(url).then(() => window.LOYUI.toast("Link copied")).catch(() => {});
            },
          }, "Copy"),
        ),
        h("p", { class: "muted", style: "font-size:12px;" }, "When the new screen asks to join, a 6-digit code banner will appear on Home and Screens for you to allow."),
      ),
    });
  }

  function renderJoinBanner(j) {
    const { h } = window.LOYUI;
    const code = j.code ? `${j.code.slice(0, 3)} ${j.code.slice(3)}` : "";
    return h("div", { class: "callout attention", style: "margin-bottom:12px;justify-content:space-between;flex-wrap:wrap;" },
      h("div", {},
        h("strong", {}, `${j.name} wants to join your desk`),
        h("div", { class: "muted", style: "font-size:12px;" }, "Verify code on the screen: ", h("strong", { style: "font-family:var(--font-mono);" }, code)),
      ),
      h("div", { class: "inline", style: "gap:8px;" },
        h("button", {
          type: "button",
          class: "btn sm primary",
          onclick: () => post(`/api/desk/admin/join/${encodeURIComponent(j.id)}`, { allow: true }, `${j.name} joined`),
        }, "Allow"),
        h("button", {
          type: "button",
          class: "btn sm",
          onclick: () => post(`/api/desk/admin/join/${encodeURIComponent(j.id)}`, { allow: false }, `Denied ${j.name}`),
        }, "Deny"),
      ),
    );
  }


  // Scene tile icons (static markup, no user data). Custom scenes fall back to a colored dot.
  const SCENE_ICONS = {
    coding: '<path d="M8 7l-5 5 5 5M16 7l5 5-5 5M14 4l-4 16"/>',
    meeting: '<circle cx="12" cy="12" r="3"/><path d="M7.8 7.8a6 6 0 0 0 0 8.4M16.2 7.8a6 6 0 0 1 0 8.4M4.9 4.9a10 10 0 0 0 0 14.2M19.1 4.9a10 10 0 0 1 0 14.2"/>',
    focus: '<circle cx="12" cy="12" r="9"/><circle cx="12" cy="12" r="5"/><circle cx="12" cy="12" r="1.5"/>',
    break: '<path d="M4 10h13v5a5 5 0 0 1-5 5H9a5 5 0 0 1-5-5zM17 11h1.5a2.5 2.5 0 0 1 0 5H17M8 3v3M12 3v3"/>',
    away: '<path d="M14 4h5v16h-5M10 8l-4 4 4 4M6 12h9"/>',
    night: '<path d="M20 14.5A8 8 0 1 1 9.5 4a6.5 6.5 0 0 0 10.5 10.5z"/>',
  };
  function sceneIcon(sc) {
    const { h } = window.LOYUI;
    const el = h("span", { class: "sicon", "aria-hidden": "true" });
    el.style.color = sc.color;
    const paths = SCENE_ICONS[sc.id];
    if (paths) {
      el.innerHTML = `<svg width="24" height="24" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">${paths}</svg>`;
    } else {
      el.classList.add("sdot");
      el.style.background = sc.color;
    }
    return el;
  }

  // One "Quick actions" row (was: Home's Pinned LED Actions, the Desk Panel's LED-only actions and Quick text).
  // Each changes only the LED panel until the next scene change. Shared by Home and Screens › Desk Panel.
  const QUICK_ACTIONS = [
    { label: "Calendar clock", api: "/api/calendar_clock", body: {} },
    { label: "Weather clock", api: "/api/weather_clock", body: {} },
    { label: "Panel clock", api: "/api/hw_text_clock", body: {} },
    { label: "On Air", api: "/api/gif_pack/send", body: { file: "11_mode_on_air_meeting.gif" } },
    { label: "Coding", api: "/api/gif_pack/send", body: { file: "10_mode_coding.gif" } },
    { label: "Do not disturb", api: "/api/gif_pack/send", body: { file: "12_mode_do_not_disturb.gif" } },
    { label: "Ship it", api: "/api/gif_pack/send", body: { file: "27_mode_ship_it.gif" } },
  ];
  const quickText = { open: false, draft: "" }; // survives the 2.5 s re-render

  function quickActionsRow(key = "home") {
    const { h } = window.LOYUI;
    const run = async (it) => {
      try {
        await apiJson(it.api, "POST", it.body);
        await refresh();
        window.LOYUI.toast(`LED only: ${it.label}`);
      } catch (e) { window.LOYUI.toast(e.message); }
    };
    const input = h("input", {
      type: "text", maxlength: "80", placeholder: "Scrolling text for the LED…", value: quickText.draft,
      "aria-label": "Scrolling text", "data-focus-key": `qa-text:${key}`, class: "qa-text-input",
      oninput: (e) => { quickText.draft = e.target.value; },
      onkeydown: (e) => { if (e.key === "Enter") send(); },
    });
    const send = async () => {
      const txt = quickText.draft.trim();
      if (!txt) return;
      try {
        await apiJson("/api/send_text", "POST", { text: txt });
        quickText.draft = "";
        quickText.open = false;
        await refresh();
        window.LOYUI.toast(`Sent "${txt}" to LED`);
      } catch (e) { window.LOYUI.toast(e.message); }
    };
    return h("div", { class: "quick-actions" },
      h("div", { class: "qa-chips" },
        ...QUICK_ACTIONS.map((it) => h("button", {
          type: "button", class: "qa-chip", "data-focus-key": `qa:${key}:${it.label}`, onclick: () => run(it),
        }, it.label)),
        h("button", {
          type: "button", class: `qa-chip${quickText.open ? " active" : ""}`, "aria-expanded": String(quickText.open),
          "data-focus-key": `qa:${key}:text`,
          onclick: () => {
            quickText.open = !quickText.open;
            if (deskState) notify();
            if (quickText.open) setTimeout(() => document.querySelector(`[data-focus-key="qa-text:${key}"]`)?.focus(), 0);
          },
        }, "Scrolling text…"),
      ),
      quickText.open
        ? h("div", { class: "inline qa-text" }, input,
            h("button", { type: "button", class: "btn sm primary", onclick: send }, "Send"))
        : null,
    );
  }

  function renderHome(s, led, available) {
    const mount = document.getElementById("homeDeskMount");
    const legacy = document.getElementById("homeLegacyFallback");
    if (!mount) return;
    // The phone app has no Desk hub: its local API answers 404, so show the LED-only Home.
    if (!available || !s || !Array.isArray(s.scenes)) {
      mount.replaceChildren();
      if (legacy) legacy.classList.remove("hidden");
      return;
    }
    if (legacy) legacy.classList.add("hidden");

    const { h, icon } = window.LOYUI;
    const scene = s.scenes.find((x) => x.id === s.scene) || null;
    const scColor = scene ? scene.color : "#64748b";
    const labelMap = Object.fromEntries((s.catalog || []).map((c) => [c.id, c.label]));

    // Source & why
    const timerRunning = s.timer && s.timer.phase !== "idle";
    let sourceBadge = "Manual";
    let whyText = "Set manually";
    if (timerRunning) {
      sourceBadge = "Focus timer";
      const leftMin = Math.max(0, Math.ceil((s.timer.endsAt - Date.now()) / 60000));
      whyText = `${s.timer.phase === "focus" ? "Focus" : "Break"} · ${leftMin} min left`;
    } else if (!s.manual && s.auto) {
      sourceBadge = "Automatic";
      whyText = s.auto.reason || "Automatic rule";
    } else if (s.manual) {
      const modeMap = {
        next: "Until a meeting, call or night",
        hour: s.manualUntil ? `Until ${new Date(s.manualUntil).toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" })}` : "For 1 hour",
        tomorrow: "Until tomorrow morning",
        ts: s.manualUntil ? `Until ${new Date(s.manualUntil).toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" })}` : "Timed",
        keep: "Until you change it",
      };
      whyText = modeMap[s.manualUntilMode] || "Until you change it";
    }

    // Now block
    const nowBlock = h("div", { class: "home-now" },
      h("div", { class: "now-stripe", style: `background:${scColor};` }),
      h("div", { style: "min-width:0;flex:1;" },
        h("div", { class: "now-label" }, "Your desk is in"),
        h("div", { class: "now-scene", style: scene ? `color:${scColor};` : "" }, scene ? scene.label : "No scene"),
        h("div", { class: "now-why" },
          h("span", { class: `badge ${timerRunning ? "accent" : (!s.manual ? "online" : "")}` }, sourceBadge),
          h("span", {}, whyText),
          !s.manual && s.auto
            ? h("button", {
                type: "button",
                class: "btn sm ghost",
                onclick: () => window.LOYRouter?.go("automations/rules"),
              }, "Why?")
            : null,
          s.manual && s.rules && s.rules.enabled
            ? h("button", {
                type: "button",
                class: "btn sm ghost",
                onclick: () => post("/api/desk/admin/resume", {}, "Automations back in control"),
              }, "Resume automatic")
            : null,
        ),
      ),
    );

    // Scene strip with explicit "until" menu
    const sceneStrip = h("div", { class: "scene-strip" },
      ...s.scenes.map((sc) => {
        const active = s.scene === sc.id;
        return h("div", {
          class: "scene-btn",
          style: `--sc:${sc.color};`,
          "data-focus-key": `scene:${sc.id}`,
          "aria-pressed": active ? "true" : "false",
          role: "button",
          tabindex: "0",
          onclick: (e) => {
            if (e.target.closest(".scene-more")) return;
            post("/api/desk/admin/scene", { scene: sc.id, until: "next" }, `${sc.label} on all screens`);
          },
          onkeydown: (e) => {
            if (e.key === "Enter" || e.key === " ") {
              e.preventDefault();
              post("/api/desk/admin/scene", { scene: sc.id, until: "next" }, `${sc.label} on all screens`);
            }
          },
        },
          sceneIcon(sc),
          h("span", { class: "sname" }, sc.label),
          h("span", { class: "smeta" }, sc.mode ? "LED + screens" : (sc.id === "night" ? "LED off" : "Screens")),
          h("button", {
            type: "button",
            class: "scene-more",
            "data-focus-key": `scene-more:${sc.id}`,
            title: `Set ${sc.label} duration`,
            "aria-label": `${sc.label} duration options`,
            onclick: (e) => {
              e.stopPropagation();
              window.LOYUI.menu(e.currentTarget, [
                { label: `${sc.label} until…` },
                { text: "Until a meeting, call or night", fn: () => post("/api/desk/admin/scene", { scene: sc.id, until: "next" }, `${sc.label} until a meeting, call or night`) },
                { text: "For 1 hour", fn: () => post("/api/desk/admin/scene", { scene: sc.id, until: "hour" }, `${sc.label} for 1 hour`) },
                { text: "Tomorrow morning (08:00)", fn: () => post("/api/desk/admin/scene", { scene: sc.id, until: "tomorrow" }, `${sc.label} until tomorrow`) },
                { text: "Until I change it", fn: () => post("/api/desk/admin/scene", { scene: sc.id, until: "keep" }, `${sc.label} kept until changed`) },
              ]);
            },
          }, "▾"),
        );
      }),
    );

    // LED tile
    const ledConnected = !!(led && led.connected);
    const ledPowerOn = led ? led.power_on !== false : true;
    const ledNp = led && led.now_playing ? led.now_playing : null;
    const ledPrev = ledNp ? (ledNp.preview_url || "") : "";
    const ledName = (led && led.device_name) || "Desk Panel";
    const ledOverride = s.led && s.led.override ? s.led.override : null;
    const ledStateCls = !ledConnected ? "disconnected" : (!ledPowerOn ? "off" : "");

    const ledTile = h("div", {
      class: "screen-tile",
      "data-focus-key": "screen:led",
      role: "button",
      tabindex: "0",
      onclick: (e) => {
        if (e.target.closest(".override-chip")) return;
        window.LOYRouter?.go("screens/led");
      },
      onkeydown: (e) => { if (e.key === "Enter") window.LOYRouter?.go("screens/led"); },
    },
      h("div", { class: "preview" },
        h("div", { class: `led ${ledStateCls}` },
          ledPrev ? h("img", { src: ledPrev, alt: ledNp?.title || "LED preview" }) : null,
          h("div", { class: "led-grid" }),
        ),
      ),
      h("div", { class: "inline", style: "gap:6px;" },
        h("span", { class: `dot ${ledConnected ? "online" : ""}` }),
        h("span", { class: "name" }, ledName),
      ),
      ledOverride
        ? h("span", { class: "override-chip", title: "Desk Panel differs from scene" },
            h("span", {}, `LED only: ${ledOverride.label}`),
            h("button", {
              type: "button",
              "aria-label": "Clear LED override",
              onclick: (e) => {
                e.stopPropagation();
                post("/api/desk/admin/led/override/clear", {}, "Back to desk scene");
              },
            }, "×"),
          )
        : h("div", { class: "meta" }, !ledConnected ? "Not connected" : (!ledPowerOn ? "Screen off" : (ledNp?.title || "Synced with scene"))),
    );

    // Joined display tiles
    const phoneTiles = (s.displayList || []).map((d) => {
      const items = (d.layouts && d.layouts[s.scene || "coding"]) || [];
      return h("div", {
        class: "screen-tile",
        "data-focus-key": `screen:${d.id}`,
        role: "button",
        tabindex: "0",
        onclick: () => window.LOYRouter?.go(`screens/${d.id}`),
        onkeydown: (e) => { if (e.key === "Enter") window.LOYRouter?.go(`screens/${d.id}`); },
      },
        h("div", { class: "preview" },
          h("div", { class: `phone-frame${d.online ? "" : " screen-off"}` }, miniGrid(items, scColor, labelMap)),
        ),
        h("div", { class: "inline", style: "gap:6px;" },
          h("span", { class: `dot ${d.online ? "online" : ""}` }),
          h("span", { class: "name" }, d.name),
        ),
        h("div", { class: "meta" }, d.online ? (d.role === "remote" ? "Online · Remote" : "Online") : `Offline · ${formatLastSeen(d.lastSeen)}`),
      );
    });

    const addTile = h("button", {
      type: "button",
      class: "screen-tile add",
      onclick: () => openAddScreenSheet(s),
    }, icon("i-plus"), h("span", {}, "Add screen"));

    // Right sidebar: Focus + Up Next + Activity
    const leftMin = timerRunning ? Math.max(0, Math.ceil((s.timer.endsAt - Date.now()) / 60000)) : s.timer.focusMin;
    const focusCard = h("div", { class: "card side-card" },
      h("h3", {}, "Focus Timer"),
      h("div", { class: "timer-big" }, timerRunning ? `${leftMin}m left` : `${s.timer.focusMin}:00`),
      h("p", { class: "muted", style: "font-size:12px;" }, timerRunning ? `${s.timer.phase === "focus" ? "Focus" : "Break"} active on all screens` : "Switches every screen to Focus, then Break."),
      h("button", {
        type: "button",
        class: `btn ${timerRunning ? "" : "primary"} full`,
        onclick: () => post("/api/desk/admin/timer", { action: timerRunning ? "stop" : "start" }, timerRunning ? "Focus stopped" : "Focus started on all screens"),
      }, timerRunning ? "Stop Focus" : `Start Focus (${s.timer.focusMin}m)`),
    );

    const agenda = Array.isArray(s.agenda) ? s.agenda.slice(0, 4) : [];
    const nowDt = new Date();
    const dowMon0 = (nowDt.getDay() + 6) % 7;
    const nowMin = nowDt.getHours() * 60 + nowDt.getMinutes();
    const dayStart = 8 * 60, dayEnd = 20 * 60, daySpan = dayEnd - dayStart;
    const weekStrip = h("div", { class: "cal-week-strip", "aria-label": "Day of week" },
      ...["M", "T", "W", "T", "F", "S", "S"].map((lbl, idx) =>
        h("span", { class: `cal-day${idx === dowMon0 ? " today" : ""}` }, lbl),
      ),
    );
    const tlTrack = h("div", { class: "cal-timeline" },
      ...(Array.isArray(s.agenda) ? s.agenda : []).map((ev) => {
        if (!ev.startsAt || !ev.endsAt) return null;
        const st = new Date(ev.startsAt), en = new Date(ev.endsAt);
        const sMin = Math.max(dayStart, Math.min(dayEnd, st.getHours() * 60 + st.getMinutes()));
        const eMin = Math.max(dayStart, Math.min(dayEnd, en.getHours() * 60 + en.getMinutes()));
        if (eMin <= sMin) return null;
        const left = ((sMin - dayStart) / daySpan) * 100;
        const width = Math.max(3, ((eMin - sMin) / daySpan) * 100);
        const cls = (st.getTime() <= Date.now() && Date.now() < en.getTime()) ? " now" : (en.getTime() <= Date.now() ? " past" : "");
        return h("span", { class: `cal-block${cls}`, style: `left:${left.toFixed(1)}%;width:${width.toFixed(1)}%;`, title: ev.title || "Meeting" });
      }),
      h("span", {
        class: "cal-needle",
        style: `left:${(((Math.max(dayStart, Math.min(dayEnd, nowMin)) - dayStart) / daySpan) * 100).toFixed(1)}%;`,
      }),
    );
    const tlAxis = h("div", { class: "cal-axis" }, h("span", {}, "08:00"), h("span", {}, "12:00"), h("span", {}, "16:00"), h("span", {}, "20:00"));
    const upNextCard = h("div", { class: "card side-card" },
      h("div", { style: "display:flex;align-items:center;justify-content:space-between;margin-bottom:8px;" },
        h("h3", { style: "margin:0;" }, "Today & Timeline"),
        h("span", { class: "muted", style: "font-size:11px;font-variant-numeric:tabular-nums;" }, nowDt.toLocaleDateString([], { weekday: "short", day: "numeric", month: "short" })),
      ),
      weekStrip,
      tlTrack,
      tlAxis,
      agenda.length
        ? h("ul", { class: "home-activity", style: "margin-top:10px;" }, ...agenda.map((ev) => {
            const tStr = ev.startsAt ? new Date(ev.startsAt).toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" }) : "";
            return h("li", {}, h("time", {}, tStr), h("div", {}, h("div", {}, ev.title || "Meeting")));
          }))
        : h("p", { class: "muted", style: "font-size:12px;margin-top:8px;" }, "No upcoming meetings today."),
    );

    const act = Array.isArray(s.activity) ? s.activity.slice(0, 8) : [];
    const activityCard = h("div", { class: "card side-card" },
      h("h3", {}, "Recent Activity"),
      act.length
        ? h("ul", { class: "home-activity" }, ...act.map((a) => h("li", {},
            h("time", {}, a.t || ""),
            h("div", {},
              h("div", { style: "font-weight:500;" }, a.what || ""),
              a.why ? h("div", { class: "why" }, a.why) : null,
            ),
          )))
        : h("p", { class: "muted", style: "font-size:12px;" }, "Scene changes and overrides appear here."),
    );

    const onlineCount = (ledConnected ? 1 : 0) + (s.displayList || []).filter((d) => d.online).length;
    preserveFocus(mount, () => {
      mount.replaceChildren(
        ...(s.joins || []).map(renderJoinBanner),
        ...(s.alerts || []).map((a) => h("div", { class: "callout warning", style: "margin-bottom:12px;" }, `⚠ ${a.text}`)),
        h("div", { class: "home-grid" },
          h("div", {},
            nowBlock,
            sceneStrip,
            h("div", { class: "section-head" },
              h("h2", {}, "Screens"),
              h("span", { class: "muted", style: "font-size:12px;" }, `${onlineCount} online`),
              h("button", { type: "button", class: "btn sm ghost", "data-focus-key": "home:manage", style: "margin-left:auto;", onclick: () => window.LOYRouter?.go("screens") }, "Manage all →"),
            ),
            h("div", { class: "screens-grid", style: "margin-bottom:24px;" }, ledTile, ...phoneTiles, addTile),
            h("div", { class: "section-head" },
              h("h2", {}, "Quick actions"),
              h("span", { class: "muted", style: "font-size:12px;" }, "LED panel only, until the next scene change")),
            quickActionsRow("home"),
          ),
          h("div", { class: "home-side" }, focusCard, upNextCard, activityCard),
        ),
      );
    });
  }

  function startPolling() {
    if (pollStopped) return;
    if (pollId) clearInterval(pollId);
    pollId = setInterval(() => {
      if (pollStopped || document.hidden || busyGuard()) return;
      const active = document.activeElement;
      if (active && ["INPUT", "TEXTAREA", "SELECT"].includes(active.tagName)) return;
      refresh();
    }, 2500);
  }

  document.addEventListener("visibilitychange", () => {
    if (!document.hidden && !pollStopped) refresh();
  });

  window.LOYDesk = {
    refresh,
    post,
    del,
    apiJson,
    preserveFocus,
    subscribe: (fn) => {
      listeners.add(fn);
      if (deskState) fn(deskState, ledState, deskAvailable);
      return () => listeners.delete(fn);
    },
    getState: () => ({ desk: deskState, led: ledState, available: deskAvailable }),
    setBusyGuard: (fn) => { busyGuard = fn; },
    formatLastSeen,
    miniGrid,
    openAddScreenSheet,
    renderJoinBanner,
    quickActionsRow,
  };

  listeners.add(renderHome);

  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", () => { refresh(); startPolling(); });
  } else {
    refresh();
    startPolling();
  }
})();
