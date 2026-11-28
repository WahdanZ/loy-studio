/**
 * Desk (Device tab): scenes for the whole desk, the focus timer, join requests from new displays,
 * the display list and the Control deck. Backend: app/desk_os.py, /api/desk/admin/* (Mac only).
 */
(() => {
  "use strict";

  function h(tag, attrs = {}, ...kids) {
    const el = document.createElement(tag);
    for (const [k, v] of Object.entries(attrs)) {
      if (k === "class") el.className = v;
      else if (k === "style") el.style.cssText = v;
      else if (k.startsWith("on")) el.addEventListener(k.slice(2), v);
      else if (v !== false && v != null) el.setAttribute(k, v === true ? "" : v);
    }
    for (const kid of kids.flat()) if (kid != null && kid !== false) el.append(kid instanceof Node ? kid : String(kid));
    return el;
  }

  async function call(path, method = "GET", body) {
    const res = await fetch(path, {
      method,
      headers: { "Content-Type": "application/json" },
      body: body === undefined ? undefined : JSON.stringify(body),
    });
    let data = {};
    try { data = await res.json(); } catch (_) { /* empty */ }
    if (!res.ok) throw new Error(data.error || `HTTP ${res.status}`);
    return data;
  }

  function say(msg) {
    const t = document.getElementById("toast");
    if (!t) return;
    t.textContent = msg;
    t.classList.remove("hidden");
    clearTimeout(t._t);
    t._t = setTimeout(() => t.classList.add("hidden"), 2600);
  }

  let state = null;
  let deckDraft = null; // unsaved deck edits
  let card = null;

  function install() {
    const device = document.getElementById("wsDevice");
    if (!device || document.getElementById("deskDisplaysCard")) return;
    card = h("div", { class: "card", id: "deskDisplaysCard", style: "margin-bottom:14px;" });
    device.prepend(card);
    refresh();
    // Join requests must show quickly; skip while the user types in the card.
    setInterval(() => { if (!dragging && !card.contains(document.activeElement)) refresh(); }, 2000);
  }

  async function refresh() {
    try {
      state = await call("/api/desk/admin/state");
    } catch (err) {
      card.replaceChildren(
        h("h2", {}, "Desk"),
        h("p", { class: "muted" }, /only available on the Mac/.test(err.message)
          ? "Manage the desk in LOY Studio on the Mac."
          : `The desk is unavailable: ${err.message}`),
      );
      return;
    }
    if (!deckDraft) deckDraft = state.deck.map((b) => ({ ...b }));
    render();
    announceJoins();
  }

  let announced = new Set();
  function announceJoins() {
    for (const j of state.joins) {
      if (announced.has(j.id)) continue;
      announced.add(j.id);
      say(`${j.name} wants to join the desk. Open Device to allow it.`);
    }
  }

  async function post(path, body, okMsg) {
    try {
      state = await call(path, "POST", body);
      render();
      if (okMsg) say(okMsg);
    } catch (e) { say(e.message); }
  }

  function render() {
    const s = state;
    const scene = s.scenes.find((x) => x.id === s.scene);
    card.replaceChildren(...[
      h("div", { class: "card-header" },
        h("h2", {}, "Desk"),
        h("span", { class: "muted", style: "font-size:12px;" }, scene ? `Now: ${scene.label}${s.auto ? ` (automatic: ${s.auto.reason})` : ""}` : "No scene")),
      h("p", { class: "muted", style: "font-size:12.5px;" },
        "One desk, many screens. A scene sets the LED panel and every display at once. Phones join with LOY Desk; any other screen opens the link below in a browser."),
      sceneRow(s),
      timerRow(s),
      ...s.joins.map(joinBlock),
      ...(s.alerts || []).map((a) => h("div", { style: "border:1px solid #f59e0b;border-radius:10px;padding:8px 12px;margin:6px 0;color:#f59e0b;font-size:13px;" }, `⚠ ${a.text}`)),
      displaysBlock(s),
      layoutBlock(s),
      rulesBlock(s),
      deckEditor(s),
      s.lastAction ? h("p", { class: "muted", style: "font-size:12px;" }, `Last button: ${s.lastAction}`) : null,
    ].filter(Boolean));
  }

  function sceneRow(s) {
    return h("div", { class: "inline", style: "flex-wrap:wrap;gap:6px;margin-bottom:8px;" },
      ...s.scenes.map((sc) => h("button", {
        class: `btn sm${s.scene === sc.id ? " primary" : ""}`,
        onclick: () => post("/api/desk/admin/scene", { scene: sc.id }, `${sc.label} on every display`),
      }, sc.label)),
      h("button", { class: "btn sm", onclick: () => post("/api/desk/admin/scene", { scene: null }, "Scene cleared") }, "Clear"));
  }

  function timerRow(s) {
    const t = s.timer;
    const running = t.phase !== "idle";
    const left = running ? Math.max(0, Math.round((t.endsAt - Date.now()) / 60000)) : 0;
    return h("div", { class: "inline", style: "gap:8px;margin-bottom:10px;" },
      h("span", { class: "muted", style: "font-size:12.5px;" },
        running ? `Focus timer: ${t.phase === "focus" ? "Focus" : "Break"}, ${left} min left` : `Focus timer: ${t.focusMin} min focus, ${t.breakMin} min break`),
      h("button", {
        class: "btn sm",
        onclick: () => post("/api/desk/admin/timer", { action: running ? "stop" : "start" }, running ? "Timer stopped" : "Focus started"),
      }, running ? "Stop" : "Start focus"));
  }

  function joinBlock(j) {
    return h("div", { style: "border:1px solid var(--accent, #3b82f6);border-radius:10px;padding:10px 12px;margin:8px 0;" },
      h("div", { class: "inline", style: "justify-content:space-between;gap:8px;flex-wrap:wrap;" },
        h("div", {},
          h("strong", {}, `${j.kind === "android" ? "📱" : "🖥️"} ${j.name} wants to join`),
          h("div", { class: "muted", style: "font-size:12px;" }, `From ${j.ip || "this network"}. Check the code on that screen: `, h("strong", {}, j.code))),
        h("div", { class: "inline", style: "gap:6px;" },
          h("button", { class: "btn sm primary", onclick: () => post(`/api/desk/admin/join/${encodeURIComponent(j.id)}`, { allow: true }, `${j.name} joined`) }, "Allow"),
          h("button", { class: "btn sm", onclick: () => post(`/api/desk/admin/join/${encodeURIComponent(j.id)}`, { allow: false }, "Request denied") }, "Deny"))));
  }

  // --- layout editor ----------------------------------------------------------------------
  let editDisplay = null; // display id
  let editScene = null;   // scene id
  let dragging = null;    // index of the card being dragged

  function layoutBlock(s) {
    if (!s.displayList.length) return null;
    const d = s.displayList.find((x) => x.id === editDisplay) || s.displayList[0];
    editDisplay = d.id;
    if (!editScene) editScene = s.scene || "coding";
    const items = d.layouts[editScene].map((x) => ({ ...x }));
    const custom = d.custom.includes(editScene);
    const labels = Object.fromEntries(s.catalog.map((c) => [c.id, c.label]));

    const save = async (next, msg) => {
      try {
        state = await call(`/api/desk/admin/displays/${encodeURIComponent(d.id)}/layout`, "POST", { scene: editScene, items: next });
        render();
        if (msg) say(msg);
      } catch (e) { say(e.message); }
    };
    const change = (fn) => { const next = items.map((x) => ({ ...x })); fn(next); save(next); };

    const displayPick = h("select", { onchange: (e) => { editDisplay = e.target.value; render(); } },
      ...s.displayList.map((x) => h("option", { value: x.id, selected: x.id === d.id }, `${x.kind === "android" ? "📱" : "🖥️"} ${x.name}`)));
    const scenePick = h("div", { class: "inline", style: "gap:4px;flex-wrap:wrap;" },
      ...s.scenes.map((sc) => h("button", {
        class: `btn sm${sc.id === editScene ? " primary" : ""}`,
        onclick: () => { editScene = sc.id; render(); },
      }, sc.label + (sc.id === s.scene ? " •" : ""))));

    // The preview uses the same packing as the screens: CSS grid, 4 columns, dense.
    const tiles = items.map((it, i) => {
      const tile = h("div", {
        draggable: "true",
        style: `grid-column:span ${it.w};grid-row:span ${it.h};background:#0f172a;border:1px solid #1e293b;border-radius:10px;padding:6px 8px;color:#cbd5e1;display:flex;flex-direction:column;justify-content:space-between;min-width:0;cursor:grab;`,
        ondragstart: (e) => { dragging = i; e.dataTransfer.effectAllowed = "move"; e.dataTransfer.setData("text/plain", String(i)); },
        ondragend: () => { dragging = null; },
        ondragover: (e) => { e.preventDefault(); },
        ondrop: (e) => {
          e.preventDefault();
          const from = dragging;
          dragging = null;
          if (from == null || from === i) return;
          change((next) => { const [m] = next.splice(from, 1); next.splice(i, 0, m); });
        },
      },
        h("div", { style: "font-size:12.5px;font-weight:600;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;" }, labels[it.card] || it.card),
        h("div", { class: "inline", style: "gap:2px;flex-wrap:wrap;font-size:11px;" },
          tbtn("◀", "Earlier", i === 0, () => change((n) => { [n[i - 1], n[i]] = [n[i], n[i - 1]]; })),
          tbtn("▶", "Later", i === items.length - 1, () => change((n) => { [n[i + 1], n[i]] = [n[i], n[i + 1]]; })),
          tbtn("↔−", "Narrower", it.w <= 1, () => change((n) => { n[i].w -= 1; })),
          tbtn("↔+", "Wider", it.w >= 4, () => change((n) => { n[i].w += 1; })),
          tbtn("↕−", "Shorter", it.h <= 1, () => change((n) => { n[i].h -= 1; })),
          tbtn("↕+", "Taller", it.h >= 3, () => change((n) => { n[i].h += 1; })),
          tbtn("✕", "Remove", false, () => change((n) => { n.splice(i, 1); })),
          h("span", { style: "color:#64748b;margin-left:auto;" }, `${it.w}×${it.h}`)));
      return tile;
    });
    const preview = h("div", { style: "display:grid;grid-template-columns:repeat(4,minmax(0,1fr));grid-auto-rows:64px;grid-auto-flow:dense;gap:6px;background:#000;border-radius:14px;padding:8px;min-height:80px;" },
      ...(tiles.length ? tiles : [h("div", { style: "grid-column:span 4;color:#64748b;font-size:13px;padding:8px;" }, "Empty. Add cards below.")]));

    const used = new Set(items.map((x) => x.card));
    const palette = s.catalog.filter((c) => c.kinds.includes(d.kind) && !used.has(c.id)).map((c) =>
      h("button", { class: "btn sm", onclick: () => change((n) => { n.push({ card: c.id, w: c.w, h: c.h }); }) }, `+ ${c.label}`));

    return h("div", { style: "border-top:1px solid var(--border);padding-top:10px;" },
      h("h3", {}, "Layouts"),
      h("p", { class: "muted", style: "font-size:12px;" },
        "What each screen shows in each scene. Drag cards to reorder, use the arrows to resize. Changes show on the screen right away."),
      h("div", { class: "inline", style: "gap:8px;flex-wrap:wrap;margin-bottom:6px;" }, displayPick,
        h("span", { class: "muted", style: "font-size:12px;" }, custom ? "Your layout" : "Built-in layout"),
        custom ? h("button", { class: "btn sm", onclick: () => save(null, "Back to the built-in layout") }, "Reset") : null,
        h("button", {
          class: "btn sm",
          onclick: async () => {
            if (!confirm(`Use this layout in every scene on ${d.name}?`)) return;
            for (const sc of s.scenes) {
              try { state = await call(`/api/desk/admin/displays/${encodeURIComponent(d.id)}/layout`, "POST", { scene: sc.id, items }); } catch (e) { say(e.message); return; }
            }
            render();
            say("Used in every scene");
          },
        }, "Use in every scene")),
      scenePick,
      h("div", { style: "margin-top:8px;" }, preview),
      palette.length ? h("div", { class: "inline", style: "gap:6px;flex-wrap:wrap;margin-top:8px;" }, ...palette) : null);
  }

  function tbtn(text, title, disabled, onclick) {
    return h("button", { class: "btn sm", title, "aria-label": title, disabled, style: "padding:1px 5px;min-width:0;font-size:11px;", onclick }, text);
  }

  function rulesBlock(s) {
    const r = s.rules;
    const save = (patch, msg) => post("/api/desk/admin/rules", patch, msg);
    const row = (rule) => h("label", { style: "display:flex;gap:10px;align-items:flex-start;padding:6px 0;border-top:1px solid var(--border);cursor:pointer;" },
      h("input", { type: "checkbox", checked: !!r.rules[rule.id], disabled: !r.enabled,
        onchange: (e) => save({ rules: { [rule.id]: e.target.checked } }) }),
      h("span", {},
        h("span", {}, rule.label, s.ruleNow === rule.id ? h("span", { style: "color:#22c55e;margin-left:6px;font-size:12px;" }, "● active") : null),
        h("span", { class: "muted", style: "display:block;font-size:12px;" }, rule.detail)));
    const from = h("input", { type: "text", value: r.nightFrom, maxlength: "5", style: "width:64px;" });
    const to = h("input", { type: "text", value: r.nightTo, maxlength: "5", style: "width:64px;" });
    const idle = h("input", { type: "number", min: "2", max: "120", value: r.idleMinutes, style: "width:64px;" });
    const cal = s.calendarAccess;
    return h("div", { style: "border-top:1px solid var(--border);padding-top:10px;" },
      h("div", { class: "inline", style: "justify-content:space-between;" },
        h("h3", {}, "Rules"),
        h("label", { class: "inline", style: "gap:6px;cursor:pointer;" },
          h("input", { type: "checkbox", checked: r.enabled, onchange: (e) => save({ enabled: e.target.checked }, e.target.checked ? "Rules on" : "Rules off") }),
          "Run rules")),
      h("p", { class: "muted", style: "font-size:12px;" },
        "Rules switch the scene by themselves and switch back when the reason ends. A scene you pick by hand stays until the next rule starts. The focus timer wins over Away, Night and Coding."),
      ...s.ruleList.map(row),
      h("div", { class: "inline", style: "gap:16px;flex-wrap:wrap;padding:6px 0;border-top:1px solid var(--border);" },
        h("label", { class: "inline", style: "gap:6px;cursor:pointer;" },
          h("input", { type: "checkbox", checked: r.alertLed, disabled: !r.enabled, onchange: (e) => save({ alertLed: e.target.checked }) }),
          "LED panel flashes new alerts"),
        h("label", { class: "inline", style: "gap:6px;cursor:pointer;" },
          h("input", { type: "checkbox", checked: r.alertBuzz, disabled: !r.enabled, onchange: (e) => save({ alertBuzz: e.target.checked }) }),
          "Phones buzz on new alerts")),
      h("p", { class: "muted", style: "font-size:12px;" }, "Alerts go only to displays with Alerts ticked (phones by default). Closing an alert on one screen closes it everywhere."),
      h("div", { class: "inline", style: "gap:8px;flex-wrap:wrap;padding-top:8px;border-top:1px solid var(--border);" },
        h("span", { class: "muted", style: "font-size:12.5px;" }, "Night from"), from, h("span", { class: "muted", style: "font-size:12.5px;" }, "to"), to,
        h("span", { class: "muted", style: "font-size:12.5px;margin-left:8px;" }, "Away after"), idle, h("span", { class: "muted", style: "font-size:12.5px;" }, "min"),
        h("button", { class: "btn sm", onclick: () => save({ nightFrom: from.value.trim(), nightTo: to.value.trim(), idleMinutes: Number(idle.value) }, "Saved") }, "Save")),
      cal && cal !== "n/a" ? h("p", { class: "muted", style: "font-size:12px;" },
        cal === "authorized" ? "Mac calendar: allowed." :
          `Mac calendar: ${({ not_determined: "not asked yet", denied: "not allowed", restricted: "blocked", write_only: "write only" })[cal] || "not available"}. Allow LOY Studio in System Settings › Privacy › Calendars, or set an ICS link under Auto Routines, so meetings start the Meeting scene. Phone calendars work either way.`) : null);
  }

  function displaysBlock(s) {
    const rows = s.displayList.map((d) => h("div", { class: "inline", style: "justify-content:space-between;padding:6px 0;border-top:1px solid var(--border);" },
      h("div", {},
        h("span", { style: `display:inline-block;width:8px;height:8px;border-radius:50%;margin-right:6px;background:${d.online ? "#22c55e" : "#64748b"}` }),
        `${d.kind === "android" ? "📱" : "🖥️"} ${d.name}`,
        h("span", { class: "muted", style: "font-size:12px;margin-left:6px;" }, d.online ? "Connected" : "Offline")),
      h("label", { class: "inline muted", style: "gap:4px;font-size:12px;margin-left:auto;margin-right:8px;cursor:pointer;" },
        h("input", { type: "checkbox", checked: d.alerts,
          onchange: (e) => post(`/api/desk/admin/displays/${encodeURIComponent(d.id)}/alerts`, { on: e.target.checked }, e.target.checked ? `${d.name} gets alerts` : `${d.name} gets no alerts`) }),
        "Alerts"),
      h("label", { class: "inline muted", style: "gap:4px;font-size:12px;margin-right:8px;cursor:pointer;" },
        h("input", { type: "checkbox", checked: d.role === "remote",
          onchange: (e) => {
            const on = e.target.checked;
            if (on && !confirm(`${d.name} can then change scenes, layouts and rules, and allow new screens.`)) {
              e.target.checked = false;
              return;
            }
            post(`/api/desk/admin/displays/${encodeURIComponent(d.id)}/role`, { role: on ? "remote" : "display" }, on ? `${d.name} is now a remote` : `${d.name} is now a display`);
          } }),
        "Remote"),
      h("button", {
        class: "btn sm danger",
        onclick: async () => {
          if (!confirm(`Remove ${d.name} from the desk? It can join again later.`)) return;
          try { state = await call(`/api/desk/admin/displays/${encodeURIComponent(d.id)}`, "DELETE"); render(); } catch (e) { say(e.message); }
        },
      }, "Remove")));
    const link = h("code", { style: "user-select:all;" }, s.lanUrl);
    return h("div", { style: "border-top:1px solid var(--border);padding-top:10px;" },
      h("h3", {}, "Displays"),
      h("div", { style: "padding:6px 0;" }, "💡 LED panel ", h("span", { class: "muted", style: "font-size:12px;" }, "follows the scene over Bluetooth")),
      ...rows,
      h("p", { class: "muted", style: "font-size:12px;margin-top:8px;" },
        "Add a screen: open ", link, " in its browser. A phone with LOY Desk finds this Mac by itself (Settings › LOY Studio on the Mac). Then allow it here."));
  }

  function deckEditor(s) {
    const rows = deckDraft.map((b, i) => {
      const set = (k) => (e) => { deckDraft[i][k] = e.target.value; };
      const kind = h("select", { onchange: (e) => { set("kind")(e); render(); } },
        ...Object.entries(s.deckKinds).map(([k, label]) => h("option", { value: k, selected: b.kind === k }, label)));
      const needsValue = ["app", "url", "shortcut", "media"].includes(b.kind);
      const value = b.kind === "media"
        ? h("select", { onchange: set("value") }, ...["playpause", "next", "previous"].map((v) => h("option", { value: v, selected: b.value === v }, v)))
        : h("input", { type: "text", value: b.value || "", placeholder: { app: "App name", url: "https://…", shortcut: "Shortcut name" }[b.kind] || "", oninput: set("value"), style: "flex:1;min-width:120px;" });
      return h("div", { class: "inline", style: "gap:6px;flex-wrap:wrap;margin-bottom:6px;" },
        h("input", { type: "text", value: b.emoji || "", maxlength: "4", style: "width:44px;", oninput: set("emoji") }),
        h("input", { type: "text", value: b.label || "", maxlength: "24", placeholder: "Label", style: "width:120px;", oninput: set("label") }),
        kind, needsValue ? value : null,
        h("button", { class: "btn sm", title: "Remove", onclick: () => { deckDraft.splice(i, 1); render(); } }, "✕"));
    });
    return h("div", { style: "border-top:1px solid var(--border);padding-top:10px;" },
      h("h3", {}, "Control deck"),
      h("p", { class: "muted", style: "font-size:12px;" }, "Buttons on the displays. They run here on the Mac; a display only says which button was tapped."),
      ...rows,
      h("div", { class: "inline", style: "gap:6px;" },
        h("button", { class: "btn sm", onclick: () => { deckDraft.push({ emoji: "", label: "", kind: "app", value: "" }); render(); } }, "+ Button"),
        h("button", {
          class: "btn sm primary",
          onclick: async () => {
            try { state = await call("/api/desk/admin/deck", "POST", { deck: deckDraft }); deckDraft = state.deck.map((b) => ({ ...b })); render(); say("Deck saved"); }
            catch (e) { say(e.message); }
          },
        }, "Save deck")));
  }

  if (document.readyState === "loading") document.addEventListener("DOMContentLoaded", install);
  else install();
})();
