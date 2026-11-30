/* LOY Studio redesign prototype. Vanilla JS, no build, no network, no hardware.
   Demonstrates: navigation (Option B IA), screen selection, scene switching with explicit
   "until", per-screen overrides, live preview states, Layout Builder with draft/undo/save,
   unified Automations with priority + activity ("why"), capability-aware controls,
   empty / disconnected / host-unavailable states, responsive layouts. */
(() => {
  "use strict";
  const A = window.LOY_ASSETS || {};
  const D = window.LOY_DATA;
  const clone = (x) => JSON.parse(JSON.stringify(x));

  // ---------------------------------------------------------------- helpers
  function h(tag, attrs, ...kids) {
    const el = document.createElement(tag);
    for (const [k, v] of Object.entries(attrs || {})) {
      if (v == null || v === false) continue;
      if (k === "class") el.className = v;
      else if (k === "style") el.style.cssText = v;
      else if (k === "html") el.innerHTML = v;
      else if (k.startsWith("on")) el.addEventListener(k.slice(2), v);
      else el.setAttribute(k, v === true ? "" : v);
    }
    for (const kid of kids.flat(Infinity)) if (kid != null && kid !== false) el.append(kid instanceof Node ? kid : String(kid));
    return el;
  }
  const icon = (id, cls = "") => {
    const s = document.createElementNS("http://www.w3.org/2000/svg", "svg");
    s.setAttribute("class", `ico ${cls}`); s.setAttribute("aria-hidden", "true");
    const u = document.createElementNS("http://www.w3.org/2000/svg", "use"); u.setAttribute("href", `#${id}`); s.append(u);
    return s;
  };
  const sceneOf = (id) => D.scenes.find((s) => s.id === id);
  const catLabel = (id) => (D.catalog.find((c) => c.id === id) || {}).label || id;
  const now = () => { const d = new Date(); return `${String(d.getHours()).padStart(2, "0")}:${String(d.getMinutes()).padStart(2, "0")}`; };
  const assetName = (key) => {
    for (const [k, n] of [...D.library.clocks, ...D.library.animations]) if (k === key) return n;
    return key;
  };
  const kindIcon = { led: "i-led", android: "i-phone", browser: "i-globe", menubar: "i-menubar" };
  const kindName = { led: "LED panel", android: "Phone · LOY Desk", browser: "Browser display", menubar: "Menu bar" };

  // ---------------------------------------------------------------- state
  const S = {
    route: "home", screenId: null, autoTab: "rules", libTab: "animations", libSel: null, ruleSel: null, sceneSel: null,
    scene: "coding",
    source: { type: "rule", rule: "coding", text: "A coding app is in front (Xcode)" },
    prevAuto: null,
    ledOverride: null,
    timer: { running: false, endsAt: 0, total: 25 * 60 },
    paused: null,
    screens: clone(D.screens),
    layouts: {},
    rules: clone(D.rules),
    activity: clone(D.activity),
    joins: [],
    proto: "normal",
    builder: null,
    studio: { tool: "pencil", color: "#3b82f6", mode: "draw", grid: true },
  };
  for (const s of S.screens) if (s.kind === "android" || s.kind === "browser") {
    S.layouts[s.id] = {};
    for (const sc of D.scenes) S.layouts[s.id][sc.id] = clone(D.defaultLayouts[sc.id]).filter((it) => D.catalog.find((c) => c.id === it.card).kinds.includes(s.kind));
  }
  // Pixel 4a has a customised Coding layout
  S.layouts.pixel.coding = [{ card: "clock", w: 2, h: 2 }, { card: "mac_sessions", w: 2, h: 2 }, { card: "led", w: 1, h: 1 }, { card: "mode", w: 3, h: 1 }, { card: "mac_music", w: 2, h: 1 }, { card: "mac_stats", w: 2, h: 1 }, { card: "controls", w: 4, h: 1 }];

  const visibleScreens = () => S.proto === "firstrun" ? S.screens.filter((s) => s.kind === "menubar") : S.screens;
  const screenStatus = (s) => {
    if (S.proto === "hostdown" && s.kind !== "menubar") return "unknown";
    if (s.kind === "led" && (S.proto === "leddown")) return "disconnected";
    return s.status;
  };

  // ---------------------------------------------------------------- actions
  function log(what, why, scene = null) { S.activity.unshift({ t: now(), what, why, scene }); }
  function toast(msg, action) {
    const box = document.getElementById("toasts");
    const t = h("div", { class: "toast", role: "status" }, h("span", {}, msg),
      action ? h("button", { class: "btn sm", onclick: () => { action.fn(); t.remove(); } }, action.label) : null);
    while (box.children.length >= 2) box.firstChild.remove();
    box.append(t);
    setTimeout(() => t.remove(), 4500);
  }
  function applyScene(id, until = "next", by = "you") {
    const prev = { scene: S.scene, source: clone(S.source), ledOverride: S.ledOverride };
    if (S.source.type === "rule") S.prevAuto = clone(S.source);
    S.scene = id;
    const untilText = { next: "the next automatic change", hour: "1 hour", tomorrow: "tomorrow morning", keep: "you change it" }[until];
    S.source = { type: "manual", until, text: `Set by ${by} · until ${untilText}` };
    S.ledOverride = null;
    log(sceneOf(id).label, `By ${by} · all screens · until ${untilText}`, id);
    toast(`${sceneOf(id).label} on every screen`, { label: "Undo", fn: () => { Object.assign(S, prev); render(); } });
    render();
  }
  function resumeAuto() {
    const src = S.prevAuto || { type: "rule", rule: "coding", text: "A coding app is in front (Xcode)" };
    const r = S.rules.find((x) => x.id === src.rule);
    S.scene = r && r.action.scene ? r.action.scene : "coding";
    S.source = src; S.prevAuto = null; S.ledOverride = null;
    log(sceneOf(S.scene).label, `Automatic again · ${src.text}`, S.scene);
    toast("Automations back in control");
    render();
  }
  function showOnLed(key) {
    const prev = S.ledOverride;
    S.ledOverride = { key, label: assetName(key) };
    log(`LED: ${assetName(key)}`, "By you · Desk Panel only · until the scene changes");
    toast(`${assetName(key)} on Desk Panel until the scene changes`, { label: "Undo", fn: () => { S.ledOverride = prev; render(); } });
    render();
  }
  function startTimer() {
    S.timer = { running: true, endsAt: Date.now() + S.timer.total * 1000, total: S.timer.total };
    S.prevTimerScene = S.scene;
    S.scene = "focus"; S.source = { type: "timer", text: "Focus timer · 25 min" };
    log("Focus", "Focus timer started by you · 25 min, then a 5 min break", "focus");
    toast("Focus for 25 minutes on every screen");
    render();
  }
  function stopTimer() {
    S.timer.running = false;
    S.scene = S.prevTimerScene || "coding";
    S.source = { type: "rule", rule: "coding", text: "A coding app is in front (Xcode)" };
    log("Focus stopped", "By you", null);
    render();
  }
  function go(route, extra = {}) {
    if (S.builder && S.builder.dirty && route !== "builder") {
      return confirmDialog({
        title: "Discard layout changes?", body: `Your changes to ${S.builder.screenName} (${sceneOf(S.builder.scene).label}) haven't been saved.`,
        confirm: "Discard", danger: true, onConfirm: () => { S.builder = null; go(route, extra); },
      });
    }
    if (route !== "builder") S.builder = null;
    Object.assign(S, { route }, extra);
    closeInspector();
    render();
    document.getElementById("view").focus({ preventScroll: true });
  }

  // ---------------------------------------------------------------- overlays
  const overlay = () => document.getElementById("overlay");
  function closeOverlay() { overlay().replaceChildren(); }
  function menu(anchor, items) {
    closeOverlay();
    const r = anchor.getBoundingClientRect();
    const m = h("div", { class: "menu", role: "menu" }, ...items.map((it) => it === "-" ? h("hr") :
      it.label && !it.fn ? h("div", { class: "menu-label" }, it.label) :
        h("button", { role: "menuitem", onclick: () => { closeOverlay(); it.fn(); } }, it.icon ? icon(it.icon, "sm") : null, it.text, it.check ? h("span", { style: "margin-left:auto" }, icon("i-check", "sm")) : null)));
    const back = h("div", { style: "position:fixed;inset:0;z-index:39", onclick: closeOverlay });
    overlay().append(back, m);
    const w = 240;
    m.style.left = `${Math.max(8, Math.min(window.innerWidth - w - 8, r.left))}px`;
    m.style.top = `${Math.min(window.innerHeight - m.offsetHeight - 8, r.bottom + 4)}px`;
    m.querySelector("button")?.focus();
  }
  function confirmDialog({ title, body, confirm, danger, onConfirm, extra }) {
    closeOverlay();
    const d = h("div", { class: "dialog-back", onclick: (e) => { if (e.target === d) closeOverlay(); } },
      h("div", { class: "dialog", role: "alertdialog", "aria-modal": "true", "aria-labelledby": "dlgT" },
        h("h2", { id: "dlgT" }, title), h("p", { class: "muted", style: "margin:0" }, body), extra || null,
        h("div", { class: "actions" },
          h("button", { class: "btn", onclick: closeOverlay }, "Cancel"),
          h("button", { class: `btn ${danger ? "danger-fill" : "primary"}`, onclick: () => { closeOverlay(); onConfirm(); } }, confirm))));
    overlay().append(d);
    d.querySelector(".actions .btn:last-child").focus();
  }
  function sheet(title, content) {
    closeOverlay();
    const d = h("div", { class: "dialog-back", onclick: (e) => { if (e.target === d) closeOverlay(); } },
      h("div", { class: "dialog sheet", role: "dialog", "aria-modal": "true", "aria-label": title },
        h("div", { class: "row" }, h("h2", { style: "margin:0" }, title), h("span", { class: "spacer" }), h("button", { class: "btn ghost icon", "aria-label": "Close", onclick: closeOverlay }, icon("i-x"))),
        content));
    overlay().append(d);
  }
  function openInspector(content) {
    document.getElementById("inspector").replaceChildren(content);
    document.getElementById("app").classList.add("has-inspector");
  }
  function closeInspector() {
    document.getElementById("inspector").replaceChildren();
    document.getElementById("app").classList.remove("has-inspector");
  }

  // ---------------------------------------------------------------- previews
  function ledImgKey() {
    if (S.ledOverride) return S.ledOverride.key;
    const sc = sceneOf(S.scene);
    return sc.led;
  }
  function ledPreview(screen, cls = "") {
    const st = screenStatus(screen);
    const key = ledImgKey();
    const off = !screen.power || !key;
    const state = st === "disconnected" || st === "unknown" ? "disconnected" : off ? "off" : screen.brightness < 5 ? "dim" : "";
    return h("div", { class: `led ${state} ${cls}`, role: "img", "aria-label": `${screen.name}: ${state === "disconnected" ? "not connected" : off ? "off" : assetName(key)}` },
      key ? h("img", { src: A[key] || "", alt: "" }) : null, h("div", { class: "led-grid" }));
  }
  function phonePreview(screen, sceneId = S.scene, extraCls = "") {
    const items = (S.layouts[screen.id] || {})[sceneId] || [];
    const sc = sceneOf(sceneId);
    const st = screenStatus(screen);
    return h("div", { class: `phone-frame ${screen.kind === "browser" ? "landscape" : ""} ${st !== "online" ? "screen-off" : ""} ${extraCls}`, "aria-hidden": "true" },
      h("div", { class: "mini-grid", style: screen.kind === "browser" ? "grid-template-rows:repeat(3,1fr)" : "grid-template-rows:repeat(6,1fr)" },
        ...items.map((it) => h("div", {
          class: `mini-tile ${it.card === "mode" ? "scene" : ""}`,
          style: `grid-column:span ${it.w};grid-row:span ${it.h};${it.card === "mode" ? `background:${sc.hex}55;` : ""}${it.card === "led" && ledImgKey() ? `background:#000 url(${A[ledImgKey()]}) center/cover;image-rendering:pixelated;` : ""}`,
        }, it.card === "mode" ? sc.label : it.card === "led" ? "" : catLabel(it.card)))));
  }
  function menubarPreview() {
    return h("div", { class: "phone-frame landscape", "aria-hidden": "true", style: "aspect-ratio:auto;height:auto;padding:8px;font-size:10px;line-height:15px;color:#c8cfdc;gap:0" },
      ...D.scenes.slice(0, 4).map((sc) => h("div", { class: "row", style: "gap:6px" }, h("span", { style: `width:10px` }, sc.id === S.scene ? "✓" : ""), sc.label)),
      h("div", { style: "border-top:1px solid #222a38;margin:3px 0" }), h("div", {}, S.timer.running ? "Stop focus" : "Start focus · 25 min"));
  }
  function screenPreview(screen, sceneId) {
    if (screen.kind === "led") return ledPreview(screen);
    if (screen.kind === "menubar") return menubarPreview();
    return phonePreview(screen, sceneId);
  }
  function statusBadge(screen) {
    const st = screenStatus(screen);
    if (st === "online") return h("span", { class: "badge online" }, h("span", { class: "dot online" }), screen.kind === "menubar" ? "Running" : "Online");
    if (st === "disconnected") return h("span", { class: "badge danger" }, h("span", { class: "dot danger" }), "Not connected");
    if (st === "unknown") return h("span", { class: "badge offline" }, h("span", { class: "dot" }), "Unknown");
    return h("span", { class: "badge offline" }, h("span", { class: "dot" }), `Offline · last seen ${screen.lastSeen}`);
  }
  function screenSubtitle(screen) {
    if (screen.kind === "led") {
      const st = screenStatus(screen);
      if (st !== "online") return "Not connected";
      if (!screen.power) return "Screen off";
      if (S.ledOverride) return `${S.ledOverride.label} · override`;
      return ledImgKey() ? `${sceneOf(S.scene).ledLabel} · from scene` : "Off for Night";
    }
    if (screen.kind === "menubar") return "Scenes, focus, joins";
    const custom = (screen.custom || []).includes(S.scene);
    return `${sceneOf(S.scene).label} layout · ${custom ? "custom" : "default"}`;
  }

  // ---------------------------------------------------------------- shell
  const NAV = [
    { group: "Desk", items: [["home", "Home", "i-home"], ["screens", "Screens", "i-screens"], ["automations", "Automations", "i-auto"]] },
    { group: "Content", items: [["library", "Library", "i-library"], ["studio", "Studio", "i-studio"]] },
  ];
  function navCount(route) { return route === "screens" && S.joins.length ? S.joins.length : 0; }
  function renderNav() {
    const nav = document.getElementById("nav");
    const isCur = (r) => (S.route === r || (r === "screens" && S.route === "builder"));
    nav.replaceChildren(
      ...NAV.map((g) => h("div", { class: "nav-group" }, h("div", { class: "nav-label" }, g.group),
        ...g.items.map(([r, label, ic]) => h("button", { class: "nav-item", "aria-current": isCur(r) ? "page" : null, title: label, onclick: () => go(r) },
          icon(ic), h("span", {}, label), navCount(r) ? h("span", { class: "count", "aria-label": `${navCount(r)} waiting` }, navCount(r)) : null)))),
      h("div", { class: "nav-group" }, h("button", { class: "nav-item", "aria-current": S.route === "settings" ? "page" : null, title: "Settings", onclick: () => go("settings") }, icon("i-settings"), h("span", {}, "Settings"))));
    const tb = document.getElementById("tabbar");
    const tabs = [["home", "Home", "i-home"], ["screens", "Screens", "i-screens"], ["automations", "Auto", "i-auto"], ["library", "Library", "i-library"], ["settings", "Settings", "i-settings"]];
    tb.replaceChildren(...tabs.map(([r, l, ic]) => h("button", { "aria-current": isCur(r) || (r === "library" && S.route === "studio") ? "page" : null, onclick: () => go(r) },
      icon(ic, "lg"), l, navCount(r) ? h("span", { class: "count" }, navCount(r)) : null)));
    const hs = document.getElementById("hostStatus");
    const down = S.proto === "hostdown";
    hs.replaceChildren(h("span", { class: `dot ${down ? "danger" : "online"}` }),
      h("div", { class: "txt" }, h("b", {}, down ? "Mac host unreachable" : "This Mac is the host"), down ? "Retrying in 5 s" : `${visibleScreens().filter((s) => screenStatus(s) === "online").length} of ${visibleScreens().length} screens online`));
  }
  function renderToolbar(title, actions = [], crumb) {
    document.getElementById("toolbar").replaceChildren(...[
      crumb ? h("button", { class: "btn ghost icon", "aria-label": `Back to ${crumb.label}`, onclick: crumb.fn }, icon("i-back")) : null,
      crumb ? h("span", { class: "crumb desk-only" }, crumb.label, " /") : null,
      h("h1", {}, title),
      h("div", { class: "toolbar-actions" }, ...actions,
        h("button", { class: "btn ghost desk-only", onclick: openPalette, "aria-label": "Search and commands" }, icon("i-search", "sm"), h("span", { class: "kbd" }, "⌘K")))].filter(Boolean));
  }

  // ---------------------------------------------------------------- HOME
  function viewHome(v) {
    renderToolbar("Home");
    if (S.proto === "firstrun") return firstRun(v);
    const sc = sceneOf(S.scene);
    const wrap = h("div", { class: "home" });
    const main = h("div", {});
    for (const j of S.joins) main.append(joinCallout(j));
    if (S.proto === "leddown") main.append(h("div", { class: "callout danger", style: "margin-bottom:20px" }, icon("i-alert"),
      h("div", { style: "flex:1" }, h("b", {}, "Desk Panel isn't connected"), h("div", { class: "small muted" }, "Lost Bluetooth at 14:41. Scenes still change your other screens.")),
      h("button", { class: "btn sm", onclick: () => go("screens", { screenId: "led" }) }, "Troubleshoot"), h("button", { class: "btn sm primary", onclick: () => { S.proto = "normal"; document.getElementById("protoState").value = "normal"; toast("Desk Panel reconnected"); render(); } }, "Reconnect")));

    const src = S.source;
    const why = h("div", { class: "now-why" },
      src.type === "rule" ? [h("span", { class: "badge accent" }, icon("i-auto", "sm"), "Automatic"), h("span", {}, src.text),
        h("button", { class: "btn ghost sm", onclick: () => { go("automations", { autoTab: "rules" }); } }, "Why?")] :
        src.type === "timer" ? [h("span", { class: "badge accent" }, icon("i-timer", "sm"), "Focus timer"), h("span", { id: "nowTimer" }, timerText()), h("button", { class: "btn sm", onclick: stopTimer }, "Stop")] :
          [h("span", { class: "badge warning" }, "Manual"), h("span", {}, src.text), h("button", { class: "btn sm", onclick: resumeAuto }, "Resume automatic")],
      S.paused ? h("span", { class: "badge warning" }, icon("i-pause", "sm"), "Automations paused") : null);
    main.append(h("div", { class: "now" }, h("div", { class: "now-stripe", style: `background:${sc.hex}` }),
      h("div", {}, h("div", { class: "now-label" }, "Your desk is in"), h("div", { class: "now-scene" }, sc.label), why)));

    main.append(h("div", { class: "scene-strip", role: "group", "aria-label": "Scenes" },
      ...D.scenes.map((s) => {
        const b = h("div", { class: "scene-btn", role: "button", tabindex: "0", "aria-pressed": String(s.id === S.scene), style: `--sc:${s.hex}`,
          onclick: (e) => { if (!e.target.closest(".more")) applyScene(s.id); },
          onkeydown: (e) => { if ((e.key === "Enter" || e.key === " ") && e.target === b) { e.preventDefault(); applyScene(s.id); } } },
          h("span", { class: "sdot", style: `background:${s.hex}` }), h("span", { class: "sname" }, s.label),
          h("span", { class: "smeta" }, s.id === "night" ? "Panel off" : s.ledLabel),
          h("button", { class: "more", "aria-label": `${s.label} options`, onclick: (e) => sceneMenu(e.currentTarget, s) }, icon("i-chevd", "sm")));
        return b;
      })));

    main.append(h("div", { class: "section" },
      h("div", { class: "section-head" }, h("h2", {}, "Screens"), h("span", { class: "faint small" }, `${visibleScreens().filter((s) => screenStatus(s) === "online").length} online`),
        h("span", { class: "action row", style: "gap:4px" }, h("button", { class: "btn ghost sm", onclick: addScreenSheet }, icon("i-plus", "sm"), "Add screen"), h("button", { class: "btn ghost sm", onclick: () => go("screens") }, "Manage", icon("i-chev", "sm")))),
      h("div", { class: "screens-grid" }, ...visibleScreens().map(screenTile),
        visibleScreens().length < 3 ? h("button", { class: "screen-tile add", onclick: addScreenSheet }, icon("i-plus", "lg"), h("span", {}, "Add screen")) : null)));

    main.append(h("div", { class: "section" },
      h("div", { class: "section-head" }, h("h2", {}, "Pinned"), h("span", { class: "faint small" }, "Tap to show on Desk Panel"),
        h("button", { class: "btn ghost sm action", onclick: () => go("library") }, "Library", icon("i-chev", "sm"))),
      h("div", { class: "pins" }, ...D.library.pinned.map((k) => h("button", { class: "pin", onclick: () => showOnLed(k), title: `Show ${assetName(k)} on Desk Panel` },
        h("div", { class: "led" }, h("img", { src: A[k], alt: "" })), assetName(k))))));

    const side = h("div", { class: "home-side" },
      h("div", { class: "side-card panel panel-pad" }, h("h3", {}, "Focus"),
        h("div", { class: "row" }, h("div", { class: "timer-big", id: "sideTimer" }, S.timer.running ? timerText(true) : "25:00"), h("span", { class: "spacer" }),
          S.timer.running ? h("button", { class: "btn", onclick: stopTimer }, icon("i-stop", "sm"), "Stop") : h("button", { class: "btn primary", onclick: startTimer }, icon("i-play", "sm"), "Start")),
        h("div", { class: "small faint", style: "margin-top:6px" }, "Every screen shows Focus, then a 5 min break.")),
      h("div", { class: "side-card panel panel-pad" }, h("h3", {}, "Up next"),
        h("div", { class: "row", style: "align-items:flex-start" }, icon("i-cal"), h("div", {}, h("div", {}, h("b", {}, "15:00"), " Sprint planning"),
          h("div", { class: "small muted" }, "Meeting starts automatically, then back to Coding")))),
      h("div", { class: "side-card panel panel-pad" }, h("h3", {}, "Activity"),
        h("ul", { class: "list activity" }, ...S.activity.slice(0, 5).map((a) => h("li", {}, h("time", {}, a.t), h("div", {}, h("div", {}, a.what), h("div", { class: "why" }, a.why))))),
        h("button", { class: "btn ghost sm", style: "margin-top:6px", onclick: () => go("automations", { autoTab: "activity" }) }, "All activity")));
    wrap.append(main, side);
    v.append(wrap);
  }
  function timerText(short) {
    const left = Math.max(0, Math.round((S.timer.endsAt - Date.now()) / 1000));
    const t = `${String(Math.floor(left / 60)).padStart(2, "0")}:${String(left % 60).padStart(2, "0")}`;
    return short ? t : `${t} left`;
  }
  function sceneMenu(anchor, s) {
    menu(anchor, [
      { label: `Switch to ${s.label}` },
      { text: "Until the next automatic change", fn: () => applyScene(s.id, "next") },
      { text: "For 1 hour", fn: () => applyScene(s.id, "hour") },
      { text: "Until tomorrow morning", fn: () => applyScene(s.id, "tomorrow") },
      { text: "Until I change it", fn: () => applyScene(s.id, "keep") }, "-",
      { text: "Edit scene…", icon: "i-pencil", fn: () => go("automations", { autoTab: "scenes", sceneSel: s.id }) },
    ]);
  }
  function screenTile(s) {
    const st = screenStatus(s);
    const tile = h("div", { class: "screen-tile", role: "button", tabindex: "0", "aria-label": `${s.name}, ${st}`, onclick: (e) => { if (!e.target.closest("button,.switch")) go("screens", { screenId: s.id }); },
      onkeydown: (e) => { if (e.key === "Enter" && e.target === tile) go("screens", { screenId: s.id }); } },
      h("div", { class: "preview" }, screenPreview(s)),
      h("div", {}, h("div", { class: "row" }, h("span", { class: `dot ${st === "online" ? "online" : st === "disconnected" ? "danger" : ""}` }), h("span", { class: "name" }, s.name),
        s.kind === "led" && st === "online" ? h("button", { class: "btn ghost sm icon", style: "margin-left:auto", "aria-label": `${s.name} brightness ${s.brightness} of 15`, title: `Brightness ${s.brightness}/15`, onclick: (e) => brightnessPopover(e.currentTarget, s) }, icon("i-sun", "sm")) : null,
        s.kind === "led" && st === "online" ? h("button", { class: "switch", role: "switch", "aria-checked": String(s.power), "aria-label": `${s.name} power`,
          onclick: () => { s.power = !s.power; log(`Desk Panel ${s.power ? "on" : "off"}`, "By you"); render(); } }) : null),
        h("div", { class: "meta", style: "margin-top:4px" }, screenSubtitle(s))),
      s.kind === "led" && S.ledOverride ? h("span", { class: "override-chip" }, "Override", h("button", { "aria-label": "Return to scene content", title: "Return to scene", onclick: () => { S.ledOverride = null; render(); } }, icon("i-x", "sm"))) : null,
      st === "disconnected" ? h("button", { class: "btn sm", onclick: () => go("screens", { screenId: s.id }) }, "Reconnect") : null);
    return tile;
  }
  function brightnessPopover(anchor, s) {
    closeOverlay();
    const r = anchor.getBoundingClientRect();
    const val = h("span", { class: "small muted", style: "width:44px;text-align:right" }, `${s.brightness}/15`);
    const m = h("div", { class: "menu", role: "dialog", "aria-label": "Brightness", style: "padding:12px;width:240px" },
      h("div", { class: "menu-label", style: "padding:0 0 8px" }, `${s.name} brightness`),
      h("div", { class: "row" }, icon("i-sun", "sm"), h("input", { type: "range", min: "1", max: "15", value: s.brightness, "aria-label": "Brightness",
        oninput: (e) => { val.textContent = `${e.target.value}/15`; }, onchange: (e) => { s.brightness = +e.target.value; log(`Brightness ${s.brightness}/15`, "By you · Desk Panel"); } }), val));
    overlay().append(h("div", { style: "position:fixed;inset:0;z-index:39", onclick: () => { closeOverlay(); render(); } }), m);
    m.style.left = `${Math.max(8, Math.min(window.innerWidth - 248, r.right - 240))}px`; m.style.top = `${r.bottom + 4}px`;
    m.querySelector("input").focus();
  }
  function joinCallout(j) {
    return h("div", { class: "callout attention", style: "margin-bottom:20px" }, icon(kindIcon[j.kind], "lg"),
      h("div", { style: "flex:1" }, h("b", {}, `${j.name} wants to join your desk`), h("div", { class: "small muted" }, "Check the code matches the one on its screen: ", h("b", { class: "code", style: "font-size:13px" }, j.code))),
      h("button", { class: "btn sm", onclick: () => { S.joins = S.joins.filter((x) => x !== j); toast(`${j.name} was not allowed`); render(); } }, "Deny"),
      h("button", { class: "btn sm primary", onclick: () => allowJoin(j) }, "Allow"));
  }
  function allowJoin(j) {
    S.joins = S.joins.filter((x) => x !== j);
    const id = `j${Date.now()}`;
    S.screens.splice(S.screens.length - 1, 0, { id, kind: j.kind, name: j.name, model: "LOY Desk app · Android 14", status: "online", role: "display", alerts: true, caps: ["layout", "alerts", "buzz"], connection: "Wi-Fi", custom: [] });
    S.layouts[id] = {}; for (const sc of D.scenes) S.layouts[id][sc.id] = clone(D.defaultLayouts[sc.id]);
    log(`${j.name} joined`, "Allowed by you");
    toast(`${j.name} joined · showing the ${sceneOf(S.scene).label} layout`, { label: "Customize", fn: () => go("screens", { screenId: id }) });
    render();
  }
  function firstRun(v) {
    v.append(h("div", { style: "max-width:720px;margin:24px auto" },
      h("h2", { style: "font-size:var(--text-2xl);margin:0 0 6px" }, "Set up your desk"),
      h("p", { class: "muted", style: "margin:0 0 24px" }, "LOY Studio runs the screens on your desk. Connect one to start; you can add more any time."),
      h("div", { class: "panel" }, h("ul", { class: "list" },
        h("li", { class: "list-row" }, h("div", { class: "kind-ico" }, icon("i-led")), h("div", { style: "flex:1" }, h("b", {}, "Connect your LED panel"), h("div", { class: "small muted" }, "64×64 Bluetooth panel (YS / EXYC-A). Turn it on and keep it near this Mac.")), h("button", { class: "btn primary", onclick: () => { S.proto = "normal"; document.getElementById("protoState").value = "normal"; toast("Found “Desk Panel” · connected"); render(); } }, "Scan")),
        h("li", { class: "list-row" }, h("div", { class: "kind-ico" }, icon("i-phone")), h("div", { style: "flex:1" }, h("b", {}, "Use a spare phone as a desk screen"), h("div", { class: "small muted" }, "Install LOY Desk on Android, or open a link on any phone.")), h("button", { class: "btn", onclick: addScreenSheet }, "Add screen")),
        h("li", { class: "list-row" }, h("div", { class: "kind-ico" }, icon("i-globe")), h("div", { style: "flex:1" }, h("b", {}, "Show the desk in a browser"), h("div", { class: "small muted" }, "A tablet or second monitor works well.")), h("button", { class: "btn", onclick: addScreenSheet }, "Add screen")))),
      h("p", { class: "small faint", style: "margin-top:16px" }, "No panel yet? ", h("button", { class: "btn ghost sm", onclick: () => toast("Simulator connected (Settings › Advanced)") }, "Try the simulator"))));
  }
  function addScreenSheet() {
    sheet("Add a screen", h("div", { class: "stack", style: "margin-top:16px" },
      h("div", { class: "seg", role: "tablist" }, h("button", { role: "tab", "aria-selected": "true" }, "Android phone"), h("button", { role: "tab", "aria-selected": "false" }, "Any browser"), h("button", { role: "tab", "aria-selected": "false" }, "LED panel")),
      h("ol", { class: "muted", style: "padding-left:18px;margin:8px 0;line-height:22px" },
        h("li", {}, "Install ", h("b", {}, "LOY Desk"), " on the phone, open it and pick ", h("b", {}, "Display"), "."),
        h("li", {}, "It finds this Mac on your Wi-Fi and shows a 6-digit code."),
        h("li", {}, "Allow it here when the request appears. It starts with the default layout for each scene.")),
      h("div", { class: "callout" }, icon("i-wifi"), h("div", { class: "small" }, "Waiting for screens on ", h("b", {}, "MacBook Pro · 192.168.1.20:18420"), h("div", { class: "faint" }, "Phone and Mac must be on the same Wi-Fi."))),
      h("div", { class: "row" }, h("span", { class: "spacer" }), h("button", { class: "btn primary", onclick: () => { closeOverlay(); simulateJoin(); } }, "Simulate a request"))));
  }

  // ---------------------------------------------------------------- SCREENS
  function viewScreens(v) {
    const list = visibleScreens();
    const sel = list.find((s) => s.id === S.screenId);
    const isMobile = window.matchMedia("(max-width: 779px)").matches;
    renderToolbar(sel && isMobile ? sel.name : "Screens", [h("button", { class: "btn", onclick: addScreenSheet }, icon("i-plus", "sm"), h("span", { class: "desk-only" }, "Add screen"))],
      sel && isMobile ? { label: "Screens", fn: () => go("screens", { screenId: null }) } : null);
    v.classList.add("flush");
    const current = sel || (!isMobile ? list[0] : null);
    const md = h("div", { class: `md ${sel ? "has-detail" : ""}` });
    const lst = h("div", { class: "md-list" });
    for (const j of S.joins) lst.append(h("div", { class: "callout attention", style: "margin-bottom:8px;flex-wrap:wrap" }, h("div", { style: "flex:1;min-width:140px" }, h("b", {}, j.name), h("div", { class: "small muted" }, "Code ", j.code)),
      h("button", { class: "btn sm", onclick: () => { S.joins = S.joins.filter((x) => x !== j); render(); } }, "Deny"), h("button", { class: "btn sm primary", onclick: () => allowJoin(j) }, "Allow")));
    lst.append(h("ul", { class: "list", role: "listbox", "aria-label": "Screens" }, ...list.map((s) => h("li", {
      class: "list-row clickable", role: "option", tabindex: "0", "aria-selected": String(current && current.id === s.id),
      onclick: () => go("screens", { screenId: s.id }), onkeydown: (e) => { if (e.key === "Enter") go("screens", { screenId: s.id }); },
    }, h("div", { class: "kind-ico" }, icon(kindIcon[s.kind])), h("div", { style: "flex:1;min-width:0" }, h("div", { style: "font-weight:500" }, s.name), h("div", { class: "xs faint" }, kindName[s.kind])),
      h("span", { class: `dot ${screenStatus(s) === "online" ? "online" : screenStatus(s) === "disconnected" ? "danger" : ""}`, "aria-label": screenStatus(s) })))));
    if (list.length <= 1) lst.append(h("div", { class: "empty" }, h("h3", {}, "Only the menu bar so far"), h("p", { class: "small" }, "Connect the LED panel or add a phone."), h("button", { class: "btn primary", onclick: addScreenSheet }, "Add screen")));
    md.append(lst, h("div", { class: "md-detail" }, current ? screenDetail(current) : ""));
    v.append(md);
  }
  function screenDetail(s) {
    const st = screenStatus(s);
    const d = h("div", { style: "max-width:860px" });
    d.append(h("div", { class: "detail-head" }, s.kind === "menubar" ? h("div", { style: "width:160px" }, menubarPreview()) : screenPreview(s),
      h("div", { style: "flex:1;min-width:0" }, h("h2", {}, s.name), h("div", { class: "muted" }, s.model),
        h("div", { class: "row wrap", style: "margin-top:10px" }, statusBadge(s), h("span", { class: "badge" }, s.connection), s.battery ? h("span", { class: "badge" }, s.battery) : null,
          s.role === "remote" ? h("span", { class: "badge warning" }, icon("i-shield", "sm"), "Remote control") : null),
        h("div", { class: "row", style: "margin-top:12px" }, h("button", { class: "btn sm", onclick: () => toast("Rename (inline field in the real build)") }, "Rename")))));

    if (st === "offline") d.append(h("div", { class: "callout warning", style: "margin-bottom:24px;align-items:flex-start" }, icon("i-alert"),
      h("div", {}, h("b", {}, `${s.name} has been offline since ${s.lastSeen}`), h("div", { class: "small", style: "margin-top:4px" }, "Edits are saved and apply when it reconnects."),
        h("ul", { class: "small muted", style: "margin:8px 0 0;padding-left:18px" }, h("li", {}, "Is the screen awake, and the browser tab open?"), h("li", {}, "Is it on the same Wi-Fi as this Mac?"), h("li", {}, "Still stuck? Remove it and add it again.")))));
    if (st === "disconnected") d.append(h("div", { class: "callout danger", style: "margin-bottom:24px" }, icon("i-alert"), h("div", { style: "flex:1" }, h("b", {}, "Not connected"), h("div", { class: "small muted" }, "Bluetooth link lost at 14:41.")), h("button", { class: "btn sm primary", onclick: () => { S.proto = "normal"; document.getElementById("protoState").value = "normal"; render(); } }, "Reconnect")));

    if (s.kind === "led") {
      const disabled = st !== "online";
      const bri = h("input", { type: "range", min: "1", max: "15", value: s.brightness, disabled, "aria-label": "Brightness", oninput: (e) => { briVal.textContent = `${e.target.value} / 15`; }, onchange: (e) => { s.brightness = +e.target.value; log(`Brightness ${s.brightness}/15`, "By you · Desk Panel"); render(); } });
      const briVal = h("span", { class: "faint small", style: "width:52px;text-align:right" }, `${s.brightness} / 15`);
      d.append(section("Display", h("div", { class: "prop-grid" },
        h("span", { class: "k" }, "Power"), h("div", { class: "row" }, h("button", { class: "switch", role: "switch", "aria-checked": String(s.power), disabled, "aria-label": "Power", onclick: () => { s.power = !s.power; render(); } }), h("span", { class: "muted" }, s.power ? "On" : "Off")),
        h("span", { class: "k" }, "Brightness"), h("div", { class: "row" }, icon("i-sun", "sm"), bri, briVal),
        h("span", { class: "k" }, "Showing"), h("div", { class: "row wrap" }, h("span", {}, screenSubtitle(s)),
          S.ledOverride ? h("button", { class: "btn sm", onclick: () => { S.ledOverride = null; render(); } }, "Return to scene") : null,
          h("button", { class: "btn sm", onclick: () => go("library") }, "Show something else…")),
        h("span", { class: "k" }, "Alerts"), h("div", { class: "row" }, h("button", { class: "switch", role: "switch", "aria-checked": "true", "aria-label": "Flash alerts" }), h("span", { class: "muted small" }, "Flash alerts (meeting soon, Claude Code), then return")))));
      d.append(section("Content per scene", h("div", { class: "panel" }, h("ul", { class: "list" }, ...D.scenes.map((sc) => h("li", { class: "list-row" },
        h("span", { class: "sdot", style: `width:10px;height:10px;border-radius:3px;background:${sc.hex}` }), h("span", { style: "width:90px;font-weight:500" }, sc.label),
        sc.led ? h("div", { class: "led", style: "width:32px" }, h("img", { src: A[sc.led], alt: "" })) : h("div", { class: "led off", style: "width:32px" }),
        h("span", { class: "muted", style: "flex:1" }, sc.ledLabel), h("button", { class: "btn sm", onclick: () => go("automations", { autoTab: "scenes", sceneSel: sc.id }) }, "Change")))))));
      d.append(section("Troubleshoot", h("div", { class: "stack" },
        h("div", { class: "row wrap" }, h("button", { class: "btn", onclick: () => toast("Reconnecting… (mock)") }, "Reconnect"), h("button", { class: "btn", onclick: () => toast("Clock synced to this Mac (now automatic on every connect)") }, "Sync clock")),
        h("div", { class: "callout" }, h("div", { style: "flex:1" }, h("b", {}, "Image shows briefly, then jumps back?"), h("div", { class: "small muted" }, "The panel's program list is out of order. Repair erases everything stored on the panel.")),
          h("button", { class: "btn danger", onclick: () => confirmDialog({ title: "Erase the panel's storage?", body: "Repair runs the panel's own Format Flash. Every image, GIF and clock stored on the panel is erased, and it may show its startup logo until you send something. Your Library on this Mac is not affected.", confirm: "Erase and repair", danger: true, onConfirm: () => toast("Panel repaired (mock). Showing the current scene again.") }) }, "Repair…")))));
      d.append(h("details", { class: "advanced" }, h("summary", {}, icon("i-chev", "sm"), "Advanced"),
        h("div", { class: "prop-grid", style: "margin:8px 0 24px" },
          h("span", { class: "k" }, "Rotation"), h("select", { "aria-label": "Rotation" }, ...["0°", "90°", "180°", "270°"].map((x) => h("option", {}, x))),
          h("span", { class: "k" }, "Mirror"), h("button", { class: "switch", role: "switch", "aria-checked": "false", "aria-label": "Mirror" }),
          h("span", { class: "k" }, "Panel's own schedule"), h("div", { class: "small muted" }, "Day brightness 12 from 08:00, night 2 from 22:00. Works without the Mac. ", h("span", { class: "conflict" }, icon("i-alert", "sm"), "Your Night rule also turns the panel off at 22:00.")),
          h("span", { class: "k" }, "Bluetooth"), h("div", { class: "small muted" }, "Profile and diagnostics moved to Settings › Advanced."),
          h("span", { class: "k" }, "Offline schedule"), h("div", { class: "small faint" }, "Experimental. Hidden unless LOY Studio runs with LOY_EXPERIMENTAL_DEVICE_SCHEDULE=1."))));
    } else if (s.kind === "menubar") {
      d.append(section("What's in the menu", h("div", { class: "panel panel-pad small muted", style: "line-height:22px" },
        "Current scene with ✓ and the other scenes · Resume automatic · Start/stop focus · Desk Panel power and brightness · Join requests · Open LOY Studio")));
    } else {
      d.append(section("Layout per scene", h("div", { class: "scene-layouts" }, ...D.scenes.map((sc) => h("button", { class: "scene-layout", onclick: () => openBuilder(s, sc.id), "aria-label": `Edit ${sc.label} layout on ${s.name}` },
        phonePreview(s, sc.id), h("div", { class: "row small" }, h("span", { class: "sdot", style: `width:8px;height:8px;border-radius:2px;background:${sc.hex}` }), h("b", {}, sc.label), h("span", { class: "spacer" }), h("span", { class: "faint xs" }, (s.custom || []).includes(sc.id) ? "Custom" : "Default"))))),
      { action: h("button", { class: "btn sm", onclick: () => openBuilder(s, S.scene) }, icon("i-pencil", "sm"), "Edit layout") }));
      d.append(section("Alerts", h("div", { class: "prop-grid" },
        h("span", { class: "k" }, "Show alerts"), h("button", { class: "switch", role: "switch", "aria-checked": String(!!s.alerts), "aria-label": "Show alerts", onclick: () => { s.alerts = !s.alerts; render(); } }),
        s.kind === "android" ? [h("span", { class: "k" }, "Vibrate"), h("button", { class: "switch", role: "switch", "aria-checked": "true", "aria-label": "Vibrate on alerts" })] : null)));
      d.append(section("Permissions", h("div", { class: "prop-grid" },
        h("span", { class: "k" }, "Role"), h("div", { class: "seg", role: "radiogroup", "aria-label": "Role" },
          h("button", { role: "radio", "aria-selected": String(s.role !== "remote"), onclick: () => { s.role = "display"; render(); } }, "Display only"),
          h("button", { role: "radio", "aria-selected": String(s.role === "remote"), onclick: () => s.role === "remote" ? null : confirmDialog({
            title: `Let ${s.name} control the desk?`, body: "", confirm: "Allow remote control",
            extra: h("ul", { class: "muted small", style: "padding-left:18px;margin:8px 0 0;line-height:20px" }, h("li", {}, "Switch scenes and start focus"), h("li", {}, "Edit layouts and rules"), h("li", {}, "Allow new screens to join"), h("li", { class: "faint" }, "It can't edit Control deck commands, grant remote rights, or remove other remotes.")),
            onConfirm: () => { s.role = "remote"; log(`${s.name} can control the desk`, "Granted by you"); render(); } }) }, "Remote control")))));
      d.append(section("", h("button", { class: "btn danger", onclick: () => confirmDialog({ title: `Remove ${s.name}?`, body: "It stops showing the desk. Its layouts are deleted. It can ask to join again later.", confirm: "Remove", danger: true,
        onConfirm: () => { S.screens = S.screens.filter((x) => x !== s); log(`${s.name} removed`, "By you"); go("screens", { screenId: null }); } }) }, icon("i-trash", "sm"), "Remove from desk")));
    }
    return d;
  }
  function section(title, body, opts = {}) {
    return h("div", { class: "section" }, title ? h("div", { class: "section-head" }, h("h2", {}, title), opts.action ? h("span", { class: "action" }, opts.action) : null) : null, body);
  }

  // ---------------------------------------------------------------- LAYOUT BUILDER
  function openBuilder(screen, scene) {
    S.builder = { screenId: screen.id, screenName: screen.name, kind: screen.kind, scene, items: clone(S.layouts[screen.id][scene]), hist: [], fut: [], sel: 0, dirty: false };
    go("builder");
  }
  function bPush(fn) {
    const b = S.builder; b.hist.push(clone(b.items)); b.fut = []; fn(b.items); b.dirty = true; render();
  }
  function viewBuilder(v) {
    const b = S.builder; const screen = S.screens.find((s) => s.id === b.screenId); const sc = sceneOf(b.scene);
    renderToolbar("Edit layout", [
      b.dirty ? h("span", { class: "row small muted" }, h("span", { class: "dirty-dot" }), "Unsaved") : null,
      h("button", { class: "btn", onclick: () => { if (b.dirty) { S.builder.dirty = false; } go("screens", { screenId: screen.id }); } }, "Cancel"),
      h("button", { class: "btn primary", disabled: !b.dirty, onclick: saveBuilder }, "Save"),
    ], { label: screen.name, fn: () => go("screens", { screenId: screen.id }) });
    v.classList.add("flush");
    const area = b.items.reduce((n, it) => n + it.w * it.h, 0);
    const cap = screen.kind === "browser" ? 12 : 24;
    const used = new Set(b.items.map((x) => x.card));

    const catalog = h("div", { class: "builder-catalog" }, h("div", { class: "field-label", style: "margin-bottom:8px" }, "Cards"),
      h("p", { class: "xs faint", style: "margin:0 0 12px" }, `Only cards that ${kindName[screen.kind]} can show.`),
      ...D.catalog.filter((c) => c.kinds.includes(screen.kind)).map((c) => h("button", { class: "catalog-item", disabled: used.has(c.id), onclick: () => bPush((it) => { it.push({ card: c.id, w: c.w, h: c.h }); b.sel = it.length - 1; }) },
        icon(used.has(c.id) ? "i-check" : "i-plus", "sm"), c.label, h("span", { class: "sz" }, `${c.w}×${c.h}`))));

    const grid = h("div", { class: "build-grid", role: "listbox", "aria-label": `${sc.label} layout cards. Select a card, then use the panel on the right to move or resize.` },
      ...b.items.map((it, i) => {
        const t = h("div", { class: `build-tile ${it.card === "mode" ? "scene" : ""}`, role: "option", tabindex: "0", "aria-selected": String(b.sel === i), "data-idx": i,
          style: `grid-column:span ${it.w};grid-row:span ${it.h};--sc:${sc.hex}`,
          onkeydown: (e) => builderKey(e, i) },
          h("span", { class: "t-title" }, it.card === "mode" ? `${sc.label} banner` : catLabel(it.card)), h("span", { class: "t-size" }, `${it.w}×${it.h}`),
          h("span", { class: "resize", "aria-hidden": "true" }));
        t.addEventListener("pointerdown", (e) => tilePointer(e, i, t));
        return t;
      }));
    const stage = h("div", { class: "builder-stage" },
      h("div", { class: "builder-bar" },
        h("div", { class: "seg", role: "tablist", "aria-label": "Scene" }, ...D.scenes.map((x) => h("button", { role: "tab", "aria-selected": String(x.id === b.scene), onclick: () => switchBuilderScene(x.id) }, x.label))),
        h("span", { class: "spacer" }),
        h("button", { class: "btn sm icon", "aria-label": "Undo", title: "Undo (⌘Z)", disabled: !b.hist.length, onclick: bUndo }, icon("i-undo", "sm")),
        h("button", { class: "btn sm icon", "aria-label": "Redo", title: "Redo (⇧⌘Z)", disabled: !b.fut.length, onclick: bRedo }, icon("i-redo", "sm")),
        h("button", { class: "btn sm", onclick: (e) => menu(e.currentTarget, [
          { label: "Copy this layout to" }, ...D.scenes.filter((x) => x.id !== b.scene).map((x) => ({ text: x.label, fn: () => { S.layouts[b.screenId][x.id] = clone(b.items); toast(`Copied to ${x.label}`); } })), "-",
          { text: "Every scene", fn: () => { for (const x of D.scenes) S.layouts[b.screenId][x.id] = clone(b.items); toast("Copied to every scene"); } },
          { text: "Reset to default", fn: () => bPush((it) => { it.splice(0, it.length, ...clone(D.defaultLayouts[b.scene]).filter((y) => D.catalog.find((c) => c.id === y.card).kinds.includes(screen.kind))); }) }]) }, "More", icon("i-chevd", "sm"))),
      area > cap ? h("div", { class: "callout warning", style: "margin:12px 20px 0" }, icon("i-alert"), h("span", { class: "small" }, `Too many cards for this screen (${area} of ${cap} cells). The last cards won't be visible.`)) : null,
      h("div", { class: "builder-canvas" }, h("div", { class: `device-frame ${screen.kind === "browser" ? "landscape" : ""}` }, grid)));

    const it = b.items[b.sel];
    const props = h("div", { class: "builder-props" }, it ? [
      h("div", { class: "field-label" }, "Selected card"), h("h2", { style: "font-size:var(--text-lg);margin:4px 0 16px" }, catLabel(it.card)),
      stepper("Width", it.w, 1, 4, (n) => bPush((x) => { x[b.sel].w = n; })),
      stepper("Height", it.h, 1, screen.kind === "browser" ? 3 : 3, (n) => bPush((x) => { x[b.sel].h = n; })),
      h("div", { class: "field" }, h("span", { class: "field-label" }, "Order"), h("div", { class: "row" },
        h("button", { class: "btn sm", disabled: b.sel === 0, onclick: () => bPush((x) => { [x[b.sel - 1], x[b.sel]] = [x[b.sel], x[b.sel - 1]]; b.sel--; }) }, "Move earlier"),
        h("button", { class: "btn sm", disabled: b.sel === b.items.length - 1, onclick: () => bPush((x) => { [x[b.sel + 1], x[b.sel]] = [x[b.sel], x[b.sel + 1]]; b.sel++; }) }, "Move later")),
        h("span", { class: "field-hint" }, "Or drag cards on the screen. Keyboard: arrows select, ⌥+arrows move, Delete removes.")),
      h("button", { class: "btn danger", onclick: () => bPush((x) => { x.splice(b.sel, 1); b.sel = Math.max(0, b.sel - 1); }) }, icon("i-trash", "sm"), "Remove card"),
      h("hr", { class: "divider" }),
      h("p", { class: "xs faint" }, "Changes stay in this draft until you save. The screen keeps showing the saved layout."),
    ] : h("p", { class: "muted small" }, "Select a card."));
    v.append(h("div", { class: "builder" }, catalog, stage, props));
  }
  function stepper(label, val, min, max, set) {
    return h("div", { class: "field" }, h("span", { class: "field-label" }, label), h("div", { class: "row" },
      h("div", { class: "btn-group" }, h("button", { class: "btn sm icon", "aria-label": `${label} smaller`, disabled: val <= min, onclick: () => set(val - 1) }, "−"),
        h("span", { class: "btn sm", style: "min-width:44px;justify-content:center;pointer-events:none", "aria-live": "polite" }, `${val}`),
        h("button", { class: "btn sm icon", "aria-label": `${label} larger`, disabled: val >= max, onclick: () => set(val + 1) }, "+")),
      h("span", { class: "faint xs" }, `of ${max}`)));
  }
  function builderKey(e, i) {
    const b = S.builder;
    if (["ArrowRight", "ArrowDown", "ArrowLeft", "ArrowUp"].includes(e.key)) {
      e.preventDefault();
      const dir = e.key === "ArrowRight" || e.key === "ArrowDown" ? 1 : -1;
      const j = i + dir; if (j < 0 || j >= b.items.length) return;
      if (e.altKey) bPush((x) => { [x[i], x[j]] = [x[j], x[i]]; b.sel = j; }); else { b.sel = j; render(); }
      document.querySelector(`.build-tile[data-idx="${b.sel}"]`)?.focus();
    } else if (e.key === "Delete" || e.key === "Backspace") { e.preventDefault(); bPush((x) => { x.splice(i, 1); b.sel = Math.max(0, i - 1); }); }
  }
  function tilePointer(e, i, tile) {
    const b = S.builder; const grid = tile.parentElement;
    const resizing = e.target.classList.contains("resize");
    if (b.sel !== i && !resizing) { b.sel = i; }
    const startX = e.clientX, startY = e.clientY; const it = b.items[i];
    const cellW = grid.clientWidth / 4; const rows = getComputedStyle(grid).gridTemplateRows.split(" ").length; const cellH = grid.clientHeight / rows;
    let moved = false, target = null, nw = it.w, nh = it.h;
    tile.setPointerCapture(e.pointerId);
    const move = (ev) => {
      const dx = ev.clientX - startX, dy = ev.clientY - startY;
      if (!moved && Math.hypot(dx, dy) < 5) return;
      moved = true;
      if (resizing) {
        nw = Math.max(1, Math.min(4, Math.round((it.w * cellW + dx) / cellW)));
        nh = Math.max(1, Math.min(3, Math.round((it.h * cellH + dy) / cellH)));
        tile.style.gridColumn = `span ${nw}`; tile.style.gridRow = `span ${nh}`;
        tile.querySelector(".t-size").textContent = `${nw}×${nh}`;
      } else {
        tile.classList.add("dragging");
        tile.style.pointerEvents = "none";
        const el = document.elementFromPoint(ev.clientX, ev.clientY);
        tile.style.pointerEvents = "";
        const over = el && el.closest(".build-tile");
        grid.querySelectorAll(".drop-target").forEach((x) => x.classList.remove("drop-target"));
        if (over && over !== tile) { over.classList.add("drop-target"); target = +over.dataset.idx; } else target = null;
      }
    };
    const up = () => {
      tile.removeEventListener("pointermove", move); tile.removeEventListener("pointerup", up);
      if (!moved) { render(); document.querySelector(`.build-tile[data-idx="${i}"]`)?.focus(); return; }
      if (resizing) bPush((x) => { x[i].w = nw; x[i].h = nh; b.sel = i; });
      else if (target != null) bPush((x) => { const [m] = x.splice(i, 1); x.splice(target, 0, m); b.sel = target; });
      else render();
    };
    tile.addEventListener("pointermove", move); tile.addEventListener("pointerup", up);
  }
  function bUndo() { const b = S.builder; if (!b.hist.length) return; b.fut.push(clone(b.items)); b.items = b.hist.pop(); b.dirty = true; b.sel = Math.min(b.sel, b.items.length - 1); render(); }
  function bRedo() { const b = S.builder; if (!b.fut.length) return; b.hist.push(clone(b.items)); b.items = b.fut.pop(); b.dirty = true; render(); }
  function saveBuilder() {
    const b = S.builder; S.layouts[b.screenId][b.scene] = clone(b.items);
    const scr = S.screens.find((s) => s.id === b.screenId); scr.custom = [...new Set([...(scr.custom || []), b.scene])];
    b.dirty = false; b.hist = []; b.fut = [];
    log(`${scr.name}: ${sceneOf(b.scene).label} layout saved`, "By you");
    toast(`Saved. ${scr.name} ${b.scene === S.scene ? "updated now" : `uses it in ${sceneOf(b.scene).label}`}`);
    render();
  }
  function switchBuilderScene(id) {
    const b = S.builder;
    const doSwitch = () => { Object.assign(b, { scene: id, items: clone(S.layouts[b.screenId][id]), hist: [], fut: [], sel: 0, dirty: false }); render(); };
    if (b.dirty) confirmDialog({ title: "Save changes first?", body: `You changed the ${sceneOf(b.scene).label} layout.`, confirm: "Save and switch", onConfirm: () => { saveBuilder(); doSwitch(); } });
    else doSwitch();
  }

  // ---------------------------------------------------------------- AUTOMATIONS
  function viewAutomations(v) {
    const pausedText = S.paused ? `Paused until ${S.paused}` : "Running";
    renderToolbar("Automations", [
      h("span", { class: `badge ${S.paused ? "warning" : "online"}` }, h("span", { class: `dot ${S.paused ? "warning" : "online"}` }), pausedText),
      S.paused ? h("button", { class: "btn", onclick: () => { S.paused = null; log("Automations resumed", "By you"); render(); } }, icon("i-play", "sm"), "Resume")
        : h("button", { class: "btn", onclick: (e) => menu(e.currentTarget, [{ label: "Pause all automations" },
          { text: "For 1 hour", fn: () => pauseAuto("16:05") }, { text: "Until tomorrow", fn: () => pauseAuto("tomorrow 07:00") }, { text: "Until I resume", fn: () => pauseAuto("you resume") }]) }, icon("i-pause", "sm"), "Pause"),
    ]);
    v.append(h("div", { class: "row", style: "margin-bottom:20px" }, h("div", { class: "seg", role: "tablist" },
      ...[["rules", "Rules"], ["scenes", "Scenes"], ["activity", "Activity"]].map(([id, l]) => h("button", { role: "tab", "aria-selected": String(S.autoTab === id), onclick: () => { S.autoTab = id; closeInspector(); render(); } }, l))),
      h("span", { class: "spacer" }), S.autoTab === "rules" ? h("button", { class: "btn primary", onclick: () => editRule(null) }, icon("i-plus", "sm"), "New rule") : null));
    if (S.autoTab === "rules") rulesTab(v);
    else if (S.autoTab === "scenes") scenesTab(v);
    else activityTab(v);
  }
  function pauseAuto(until) { S.paused = until; log("Automations paused", `By you · until ${until}`); toast(`Automations paused until ${until}`); render(); }
  function actionToken(a) {
    if (a.type === "scene") { const sc = sceneOf(a.scene); return h("span", { class: "token" }, h("span", { class: "sdot", style: `background:${sc.hex}` }), sc.label); }
    if (a.type === "alert") return h("span", { class: "token" }, icon("i-bell", "sm"), `Alert “${a.text}” on ${a.targets}`);
    return h("span", { class: "token" }, icon("i-led", "sm"), `${a.label} on ${a.targets}`);
  }
  function rulesTab(v) {
    v.append(h("div", { class: "panel panel-pad", style: "margin-bottom:24px" },
      h("div", { class: "row", style: "margin-bottom:10px" }, h("b", {}, "Today"), h("span", { class: "faint small" }, "Time rules on the LED panel and desk"), h("span", { class: "spacer" }), h("span", { class: "small muted" }, "Now: Coding (automatic)")),
      h("div", { class: "timeline", role: "img", "aria-label": "Timeline: Night until 07:00, Lunch 12 to 13, Neon Ring clock 19:00 to 22:00, Night from 22:00" },
        h("span", { style: `width:${7 / 24 * 100}%;background:${sceneOf("night").hex}` }, "Night"), h("span", { style: `width:${5 / 24 * 100}%` }),
        h("span", { style: `width:${1 / 24 * 100}%;background:#0f766e` }, "Lunch"), h("span", { style: `width:${6 / 24 * 100}%` }),
        h("span", { style: `width:${3 / 24 * 100}%;background:#9d174d` }, "Neon Ring"), h("span", { style: `width:${2 / 24 * 100}%;background:${sceneOf("night").hex}` }, "Night"),
        h("span", { class: "now-line", style: `left:${(14.5 / 24) * 100}%` })),
      h("div", { class: "tl-axis" }, h("span", {}, "00"), h("span", {}, "06"), h("span", {}, "12"), h("span", {}, "18"), h("span", {}, "24"))));
    v.append(h("p", { class: "small muted", style: "margin:0 0 10px" }, "Rules higher in the list win. A scene you pick by hand wins until its “until” runs out. ", h("button", { class: "btn ghost sm", onclick: () => toast("Opens the priority explainer (docs/desk-os.md › Who wins)") }, "How it works")));
    v.append(h("div", { class: "panel" }, h("ul", { class: "list" }, ...S.rules.map((r, i) => h("li", {
      class: "list-row clickable rule-row", tabindex: "0", "aria-selected": String(S.ruleSel === r.id),
      onclick: (e) => { if (!e.target.closest(".switch,.handle-btn")) editRule(r); }, onkeydown: (e) => { if (e.key === "Enter") editRule(r); },
    }, h("span", { class: "prio" }, i + 1), h("button", { class: "btn ghost sm icon handle-btn", "aria-label": `Reorder ${r.trigger}`, onclick: (e) => menu(e.currentTarget, [
      { text: "Move up", fn: () => { if (i > 0) { [S.rules[i - 1], S.rules[i]] = [S.rules[i], S.rules[i - 1]]; render(); } } },
      { text: "Move down", fn: () => { if (i < S.rules.length - 1) { [S.rules[i + 1], S.rules[i]] = [S.rules[i], S.rules[i + 1]]; render(); } } }]) }, icon("i-grip", "sm handle")),
      h("div", { class: "kind-ico" }, icon(r.icon)),
      h("div", { class: "rule-sentence" }, h("div", { class: "t row wrap", style: "gap:6px" }, h("span", {}, r.trigger), h("span", { class: "faint" }, "→"), actionToken(r.action), h("span", { class: "faint small" }, `until ${r.until}`)),
        h("div", { class: "s" }, r.detail, " · ", h("span", { class: "faint" }, `Last ran ${r.last}`)),
        r.conflict ? h("div", { class: "conflict", style: "margin-top:4px" }, icon("i-info", "sm"), r.conflict) : null),
      h("button", { class: "switch", role: "switch", "aria-checked": String(r.on), "aria-label": `${r.trigger} rule`, disabled: !!S.paused, onclick: () => { r.on = !r.on; toast(`${r.trigger}: ${r.on ? "on" : "off"}`); render(); } }))))));
  }
  function editRule(r) {
    S.ruleSel = r ? r.id : "new";
    const draft = r ? clone(r) : { trigger: "Calendar event starts", detail: "", action: { type: "scene", scene: "meeting" }, until: "the event ends" };
    const sceneSel = h("select", { "aria-label": "Scene" }, ...D.scenes.map((s) => h("option", { value: s.id, selected: draft.action.scene === s.id }, s.label)));
    openInspector(h("div", { class: "inspector-pad" },
      h("div", { class: "row" }, h("h2", {}, r ? "Edit rule" : "New rule"), h("span", { class: "spacer" }), h("button", { class: "btn ghost icon", "aria-label": "Close", onclick: () => { S.ruleSel = null; closeInspector(); render(); } }, icon("i-x"))),
      h("p", { class: "small faint", style: "margin:0 0 20px" }, "When something happens, change the desk, then put it back."),
      h("div", { class: "field" }, h("label", {}, "When"), h("select", {}, ...["Calendar event starts", "You're in a call", "A coding app is in front", "You're away from the Mac", "It's night", "Claude Code needs you", "Meeting in 5 minutes", "At a time of day", "Every N minutes", "Webhook received"].map((t) => h("option", { selected: t === draft.trigger }, t))),
        h("span", { class: "field-hint" }, draft.detail || "Pick a trigger")),
      h("div", { class: "field" }, h("label", {}, "Only if (optional)"), h("select", {}, h("option", {}, "Any day"), h("option", {}, "Weekdays"), h("option", {}, "The Mac is unlocked"))),
      h("div", { class: "field" }, h("label", {}, "Then"), h("select", {}, h("option", { selected: draft.action.type === "scene" }, "Switch the desk to a scene"), h("option", { selected: draft.action.type === "alert" }, "Show an alert"), h("option", { selected: draft.action.type === "content" }, "Show content on one screen")),
        draft.action.type === "scene" ? sceneSel : h("input", { type: "text", value: draft.action.text || draft.action.label || "", "aria-label": "Content" })),
      h("div", { class: "field" }, h("label", {}, "On"), h("select", {}, h("option", {}, "Every screen"), h("option", {}, "Desk Panel only"), h("option", {}, "Phones only"))),
      h("div", { class: "field" }, h("label", {}, "Until"), h("select", {}, ...["it ends, then go back", "dismissed", "a set time", "I change it"].map((u) => h("option", {}, u))),
        h("span", { class: "field-hint" }, "Going back restores the scene from before, unless you changed it by hand meanwhile.")),
      r ? h("div", { class: "callout small", style: "margin-bottom:20px" }, icon("i-activity"), h("div", {}, h("b", {}, "Last ran"), h("div", { class: "muted" }, `${r.last}`))) : null,
      h("div", { class: "row" }, r ? h("button", { class: "btn danger", onclick: () => confirmDialog({ title: "Delete this rule?", body: `“${r.trigger}” stops changing your desk.`, confirm: "Delete", danger: true, onConfirm: () => { S.rules = S.rules.filter((x) => x !== r); closeInspector(); render(); } }) }, "Delete") : null,
        h("span", { class: "spacer" }), h("button", { class: "btn", onclick: () => { S.ruleSel = null; closeInspector(); render(); } }, "Cancel"),
        h("button", { class: "btn primary", onclick: () => { if (r && draft.action.type === "scene") r.action.scene = sceneSel.value; if (!r) S.rules.push({ ...draft, id: `r${Date.now()}`, on: true, icon: "i-cal", detail: "New", last: "—", action: { type: "scene", scene: sceneSel.value } }); S.ruleSel = null; closeInspector(); toast("Rule saved"); render(); } }, "Save"))));
    render(true);
  }
  function scenesTab(v) {
    v.append(h("div", { class: "screens-grid", style: "grid-template-columns:repeat(auto-fill,minmax(240px,1fr))" }, ...D.scenes.map((sc) => h("div", {
      class: "screen-tile", role: "button", tabindex: "0", "aria-selected": String(S.sceneSel === sc.id), style: S.sceneSel === sc.id ? "border-color:var(--accent-fill)" : "",
      onclick: () => editScene(sc),
    }, h("div", { class: "row" }, h("span", { class: "sdot", style: `width:12px;height:12px;border-radius:3px;background:${sc.hex}` }), h("b", {}, sc.label), h("span", { class: "spacer" }), sc.id === S.scene ? h("span", { class: "badge accent" }, "Now") : null),
      h("div", { class: "row", style: "gap:12px" }, sc.led ? h("div", { class: "led", style: "width:56px" }, h("img", { src: A[sc.led], alt: "" })) : h("div", { class: "led off", style: "width:56px" }),
        ...visibleScreens().filter((s) => S.layouts[s.id]).slice(0, 2).map((s) => h("div", { style: "width:44px" }, phonePreview(s, sc.id)))),
      h("div", { class: "small muted" }, `LED: ${sc.ledLabel}`),
      h("div", { class: "xs faint" }, `Switched on by: ${S.rules.filter((r) => r.action.scene === sc.id).map((r) => r.trigger).join(", ") || "only by hand"}`)))));
    if (S.sceneSel) editScene(sceneOf(S.sceneSel), true);
  }
  function editScene(sc, silent) {
    S.sceneSel = sc.id;
    openInspector(h("div", { class: "inspector-pad" },
      h("div", { class: "row" }, h("h2", {}, sc.label), h("span", { class: "spacer" }), h("button", { class: "btn ghost icon", "aria-label": "Close", onclick: () => { S.sceneSel = null; closeInspector(); render(); } }, icon("i-x"))),
      h("p", { class: "small faint", style: "margin:0 0 20px" }, "What every screen does in this scene."),
      h("div", { class: "field" }, h("label", {}, "Desk Panel shows"), h("div", { class: "row" }, sc.led ? h("div", { class: "led", style: "width:48px" }, h("img", { src: A[sc.led], alt: "" })) : h("div", { class: "led off", style: "width:48px" }),
        h("select", { style: "flex:1" }, h("option", {}, sc.ledLabel), h("option", {}, "Panel off"), h("option", {}, "Synthwave Sun clock"), h("option", {}, "Choose from Library…")))),
      h("div", { class: "field" }, h("label", {}, "Brightness"), h("select", {}, h("option", {}, "Keep current"), h("option", {}, "Dim (2)"), h("option", {}, "Bright (15)"))),
      h("div", { class: "field" }, h("span", { class: "field-label" }, "Screen layouts"),
        ...visibleScreens().filter((s) => S.layouts[s.id]).map((s) => h("div", { class: "row", style: "padding:6px 0" }, icon(kindIcon[s.kind], "sm"), h("span", { style: "flex:1" }, s.name), h("span", { class: "faint xs" }, (s.custom || []).includes(sc.id) ? "Custom" : "Default"),
          h("button", { class: "btn sm", onclick: () => openBuilder(s, sc.id) }, "Edit")))),
      h("div", { class: "field" }, h("label", {}, "On this Mac"), h("select", {}, h("option", {}, "Nothing"), h("option", {}, "Run Shortcut “Work Focus”"), h("option", {}, "Turn on Do Not Disturb")), h("span", { class: "field-hint" }, "Planned in docs/desk-os.md (Scene › Mac actions).")),
      h("div", { class: "row" }, h("span", { class: "spacer" }), h("button", { class: "btn", onclick: () => applyScene(sc.id) }, "Preview now"), h("button", { class: "btn primary", onclick: () => { toast(`${sc.label} saved`); } }, "Save"))));
    if (!silent) render(true);
  }
  function activityTab(v) {
    v.append(h("div", { class: "panel", style: "max-width:820px" }, h("ul", { class: "list" }, ...S.activity.map((a) => h("li", { class: "list-row", style: "align-items:flex-start" },
      h("time", { class: "faint small", style: "width:44px;font-variant-numeric:tabular-nums" }, a.t),
      a.scene ? h("span", { class: "sdot", style: `margin-top:5px;width:10px;height:10px;border-radius:3px;background:${sceneOf(a.scene).hex}` }) : h("span", { style: "width:10px" }),
      h("div", { style: "flex:1" }, h("div", { style: "font-weight:500" }, a.what), h("div", { class: "small muted" }, a.why)))))));
  }

  // ---------------------------------------------------------------- LIBRARY
  function viewLibrary(v) {
    renderToolbar("Library", [h("button", { class: "btn", onclick: () => go("studio") }, icon("i-studio", "sm"), "New in Studio")]);
    const tabs = [["clocks", "Clocks"], ["animations", "Animations & modes"], ["mine", "My creations"], ["widgets", "Widgets"], ["games", "Games"]];
    v.append(h("div", { class: "row wrap", style: "margin-bottom:20px" }, h("div", { class: "seg", role: "tablist" }, ...tabs.map(([id, l]) => h("button", { role: "tab", "aria-selected": String(S.libTab === id), onclick: () => { S.libTab = id; S.libSel = null; closeInspector(); render(); } }, l))),
      h("span", { class: "spacer" }), h("input", { type: "text", placeholder: "Search", "aria-label": "Search library", style: "width:200px" })));
    if (S.libTab === "mine") return v.append(h("div", { class: "empty panel" }, icon("i-studio", "lg"), h("h3", {}, "Nothing saved yet"), h("p", { class: "small" }, "Art and animations you save in Studio appear here, ready to show or use in a scene."), h("button", { class: "btn primary", onclick: () => go("studio") }, "Open Studio")));
    if (S.libTab === "widgets") return v.append(h("div", { class: "panel" }, h("ul", { class: "list" }, ...D.library.widgets.map(([n, d]) => h("li", { class: "list-row" }, h("div", { style: "flex:1" }, h("div", { style: "font-weight:500" }, n), h("div", { class: "small muted" }, d)), h("button", { class: "btn sm", onclick: () => toast(`${n} on Desk Panel until the scene changes`) }, "Show on Desk Panel"))))));
    if (S.libTab === "games") return v.append(h("div", { class: "callout", style: "max-width:640px" }, icon("i-info"), h("div", { class: "small" }, h("b", {}, "Games run on the panel itself."), " Opening one shows an on-screen controller; arrow keys control the game only while it's open, and Esc closes it. (Today arrow keys send game commands whenever Gallery is open: UX-03.)")));
    const items = S.libTab === "clocks" ? D.library.clocks : D.library.animations;
    v.append(h("div", { class: "lib-grid" }, ...items.map(([k, n]) => h("button", { class: "lib-item", "aria-selected": String(S.libSel === k), onclick: () => { S.libSel = k; libInspector(k, n); render(true); }, ondblclick: () => showOnLed(k) },
      h("div", { class: "led" }, h("img", { src: A[k], alt: "" })), h("span", { class: "name" }, n)))));
    if (S.libSel) libInspector(S.libSel, assetName(S.libSel));
  }
  function libInspector(k, n) {
    const pinned = D.library.pinned.includes(k);
    const isClock = k.startsWith("hw_");
    openInspector(h("div", { class: "inspector-pad" },
      h("div", { class: "row" }, h("h2", {}, n), h("span", { class: "spacer" }), h("button", { class: "btn ghost icon", "aria-label": "Close", onclick: () => { S.libSel = null; closeInspector(); render(); } }, icon("i-x"))),
      h("p", { class: "small faint", style: "margin:0 0 16px" }, isClock ? "Hardware clock · keeps time on the panel, even without the Mac" : "64×64 animation"),
      h("div", { class: "led", style: "width:100%;margin-bottom:20px" }, h("img", { src: A[k], alt: `${n} preview` }), h("div", { class: "led-grid" })),
      isClock ? [h("div", { class: "field" }, h("span", { class: "field-label" }, "Digits"), h("div", { class: "swatches" }, ...["#38bdf8", "#f472b6", "#fde047", "#34d399", "#ffffff"].map((c, i) => h("button", { class: "swatch", style: `background:${c}`, "aria-label": `Color ${c}`, "aria-pressed": String(i === 0) })))),
        h("div", { class: "field" }, h("label", {}, "Animation layer"), h("select", {}, h("option", {}, "None"), h("option", {}, "Matrix Rain behind digits"), h("option", {}, "Retro Fire inside digits")))] : null,
      h("div", { class: "field" }, h("label", {}, "Show on"), h("div", { class: "row" }, h("select", { style: "flex:1" }, h("option", {}, "Desk Panel"), h("option", { disabled: true }, "Pixel 4a (no pixel content)")), h("button", { class: "btn primary", onclick: () => showOnLed(k) }, "Show"))),
      h("p", { class: "xs faint", style: "margin:-12px 0 20px" }, "Shows until the scene changes. To make it last, use it in a scene."),
      h("div", { class: "row wrap" }, h("button", { class: "btn", onclick: (e) => menu(e.currentTarget, [{ label: "Use as LED content in" }, ...D.scenes.filter((s) => s.id !== "night").map((s) => ({ text: s.label, fn: () => toast(`${n} is now the ${s.label} scene's LED content`) }))]) }, "Use in scene", icon("i-chevd", "sm")),
        h("button", { class: "btn", "aria-pressed": String(pinned), onclick: () => { if (pinned) D.library.pinned.splice(D.library.pinned.indexOf(k), 1); else D.library.pinned.push(k); libInspector(k, n); toast(pinned ? "Unpinned from Home" : "Pinned to Home"); } }, icon("i-pin", "sm"), pinned ? "Pinned" : "Pin to Home"))));
  }

  // ---------------------------------------------------------------- STUDIO
  let pix = null;
  function viewStudio(v) {
    renderToolbar("Studio", [h("button", { class: "btn primary", onclick: () => { log("LED: Untitled art", "By you · Desk Panel only · until the scene changes"); toast("Art on Desk Panel until the scene changes", { label: "Save to Library", fn: () => toast("Saved to My creations") }); } }, icon("i-send", "sm"), "Show on Desk Panel")],
      { label: "Library", fn: () => go("library") });
    v.classList.add("flush");
    const st = S.studio;
    const tools = [["pencil", "Pencil (B)", "i-pencil"], ["eraser", "Eraser (E)", "i-eraser"], ["line", "Line (L)", "i-line"], ["rect", "Rectangle (R)", "i-rect"], ["fill", "Fill (G)", "i-fill"], ["pick", "Pick color (I)", "i-pick"]];
    const canvas = h("canvas", { id: "pixelCanvas", width: 64, height: 64, "aria-label": "64 by 64 pixel canvas" });
    const modes = [["draw", "Draw"], ["animate", "Animate"], ["import", "Import"], ["text", "Text & QR"], ["generate", "Generate"]];
    const grid = h("div", { class: "studio" },
      h("div", { class: "studio-bar" }, h("div", { class: "seg", role: "tablist" }, ...modes.map(([id, l]) => h("button", { role: "tab", "aria-selected": String(st.mode === id), onclick: () => { st.mode = id; render(); } }, l))),
        h("span", { class: "spacer" }), h("button", { class: "btn sm icon", "aria-label": "Undo", title: "Undo (⌘Z)" }, icon("i-undo", "sm")), h("button", { class: "btn sm icon", "aria-label": "Redo", title: "Redo (⇧⌘Z)" }, icon("i-redo", "sm"))),
      h("div", { class: "tool-rail", role: "toolbar", "aria-label": "Tools", "aria-orientation": "vertical" }, ...tools.map(([id, l, ic]) => h("button", { "aria-label": l, title: l, "aria-pressed": String(st.tool === id), onclick: () => { st.tool = id; render(); } }, icon(ic)))),
      h("div", { class: "canvas-wrap" }, st.mode === "draw" || st.mode === "animate" ? canvas :
        h("div", { class: "empty" }, h("h3", {}, modes.find((m) => m[0] === st.mode)[1]), h("p", { class: "small" }, { import: "Photo, video (FFmpeg) and image sequences → 64×64. Today in Create › Photo / Video.", text: "Scrolling text, neon signs and offline QR codes. Today in Create › Scroll Text & QR and Animate › Neon Sign.", generate: "Procedural effects and pixel avatars. Today in Create › FX & Avatar." }[st.mode] || ""))),
      h("div", { class: "studio-props" },
        h("div", { class: "field" }, h("span", { class: "field-label" }, "Color"), h("div", { class: "swatches" }, ...["#000000", "#ffffff", "#ef4444", "#f97316", "#facc15", "#22c55e", "#06b6d4", "#3b82f6", "#a855f7", "#ec4899", "#64748b", "#7c2d12"].map((c) => h("button", { class: "swatch", style: `background:${c}`, "aria-label": c, "aria-pressed": String(st.color === c), onclick: () => { st.color = c; render(); } })))),
        h("div", { class: "field" }, h("span", { class: "field-label" }, "Brush"), h("div", { class: "seg" }, h("button", { "aria-selected": "true" }, "1 px"), h("button", { "aria-selected": "false" }, "2 px"), h("button", { "aria-selected": "false" }, "3 px"))),
        h("div", { class: "field" }, h("span", { class: "field-label" }, "Canvas"), h("label", { class: "row small" }, h("button", { class: "switch", role: "switch", "aria-checked": String(st.grid), "aria-label": "Pixel grid", onclick: () => { st.grid = !st.grid; render(); } }), "Pixel grid"),
          h("label", { class: "row small" }, h("button", { class: "switch", role: "switch", "aria-checked": "false", "aria-label": "Mirror drawing" }), "Mirror drawing")),
        h("hr", { class: "divider" }),
        h("div", { class: "field" }, h("span", { class: "field-label" }, "Start from"), h("div", { class: "row wrap" }, h("button", { class: "btn sm" }, "Template"), h("button", { class: "btn sm" }, "Emoji"), h("button", { class: "btn sm" }, "Photo"))),
        h("button", { class: "btn", style: "width:100%;justify-content:center", onclick: () => toast("Saved to My creations") }, "Save to Library")),
      st.mode === "animate" ? h("div", { class: "frames", role: "listbox", "aria-label": "Frames" }, ...[1, 2, 3].map((n) => h("div", { class: "frame", role: "option", "aria-selected": String(n === 1), "aria-label": `Frame ${n}` })), h("button", { class: "btn sm" }, icon("i-plus", "sm"), "Frame"), h("span", { class: "spacer" }), h("span", { class: "small faint" }, "8 fps · onion skin")) : null);
    v.append(grid);
    setupCanvas(canvas);
  }
  function setupCanvas(c) {
    if (!c.getContext) return;
    const ctx = c.getContext("2d");
    if (!pix) { pix = new Array(64 * 64).fill(null); for (let i = 0; i < 64; i++) { pix[20 * 64 + i] = null; } seedArt(); }
    const draw = () => {
      ctx.fillStyle = "#000"; ctx.fillRect(0, 0, 64, 64);
      pix.forEach((col, i) => { if (col) { ctx.fillStyle = col; ctx.fillRect(i % 64, Math.floor(i / 64), 1, 1); } });
      if (S.studio.grid) { ctx.fillStyle = "rgba(255,255,255,0.04)"; for (let i = 0; i < 64; i += 8) { ctx.fillRect(i, 0, 0.05, 64); ctx.fillRect(0, i, 64, 0.05); } }
    };
    const at = (e) => { const r = c.getBoundingClientRect(); return [Math.floor((e.clientX - r.left) / r.width * 64), Math.floor((e.clientY - r.top) / r.height * 64)]; };
    const paint = (e) => {
      const [x, y] = at(e); if (x < 0 || y < 0 || x > 63 || y > 63) return;
      const t = S.studio.tool;
      if (t === "fill") { flood(x, y, S.studio.color); }
      else if (t === "pick") { const col = pix[y * 64 + x]; if (col) { S.studio.color = col; render(); } return; }
      else pix[y * 64 + x] = t === "eraser" ? null : S.studio.color;
      draw();
    };
    let down = false;
    c.addEventListener("pointerdown", (e) => { down = true; c.setPointerCapture(e.pointerId); paint(e); });
    c.addEventListener("pointermove", (e) => { if (down && (S.studio.tool === "pencil" || S.studio.tool === "eraser")) paint(e); });
    c.addEventListener("pointerup", () => { down = false; });
    draw();
  }
  function flood(x, y, col) {
    const target = pix[y * 64 + x]; if (target === col) return;
    const st = [[x, y]];
    while (st.length) { const [a, b] = st.pop(); if (a < 0 || b < 0 || a > 63 || b > 63) continue; const i = b * 64 + a; if (pix[i] !== target) continue; pix[i] = col; st.push([a + 1, b], [a - 1, b], [a, b + 1], [a, b - 1]); }
  }
  function seedArt() {
    const g = ["....##....", "...####...", "..######..", ".##.##.##.", "##########", "..#....#..", ".#.####.#.", "#.#....#.#"];
    g.forEach((row, y) => [...row].forEach((ch, x) => { if (ch === "#") for (let dy = 0; dy < 3; dy++) for (let dx = 0; dx < 3; dx++) pix[(18 + y * 3 + dy) * 64 + (17 + x * 3 + dx)] = "#22c55e"; }));
  }

  // ---------------------------------------------------------------- SETTINGS
  function viewSettings(v) {
    renderToolbar("Settings");
    const groups = [
      ["General", [["Appearance", h("div", { class: "seg" }, ...["Dark", "Light", "Auto"].map((t) => h("button", { "aria-selected": String((document.body.dataset.theme === "light" ? "Light" : "Dark") === t), onclick: () => { if (t !== "Auto") { document.body.dataset.theme = t.toLowerCase(); render(); } } }, t)))],
        ["Open at login", h("button", { class: "switch", role: "switch", "aria-checked": "true", "aria-label": "Open at login" })], ["Menu bar icon", h("button", { class: "switch", role: "switch", "aria-checked": "true", "aria-label": "Menu bar icon" })]]],
      ["Phone & Wi-Fi access", [["Status", h("span", { class: "badge warning" }, "This Mac only · start with --lan for phones")], ["Wi-Fi password", h("div", { class: "row" }, h("input", { type: "text", placeholder: "6+ characters", "aria-label": "Wi-Fi password" }), h("button", { class: "btn" }, "Set password"))], ["Signed-in phones", h("span", { class: "muted" }, "None")], ["Open on a phone", h("button", { class: "btn sm" }, "Show QR code")]]],
      ["Integrations", [["Calendar", h("span", { class: "badge online" }, "Mac calendar allowed")], ["Weather", h("span", { class: "muted" }, "Berlin · Open-Meteo · only the city name is sent")], ["Transit", h("span", { class: "muted" }, "Not set up")], ["Google Home (Matter)", h("span", { class: "muted" }, "Not running · ", h("code", {}, "loy_ctl.sh matter"))], ["Claude Code", h("span", { class: "badge online" }, "Watching 2 sessions")], ["Webhook", h("span", { class: "muted" }, h("code", {}, "POST /api/notify"), " · Test…")]]],
      ["Updates", [["Version", h("span", {}, "4.4.11 · up to date")], ["Check automatically", h("button", { class: "switch", role: "switch", "aria-checked": "true", "aria-label": "Check for updates automatically" })]]],
      ["Advanced", [["Bluetooth profile", h("select", {}, h("option", {}, "Fast (recommended)"), h("option", {}, "Conservative"), h("option", {}, "Safe with ACK"))], ["Benchmark", h("button", { class: "btn sm" }, "Run")], ["Diagnostics", h("button", { class: "btn sm" }, "Packet log…")], ["Simulator", h("button", { class: "btn sm" }, "Connect simulated panel")]]],
    ];
    v.append(h("div", { style: "max-width:760px" }, ...groups.map(([t, rows]) => section(t, h("div", { class: "panel" }, h("ul", { class: "list" }, ...rows.map(([k, c]) => h("li", { class: "list-row" }, h("span", { style: "width:200px;color:var(--text-secondary)" }, k), h("div", { style: "flex:1;display:flex;justify-content:flex-end" }, c)))))))));
  }

  // ---------------------------------------------------------------- palette
  function openPalette() {
    closeOverlay();
    const cmds = [
      ...D.scenes.map((s) => ({ t: `Switch desk to ${s.label}`, fn: () => applyScene(s.id) })),
      { t: S.timer.running ? "Stop focus" : "Start focus (25 min)", fn: () => S.timer.running ? stopTimer() : startTimer() },
      { t: "Resume automatic", fn: resumeAuto },
      ...visibleScreens().map((s) => ({ t: `Open ${s.name}`, fn: () => go("screens", { screenId: s.id }) })),
      ...[["home", "Home"], ["screens", "Screens"], ["automations", "Automations"], ["library", "Library"], ["studio", "Studio"], ["settings", "Settings"]].map(([r, l]) => ({ t: `Go to ${l}`, fn: () => go(r) })),
    ];
    let sel = 0;
    const ul = h("ul", { role: "listbox" });
    const input = h("input", { type: "text", placeholder: "Type a command or scene…", "aria-label": "Command" });
    const draw = () => {
      const q = input.value.toLowerCase(); const list = cmds.filter((c) => c.t.toLowerCase().includes(q));
      sel = Math.min(sel, Math.max(0, list.length - 1));
      ul.replaceChildren(...list.map((c, i) => h("li", {}, h("button", { "aria-selected": String(i === sel), onclick: () => { closeOverlay(); c.fn(); } }, c.t))));
      return list;
    };
    input.addEventListener("input", () => { sel = 0; draw(); });
    input.addEventListener("keydown", (e) => {
      const list = draw();
      if (e.key === "ArrowDown") { sel = Math.min(list.length - 1, sel + 1); draw(); e.preventDefault(); }
      if (e.key === "ArrowUp") { sel = Math.max(0, sel - 1); draw(); e.preventDefault(); }
      if (e.key === "Enter" && list[sel]) { closeOverlay(); list[sel].fn(); }
    });
    const p = h("div", { class: "palette", onclick: (e) => { if (e.target === p) closeOverlay(); } }, h("div", { class: "palette-box", role: "dialog", "aria-label": "Commands" }, input, ul));
    overlay().append(p); draw(); input.focus();
  }

  // ---------------------------------------------------------------- render
  function render(keepInspector) {
    renderNav();
    const v = document.getElementById("view");
    v.className = "view"; v.replaceChildren();
    if (!keepInspector && !["automations", "library"].includes(S.route)) closeInspector();
    ({ home: viewHome, screens: viewScreens, builder: viewBuilder, automations: viewAutomations, library: viewLibrary, studio: viewStudio, settings: viewSettings }[S.route] || viewHome)(v);
    document.getElementById("hostDown")?.remove();
    if (S.proto === "hostdown" && S.route !== "settings") {
      const main = document.getElementById("main"); main.style.position = "relative";
      main.append(h("div", { class: "host-down", id: "hostDown" }, h("div", { class: "dialog", role: "alert", style: "text-align:left" },
        h("div", { class: "row" }, h("span", { class: "dot danger" }), h("h2", { style: "margin:0" }, "Can't reach LOY Studio on your Mac")),
        h("p", { class: "muted" }, "This view is the last known state from 14:52. Controls are paused until the Mac answers."),
        h("ul", { class: "small muted", style: "padding-left:18px;line-height:22px" }, h("li", {}, "Is the Mac awake and LOY Studio open?"), h("li", {}, "Is this device on the same Wi-Fi?"), h("li", {}, "Phones need the Mac started with Wi-Fi access (--lan).")),
        h("div", { class: "actions" }, h("span", { class: "small faint", style: "margin-right:auto;align-self:center" }, "Retrying in 5 s"), h("button", { class: "btn primary", onclick: () => { S.proto = "normal"; document.getElementById("protoState").value = "normal"; render(); } }, "Retry now")))));
    }
  }

  function simulateJoin() {
    if (S.joins.length) return;
    S.joins.push({ name: "Galaxy Z Flip 5", kind: "android", code: "482 913" });
    toast("Galaxy Z Flip 5 wants to join", { label: "Review", fn: () => go("screens") });
    render();
  }
  function simulateMeeting() {
    if (S.source.type === "manual" && S.source.until === "keep") {
      log("Meeting rule skipped", "You chose to keep your scene until you change it");
      toast("Meeting started, but you set the desk to keep its scene. Nothing changed.", { label: "Switch anyway", fn: () => applyScene("meeting", "next", "you") });
      return render();
    }
    const before = S.scene;
    S.prevAuto = clone(S.source);
    S.scene = "meeting"; S.source = { type: "rule", rule: "meeting", text: "Calendar: Sprint planning (until 15:30)" }; S.ledOverride = null;
    log("Meeting", "Rule · Calendar event started: Sprint planning (until 15:30)", "meeting");
    toast("Sprint planning started → Meeting on every screen", { label: "End meeting", fn: () => { S.scene = before; S.source = S.prevAuto || S.source; log(sceneOf(before).label, "Rule · Meeting ended, back to the scene from before", before); render(); } });
    render();
  }

  // ---------------------------------------------------------------- boot
  document.getElementById("protoToggle").addEventListener("click", () => {
    const bar = document.getElementById("protoBar"); const open = bar.dataset.open !== "true";
    bar.dataset.open = String(open); document.getElementById("protoToggle").setAttribute("aria-expanded", String(open));
  });
  document.getElementById("protoState").addEventListener("change", (e) => { S.proto = e.target.value; render(); });
  document.getElementById("protoMeeting").addEventListener("click", simulateMeeting);
  document.getElementById("protoJoin").addEventListener("click", simulateJoin);
  document.getElementById("protoTheme").addEventListener("click", () => { document.body.dataset.theme = document.body.dataset.theme === "light" ? "dark" : "light"; });
  window.addEventListener("keydown", (e) => {
    const typing = ["INPUT", "SELECT", "TEXTAREA"].includes(document.activeElement.tagName);
    if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === "k") { e.preventDefault(); openPalette(); return; }
    if (e.key === "Escape") { closeOverlay(); return; }
    if (S.route === "builder" && (e.metaKey || e.ctrlKey) && e.key.toLowerCase() === "z" && !typing) { e.preventDefault(); e.shiftKey ? bRedo() : bUndo(); return; }
    if ((e.metaKey || e.ctrlKey) && /^[1-6]$/.test(e.key)) { e.preventDefault(); go(["home", "screens", "automations", "library", "studio", "settings"][+e.key - 1]); }
  });
  setInterval(() => {
    if (!S.timer.running) return;
    const a = document.getElementById("sideTimer"); if (a) a.textContent = timerText(true);
    const b = document.getElementById("nowTimer"); if (b) b.textContent = timerText();
  }, 1000);
  window.addEventListener("resize", (() => { let t; return () => { clearTimeout(t); t = setTimeout(() => { if (S.route === "screens") render(); }, 150); }; })());
  function fromHash() {
    const hash = location.hash.slice(1); if (!hash) return false;
    const [r, arg] = hash.split("/");
    S.builder = null; closeOverlay(); document.getElementById("toasts").replaceChildren();
    if (r === "builder") { openBuilder(S.screens.find((s) => s.id === (arg || "pixel")), "coding"); return true; }
    S.route = r; S.screenId = r === "screens" ? (arg || null) : S.screenId;
    if (r === "automations" && arg) S.autoTab = arg;
    if (r === "library") { S.libSel = arg || null; S.libTab = arg && arg.startsWith("hw_") ? "clocks" : S.libTab; }
    return false;
  }
  window.addEventListener("hashchange", () => { if (!fromHash()) render(); });
  const viaBuilder = fromHash();
  const st = new URLSearchParams(location.search).get("state");
  if (st) { S.proto = st; document.getElementById("protoState").value = st; }
  if (new URLSearchParams(location.search).get("join")) S.joins.push({ name: "Galaxy Z Flip 5", kind: "android", code: "482 913" });
  if (new URLSearchParams(location.search).get("theme") === "light") document.body.dataset.theme = "light";
  if (!viaBuilder) render();
})();
