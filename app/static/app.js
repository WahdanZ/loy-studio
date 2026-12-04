/* LOY Studio 2.0 — Client Application */
(() => {
  const PALETTES = {
    studio: ["#000000","#ffffff","#ef4444","#f97316","#f59e0b","#10b981","#06b6d4","#3b82f6","#6366f1","#a855f7","#ec4899","#64748b"],
    pico8: ["#000000","#1d2b53","#7e2553","#008751","#ab5236","#5f574f","#c2c3c7","#fff1e8","#ff004d","#ffa300","#ffec27","#00e436","#29adff","#83769c","#ff77a8","#ffccaa"],
    pastel: ["#111827","#f8fafc","#fda4af","#fdba74","#fde047","#86efac","#67e8f9","#93c5fd","#c4b5fd","#f0abfc","#cbd5e1","#475569"],
    mono: ["#000000","#1e293b","#475569","#94a3b8","#e2e8f0","#ffffff","#0ea5e9","#38bdf8","#7dd3fc","#bae6fd"],
  };

  let gridW = 64, gridH = 64;
  let frames = [new Uint8Array(gridW * gridH * 3)];
  let activeFrame = 0;
  let undoStack = [], redoStack = [];
  let currentTool = "pen", currentColor = "#3b82f6";
  let recentColors = ["#3b82f6", "#ef4444", "#10b981", "#ffffff"];
  let isDrawing = false, shapeStart = null, shapeSnapshot = null;
  let zoomScale = 7;
  let playTimer = null, pomoTimer = null, transferPoll = null;
  let connected = false;
  let recentSent = [];
  let draggedFrameIdx = null;
  let floatingItem = null; // { type: 'text'|'emoji', text, cx, cy, size, color, anim }
  let floatingPhase = 0;
  let floatingTimer = null;
  let isDraggingFloat = false;
  let floatDragOffset = [0, 0];

  const canvas = document.getElementById("pixelCanvas");
  const ctx = canvas.getContext("2d");
  const homeCanvas = document.getElementById("homePreview");
  const homeCtx = homeCanvas.getContext("2d");

  const $ = (id) => document.getElementById(id);

  // Escape untrusted text before it goes into innerHTML (BLE names, rule names, history, errors).
  const ESC_MAP = { "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" };
  function esc(v) { return String(v ?? "").replace(/[&<>"']/g, (c) => ESC_MAP[c]); }
  // Only allow http(s)/relative/data:image URLs in src attributes.
  function safeUrl(u) {
    const s = String(u ?? "");
    return /^(https?:\/\/|\/|data:image\/)/i.test(s) ? esc(s) : "";
  }

  function toast(msg) {
    const el = $("toast");
    el.textContent = msg;
    el.classList.remove("hidden");
    clearTimeout(el._t);
    el._t = setTimeout(() => el.classList.add("hidden"), 2600);
  }

  function hexToRgb(hex) {
    const h = hex.replace("#", "");
    return [parseInt(h.slice(0, 2), 16), parseInt(h.slice(2, 4), 16), parseInt(h.slice(4, 6), 16)];
  }
  function rgbToHex(r, g, b) {
    return "#" + [r, g, b].map((v) => v.toString(16).padStart(2, "0")).join("");
  }
  function bytesToBase64(bytes) {
    let bin = "";
    for (let i = 0; i < bytes.length; i++) bin += String.fromCharCode(bytes[i]);
    return btoa(bin);
  }
  function base64ToBytes(b64) {
    const bin = atob(b64);
    const out = new Uint8Array(bin.length);
    for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
    return out;
  }

  function getLanToken() {
    try { return localStorage.getItem("loy_lan_token") || ""; } catch (_) { return ""; }
  }
  function setLanToken(tok) {
    try {
      if (tok) localStorage.setItem("loy_lan_token", tok);
      else localStorage.removeItem("loy_lan_token");
    } catch (_) {}
  }
  function showAuthModal(msg) {
    if ($("authModal")) $("authModal").classList.remove("hidden");
    if ($("offlineBanner")) $("offlineBanner").classList.add("hidden");
    if ($("authError")) {
      $("authError").textContent = msg || "";
      $("authError").classList.toggle("hidden", !msg);
    }
    setTimeout(() => $("authPwdInput")?.focus(), 50);
  }
  function hideAuthModal() {
    if ($("authModal")) $("authModal").classList.add("hidden");
  }

  async function api(path, opts = {}) {
    const tok = getLanToken();
    const headers = { "Content-Type": "application/json", ...(opts.headers || {}) };
    if (tok) headers["X-LOY-Token"] = tok;
    const res = await fetch(path, { ...opts, headers });
    const text = await res.text();
    let data = {};
    try { data = text ? JSON.parse(text) : {}; } catch (_) { data = { error: text || `HTTP ${res.status}` }; }
    if (res.status === 401 && data.auth_required) {
      setLanToken("");
      showAuthModal("");
      throw new Error("Password required");
    }
    if (!res.ok) throw new Error(data.error || `HTTP ${res.status}`);
    return data;
  }

  function recordSent(label) {
    recentSent.unshift(`${new Date().toLocaleTimeString()} — ${label}`);
    recentSent = recentSent.slice(0, 8);
    $("homeRecent").innerHTML = recentSent.map((s) => `<div style="padding:4px 0;border-bottom:1px solid var(--border);">${esc(s)}</div>`).join("");
  }

  // ---------------- Navigation & Hash Router (P2-02) ----------------
  const LEGACY_WS_TO_ROUTE = {
    wsHome: "home",
    wsDesk: "screens",
    wsExplore: "library",
    wsLibrary: "library/saved",
    wsCreate: "studio",
    wsLive: "automations",
    wsSchedule: "automations/schedule",
    wsDevice: "settings",
  };
  const ROUTE_META = {
    home: { ws: "wsHome", title: "Home" },
    screens: { ws: "wsDesk", title: "Screens" },
    automations: { ws: "wsLive", title: "Automations" },
    library: { ws: "wsExplore", title: "Library" },
    studio: { ws: "wsCreate", title: "Create", nav: "library" }, // Create lives under Library
    settings: { ws: "wsDevice", title: "Settings" },
  };
  let currentRoute = "home";

  function parseRoute(raw) {
    const clean = String(raw || "").replace(/^#\/?/, "").trim();
    if (!clean) return { base: "home", sub: "" };
    if (LEGACY_WS_TO_ROUTE[clean]) return parseRoute(LEGACY_WS_TO_ROUTE[clean]);
    const [baseRaw, ...rest] = clean.split("/");
    const base = ROUTE_META[baseRaw] ? baseRaw : "home";
    return { base, sub: rest.join("/") };
  }

  function activateSubPane(selector, attr, targetId) {
    const btn = document.querySelector(`${selector}[${attr}="${targetId}"]`);
    if (btn) btn.click();
  }

  async function navigate(routeInput, { pushHash = true } = {}) {
    const { base, sub } = parseRoute(routeInput);
    if (window.LOYBuilder && window.LOYBuilder.isOpen() && base !== "screens") {
      const ok = await window.LOYBuilder.requestClose(false);
      if (!ok) return;
    }
    const fullRoute = sub ? `${base}/${sub}` : base;
    currentRoute = fullRoute;
    const meta = ROUTE_META[base] || ROUTE_META.home;
    const wsId = meta.ws;

    if (window.LOYUI) window.LOYUI.closeInspector();
    document.querySelectorAll(".workspace").forEach((el) => el.classList.toggle("active", el.id === wsId));
    const navBase = meta.nav || base;
    document.querySelectorAll("[data-route]").forEach((el) => {
      const isCurrent = el.dataset.route === navBase;
      el.classList.toggle("active", isCurrent);
      if (isCurrent) el.setAttribute("aria-current", "page");
      else el.removeAttribute("aria-current");
    });

    $("wsTitle").textContent = meta.title;

    if (base === "screens") {
      if (sub && window.LOYScreens) window.LOYScreens.selectScreen(sub);
      window.LOYDesk?.refresh();
    } else if (base === "library") {
      if (sub === "clocks") activateSubPane(".seg-btn", "data-exp", "expClocks");
      else if (sub === "gifs") activateSubPane(".seg-btn", "data-exp", "expGifs");
      else if (sub === "saved") activateSubPane(".seg-btn", "data-exp", "expLibrary");
      loadExploreGifs();
      loadLibrary();
    } else if (base === "automations") {
      if (sub === "tools") {
        // Tools moved to Studio › Live Widgets; keep old links working.
        navigate("studio");
        setTimeout(() => document.querySelector('.pill[data-sub="subLive"]')?.click(), 60);
        return;
      }
      if (sub === "alerts") activateSubPane(".seg-btn", "data-live", "liveAlerts");
      else if (sub === "activity") activateSubPane(".seg-btn", "data-live", "liveActivity");
      else activateSubPane(".seg-btn", "data-live", "liveRoutines");
      loadWorkSchedule();
      refreshSystemStats();
      window.LOYDesk?.refresh();
      if (sub === "schedule") {
        setTimeout(() => window.LOYAutomations?.openSection("schedule_24h"), 60);
      }
    } else if (base === "settings") {
      refreshDiagnostics();
      loadPhoneConnect();
    } else if (base === "home") {
      renderHomePreview();
      loadLibrary();
      window.LOYDesk?.refresh();
    }

    if (pushHash) {
      const targetHash = `#${fullRoute}`;
      if (window.location.hash !== targetHash) {
        try { window.history.pushState(null, "", targetHash); } catch (_) { window.location.hash = targetHash; }
      }
    }
    window.scrollTo({ top: 0, behavior: "smooth" });
  }

  function switchWorkspace(wsId) {
    navigate(LEGACY_WS_TO_ROUTE[wsId] || wsId || "home");
  }
  window.LOYRouter = { go: navigate, current: () => currentRoute };

  document.querySelectorAll("[data-route]").forEach((b) => (b.onclick = () => navigate(b.dataset.route)));
  document.querySelectorAll("[data-ws]").forEach((b) => {
    if (!b.dataset.route) b.onclick = () => switchWorkspace(b.dataset.ws);
  });
  document.querySelectorAll("[data-jump]").forEach((b) => (b.onclick = () => switchWorkspace(b.dataset.jump)));
  window.addEventListener("hashchange", () => navigate(window.location.hash, { pushHash: false }));
  if (window.location.hash) queueMicrotask(() => navigate(window.location.hash, { pushHash: false }));

  // ---------------- "What moved" Sheet (P2-03) ----------------
  const WHATS_MOVED_KEY = "loy_ux_whats_moved_v5";
  function openWhatsMovedSheet() {
    if (!window.LOYUI) return;
    const { h } = window.LOYUI;
    const markSeen = () => {
      try { localStorage.setItem(WHATS_MOVED_KEY, "1"); } catch (_) { /* ignore */ }
    };
    const rows = [
      ["Now Playing", "Home"],
      ["Displays", "Screens"],
      ["Auto Routines & 24h Schedule", "Automations"],
      ["Gallery & My Library", "Library"],
      ["Create Studio", "Library › Create"],
      ["Device & Phone QR", "Settings"],
    ];
    let close = null;
    const content = h("div", {},
      h("p", { class: "ui-dialog-body" }, "LOY Studio's navigation is now organized around your desk and your creative tools. Every feature is still here:"),
      h("ul", { class: "ui-moved-list" },
        ...rows.map(([from, to]) => h("li", {},
          h("span", { class: "muted" }, from),
          h("span", { "aria-hidden": "true" }, "→"),
          h("strong", {}, to),
        )),
      ),
      h("div", { class: "ui-dialog-actions" },
        h("button", { type: "button", class: "btn primary", onclick: () => { markSeen(); if (close) close(); } }, "Got it"),
      ),
    );
    close = window.LOYUI.sheet({ title: "What moved in LOY Studio", content, onClose: markSeen });
  }
  try {
    if (localStorage.getItem(WHATS_MOVED_KEY) !== "1") {
      setTimeout(openWhatsMovedSheet, 350);
    }
  } catch (_) { /* restricted storage */ }

  // ---------------- Theme (Dark / Light) ----------------
  function syncThemeButtons(t) {
    if ($("btnThemeDark")) $("btnThemeDark").setAttribute("aria-selected", t === "dark" ? "true" : "false");
    if ($("btnThemeLight")) $("btnThemeLight").setAttribute("aria-selected", t === "light" ? "true" : "false");
  }
  function applyTheme(theme) {
    const t = theme === "light" ? "light" : "dark";
    document.documentElement.dataset.theme = t;
    syncThemeButtons(t);
    try { localStorage.setItem("loy_theme", t); } catch (_) { /* ignore */ }
  }
  function toggleTheme() {
    applyTheme(document.documentElement.dataset.theme === "light" ? "dark" : "light");
    toast(`Appearance: ${document.documentElement.dataset.theme === "light" ? "Light" : "Dark"}`);
  }
  if ($("btnThemeDark")) $("btnThemeDark").onclick = () => applyTheme("dark");
  if ($("btnThemeLight")) $("btnThemeLight").onclick = () => applyTheme("light");
  try {
    const savedTheme = localStorage.getItem("loy_theme");
    applyTheme(savedTheme === "light" ? "light" : "dark");
  } catch (_) { syncThemeButtons("dark"); }

  // ---------------- Command Palette ⌘K (P2-04) ----------------
  function openPalette() {
    if (!window.LOYUI) return;
    const { h } = window.LOYUI;
    const trigger = document.activeElement instanceof HTMLElement ? document.activeElement : null;
    const commands = [
      { label: "Go to Home", cat: "Navigate", fn: () => navigate("home") },
      { label: "Go to Screens", cat: "Navigate", fn: () => navigate("screens") },
      { label: "Go to Automations", cat: "Navigate", fn: () => navigate("automations") },
      { label: "Go to 24h Schedule", cat: "Navigate", fn: () => navigate("automations/schedule") },
      { label: "Go to Library", cat: "Navigate", fn: () => navigate("library") },
      { label: "Go to Create (Library)", cat: "Navigate", fn: () => navigate("studio") },
      { label: "Go to Settings", cat: "Navigate", fn: () => navigate("settings") },
      ...["coding", "meeting", "focus", "break", "away", "night"].map((id) => ({
        label: `Switch scene: ${id[0].toUpperCase() + id.slice(1)}`,
        cat: "Scene",
        fn: () => api("/api/desk/admin/scene", { method: "POST", body: JSON.stringify({ scene: id }) })
          .then(() => toast(`Scene: ${id[0].toUpperCase() + id.slice(1)}`))
          .catch((e) => toast(e.message)),
      })),
      {
        label: "Start Focus Timer (25m)",
        cat: "Focus",
        fn: () => api("/api/desk/admin/timer", { method: "POST", body: JSON.stringify({ action: "start", focusMin: 25 }) })
          .then(() => toast("Focus started (25m) on all screens"))
          .catch((e) => toast(e.message)),
      },
      {
        label: "Stop Focus Timer",
        cat: "Focus",
        fn: () => api("/api/desk/admin/timer", { method: "POST", body: JSON.stringify({ action: "stop" }) })
          .then(() => toast("Focus timer stopped"))
          .catch((e) => toast(e.message)),
      },
      { label: "Connect Simulator Display", cat: "Device", fn: () => $("btnQuickMock")?.click() },
      { label: "Toggle Light / Dark appearance", cat: "Appearance", fn: () => toggleTheme() },
      { label: "Show What Moved guide", cat: "Help", fn: () => openWhatsMovedSheet() },
    ];

    let query = "";
    let sel = 0;
    const listEl = h("ul", { role: "listbox", "aria-label": "Commands" });
    const inputEl = h("input", { type: "text", placeholder: "Type a command, scene, or workspace…", "aria-label": "Search commands" });

    let back = null;
    const cleanup = () => document.removeEventListener("keydown", onKey, true);
    const close = () => {
      window.LOYUI.closeOverlay();
      if (trigger && typeof trigger.focus === "function" && document.contains(trigger)) trigger.focus();
    };

    const filtered = () => {
      const q = query.trim().toLowerCase();
      return q ? commands.filter((c) => c.label.toLowerCase().includes(q) || c.cat.toLowerCase().includes(q)) : commands;
    };

    const renderList = () => {
      const items = filtered();
      if (sel >= items.length) sel = Math.max(0, items.length - 1);
      listEl.replaceChildren(...items.map((item, idx) => h("li", {},
        h("button", {
          type: "button",
          role: "option",
          "aria-selected": idx === sel ? "true" : "false",
          onclick: () => { close(); item.fn(); },
        }, h("span", {}, item.label), h("span", { class: "pal-cat" }, item.cat)),
      )));
    };

    const onKey = (e) => {
      const items = filtered();
      if (e.key === "Escape") { e.preventDefault(); e.stopPropagation(); close(); }
      else if (e.key === "ArrowDown" && items.length) { e.preventDefault(); sel = (sel + 1) % items.length; renderList(); }
      else if (e.key === "ArrowUp" && items.length) { e.preventDefault(); sel = (sel - 1 + items.length) % items.length; renderList(); }
      else if (e.key === "Enter" && items[sel]) { e.preventDefault(); const fn = items[sel].fn; close(); fn(); }
    };

    inputEl.addEventListener("input", () => { query = inputEl.value; sel = 0; renderList(); });
    document.addEventListener("keydown", onKey, true);

    const closeBtn = h("button", { type: "button", class: "btn sm ghost", "aria-label": "Close search", style: "margin-right:8px;", onclick: close }, window.LOYUI.icon("i-x", "sm"));
    const headerRow = h("div", { style: "display:flex;align-items:center;border-bottom:1px solid var(--border-subtle);" }, inputEl, closeBtn);
    inputEl.style.borderBottom = "0";
    back = h("div", { class: "ui-palette-back", onclick: (e) => { if (e.target === back) close(); } },
      h("div", { class: "ui-palette", role: "dialog", "aria-modal": "true", "aria-label": "Command palette" }, headerRow, listEl),
    );
    window.LOYUI.openOverlay(back, cleanup);
    renderList();
    inputEl.focus();
  }
  if ($("btnOpenPalette")) $("btnOpenPalette").onclick = openPalette;
  window.addEventListener("keydown", (e) => {
    if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === "k") {
      e.preventDefault();
      openPalette();
      return;
    }
    if ((e.metaKey || e.ctrlKey) && !e.shiftKey && !e.altKey) {
      const routeByNum = { "1": "home", "2": "screens", "3": "automations", "4": "library", "5": "studio", "6": "settings" };
      if (routeByNum[e.key]) {
        e.preventDefault();
        navigate(routeByNum[e.key]);
      }
    }
  });

  // Explore 3-way segmented tabs (Live Clocks | GIFs | My Library)
  document.querySelectorAll(".seg-btn[data-exp]").forEach((btn) => {
    btn.onclick = () => {
      document.querySelectorAll(".seg-btn[data-exp]").forEach((x) => x.classList.remove("active"));
      document.querySelectorAll(".exp-pane").forEach((x) => x.classList.remove("active"));
      btn.classList.add("active");
      const pane = $(btn.dataset.exp);
      if (pane) pane.classList.add("active");
    };
  });

  // Library ⇄ Create tabs live in two workspaces: these buttons switch route instead of pane.
  document.querySelectorAll(".seg-btn[data-go]").forEach((btn) => {
    btn.onclick = () => navigate(btn.dataset.go);
  });

  // Automations segmented tabs (Rules | Alerts | Activity)
  document.querySelectorAll(".seg-btn[data-live]").forEach((btn) => {
    btn.onclick = () => {
      document.querySelectorAll(".seg-btn[data-live]").forEach((x) => x.classList.remove("active"));
      document.querySelectorAll(".live-pane").forEach((x) => x.classList.remove("active"));
      btn.classList.add("active");
      const pane = $(btn.dataset.live);
      if (pane) pane.classList.add("active");
    };
  });

  // Empty Canvas "Start from…" shortcuts
  function updateCanvasStartPanel() {
    const panel = $("canvasStartPanel");
    if (!panel) return;
    if (floatingItem) { panel.classList.add("hidden"); return; }
    const buf = frames[activeFrame];
    let hasInk = false;
    if (buf) {
      for (let i = 0; i < buf.length; i++) {
        if (buf[i] !== 0) { hasInk = true; break; }
      }
    }
    panel.classList.toggle("hidden", hasInk);
  }
  document.querySelectorAll("[data-start-sub]").forEach((btn) => {
    btn.onclick = () => {
      const subId = btn.dataset.startSub;
      const pill = document.querySelector(`.pill[data-sub="${subId}"]`);
      if (pill) pill.click();
    };
  });

  // Per-tile upload progress helper driven by "transfer_update" WebSocket events
  let activeSendingTile = null;
  function setTileProgressText(el, text) {
    if (!el) return;
    let badge = el.querySelector(".tile-progress");
    if (!badge) {
      badge = document.createElement("span");
      badge.className = "tile-progress";
      el.appendChild(badge);
    }
    badge.textContent = text;
  }
  async function withTileProgress(el, fn) {
    if (activeSendingTile && activeSendingTile !== el) {
      activeSendingTile.classList.remove("sending");
      activeSendingTile.querySelector(".tile-progress")?.remove();
    }
    activeSendingTile = el || null;
    if (el) {
      el.classList.add("sending");
      setTileProgressText(el, "Sending… 0%");
    }
    try {
      return await fn();
    } finally {
      if (el) {
        el.classList.remove("sending");
        el.querySelector(".tile-progress")?.remove();
      }
      if (activeSendingTile === el) activeSendingTile = null;
    }
  }

  document.querySelectorAll(".pill[data-sub]").forEach((p) => {
    p.onclick = () => {
      document.querySelectorAll(".pill[data-sub]").forEach((x) => x.classList.remove("active"));
      document.querySelectorAll(".sub-pane").forEach((x) => x.classList.remove("active"));
      p.classList.add("active");
      if ($("frameStrip")) $("frameStrip").classList.toggle("hidden", p.dataset.sub !== "subAnim");
      const target = $(p.dataset.sub);
      if (target) {
        target.classList.add("active");
        if (window.innerWidth <= 780 && p.dataset.sub !== "subPixel") {
          setTimeout(() => target.scrollIntoView({ behavior: "smooth", block: "start" }), 40);
        }
      }
    };
  });

  // ---------------- Canvas Rendering & Physical LED Sim ----------------
  function updateCanvasSize() {
    canvas.width = gridW * zoomScale;
    canvas.height = gridH * zoomScale;
    renderCanvas();
  }

  function renderHomePreview() {
    homeCanvas.width = gridW;
    homeCanvas.height = gridH;
    const img = homeCtx.createImageData(gridW, gridH);
    const buf = frames[activeFrame];
    for (let i = 0; i < gridW * gridH; i++) {
      img.data[i * 4] = buf[i * 3];
      img.data[i * 4 + 1] = buf[i * 3 + 1];
      img.data[i * 4 + 2] = buf[i * 3 + 2];
      img.data[i * 4 + 3] = 255;
    }
    homeCtx.putImageData(img, 0, 0);
  }

  function renderCanvas() {
    const showGrid = $("chkGrid").checked;
    const ledSim = $("chkLedSim").checked;
    const onion = $("chkOnion").checked && activeFrame > 0;
    const prevBuf = onion ? frames[activeFrame - 1] : null;
    const baseBuf = frames[activeFrame];
    let buf = baseBuf;
    let floatBox = null;
    if (floatingItem) {
      buf = new Uint8Array(baseBuf);
      floatBox = compositeFloatingGlyph(buf, floatingItem, floatingPhase);
    }

    ctx.fillStyle = "#050608";
    ctx.fillRect(0, 0, canvas.width, canvas.height);

    for (let y = 0; y < gridH; y++) {
      for (let x = 0; x < gridW; x++) {
        const i = (y * gridW + x) * 3;
        let r = buf[i], g = buf[i + 1], b = buf[i + 2];
        if (onion && r === 0 && g === 0 && b === 0) {
          r = Math.floor(prevBuf[i] * 0.25);
          g = Math.floor(prevBuf[i + 1] * 0.25);
          b = Math.floor(prevBuf[i + 2] * 0.25);
        }
        const px = x * zoomScale, py = y * zoomScale;
        if (ledSim && zoomScale >= 5) {
          const rad = (zoomScale - 1.4) / 2;
          ctx.fillStyle = (r + g + b) > 0 ? `rgb(${r},${g},${b})` : "#12151c";
          ctx.beginPath();
          ctx.arc(px + zoomScale / 2, py + zoomScale / 2, Math.max(1, rad), 0, Math.PI * 2);
          ctx.fill();
        } else {
          ctx.fillStyle = `rgb(${r},${g},${b})`;
          ctx.fillRect(px, py, showGrid ? zoomScale - 1 : zoomScale, showGrid ? zoomScale - 1 : zoomScale);
        }
      }
    }
    if (floatBox) {
      ctx.save();
      ctx.strokeStyle = "#38bdf8";
      ctx.lineWidth = 2;
      ctx.setLineDash([5, 4]);
      ctx.strokeRect(
        Math.max(1, floatBox.minX * zoomScale - 2),
        Math.max(1, floatBox.minY * zoomScale - 2),
        Math.max(12, (floatBox.maxX - floatBox.minX + 1) * zoomScale + 4),
        Math.max(12, (floatBox.maxY - floatBox.minY + 1) * zoomScale + 4)
      );
      ctx.restore();
    }
    renderHomePreview();
    updateCanvasStartPanel();
  }

  function saveDraft() {
    try {
      localStorage.setItem("loy_draft_v2", JSON.stringify({ w: gridW, h: gridH, f: bytesToBase64(frames[0]) }));
    } catch (_) {}
  }

  function renderFrameStrip() {
    const strip = $("frameStrip");
    const sb = $("animStoryboardGrid");
    if ($("animFrameBadge")) $("animFrameBadge").textContent = `${frames.length} frame${frames.length === 1 ? "" : "s"}`;
    strip.innerHTML = "";
    if (sb) sb.innerHTML = "";
    frames.forEach((buf, idx) => {
      const makeThumbCanvas = () => {
        const c = document.createElement("canvas");
        c.width = gridW; c.height = gridH;
        const cctx = c.getContext("2d");
        const img = cctx.createImageData(gridW, gridH);
        for (let p = 0; p < gridW * gridH; p++) {
          img.data[p * 4] = buf[p * 3]; img.data[p * 4 + 1] = buf[p * 3 + 1]; img.data[p * 4 + 2] = buf[p * 3 + 2]; img.data[p * 4 + 3] = 255;
        }
        cctx.putImageData(img, 0, 0);
        return c;
      };
      const wrap = document.createElement("div");
      wrap.className = "frame-thumb" + (idx === activeFrame ? " active" : "");
      wrap.draggable = true;
      wrap.ondragstart = () => (draggedFrameIdx = idx);
      wrap.ondragover = (e) => e.preventDefault();
      wrap.ondrop = () => {
        if (draggedFrameIdx === null || draggedFrameIdx === idx) return;
        const [moved] = frames.splice(draggedFrameIdx, 1);
        frames.splice(idx, 0, moved);
        activeFrame = idx;
        draggedFrameIdx = null;
        renderCanvas(); renderFrameStrip();
      };
      wrap.appendChild(makeThumbCanvas());
      const lbl = document.createElement("div");
      lbl.textContent = `#${idx + 1}`;
      wrap.appendChild(lbl);
      wrap.onclick = () => { activeFrame = idx; renderCanvas(); renderFrameStrip(); };
      strip.appendChild(wrap);

      if (sb) {
        const cell = document.createElement("div");
        cell.className = "sb-cell" + (idx === activeFrame ? " active" : "");
        cell.appendChild(makeThumbCanvas());
        const num = document.createElement("span");
        num.className = "sb-num";
        num.textContent = `${idx + 1}`;
        cell.appendChild(num);
        cell.onclick = () => { activeFrame = idx; renderCanvas(); renderFrameStrip(); };
        sb.appendChild(cell);
      }
    });
  }

  // ---------------- Drawing Tools ----------------
  function pushUndo() {
    undoStack.push(new Uint8Array(frames[activeFrame]));
    if (undoStack.length > 40) undoStack.shift();
    redoStack = [];
  }

  function plotBrush(buf, x, y, rgb) {
    const sz = Math.max(1, Math.min(5, Number($("brushSize").value) || 1));
    const half = Math.floor(sz / 2);
    const symX = $("chkSymX").checked, symY = $("chkSymY").checked;
    const pts = [];
    for (let dy = -half; dy < sz - half; dy++) {
      for (let dx = -half; dx < sz - half; dx++) {
        const coords = [[x + dx, y + dy]];
        if (symX) coords.push([gridW - 1 - (x + dx), y + dy]);
        if (symY) coords.push([x + dx, gridH - 1 - (y + dy)]);
        if (symX && symY) coords.push([gridW - 1 - (x + dx), gridH - 1 - (y + dy)]);
        for (const [tx, ty] of coords) {
          if (tx >= 0 && ty >= 0 && tx < gridW && ty < gridH) {
            const off = (ty * gridW + tx) * 3;
            buf[off] = rgb[0]; buf[off + 1] = rgb[1]; buf[off + 2] = rgb[2];
            pts.push([tx, ty]);
          }
        }
      }
    }
    return pts;
  }

  function drawLine(buf, x0, y0, x1, y1, rgb) {
    let dx = Math.abs(x1 - x0), sx = x0 < x1 ? 1 : -1;
    let dy = -Math.abs(y1 - y0), sy = y0 < y1 ? 1 : -1;
    let err = dx + dy;
    while (true) {
      plotBrush(buf, x0, y0, rgb);
      if (x0 === x1 && y0 === y1) break;
      const e2 = 2 * err;
      if (e2 >= dy) { err += dy; x0 += sx; }
      if (e2 <= dx) { err += dx; y0 += sy; }
    }
  }

  function drawShape(buf, tool, x0, y0, x1, y1, rgb) {
    if (tool === "line") return drawLine(buf, x0, y0, x1, y1, rgb);
    const minX = Math.min(x0, x1), maxX = Math.max(x0, x1);
    const minY = Math.min(y0, y1), maxY = Math.max(y0, y1);
    if (tool === "rect") {
      for (let x = minX; x <= maxX; x++) { plotBrush(buf, x, minY, rgb); plotBrush(buf, x, maxY, rgb); }
      for (let y = minY; y <= maxY; y++) { plotBrush(buf, minX, y, rgb); plotBrush(buf, maxX, y, rgb); }
    } else if (tool === "circle") {
      const cx = (minX + maxX) / 2, cy = (minY + maxY) / 2;
      const rx = Math.max(1, (maxX - minX) / 2), ry = Math.max(1, (maxY - minY) / 2);
      for (let a = 0; a < 360; a += 3) {
        const rad = (a * Math.PI) / 180;
        plotBrush(buf, Math.round(cx + rx * Math.cos(rad)), Math.round(cy + ry * Math.sin(rad)), rgb);
      }
    }
  }

  function floodFill(x, y, targetRgb, fillRgb) {
    if (targetRgb.every((v, i) => v === fillRgb[i])) return;
    const buf = frames[activeFrame], q = [[x, y]], seen = new Set();
    while (q.length) {
      const [cx, cy] = q.pop();
      if (cx < 0 || cy < 0 || cx >= gridW || cy >= gridH) continue;
      const key = cy * gridW + cx;
      if (seen.has(key)) continue;
      seen.add(key);
      const off = key * 3;
      if (buf[off] !== targetRgb[0] || buf[off + 1] !== targetRgb[1] || buf[off + 2] !== targetRgb[2]) continue;
      buf[off] = fillRgb[0]; buf[off + 1] = fillRgb[1]; buf[off + 2] = fillRgb[2];
      q.push([cx + 1, cy], [cx - 1, cy], [cx, cy + 1], [cx, cy - 1]);
    }
  }

  function pointerToCell(ev) {
    const rect = canvas.getBoundingClientRect();
    const x = Math.floor(((ev.clientX - rect.left) / rect.width) * gridW);
    const y = Math.floor(((ev.clientY - rect.top) / rect.height) * gridH);
    return [Math.max(0, Math.min(gridW - 1, x)), Math.max(0, Math.min(gridH - 1, y))];
  }

  function setColor(hex) {
    currentColor = hex;
    $("colorPicker").value = hex;
    if (!recentColors.includes(hex)) {
      recentColors.unshift(hex);
      recentColors = recentColors.slice(0, 10);
      renderRecentColors();
    }
    if (floatingItem && floatingItem.type === "text") {
      floatingItem.color = hex;
      renderCanvas();
    }
  }

  let lastDrawPos = null;
  let activeStampEmoji = null;
  const activePointers = new Map(); // pointerId -> { clientX, clientY, startX, startY, x, y, lastPos, moved }
  let pinchState = null; // { startDist, startSize, startCx, startCy, midCellX, midCellY }
  let strokeStartTime = 0;
  let maxTouchCount = 0;

  // Prevent iOS Safari page scroll / rubber-band / pinch-zoom while multi-touch drawing on canvas
  canvas.addEventListener("touchstart", (e) => { e.preventDefault(); }, { passive: false });
  canvas.addEventListener("touchmove", (e) => { e.preventDefault(); }, { passive: false });
  canvas.addEventListener("gesturestart", (e) => { e.preventDefault(); }, { passive: false });

  function getTwoPointers() {
    const arr = Array.from(activePointers.values());
    return arr.length >= 2 ? [arr[0], arr[1]] : null;
  }

  function startFloatPinch() {
    const pair = getTwoPointers();
    if (!pair || !floatingItem) { pinchState = null; return; }
    const [p1, p2] = pair;
    const dist = Math.max(10, Math.hypot(p2.clientX - p1.clientX, p2.clientY - p1.clientY));
    pinchState = {
      startDist: dist,
      startSize: floatingItem.size,
      startCx: floatingItem.cx,
      startCy: floatingItem.cy,
      midCellX: (p1.x + p2.x) / 2,
      midCellY: (p1.y + p2.y) / 2,
    };
  }

  canvas.addEventListener("pointerdown", (e) => {
    e.preventDefault();
    try { canvas.setPointerCapture(e.pointerId); } catch (_) {}
    const [x, y] = pointerToCell(e);
    activePointers.set(e.pointerId, {
      clientX: e.clientX, clientY: e.clientY,
      startX: e.clientX, startY: e.clientY,
      x, y, lastPos: [x, y], moved: false,
    });
    if (activePointers.size === 1) {
      strokeStartTime = Date.now();
      maxTouchCount = 1;
    } else {
      maxTouchCount = Math.max(maxTouchCount, activePointers.size);
    }

    if (floatingItem) {
      isDraggingFloat = true;
      if (activePointers.size === 1) {
        pinchState = null;
        floatDragOffset = [x - floatingItem.cx, y - floatingItem.cy];
      } else if (activePointers.size === 2) {
        startFloatPinch();
      }
      return;
    }

    const buf = frames[activeFrame];
    if (currentTool === "picker") {
      const off = (y * gridW + x) * 3;
      setColor(rgbToHex(buf[off], buf[off + 1], buf[off + 2]));
      selectTool("pen");
      activePointers.delete(e.pointerId);
      return;
    }
    if ($("chkTapPlace")?.checked && activeStampEmoji) {
      stampGlyphToCanvas(activeStampEmoji, x, y, Number($("stampSize")?.value) || 32, null);
      activePointers.delete(e.pointerId);
      return;
    }
    if (activePointers.size === 1) {
      pushUndo();
      isDrawing = true;
    }
    lastDrawPos = [x, y];
    const rgb = currentTool === "eraser" ? [0, 0, 0] : hexToRgb(currentColor);
    if (currentTool === "fill") {
      const off = (y * gridW + x) * 3;
      floodFill(x, y, [buf[off], buf[off + 1], buf[off + 2]], rgb);
      isDrawing = false; lastDrawPos = null;
      activePointers.clear();
      renderCanvas(); renderFrameStrip(); saveDraft();
      return;
    }
    if (["line", "rect", "circle"].includes(currentTool)) {
      if (activePointers.size === 1) {
        shapeStart = [x, y];
        shapeSnapshot = new Uint8Array(buf);
      }
      return;
    }
    const pts = plotBrush(buf, x, y, rgb);
    if (connected && $("chkLiveDraw").checked && pts.length) {
      api("/api/control", { method: "POST", body: JSON.stringify({ action: "rt_pixel", pixels: pts, color: rgbToHex(...rgb) }) }).catch(() => {});
    }
    renderCanvas();
  });

  canvas.addEventListener("pointermove", (e) => {
    const p = activePointers.get(e.pointerId);
    if (!p) return;
    e.preventDefault();
    const [x, y] = pointerToCell(e);
    p.clientX = e.clientX;
    p.clientY = e.clientY;
    if (Math.hypot(e.clientX - p.startX, e.clientY - p.startY) > 10) p.moved = true;
    p.x = x;
    p.y = y;

    if (isDraggingFloat && floatingItem) {
      if (activePointers.size >= 2 && pinchState) {
        const pair = getTwoPointers();
        if (pair) {
          const [p1, p2] = pair;
          const dist = Math.max(10, Math.hypot(p2.clientX - p1.clientX, p2.clientY - p1.clientY));
          floatingItem.size = Math.max(10, Math.min(58, Math.round(pinchState.startSize * (dist / pinchState.startDist))));
          const curMidX = (p1.x + p2.x) / 2;
          const curMidY = (p1.y + p2.y) / 2;
          floatingItem.cx = Math.max(2, Math.min(gridW - 2, Math.round(pinchState.startCx + (curMidX - pinchState.midCellX))));
          floatingItem.cy = Math.max(2, Math.min(gridH - 2, Math.round(pinchState.startCy + (curMidY - pinchState.midCellY))));
          renderCanvas();
        }
      } else if (activePointers.size === 1) {
        floatingItem.cx = Math.max(2, Math.min(gridW - 2, x - floatDragOffset[0]));
        floatingItem.cy = Math.max(2, Math.min(gridH - 2, y - floatDragOffset[1]));
        renderCanvas();
      }
      return;
    }

    if (!isDrawing) return;
    const rgb = currentTool === "eraser" ? [0, 0, 0] : hexToRgb(currentColor);
    if (shapeStart && shapeSnapshot) {
      frames[activeFrame] = new Uint8Array(shapeSnapshot);
      drawShape(frames[activeFrame], currentTool, shapeStart[0], shapeStart[1], x, y, rgb);
      renderCanvas();
      return;
    }
    if (p.lastPos && (p.lastPos[0] !== x || p.lastPos[1] !== y)) {
      drawLine(frames[activeFrame], p.lastPos[0], p.lastPos[1], x, y, rgb);
    } else {
      plotBrush(frames[activeFrame], x, y, rgb);
    }
    p.lastPos = [x, y];
    lastDrawPos = [x, y];
    if (connected && $("chkLiveDraw").checked) {
      api("/api/control", { method: "POST", body: JSON.stringify({ action: "rt_pixel", pixels: [[x, y]], color: rgbToHex(...rgb) }) }).catch(() => {});
    }
    renderCanvas();
  });

  function finishStroke(e) {
    const ended = e ? activePointers.get(e.pointerId) : null;
    const anyMoved = Array.from(activePointers.values()).some((pt) => pt.moved);
    if (e) activePointers.delete(e.pointerId);
    else activePointers.clear();

    if (isDraggingFloat && floatingItem) {
      if (activePointers.size === 1) {
        // Seamless handoff from 2-finger pinch back to 1-finger drag
        pinchState = null;
        const rem = Array.from(activePointers.values())[0];
        floatDragOffset = [rem.x - floatingItem.cx, rem.y - floatingItem.cy];
      } else if (activePointers.size === 0) {
        isDraggingFloat = false;
        pinchState = null;
      }
      return;
    }

    if (activePointers.size > 0) return; // Other fingers still drawing!
    if (!isDrawing) return;
    isDrawing = false; shapeStart = null; shapeSnapshot = null; lastDrawPos = null;

    // Procreate-style quick 2-finger tap = Undo (reverts the tap dots + undoes last stroke!)
    if (maxTouchCount === 2 && !anyMoved && (Date.now() - strokeStartTime) < 260 && ended) {
      if (undoStack.length) {
        frames[activeFrame] = undoStack.pop(); // discard the 2-finger tap dots
        if (undoStack.length) {
          redoStack.push(new Uint8Array(frames[activeFrame]));
          frames[activeFrame] = undoStack.pop(); // undo previous stroke
          toast("2-finger Undo");
        }
        renderCanvas();
      }
    }
    maxTouchCount = 0;
    renderFrameStrip(); saveDraft();
  }
  window.addEventListener("pointerup", finishStroke);
  window.addEventListener("pointercancel", finishStroke);

  function selectTool(t) {
    currentTool = t;
    document.querySelectorAll("[data-tool]").forEach((b) => b.classList.toggle("active", b.dataset.tool === t));
  }
  document.querySelectorAll("[data-tool]").forEach((b) => (b.onclick = () => selectTool(b.dataset.tool)));

  $("btnUndo").onclick = () => {
    if (!undoStack.length) return;
    redoStack.push(new Uint8Array(frames[activeFrame]));
    frames[activeFrame] = undoStack.pop();
    renderCanvas(); renderFrameStrip();
  };
  $("btnRedo").onclick = () => {
    if (!redoStack.length) return;
    undoStack.push(new Uint8Array(frames[activeFrame]));
    frames[activeFrame] = redoStack.pop();
    renderCanvas(); renderFrameStrip();
  };
  $("btnClear").onclick = () => { pushUndo(); frames[activeFrame].fill(0); renderCanvas(); renderFrameStrip(); saveDraft(); };
  $("btnFullscreen").onclick = () => {
    const isFs = $("canvasCard").classList.toggle("fullscreen");
    document.body.style.overflow = isFs ? "hidden" : "";
    if ($("fsBtnLabel")) $("fsBtnLabel").textContent = isFs ? "Done" : "Full Draw";
  };

  // ---------------- Inline Quick Color Strip, Emoji, Text & Pixel Art Stamps ----------------
  const QUICK_FS_COLORS = ["#ffffff", "#ef4444", "#f97316", "#facc15", "#10b981", "#06b6d4", "#3b82f6", "#a855f7", "#ec4899", "#000000"];
  function renderQuickColorBar() {
    const bar = $("fsQuickColors");
    if (!bar) return;
    bar.innerHTML = "";
    QUICK_FS_COLORS.forEach((hex) => {
      const s = document.createElement("button");
      s.type = "button";
      s.className = "swatch" + (hex.toLowerCase() === currentColor.toLowerCase() ? " active" : "");
      s.style.background = hex;
      s.style.flexShrink = "0";
      s.onclick = () => { setColor(hex); renderQuickColorBar(); };
      bar.appendChild(s);
    });
  }
  renderQuickColorBar();

  function compositeFloatingGlyph(buf, item, phaseIdx = 0) {
    const off = document.createElement("canvas");
    off.width = gridW; off.height = gridH;
    const octx = off.getContext("2d");
    octx.clearRect(0, 0, gridW, gridH);
    const t = (phaseIdx % 8) / 8;
    const ang = t * Math.PI * 2;
    let dx = 0, dy = 0, scale = 1, rot = 0;
    if (item.anim === "pulse") {
      scale = 1 + 0.22 * Math.sin(ang);
    } else if (item.anim === "bounce") {
      dy = -Math.abs(Math.sin(ang)) * 7;
      scale = 1 + 0.08 * Math.cos(ang * 2);
    } else if (item.anim === "wiggle") {
      rot = 0.28 * Math.sin(ang);
      dx = 2 * Math.sin(ang);
    } else if (item.anim === "float") {
      dy = Math.sin(ang) * 5;
      dx = Math.cos(ang) * 2;
    } else if (item.anim === "spin") {
      rot = ang;
    } else if (item.anim === "sparkle") {
      scale = 0.92 + 0.16 * Math.abs(Math.sin(ang * 2));
      dy = Math.sin(ang * 2) * 2;
    }
    octx.save();
    octx.translate(item.cx + dx, item.cy + dy);
    if (rot) octx.rotate(rot);
    if (scale !== 1) octx.scale(scale, scale);
    octx.textAlign = "center";
    octx.textBaseline = "middle";
    octx.font = `bold ${item.size}px -apple-system, "Apple Color Emoji", "Segoe UI Emoji", sans-serif`;
    if (item.color) octx.fillStyle = item.color;
    octx.fillText(item.text, 0, 0);
    octx.restore();

    if (item.anim === "sparkle" || item.anim === "float") {
      const sparks = [[-14, -12], [15, -10], [-13, 13], [14, 12]];
      const sp = sparks[phaseIdx % sparks.length];
      octx.fillStyle = "#fde047";
      octx.fillRect(Math.round(item.cx + sp[0]), Math.round(item.cy + sp[1]), 2, 2);
      octx.fillStyle = "#38bdf8";
      const sp2 = sparks[(phaseIdx + 2) % sparks.length];
      octx.fillRect(Math.round(item.cx + sp2[0]), Math.round(item.cy + sp2[1]), 2, 2);
    }

    const data = octx.getImageData(0, 0, gridW, gridH).data;
    let minX = gridW, minY = gridH, maxX = 0, maxY = 0, hit = false;
    for (let y = 0; y < gridH; y++) {
      for (let x = 0; x < gridW; x++) {
        const i = y * gridW + x;
        if (data[i * 4 + 3] >= 90) {
          buf[i * 3] = data[i * 4];
          buf[i * 3 + 1] = data[i * 4 + 1];
          buf[i * 3 + 2] = data[i * 4 + 2];
          if (x < minX) minX = x;
          if (y < minY) minY = y;
          if (x > maxX) maxX = x;
          if (y > maxY) maxY = y;
          hit = true;
        }
      }
    }
    return hit ? { minX, minY, maxX, maxY } : { minX: Math.max(0, item.cx - 8), minY: Math.max(0, item.cy - 8), maxX: Math.min(gridW - 1, item.cx + 8), maxY: Math.min(gridH - 1, item.cy + 8) };
  }

  function updateFloatingTimer() {
    if (floatingTimer) { clearInterval(floatingTimer); floatingTimer = null; }
    floatingPhase = 0;
    if (floatingItem && floatingItem.anim !== "none") {
      floatingTimer = setInterval(() => {
        if (!floatingItem) { clearInterval(floatingTimer); floatingTimer = null; return; }
        floatingPhase = (floatingPhase + 1) % 8;
        renderCanvas();
      }, 115);
    }
  }

  function spawnFloatingItem(type, text, size, color, anim = "none") {
    if (playTimer) { clearInterval(playTimer); playTimer = null; if ($("btnPlayAnim")) $("btnPlayAnim").textContent = "Play"; }
    floatingItem = { type, text, cx: Math.floor(gridW / 2), cy: Math.floor(gridH / 2), size, color, anim };
    if ($("floatingLabel")) $("floatingLabel").textContent = `Drag: ${text}`;
    if ($("selFloatAnim")) $("selFloatAnim").value = anim;
    if ($("floatingItemBar")) $("floatingItemBar").classList.remove("hidden");
    updateFloatingTimer();
    renderCanvas();
    if (window.innerWidth <= 780 && $("canvasCard")) {
      $("canvasCard").scrollIntoView({ behavior: "smooth", block: "start" });
    }
    toast(`Drag "${text}" to position, then tap ✓ Place`);
  }

  function cancelFloatingItem() {
    floatingItem = null;
    isDraggingFloat = false;
    updateFloatingTimer();
    if ($("floatingItemBar")) $("floatingItemBar").classList.add("hidden");
    renderCanvas();
  }

  function commitFloatingItem() {
    if (!floatingItem) return;
    const item = floatingItem;
    floatingItem = null;
    isDraggingFloat = false;
    updateFloatingTimer();
    if ($("floatingItemBar")) $("floatingItemBar").classList.add("hidden");

    if (item.anim === "none") {
      pushUndo();
      compositeFloatingGlyph(frames[activeFrame], item, 0);
      renderCanvas(); renderFrameStrip(); saveDraft();
      toast(`Placed "${item.text}"`);
    } else {
      const total = frames.length > 1 ? frames.length : 8;
      if (frames.length === 1) {
        const base = frames[0];
        frames = Array.from({ length: total }, () => new Uint8Array(base));
      }
      for (let f = 0; f < total; f++) {
        compositeFloatingGlyph(frames[f], item, f);
      }
      activeFrame = 0;
      if ($("gifDelay")) $("gifDelay").value = 110;
      renderCanvas(); renderFrameStrip(); saveDraft();
      // Auto-start preview so user immediately sees their animated artwork!
      if (!playTimer) {
        if ($("btnPlayAnim")) $("btnPlayAnim").textContent = "Stop";
        playTimer = setInterval(() => {
          activeFrame = (activeFrame + 1) % frames.length;
          renderCanvas();
        }, 110);
      }
      toast(`Animated "${item.text}" (${total} frames)! Tap Send Artwork to Display`);
    }
  }

  if ($("btnFloatSmaller")) $("btnFloatSmaller").onclick = () => { if (!floatingItem) return; floatingItem.size = Math.max(10, floatingItem.size - 4); renderCanvas(); };
  if ($("btnFloatBigger")) $("btnFloatBigger").onclick = () => { if (!floatingItem) return; floatingItem.size = Math.min(58, floatingItem.size + 4); renderCanvas(); };
  if ($("selFloatAnim")) $("selFloatAnim").onchange = (e) => { if (!floatingItem) return; floatingItem.anim = e.target.value; updateFloatingTimer(); renderCanvas(); };
  if ($("btnFloatCommit")) $("btnFloatCommit").onclick = commitFloatingItem;
  if ($("btnFloatCancel")) $("btnFloatCancel").onclick = cancelFloatingItem;

  function stampGlyphToCanvas(text, cx, cy, pxSize, tintHex) {
    pushUndo();
    compositeFloatingGlyph(frames[activeFrame], { type: tintHex ? "text" : "emoji", text, cx, cy, size: pxSize, color: tintHex, anim: "none" }, 0);
    renderCanvas(); renderFrameStrip(); saveDraft();
    toast(`Stamped "${text}"`);
  }

  const ANIM_EMOJI_PRESETS = [
    { em: "❤️", label: "Beating Heart", anim: "pulse", size: 36 },
    { em: "🔥", label: "Flicker Fire", anim: "bounce", size: 36 },
    { em: "🚀", label: "Blast Rocket", anim: "float", size: 34 },
    { em: "⭐", label: "Spinning Star", anim: "spin", size: 34 },
    { em: "⚡", label: "Electric Bolt", anim: "sparkle", size: 34 },
    { em: "😎", label: "Bouncing Cool", anim: "bounce", size: 34 },
    { em: "🎉", label: "Party Wiggle", anim: "wiggle", size: 34 },
    { em: "🌈", label: "Rainbow Wave", anim: "float", size: 34 },
  ];

  const EMOJI_STAMPS = ["❤️", "🔥", "⭐", "⚡", "☕", "🎮", "🚀", "😎", "👾", "🎵", "🌙", "🌈", "💎", "🤖", "🐱", "🍕", "✅", "🎉", "💻", "🎧"];
  function initStampStudio() {
    const aGrid = $("animEmojiGrid");
    if (aGrid) {
      aGrid.innerHTML = "";
      ANIM_EMOJI_PRESETS.forEach((p) => {
        const b = document.createElement("button");
        b.type = "button";
        b.className = "anim-emoji-btn";
        b.innerHTML = `<span class="em">${p.em}</span><span>${p.label}</span>`;
        b.onclick = () => spawnFloatingItem("emoji", p.em, p.size, null, p.anim);
        aGrid.appendChild(b);
      });
    }
    const eGrid = $("emojiStampGrid");
    if (eGrid) {
      eGrid.innerHTML = "";
      EMOJI_STAMPS.forEach((em) => {
        const b = document.createElement("button");
        b.type = "button";
        b.className = "emoji-btn";
        b.textContent = em;
        b.onclick = () => {
          activeStampEmoji = em;
          eGrid.querySelectorAll(".emoji-btn").forEach((x) => x.classList.toggle("active", x === b));
          if ($("chkTapPlace")?.checked) {
            toast(`Tap anywhere on canvas to quick-stamp ${em}`);
          } else {
            spawnFloatingItem("emoji", em, Number($("stampSize")?.value) || 32, null, "none");
          }
        };
        eGrid.appendChild(b);
      });
    }
    if ($("btnStampTextCenter")) {
      $("btnStampTextCenter").onclick = () => {
        const txt = ($("stampTextInput")?.value || "").trim();
        if (!txt) return toast("Type text first");
        const sz = Math.min(34, Math.max(12, Math.round((Number($("stampSize")?.value) || 32) * 0.65)));
        spawnFloatingItem("text", txt, sz, currentColor, "none");
      };
    }

    const PIXEL_TEMPLATES = [
      { name: "❤️ Pixel Heart", fn: (b) => { for (let y = 0; y < 64; y++) for (let x = 0; x < 64; x++) { const nx = (x - 32) / 18, ny = (30 - y) / 18; if (((nx*nx + ny*ny - 1)**3 - nx*nx*ny*ny*ny) <= 0) { const i = (y*64+x)*3; b[i]=255; b[i+1]=35; b[i+2]=85; } } } },
      { name: "😊 Cyber Smiley", fn: (b) => { for (let y = 0; y < 64; y++) for (let x = 0; x < 64; x++) { const d = Math.hypot(x-32, y-32); if (d <= 25 && d >= 22) { const i=(y*64+x)*3; b[i]=255; b[i+1]=210; b[i+2]=30; } if (Math.hypot(x-23,y-25)<3.5 || Math.hypot(x-41,y-25)<3.5) { const i=(y*64+x)*3; b[i]=5; b[i+1]=225; b[i+2]=255; } if (y>35 && Math.abs(d-13)<2 && x>20 && x<44) { const i=(y*64+x)*3; b[i]=255; b[i+1]=210; b[i+2]=30; } } } },
      { name: "⚡ Neon Bolt", fn: (b) => { const pts = [[36,6],[18,34],[32,34],[26,58],[46,28],[32,28]]; const c=document.createElement("canvas"); c.width=64; c.height=64; const x=c.getContext("2d"); x.fillStyle="#facc15"; x.beginPath(); pts.forEach(([px,py],i)=>i?x.lineTo(px,py):x.moveTo(px,py)); x.closePath(); x.fill(); const d=x.getImageData(0,0,64,64).data; for(let i=0;i<4096;i++) if(d[i*4+3]>100){ b[i*3]=d[i*4]; b[i*3+1]=d[i*4+1]; b[i*3+2]=d[i*4+2]; } } },
      { name: "👑 Gold Crown", fn: (b) => { const c=document.createElement("canvas"); c.width=64; c.height=64; const x=c.getContext("2d"); x.fillStyle="#fbbf24"; x.beginPath(); x.moveTo(10,48); x.lineTo(10,20); x.lineTo(22,32); x.lineTo(32,14); x.lineTo(42,32); x.lineTo(54,20); x.lineTo(54,48); x.closePath(); x.fill(); x.fillStyle="#ef4444"; x.fillRect(29,36,6,6); x.fillStyle="#06b6d4"; x.fillRect(16,38,5,5); x.fillRect(43,38,5,5); const d=x.getImageData(0,0,64,64).data; for(let i=0;i<4096;i++) if(d[i*4+3]>100){ b[i*3]=d[i*4]; b[i*3+1]=d[i*4+1]; b[i*3+2]=d[i*4+2]; } } },
      { name: "👾 Arcade Ghost", fn: (b) => { const c=document.createElement("canvas"); c.width=64; c.height=64; const x=c.getContext("2d"); x.fillStyle="#ec4899"; x.beginPath(); x.arc(32,26,18,Math.PI,0); x.lineTo(50,52); x.lineTo(42,46); x.lineTo(36,52); x.lineTo(28,46); x.lineTo(22,52); x.lineTo(14,52); x.closePath(); x.fill(); x.fillStyle="#fff"; x.fillRect(22,22,7,9); x.fillRect(35,22,7,9); x.fillStyle="#2563eb"; x.fillRect(25,25,4,5); x.fillRect(38,25,4,5); const d=x.getImageData(0,0,64,64).data; for(let i=0;i<4096;i++) if(d[i*4+3]>100){ b[i*3]=d[i*4]; b[i*3+1]=d[i*4+1]; b[i*3+2]=d[i*4+2]; } } },
      { name: "🌈 Rainbow Arch", fn: (b) => { const cols=[[239,68,68],[249,115,22],[250,204,21],[16,185,129],[6,182,212],[139,92,246]]; for(let y=0;y<52;y++) for(let x=0;x<64;x++){ const r=Math.hypot(x-32,52-y); const band=Math.floor((30-r)/3.5); if(band>=0 && band<cols.length){ const i=(y*64+x)*3; b[i]=cols[band][0]; b[i+1]=cols[band][1]; b[i+2]=cols[band][2]; } } } },
    ];
    const tGrid = $("pixelTemplateGrid");
    if (tGrid) {
      tGrid.innerHTML = "";
      PIXEL_TEMPLATES.forEach((tpl) => {
        const btn = document.createElement("button");
        btn.type = "button";
        btn.className = "btn sm";
        btn.textContent = tpl.name;
        btn.onclick = () => {
          pushUndo();
          frames[activeFrame].fill(0);
          tpl.fn(frames[activeFrame]);
          renderCanvas(); renderFrameStrip(); saveDraft();
          toast(`Loaded ${tpl.name} — draw or remix!`);
        };
        tGrid.appendChild(btn);
      });
    }
  }
  initStampStudio();
  $("btnZoomIn").onclick = () => { zoomScale = Math.min(12, zoomScale + 1); updateCanvasSize(); };
  $("btnZoomOut").onclick = () => { zoomScale = Math.max(3, zoomScale - 1); updateCanvasSize(); };
  ["chkGrid", "chkLedSim", "chkOnion"].forEach((id) => ($(id).onchange = renderCanvas));

  // Canvas Transforms
  $("btnFlipH").onclick = () => {
    pushUndo();
    const src = frames[activeFrame], dst = new Uint8Array(src.length);
    for (let y = 0; y < gridH; y++) for (let x = 0; x < gridW; x++) {
      const si = (y * gridW + x) * 3, di = (y * gridW + (gridW - 1 - x)) * 3;
      dst[di] = src[si]; dst[di + 1] = src[si + 1]; dst[di + 2] = src[si + 2];
    }
    frames[activeFrame] = dst; renderCanvas(); renderFrameStrip();
  };
  $("btnFlipV").onclick = () => {
    pushUndo();
    const src = frames[activeFrame], dst = new Uint8Array(src.length);
    for (let y = 0; y < gridH; y++) for (let x = 0; x < gridW; x++) {
      const si = (y * gridW + x) * 3, di = ((gridH - 1 - y) * gridW + x) * 3;
      dst[di] = src[si]; dst[di + 1] = src[si + 1]; dst[di + 2] = src[si + 2];
    }
    frames[activeFrame] = dst; renderCanvas(); renderFrameStrip();
  };
  $("btnRot90").onclick = () => {
    if (gridW !== gridH) return toast("Rotate 90° requires square canvas");
    pushUndo();
    const src = frames[activeFrame], dst = new Uint8Array(src.length);
    for (let y = 0; y < gridH; y++) for (let x = 0; x < gridW; x++) {
      const si = (y * gridW + x) * 3, di = (x * gridW + (gridH - 1 - y)) * 3;
      dst[di] = src[si]; dst[di + 1] = src[si + 1]; dst[di + 2] = src[si + 2];
    }
    frames[activeFrame] = dst; renderCanvas(); renderFrameStrip();
  };

  // Keyboard shortcuts: Undo/Redo scoped to Create Studio; game keys scoped to controller overlay
  let gameControllerOpen = false;
  function openGameController() {
    if (gameControllerOpen) return;
    gameControllerOpen = true;
    const { h, icon } = window.LOYUI;
    // Runs however the controller closes, also when another overlay (⌘K, a dialog) replaces it,
    // so arrow keys and Esc never keep driving the panel once the controller is gone.
    const cleanup = () => {
      gameControllerOpen = false;
      document.removeEventListener("keydown", onGameKey, true);
    };
    const close = () => {
      if (!gameControllerOpen) return;
      window.LOYUI.closeOverlay();
    };
    const sendOpt = (opt) => {
      sendCtrl({ action: "game_opt", opt });
      if (opt === "exit") close();
    };
    const onGameKey = (e) => {
      const map = { ArrowUp: "up", ArrowDown: "down", ArrowLeft: "left", ArrowRight: "right", Enter: "start", Escape: "exit" };
      if (!map[e.key]) return;
      e.preventDefault();
      e.stopPropagation();
      sendOpt(map[e.key]);
    };
    document.addEventListener("keydown", onGameKey, true);
    const back = h("div", { class: "ui-dialog-back", onclick: (e) => { if (e.target === back) close(); } },
      h("div", { class: "ui-dialog", role: "dialog", "aria-modal": "true", "aria-label": "Arcade game controller" },
        h("h2", {}, "Game Controller"),
        h("p", { class: "ui-dialog-body", style: "margin-bottom:14px;" }, "Arrow keys move · Enter starts · Esc exits and closes controller."),
        h("div", { class: "dpad", style: "margin-bottom:12px;" },
          h("div"), h("button", { type: "button", class: "btn", "aria-label": "Up", onclick: () => sendOpt("up") }, icon("i-up")), h("div"),
          h("button", { type: "button", class: "btn", "aria-label": "Left", onclick: () => sendOpt("left") }, icon("i-left")),
          h("button", { type: "button", class: "btn primary", onclick: () => sendOpt("start") }, "OK"),
          h("button", { type: "button", class: "btn", "aria-label": "Right", onclick: () => sendOpt("right") }, icon("i-right")),
          h("div"), h("button", { type: "button", class: "btn", "aria-label": "Down", onclick: () => sendOpt("down") }, icon("i-down")), h("div"),
        ),
        h("div", { class: "ui-dialog-actions" },
          h("button", { type: "button", class: "btn", onclick: () => sendOpt("pause") }, "Pause"),
          h("button", { type: "button", class: "btn danger", onclick: () => sendOpt("exit") }, "Exit Game"),
          h("button", { type: "button", class: "btn primary", onclick: close }, "Close"),
        ),
      ),
    );
    window.LOYUI.openOverlay(back, cleanup);
    const okBtn = back.querySelector(".dpad .btn.primary");
    if (okBtn) okBtn.focus();
  }

  window.addEventListener("keydown", (e) => {
    if (["INPUT", "TEXTAREA", "SELECT"].includes(document.activeElement.tagName)) return;
    if (!$("wsCreate")?.classList.contains("active")) return;
    if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === "z") {
      e.preventDefault();
      e.shiftKey ? $("btnRedo").click() : $("btnUndo").click();
      return;
    }
    if (!e.metaKey && !e.ctrlKey && !e.altKey) {
      const toolKeys = { p: "pen", e: "eraser", l: "line", r: "rect", c: "circle", g: "fill", i: "picker" };
      const t = toolKeys[e.key.toLowerCase()];
      if (t) {
        const btn = document.querySelector(`[data-tool="${t}"]`);
        if (btn) { e.preventDefault(); btn.click(); }
      }
    }
  });

  // Palettes
  function renderPalette(list) {
    const row = $("paletteRow");
    row.innerHTML = "";
    list.forEach((hex) => {
      const sw = document.createElement("div");
      sw.className = "swatch" + (hex === currentColor ? " active" : "");
      sw.style.background = hex;
      sw.onclick = () => { setColor(hex); renderPalette(list); };
      row.appendChild(sw);
    });
  }
  function renderRecentColors() {
    const row = $("recentColors");
    row.innerHTML = "";
    recentColors.forEach((hex) => {
      const sw = document.createElement("div");
      sw.className = "swatch";
      sw.style.background = hex;
      sw.onclick = () => setColor(hex);
      row.appendChild(sw);
    });
  }
  $("colorPicker").oninput = (e) => setColor(e.target.value);
  $("selPalette").onchange = (e) => renderPalette(PALETTES[e.target.value] || PALETTES.studio);

  // ---------------- Animation Studio ----------------
  $("btnAddFrame").onclick = () => { frames.push(new Uint8Array(gridW * gridH * 3)); activeFrame = frames.length - 1; renderCanvas(); renderFrameStrip(); };
  $("btnDupFrame").onclick = () => { frames.splice(activeFrame + 1, 0, new Uint8Array(frames[activeFrame])); activeFrame++; renderCanvas(); renderFrameStrip(); };
  $("btnDelFrame").onclick = () => { if (frames.length <= 1) return; frames.splice(activeFrame, 1); activeFrame = Math.min(activeFrame, frames.length - 1); renderCanvas(); renderFrameStrip(); };
  $("btnReverseAnim").onclick = () => { frames.reverse(); activeFrame = 0; renderCanvas(); renderFrameStrip(); toast("Reversed frames"); };
  $("btnPingPong").onclick = () => {
    if (frames.length < 2) return toast("Add 2+ frames for ping-pong");
    const back = frames.slice(1, -1).reverse().map((f) => new Uint8Array(f));
    frames = frames.concat(back);
    renderFrameStrip(); toast(`Ping-pong: ${frames.length} frames`);
  };
  $("btnDedupFrames").onclick = () => {
    const out = [frames[0]];
    for (let i = 1; i < frames.length; i++) {
      let same = true;
      for (let k = 0; k < frames[i].length; k++) if (frames[i][k] !== out[out.length - 1][k]) { same = false; break; }
      if (!same) out.push(frames[i]);
    }
    frames = out; activeFrame = 0; renderCanvas(); renderFrameStrip(); toast(`Kept ${frames.length} unique frames`);
  };
  $("btnPlayAnim").onclick = (e) => {
    if (playTimer) { clearInterval(playTimer); playTimer = null; $("btnPlayAnim").textContent = "Play"; return; }
    $("btnPlayAnim").textContent = "Stop";
    const delay = Math.max(40, Number($("gifDelay").value) || 140);
    playTimer = setInterval(() => { activeFrame = (activeFrame + 1) % frames.length; renderCanvas(); renderFrameStrip(); }, delay);
  };

  if ($("animSpeedSlider")) {
    $("animSpeedSlider").oninput = (e) => {
      const ms = Number(e.target.value) || 140;
      $("gifDelay").value = ms;
      if ($("animSpeedVal")) $("animSpeedVal").textContent = `${ms} ms`;
      if (playTimer) {
        clearInterval(playTimer);
        playTimer = setInterval(() => { activeFrame = (activeFrame + 1) % frames.length; renderCanvas(); renderFrameStrip(); }, ms);
      }
    };
  }
  let animBriTimer = null;
  if ($("animBriSlider")) {
    $("animBriSlider").oninput = (e) => {
      const v = Number(e.target.value);
      if ($("animBriVal")) $("animBriVal").textContent = `${v} / 15`;
      if ($("homeBriSlider")) $("homeBriSlider").value = v;
      if ($("homeBriVal")) $("homeBriVal").textContent = v;
      // Debounce: one BLE command after the drag settles, not one per slider tick
      clearTimeout(animBriTimer);
      animBriTimer = setTimeout(() => sendCtrl({ action: "brightness", level: v }), 180);
    };
  }

  // ---------------- 1-Tap Animated Pixel Scenes & Neon Sign Builder ----------------
  function loadGeneratedAnimation(newFrames, delayMs, label) {
    if (floatingItem) cancelFloatingItem();
    if (playTimer) { clearInterval(playTimer); playTimer = null; }
    frames = newFrames;
    activeFrame = 0;
    $("gifDelay").value = delayMs;
    if ($("animSpeedSlider")) $("animSpeedSlider").value = delayMs;
    if ($("animSpeedVal")) $("animSpeedVal").textContent = `${delayMs} ms`;
    renderCanvas(); renderFrameStrip(); saveDraft();
    $("btnPlayAnim").textContent = "Stop";
    playTimer = setInterval(() => { activeFrame = (activeFrame + 1) % frames.length; renderCanvas(); }, delayMs);
    if (window.innerWidth <= 780 && $("canvasCard")) $("canvasCard").scrollIntoView({ behavior: "smooth", block: "start" });
    toast(`Generated ${label} (${frames.length} frames) — tap Send!`);
  }

  function ctxToFrameBuf(drawFn) {
    const off = document.createElement("canvas");
    off.width = 64; off.height = 64;
    const octx = off.getContext("2d");
    drawFn(octx);
    const d = octx.getImageData(0, 0, 64, 64).data;
    const buf = new Uint8Array(64 * 64 * 3);
    for (let i = 0; i < 4096; i++) {
      buf[i * 3] = d[i * 4]; buf[i * 3 + 1] = d[i * 4 + 1]; buf[i * 3 + 2] = d[i * 4 + 2];
    }
    return buf;
  }

  const PIXEL_SCENES = [
    {
      em: "🌅", label: "Synthwave Highway", delay: 110,
      gen: () => Array.from({ length: 12 }, (_, f) => ctxToFrameBuf((c) => {
        // Deep violet-blue night sky gradient
        for (let y = 0; y < 34; y++) {
          const r = Math.round(18 + y * 2.8), g = Math.round(8 + y * 0.4), b = Math.round(62 + y * 2.2);
          c.fillStyle = `rgb(${r},${g},${b})`; c.fillRect(0, y, 64, 1);
        }
        // Twinkling stars
        [[7,6],[15,12],[49,7],[56,14],[24,5],[41,11],[11,18],[53,20]].forEach(([sx, sy], i) => {
          c.fillStyle = (f + i) % 3 === 0 ? "#f472b6" : "#fde047";
          c.fillRect(sx, sy, 1, 1);
          if ((f + i) % 4 === 0) { c.fillRect(sx - 1, sy, 3, 1); c.fillRect(sx, sy - 1, 1, 3); }
        });
        // Striped retro sun
        for (let y = 11; y <= 31; y++) {
          for (let x = 21; x <= 43; x++) {
            if (Math.hypot(x - 32, y - 22) <= 10.5) {
              if (y > 22 && (y - 22) % 3 === 0) continue;
              const t = (y - 11) / 20;
              c.fillStyle = t < 0.45 ? "#fde047" : t < 0.72 ? "#fb923c" : "#ec4899";
              c.fillRect(x, y, 1, 1);
            }
          }
        }
        // Mountain silhouette
        c.fillStyle = "#090414";
        c.beginPath(); c.moveTo(0, 34); c.lineTo(12, 23); c.lineTo(24, 34); c.lineTo(36, 26); c.lineTo(48, 22); c.lineTo(64, 34); c.closePath(); c.fill();
        // Ground & neon scrolling perspective grid
        c.fillStyle = "#060814"; c.fillRect(0, 34, 64, 30);
        c.fillStyle = "#10b981"; c.fillRect(0, 34, 64, 1);
        for (let i = 0; i < 6; i++) {
          const gy = 36 + Math.floor(((i * 5 + f * 1.6) % 28));
          c.fillStyle = gy < 42 ? "#10b981" : "#06b6d4";
          c.fillRect(0, gy, 64, 1);
        }
        c.strokeStyle = "#22d3ee"; c.lineWidth = 1;
        [-28, -14, 0, 14, 28].forEach((ox) => {
          c.beginPath(); c.moveTo(32 + ox * 0.35, 34); c.lineTo(32 + ox * 1.4, 64); c.stroke();
        });
        // Pink retro car (left lane) with bobbing suspension
        const bob = f % 2;
        c.fillStyle = "#ec4899"; c.fillRect(10, 48 + bob, 18, 9); c.fillRect(13, 44 + bob, 12, 5);
        c.fillStyle = "#f43f5e"; c.fillRect(12, 51 + bob, 4, 2); c.fillRect(22, 51 + bob, 4, 2);
        c.fillStyle = "#fde047"; c.fillRect(17, 51 + bob, 4, 2);
        c.fillStyle = "#111827"; c.fillRect(11, 56, 4, 3); c.fillRect(23, 56, 4, 3);
        // Pixel racer kart (right lane)
        const kbob = (f + 1) % 2;
        c.fillStyle = "#f97316"; c.fillRect(40, 43 + kbob, 8, 8);
        c.fillStyle = "#ef4444"; c.fillRect(38, 50 + kbob, 12, 6);
        c.fillStyle = "#a855f7"; c.fillRect(36, 54 + kbob, 4, 5); c.fillRect(48, 54 + kbob, 4, 5);
        c.fillStyle = "#fde047"; c.fillRect(42, 54 + kbob, 4, 2);
      }))
    },
    {
      em: "💎", label: "Kaleidoscope", delay: 95,
      gen: () => Array.from({ length: 12 }, (_, f) => {
        const buf = new Uint8Array(64 * 64 * 3);
        const pal = [[239,68,68],[249,115,22],[250,204,21],[16,185,129],[6,182,212],[59,130,246],[168,85,247],[236,72,153]];
        for (let y = 0; y < 64; y++) for (let x = 0; x < 64; x++) {
          const d = Math.abs(x - 31.5) + Math.abs(y - 31.5);
          const ci = (Math.floor(d / 3.5) - f + 96) % pal.length;
          const i = (y * 64 + x) * 3;
          buf[i] = pal[ci][0]; buf[i + 1] = pal[ci][1]; buf[i + 2] = pal[ci][2];
        }
        return buf;
      })
    },
    {
      em: "🌈", label: "Plasma Rainbow", delay: 90,
      gen: () => Array.from({ length: 12 }, (_, f) => {
        const buf = new Uint8Array(64 * 64 * 3);
        const t = (f / 12) * Math.PI * 2;
        for (let y = 0; y < 64; y++) for (let x = 0; x < 64; x++) {
          const v = Math.sin(x / 8 + t) + Math.sin(y / 8 - t) + Math.sin((x + y) / 10 + t);
          const i = (y * 64 + x) * 3;
          buf[i] = Math.round(127 + 127 * Math.sin(v * 1.4));
          buf[i + 1] = Math.round(127 + 127 * Math.sin(v * 1.4 + 2.1));
          buf[i + 2] = Math.round(127 + 127 * Math.sin(v * 1.4 + 4.2));
        }
        return buf;
      })
    },
    {
      em: "🔥", label: "Cozy Campfire", delay: 110,
      gen: () => Array.from({ length: 10 }, (_, f) => ctxToFrameBuf((c) => {
        c.fillStyle = "#060814"; c.fillRect(0, 0, 64, 64);
        [[10,10],[22,6],[46,8],[54,16],[14,22]].forEach(([sx, sy], i) => {
          c.fillStyle = (f + i) % 2 ? "#e2e8f0" : "#94a3b8"; c.fillRect(sx, sy, 1, 1);
        });
        c.fillStyle = "#14532d"; c.fillRect(0, 52, 64, 12);
        c.fillStyle = "#78350f"; c.fillRect(18, 49, 28, 5); c.fillRect(22, 46, 20, 4);
        // Animated layered pixel flame
        const sway = Math.round(Math.sin((f / 10) * Math.PI * 2) * 3);
        c.fillStyle = "#ef4444"; c.beginPath(); c.moveTo(20, 48); c.quadraticCurveTo(32 + sway, 16, 44, 48); c.fill();
        c.fillStyle = "#f97316"; c.beginPath(); c.moveTo(24, 48); c.quadraticCurveTo(32 - sway, 24, 40, 48); c.fill();
        c.fillStyle = "#fde047"; c.beginPath(); c.moveTo(28, 48); c.quadraticCurveTo(32 + sway, 32, 36, 48); c.fill();
        // Rising embers
        for (let e = 0; e < 5; e++) {
          const ey = 42 - ((f * 4 + e * 9) % 34);
          const ex = 26 + ((e * 7 + f * 2) % 14);
          c.fillStyle = ey < 20 ? "#f97316" : "#fde047";
          c.fillRect(ex, ey, 2, 2);
        }
      }))
    },
    {
      em: "🌧️", label: "Cyber Rain City", delay: 100,
      gen: () => Array.from({ length: 10 }, (_, f) => ctxToFrameBuf((c) => {
        c.fillStyle = "#080618"; c.fillRect(0, 0, 64, 64);
        // Neon skyline silhouettes
        const bldgs = [[0,28,12],[13,20,11],[25,32,10],[36,16,13],[50,26,14]];
        bldgs.forEach(([bx, by, bw], bi) => {
          c.fillStyle = "#15192e"; c.fillRect(bx, by, bw, 64 - by);
          for (let wy = by + 4; wy < 60; wy += 5) {
            for (let wx = bx + 2; wx < bx + bw - 2; wx += 4) {
              if ((wx + wy + bi) % 3 !== 0) {
                c.fillStyle = (wx + bi) % 2 ? "#38bdf8" : "#ec4899";
                c.fillRect(wx, wy, 2, 2);
              }
            }
          }
        });
        // Falling cyan neon rain
        c.fillStyle = "#22d3ee";
        for (let r = 0; r < 18; r++) {
          const rx = (r * 11 + 3) % 64;
          const ry = (r * 17 + f * 6) % 64;
          c.fillRect(rx, ry, 1, 5);
        }
      }))
    },
    {
      em: "🐠", label: "Pixel Aquarium", delay: 120,
      gen: () => Array.from({ length: 12 }, (_, f) => ctxToFrameBuf((c) => {
        for (let y = 0; y < 56; y++) {
          c.fillStyle = `rgb(4,${22 + Math.round(y * 0.8)},${65 + Math.round(y * 1.4)})`;
          c.fillRect(0, y, 64, 1);
        }
        c.fillStyle = "#d97706"; c.fillRect(0, 56, 64, 8);
        // Swaying seaweed
        const sw = Math.round(Math.sin((f / 12) * Math.PI * 2) * 2);
        c.fillStyle = "#10b981";
        [8, 18, 52].forEach((sx, i) => {
          for (let y = 38 + i * 3; y < 56; y++) c.fillRect(sx + Math.round(Math.sin(y / 5 + f * 0.5) * 1.5), y, 2, 1);
        });
        // Orange tropical fish swimming right
        const fx = (f * 6) % 72 - 8, fy = 22 + sw;
        c.fillStyle = "#f97316"; c.fillRect(fx, fy, 10, 6); c.fillRect(fx - 3, fy + 1, 3, 4);
        c.fillStyle = "#fff"; c.fillRect(fx + 3, fy, 2, 6); c.fillRect(fx + 7, fy + 1, 2, 2);
        c.fillStyle = "#000"; c.fillRect(fx + 8, fy + 1, 1, 1);
        // Cyan fish swimming left
        const fx2 = 64 - ((f * 5 + 20) % 74), fy2 = 38 - sw;
        c.fillStyle = "#38bdf8"; c.fillRect(fx2, fy2, 9, 5); c.fillRect(fx2 + 9, fy2 + 1, 3, 3);
        c.fillStyle = "#fde047"; c.fillRect(fx2 + 3, fy2, 2, 5);
        // Bubbles
        c.fillStyle = "#bae6fd";
        for (let b = 0; b < 4; b++) {
          const by = 52 - ((f * 5 + b * 13) % 48);
          c.fillRect(14 + b * 13, by, 2, 2);
        }
      }))
    },
  ];

  function initPixelScenesAndNeon() {
    const sGrid = $("pixelSceneGrid");
    if (sGrid) {
      sGrid.innerHTML = "";
      PIXEL_SCENES.forEach((sc) => {
        const b = document.createElement("button");
        b.type = "button";
        b.className = "anim-emoji-btn";
        b.innerHTML = `<span class="em">${sc.em}</span><span>${sc.label}</span>`;
        b.onclick = () => loadGeneratedAnimation(sc.gen(), sc.delay, sc.label);
        sGrid.appendChild(b);
      });
    }
    if ($("btnGenNeonSign")) {
      $("btnGenNeonSign").onclick = () => {
        const raw = ($("neonSignText")?.value || "OPEN").trim().toUpperCase();
        if (!raw) return toast("Type sign text first");
        const style = $("neonSignStyle")?.value || "red_flash";
        const words = raw.includes(" ") ? raw.split(/\s+/).slice(0, 2) : (raw.length > 5 ? [raw.slice(0, Math.ceil(raw.length / 2)), raw.slice(Math.ceil(raw.length / 2))] : [raw]);
        const newFrames = Array.from({ length: 8 }, (_, f) => ctxToFrameBuf((c) => {
          if (style === "rainbow") {
            const pal = ["#ef4444","#f97316","#facc15","#10b981","#06b6d4","#3b82f6","#a855f7","#ec4899"];
            for (let x = 0; x < 64; x += 8) {
              c.fillStyle = pal[((x / 8) + f) % pal.length];
              c.fillRect(x, 0, 8, 64);
            }
          } else {
            c.fillStyle = "#050608"; c.fillRect(0, 0, 64, 64);
          }
          if (style === "red_flash") {
            const on = f % 2 === 0;
            c.strokeStyle = on ? "#ef4444" : "#7f1d1d";
            c.lineWidth = 3; c.strokeRect(3, 3, 58, 58);
            for (let i = 4; i < 60; i += 8) {
              c.fillStyle = ((i / 8 + f) % 2 === 0) ? "#fde047" : "#ef4444";
              c.fillRect(i, 2, 3, 3); c.fillRect(i, 59, 3, 3);
            }
          } else if (style === "starburst") {
            c.strokeStyle = f % 2 ? "#facc15" : "#f97316";
            c.lineWidth = 2;
            for (let a = 0; a < 12; a++) {
              const ang = (a / 12) * Math.PI * 2 + (f * 0.12);
              c.beginPath(); c.moveTo(32 + Math.cos(ang) * 16, 32 + Math.sin(ang) * 16);
              c.lineTo(32 + Math.cos(ang) * 31, 32 + Math.sin(ang) * 31); c.stroke();
            }
          } else if (style === "cyber") {
            c.strokeStyle = f % 2 ? "#22d3ee" : "#ec4899";
            c.lineWidth = 3; c.strokeRect(4, 4, 56, 56);
          }
          c.textAlign = "center"; c.textBaseline = "middle";
          const fsz = words.length === 1 ? (words[0].length <= 3 ? 26 : 19) : 18;
          c.font = `900 ${fsz}px -apple-system, sans-serif`;
          c.fillStyle = style === "rainbow" ? "#050608" : (style === "red_flash" ? (f % 2 ? "#fff" : "#ef4444") : style === "starburst" ? "#fff" : "#38bdf8");
          if (words.length === 1) {
            c.fillText(words[0], 32, 33);
          } else {
            c.fillText(words[0], 32, 22);
            c.fillText(words[1], 32, 44);
          }
        }));
        loadGeneratedAnimation(newFrames, 140, `Neon Sign "${raw}"`);
      };
    }
  }
  initPixelScenesAndNeon();

  function downloadB64Gif(b64, name) {
    const blob = new Blob([base64ToBytes(b64)], { type: "image/gif" });
    const url = URL.createObjectURL(blob);
    const a = document.createElement("a"); a.href = url; a.download = name; a.click();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
  }

  $("btnExportGif").onclick = async () => {
    try {
      const res = await api("/api/export_gif", { method: "POST", body: JSON.stringify({ width: gridW, height: gridH, delay_ms: Number($("gifDelay").value) || 140, frames: frames.map(bytesToBase64), send: false }) });
      downloadB64Gif(res.gif_b64, `loy_studio_${gridW}x${gridH}.gif`);
      toast(`Downloaded GIF (${res.gif_bytes} B)`);
    } catch (err) { toast(err.message); }
  };

  async function sendCanvasToDisplay(asGif = false) {
    if (floatingItem) commitFloatingItem();
    try {
      startTransferPoll();
      const endpoint = asGif || frames.length > 1 ? "/api/export_gif" : "/api/upload_frames";
      const payload = { width: gridW, height: gridH, delay_ms: Number($("gifDelay").value) || 140, frames: frames.map(bytesToBase64), send: true };
      const res = await api(endpoint, { method: "POST", body: JSON.stringify(payload) });
      recordSent(`Canvas (${frames.length}f)`);
      toast(`Sent (${res.wire_frames} BLE frames)`);
    } catch (err) { toast(err.message); } finally { stopTransferPoll(); }
  }
  $("btnSendGif").onclick = () => sendCanvasToDisplay(true);
  if ($("btnMobCanvasSend")) $("btnMobCanvasSend").onclick = () => sendCanvasToDisplay(frames.length > 1);

  // ---------------- Transfer Progress ----------------
  function startTransferPoll() {
    $("transferBar").classList.remove("hidden");
    clearInterval(transferPoll);
    transferPoll = setInterval(async () => {
      try {
        const { transfer } = await api("/api/transfer");
        if (!transfer.active) return;
        $("transferLabel").textContent = `${transfer.label || "Uploading"} (${transfer.profile})`;
        $("transferFill").style.width = `${transfer.percent}%`;
        $("transferMeta").textContent = `${transfer.percent}% · ETA ${transfer.eta_s}s`;
      } catch (_) {}
    }, 250);
  }
  function stopTransferPoll() {
    clearInterval(transferPoll);
    setTimeout(() => $("transferBar").classList.add("hidden"), 500);
  }
  $("btnCancelTransfer").onclick = () => api("/api/transfer/cancel", { method: "POST" }).then(() => toast("Cancelling transfer...")).catch(() => {});

  // ---------------- Connection & Device ----------------
  function applyStatus(st) {
    if (st.capabilities && window.LOYUI) {
      window.LOYUI.setCapabilities(st.capabilities);
      const can = window.LOYUI.can;
      if ($("schedFlashCard")) $("schedFlashCard").classList.toggle("hidden", !can("device_schedule"));
      if ($("btnCheckUpdate")) $("btnCheckUpdate").closest(".card")?.classList.toggle("hidden", !can("updater"));
      if ($("btnSendSysWidget")) $("btnSendSysWidget").closest(".card")?.classList.toggle("hidden", !can("mac_context"));
      if ($("btnVidImport")) $("btnVidImport").closest(".card")?.classList.toggle("hidden", !(can("pillow") && can("ffmpeg")));
    }
    if (st.app_version && $("brandVersion")) $("brandVersion").textContent = `v${st.app_version}`;
    connected = st.connected;
    const shortName = st.connected ? (st.device_name || st.address || "Connected") : "Connect";
    const label = st.connected ? `${shortName} (${st.width}×${st.height})` : "Disconnected";
    $("sideConnDot").className = "conn-dot" + (st.connected ? " online" : "");
    $("sideConnLabel").textContent = label;
    $("topConnBadge").className = "conn-pill" + (st.connected ? " online" : "");
    if ($("topConnDot")) $("topConnDot").className = "conn-dot" + (st.connected ? " online" : "");
    if ($("topConnText")) $("topConnText").textContent = st.connected ? `${shortName} · ${st.brightness}` : "Connect";
    $("homeDevName").textContent = st.connected ? shortName : "No Display Connected";
    $("homeDevMeta").textContent = st.connected ? `${st.width}×${st.height} · ${st.mode.toUpperCase()} · Brightness ${st.brightness}/15` : "Tap top pill to connect Bluetooth";
    $("homeBriSlider").value = st.brightness;
    $("homeBriVal").textContent = st.brightness;
    $("btnDevDisconnect").classList.toggle("hidden", !st.connected);

    // Real-time multi-device sync: Now Playing preview, live RTC clock overlay, active tile, Auto-Cycle & shared history
    if ($("homeBezel")) $("homeBezel").classList.toggle("power-off", st.power_on === false);
    const np = st.now_playing;
    if (np && np.title) {
      if ($("homeNowBadge")) {
        const via = np.source ? ` · via ${np.source}` : "";
        $("homeNowBadge").textContent = `Now: ${np.title}${via}`;
      }
      if ($("homeLiveImg") && $("homePreview")) {
        if (np.preview_url) {
          $("homeLiveImg").src = np.preview_url;
          $("homeLiveImg").classList.remove("hidden");
          $("homePreview").classList.add("hidden");
        } else {
          $("homeLiveImg").classList.add("hidden");
          $("homePreview").classList.remove("hidden");
        }
      }
      if ($("homeLiveClockOverlay")) {
        $("homeLiveClockOverlay").classList.toggle("hidden", !np.overlay_clock);
      }
      ["pinCalClock", "pinWxClock", "pinOnAir", "pinCoding"].forEach((id) => {
        if ($(id)) $(id).classList.toggle("active", Boolean(np.active_pin && id === np.active_pin));
      });
    }
    if (typeof st.auto_cycle_enabled === "boolean" && $("btnAutoCycle")) {
      $("btnAutoCycle").classList.toggle("primary", st.auto_cycle_enabled);
      $("btnAutoCycle").textContent = st.auto_cycle_enabled ? "🔄 Auto-Cycle: ON" : "🔄 Auto-Cycle";
    }
    if (Array.isArray(st.recent_sent) && st.recent_sent.length && $("homeRecent")) {
      $("homeRecent").innerHTML = st.recent_sent
        .map((r) => `<div style="padding:4px 0;border-bottom:1px solid var(--border);">${esc(r.time)} — <b>${esc(r.title)}</b> <span class="muted">(${esc(r.source)})</span></div>`)
        .join("");
    }
    const ss = st.schedule_summary;
    if (ss && $("homeSchedSummary")) {
      if (!ss.enabled) {
        $("homeSchedSummary").textContent = "🗓️ Auto Schedule paused";
      } else {
        const act = ss.active ? `${ss.active.name} (${ss.active.start}–${ss.active.end})` : "None right now";
        const nxt = ss.next ? ` · Next: ${ss.next.name} at ${ss.next.start}` : "";
        const fl = ss.flashed_count ? ` · 💾 ${ss.flashed_count} in device memory` : "";
        $("homeSchedSummary").textContent = `🗓️ Scheduled: ${act}${nxt}${fl}`;
      }
      if ($("schedFlashedBadge") && ss.flashed_at) {
        $("schedFlashedBadge").textContent = `Flashed ${ss.flashed_count} slots (${ss.flashed_at})`;
      }
    }
  }

  async function scanBle() {
    switchWorkspace("wsDevice");
    const list = $("devList");
    list.innerHTML = '<p class="muted">Scanning for YS/TL displays (4s)...</p>';
    try {
      const { devices } = await api("/api/scan?timeout=4");
      list.innerHTML = devices.length ? "" : '<p class="muted">No YS/TL displays found. Ensure display is powered on.</p>';
      devices.forEach((d) => {
        const row = document.createElement("div");
        row.className = "row";
        row.innerHTML = `<div><strong>${esc(d.name)}</strong> <span class="muted">${esc(d.rssi)} dBm</span></div>`;
        const b = document.createElement("button");
        b.className = "btn sm primary"; b.textContent = "Connect";
        b.onclick = async () => {
          try {
            const st = await api("/api/connect", { method: "POST", body: JSON.stringify({ address: d.address, name: d.name, mock: false }) });
            applyStatus(st); toast(`Connected to ${d.name}`);
          } catch (err) { toast(err.message); }
        };
        row.appendChild(b); list.appendChild(row);
      });
    } catch (err) { list.innerHTML = `<p class="muted">${esc(err.message)}</p>`; }
  }

  async function connectMock() {
    const st = await api("/api/connect", { method: "POST", body: JSON.stringify({ mock: true, width: 64, height: 64, name: "YS-SIM-64x64" }) });
    applyStatus(st); toast("Connected to 64×64 Simulator");
  }

  $("btnQuickScan").onclick = scanBle;
  $("btnDevScan").onclick = scanBle;
  $("btnQuickMock").onclick = connectMock;
  $("btnDevMock").onclick = connectMock;
  $("btnDevDisconnect").onclick = async () => { applyStatus(await api("/api/disconnect", { method: "POST" })); toast("Disconnected"); };

  async function sendCtrl(payload, msg) {
    try {
      const res = await api("/api/control", { method: "POST", body: JSON.stringify(payload) });
      applyStatus(res.status);
      if (msg) { toast(msg); recordSent(msg); }
    } catch (err) { toast(err.message); }
  }

  $("btnHomePowerOn").onclick = () => sendCtrl({ action: "power", on: true }, "Power On");
  $("btnHomePowerOff").onclick = () => sendCtrl({ action: "power", on: false }, "Power Off");
  $("homeBriSlider").oninput = (e) => ($("homeBriVal").textContent = e.target.value);
  $("homeBriSlider").onchange = (e) => sendCtrl({ action: "brightness", level: Number(e.target.value) }, `Brightness ${e.target.value}/15`);
  $("btnHomeSyncTime").onclick = () => sendCtrl({ action: "sync_time" }, "Panel clock synced");
  $("btnHomeExitMode").onclick = () => sendCtrl({ action: "game_opt", opt: "exit" }, "Exited Clock / Game mode");
  $("devRotate").onchange = (e) => sendCtrl({ action: "rotate", degrees: Number(e.target.value) }, `Rotated ${e.target.value}°`);
  $("devMirror").onchange = (e) => sendCtrl({ action: "mirror", enabled: e.target.checked }, `Mirror ${e.target.checked ? "On" : "Off"}`);
  $("devProfile").onchange = async (e) => {
    try { await api("/api/ble_profile", { method: "POST", body: JSON.stringify({ profile: e.target.value }) }); toast(`Profile: ${e.target.value}`); }
    catch (err) { toast(err.message); }
  };
  $("btnRunBench").onclick = async () => {
    $("benchResult").textContent = "Benchmarking...";
    try {
      const r = await api("/api/benchmark", { method: "POST", body: JSON.stringify({ bytes: 4096 }) });
      $("benchResult").textContent = `${r.measured_bps} B/s (${r.elapsed_s}s, ${r.frames} frames, ${r.hardware_measured ? "BLE" : "Mock"})`;
    } catch (err) { $("benchResult").textContent = err.message; }
  };
  if ($("btnRepairDisplay")) $("btnRepairDisplay").onclick = async () => {
    const ok = await window.LOYUI.dialog({
      title: "Repair display?",
      body:
        "This runs the panel's own Format Flash. It fixes switches that show for a moment and then jump back.\n\n" +
        "It erases every image, GIF, and clock stored on the panel. The panel may show its startup logo until you send something new.",
      confirm: "Repair display",
      danger: true,
    });
    if (!ok) return;
    const btn = $("btnRepairDisplay");
    btn.disabled = true;
    try {
      await api("/api/display/repair", { method: "POST", body: "{}" });
      toast("Display repaired. Send something to show");
    } catch (err) { toast(err.message); }
    finally { btn.disabled = false; }
  };
  $("btnBriSchedule").onclick = () =>
    sendCtrl({
      action: "brightness_schedule",
      entries: [
        { time: $("schDayTime").value.trim(), level: Number($("schDayLvl").value) || 12 },
        { time: $("schNightTime").value.trim(), level: Number($("schNightLvl").value) || 2 },
      ],
    }, "Hardware Day/Night brightness schedule saved");
  $("btnPowSchedule").onclick = () =>
    sendCtrl({
      action: "power_schedule",
      periods: [$("schPowerWin").value.trim()],
    }, "Hardware power schedule saved");

  // ---------------- Time & Day Auto-Mode Scheduler (Dedicated Tab) ----------------
  const SCHED_DAYS = [
    ["mon", "M"], ["tue", "T"], ["wed", "W"], ["thu", "T"], ["fri", "F"], ["sat", "S"], ["sun", "S"],
  ];
  const SCHED_DAY_NAMES = { mon: "Mon", tue: "Tue", wed: "Wed", thu: "Thu", fri: "Fri", sat: "Sat", sun: "Sun" };
  const schedOpenRules = new Set(); // time rules whose editor is open (survives re-render after a save)
  function schedDaysText(days) {
    const d = SCHED_DAYS.map(([k]) => k).filter((k) => (days || []).includes(k));
    const key = d.join(",");
    if (d.length === 7) return "Every day";
    if (key === "mon,tue,wed,thu,fri") return "Mon–Fri";
    if (key === "sat,sun") return "Weekends";
    return d.length ? d.map((k) => SCHED_DAY_NAMES[k]).join(", ") : "No days";
  }
  const SCHED_COLORS = ["#06b6d4", "#10b981", "#3b82f6", "#a855f7", "#f59e0b", "#ec4899", "#ef4444", "#14b8a6", "#6366f1"];
  let workSchedule = { enabled: true, rules: [], matched_rule: null, available_gifs: [], now_day: "mon", now_minutes: 0 };
  let schedPreviewDay = null;

  function hhmmToMin(s) {
    const p = String(s || "00:00").split(":");
    return (Number(p[0]) || 0) * 60 + (Number(p[1]) || 0);
  }

  function buildTargetOptions(selectedKind, selectedTarget) {
    const gifs = workSchedule.available_gifs && workSchedule.available_gifs.length
      ? workSchedule.available_gifs
      : ["09_mode_deep_focus.gif", "10_mode_coding.gif", "11_mode_on_air_meeting.gif", "12_mode_do_not_disturb.gif", "13_mode_coffee_break.gif", "14_mode_pomodoro.gif", "15_mode_gaming_chill.gif", "16_mode_music_vibe.gif", "17_mode_away_brb.gif", "18_mode_done_offline.gif"];
    const labels = workSchedule.gif_labels || {};
    const curVal = `${selectedKind}:${selectedTarget || ""}`;
    const opts = [];
    opts.push(`<optgroup label="Animated GIFs">`);
    gifs.forEach((g) => {
      const v = `gif:${g}`;
      const label = labels[g] || g.replace(/^\d+_/, "").replace(/^mode_/i, "").replace(/\.gif$/i, "").replace(/_/g, " ");
      opts.push(`<option value="${esc(v)}" ${v === curVal ? "selected" : ""}>GIF · ${esc(label)}</option>`);
    });
    opts.push(`</optgroup><optgroup label="Panel Clocks">`);
    [
      ["hw_clock:hw_synthwave_sun", "Live Clock · Synthwave Sunset"],
      ["hw_clock:hw_neon_ring", "Live Clock · Neon Ring"],
      ["hw_clock:hw_pipboy_hud", "Live Clock · Sci-Fi HUD"],
      ["hw_clock:hw_matrix_terminal", "Live Clock · Hacker Terminal"],
      ["hw_clock:hw_gameboy_retro", "Live Clock · Retro Handheld LCD"],
      ["hw_clock:hw_galaxy_stars", "Live Clock · Starlight Night"],
      ["hw_clock:hw_arcade_cabinet", "Live Clock · Arcade Scoreboard"],
      ["hw_clock:hw_heart_bezel", "Live Clock · Neon Heartbeat EKG"],
      ["hw_clock:hw_gradient_pill", "Live Clock · Neon Gradient Pill"],
      ["hw_clock:hw_flip_cards", "Live Clock · Flip Cards"],
      ["hw_clock:hw_cyber_frame", "Live Clock · Cyber Frame"],
      ["hw_clock:hw_stacked", "Live Clock · Giant Stacked"],
      ["hw_clock:hw_seconds", "Live Clock · HH:MM + Seconds"],
      ["hw_clock:hw_date_time", "Live Clock · Date + HH:MM:SS"],
      ["hw_clock:hw_minimal", "Live Clock · Minimal Big"],
    ].forEach(([v, lbl]) => {
      opts.push(`<option value="${v}" ${v === curVal ? "selected" : ""}>${lbl}</option>`);
    });
    opts.push(`</optgroup><optgroup label="Display Power">`);
    opts.push(`<option value="power_off:" ${curVal === "power_off:" ? "selected" : ""}>Power Off Display</option>`);
    opts.push(`</optgroup>`);
    return opts.join("");
  }

  function renderTimeline() {
    const tabs = $("schedDayTabs");
    const bar = $("schedTimelineBar");
    const legend = $("schedTimelineLegend");
    if (!tabs || !bar) return;
    const activeDay = schedPreviewDay || workSchedule.now_day || "mon";
    const dayIdx = SCHED_DAYS.findIndex(([k]) => k === activeDay);
    const prevDay = SCHED_DAYS[(dayIdx + 6) % 7][0];

    tabs.innerHTML = "";
    SCHED_DAYS.forEach(([key]) => {
      const btn = document.createElement("button");
      btn.className = `btn sm${key === activeDay ? " primary" : ""}`;
      btn.textContent = key.toUpperCase();
      btn.style.padding = "3px 8px";
      btn.onclick = () => { schedPreviewDay = key; renderTimeline(); };
      tabs.appendChild(btn);
    });

    bar.innerHTML = "";
    legend.innerHTML = "";
    const seenLegend = new Set();

    // Draw segments in reverse priority order so higher-priority (earlier) rules paint on top
    const rules = workSchedule.rules || [];
    for (let i = rules.length - 1; i >= 0; i--) {
      const r = rules[i];
      if (!r.enabled) continue;
      const days = (r.days || []).map((d) => d.toLowerCase());
      const s = hhmmToMin(r.start), e = hhmmToMin(r.end);
      const col = SCHED_COLORS[i % SCHED_COLORS.length];
      const segs = [];
      if (s <= e) {
        if (days.includes(activeDay) && e > s) segs.push([s, e]);
      } else {
        if (days.includes(activeDay)) segs.push([s, 1440]);
        if (days.includes(prevDay) && e > 0) segs.push([0, e]);
      }
      segs.forEach(([a, b]) => {
        const el = document.createElement("div");
        el.title = `${r.name} (${r.start}–${r.end} · Bri ${r.brightness ?? 12})`;
        el.style.cssText = `position:absolute;top:0;bottom:0;left:${(a / 1440) * 100}%;width:${((b - a) / 1440) * 100}%;background:${col};opacity:0.82;display:flex;align-items:center;justify-content:center;font-size:10px;font-weight:600;color:#fff;overflow:hidden;white-space:nowrap;padding:0 3px;border-right:1px solid rgba(0,0,0,0.35);`;
        if (b - a >= 90) el.textContent = r.name;
        bar.appendChild(el);
        if (!seenLegend.has(r.id)) {
          seenLegend.add(r.id);
          const item = document.createElement("span");
          item.className = "inline";
          item.style.gap = "5px";
          item.innerHTML = `<span style="width:10px;height:10px;border-radius:3px;background:${col};display:inline-block;"></span>${esc(r.name)} <span class="muted">(${esc(r.start)}–${esc(r.end)})</span>`;
          legend.appendChild(item);
        }
      });
    }

    // Live NOW needle if viewing today
    if (activeDay === workSchedule.now_day) {
      const nowLine = document.createElement("div");
      nowLine.title = `Now (${workSchedule.now})`;
      nowLine.style.cssText = `position:absolute;top:0;bottom:0;left:${((workSchedule.now_minutes || 0) / 1440) * 100}%;width:2px;background:#fff;box-shadow:0 0 6px #fff;z-index:5;`;
      bar.appendChild(nowLine);
    }
  }

  function renderWorkSchedule() {
    const list = $("schedRulesList");
    if (!list) return;
    $("schedEnabled").checked = Boolean(workSchedule.enabled);
    // A rule only counts as live while the schedule runs; when paused, say what would run instead.
    const running = Boolean(workSchedule.enabled);
    const matched = workSchedule.matched_rule;
    const matchedId = running && matched ? matched.id : null;
    const at = workSchedule.now ? ` (${workSchedule.now})` : "";
    $("schedActiveBadge").textContent = running
      ? (matched ? `Active: ${matched.name}${at}` : `No rule right now${at}`)
      : (matched ? `Paused · "${matched.name}" would run now${at}` : `Paused${at}`);
    if ($("topSchedText")) {
      $("topSchedText").textContent = workSchedule.enabled && workSchedule.matched_rule
        ? workSchedule.matched_rule.name
        : (workSchedule.enabled ? "Schedule Idle" : "Schedule Paused");
    }
    if ($("homeSchedLink")) {
      $("homeSchedLink").textContent = workSchedule.enabled && workSchedule.matched_rule
        ? `Auto: ${workSchedule.matched_rule.name}`
        : "Auto Schedule";
    }
    renderTimeline();

    list.innerHTML = "";
    (workSchedule.rules || []).forEach((rule, idx) => {
      const isLive = rule.id === matchedId;
      const col = SCHED_COLORS[idx % SCHED_COLORS.length];
      const card = document.createElement("div");
      card.className = `sched-card${isLive ? " live" : ""}${rule.enabled ? "" : " disabled"}`;

      const thumbHtml = rule.kind === "gif" && rule.target
        ? `<img src="/gifs/${encodeURIComponent(rule.target)}" alt="" style="width:44px;height:44px;border-radius:9px;image-rendering:pixelated;border:1px solid var(--border);background:#000;flex-shrink:0;" />`
        : rule.kind === "hw_clock" && rule.target
          ? `<img src="/api/hw_clock_preview/${encodeURIComponent(rule.target)}" alt="" style="width:44px;height:44px;border-radius:9px;image-rendering:pixelated;border:1px solid var(--border);background:#000;flex-shrink:0;" />`
          : `<div style="width:44px;height:44px;border-radius:9px;border:1px solid var(--border);background:#000;display:grid;place-items:center;color:var(--danger);flex-shrink:0;"><svg class="ico"><use href="#i-power"/></svg></div>`;

      const dayChipsHtml = SCHED_DAYS.map(([dk, lbl]) => {
        const on = (rule.days || []).includes(dk);
        return `<button type="button" class="sched-day-btn" data-day="${dk}" style="${on ? `background:${col};border-color:${col};color:#fff;` : ""}">${lbl}</button>`;
      }).join("");

      const isOpen = schedOpenRules.has(rule.id);
      card.innerHTML = `
        <div class="sched-top">
          <div class="inline sched-summary">
            <span class="muted sched-prio">${idx + 1}</span>
            ${thumbHtml}
            <div class="sched-when">
              <strong>When ${esc(schedDaysText(rule.days))} ${esc(rule.start || "")}–${esc(rule.end || "")}</strong>
              <span class="muted">→ <span data-role="target-name"></span> · ${esc(rule.name || "")}${isLive ? ' · <span class="badge online">Active</span>' : ""}</span>
            </div>
          </div>
          <button type="button" class="btn sm" data-act="edit" aria-expanded="${isOpen}">${isOpen ? "Done" : "Edit"}</button>
          <input type="checkbox" data-field="enabled" ${rule.enabled ? "checked" : ""} title="Enable / disable rule" aria-label="Enable ${esc(rule.name || "rule")}" />
        </div>
        <div class="sched-edit${isOpen ? "" : " hidden"}">
        <input type="text" data-field="name" value="${esc(rule.name || "")}" aria-label="Rule name" style="width:100%;font-weight:700;padding:6px 9px;" />
        <div class="sched-days-grid">${dayChipsHtml}</div>
        <div class="sched-controls-grid">
          <div class="inline" style="gap:5px;flex-wrap:nowrap;">
            <input type="time" data-field="start" value="${esc(rule.start || "09:00")}" style="flex:1;" />
            <span class="muted">→</span>
            <input type="time" data-field="end" value="${esc(rule.end || "17:00")}" style="flex:1;" />
          </div>
          <select data-field="target" style="width:100%;">${buildTargetOptions(rule.kind, rule.target)}</select>
          <label class="inline muted" style="gap:5px;justify-content:flex-end;" title="Brightness (1-15)">
            <svg class="ico sm"><use href="#i-sun"/></svg>
            <input type="number" data-field="brightness" min="1" max="15" value="${esc(rule.brightness ?? 12)}" style="width:54px;" />
          </label>
        </div>
        <div class="sched-footer">
          <button class="btn sm primary" data-act="test"><svg class="ico sm"><use href="#i-play"/></svg> Test on Panel</button>
          <div class="inline" style="gap:5px;flex-wrap:nowrap;">
            <button class="btn sm icon-btn" data-act="up" ${idx === 0 ? "disabled" : ""} title="Priority Up"><svg class="ico sm"><use href="#i-up"/></svg></button>
            <button class="btn sm icon-btn" data-act="down" ${idx === workSchedule.rules.length - 1 ? "disabled" : ""} title="Priority Down"><svg class="ico sm"><use href="#i-down"/></svg></button>
            <button class="btn sm icon-btn" data-act="dup" title="Duplicate"><svg class="ico sm"><use href="#i-copy"/></svg></button>
            <button class="btn sm danger icon-btn" data-act="del" title="Delete"><svg class="ico sm"><use href="#i-trash"/></svg></button>
          </div>
        </div>
        </div>
      `;
      const targetSel = card.querySelector('[data-field="target"]');
      card.querySelector('[data-role="target-name"]').textContent =
        (targetSel.selectedOptions[0] && targetSel.selectedOptions[0].textContent) || "Nothing";
      card.querySelector('[data-act="edit"]').onclick = () => {
        if (schedOpenRules.has(rule.id)) schedOpenRules.delete(rule.id); else schedOpenRules.add(rule.id);
        renderWorkSchedule();
      };

      card.querySelector('[data-field="enabled"]').onchange = (e) => { rule.enabled = e.target.checked; saveWorkSchedule(); };
      card.querySelector('[data-field="name"]').onchange = (e) => { rule.name = e.target.value.trim() || "Mode"; saveWorkSchedule(); };
      card.querySelector('[data-field="start"]').onchange = (e) => { rule.start = e.target.value; saveWorkSchedule(); };
      card.querySelector('[data-field="end"]').onchange = (e) => { rule.end = e.target.value; saveWorkSchedule(); };
      card.querySelector('[data-field="brightness"]').onchange = (e) => { rule.brightness = Math.max(1, Math.min(15, Number(e.target.value) || 12)); saveWorkSchedule(); };
      card.querySelector('[data-field="target"]').onchange = (e) => {
        const [k, t] = e.target.value.split(":");
        rule.kind = k;
        rule.target = t || "";
        saveWorkSchedule();
      };
      card.querySelectorAll("[data-day]").forEach((btn) => {
        btn.onclick = () => {
          const dk = btn.dataset.day;
          const set = new Set(rule.days || []);
          if (set.has(dk)) set.delete(dk); else set.add(dk);
          rule.days = SCHED_DAYS.map(([k]) => k).filter((k) => set.has(k));
          saveWorkSchedule();
        };
      });
      card.querySelector('[data-act="test"]').onclick = async () => {
        try {
          await api("/api/work_schedule/test_rule", { method: "POST", body: JSON.stringify({ rule }) });
          toast(`Sent "${rule.name}" to display`);
        } catch (err) { toast(err.message); }
      };
      card.querySelector('[data-act="up"]').onclick = () => {
        if (idx <= 0) return;
        [workSchedule.rules[idx - 1], workSchedule.rules[idx]] = [workSchedule.rules[idx], workSchedule.rules[idx - 1]];
        saveWorkSchedule();
      };
      card.querySelector('[data-act="down"]').onclick = () => {
        if (idx >= workSchedule.rules.length - 1) return;
        [workSchedule.rules[idx + 1], workSchedule.rules[idx]] = [workSchedule.rules[idx], workSchedule.rules[idx + 1]];
        saveWorkSchedule();
      };
      card.querySelector('[data-act="dup"]').onclick = () => {
        const copy = JSON.parse(JSON.stringify(rule));
        copy.id = "rule_" + Date.now();
        copy.name = `${rule.name} (Copy)`;
        schedOpenRules.add(copy.id);
        workSchedule.rules.splice(idx + 1, 0, copy);
        saveWorkSchedule();
      };
      card.querySelector('[data-act="del"]').onclick = () => {
        workSchedule.rules.splice(idx, 1);
        saveWorkSchedule();
      };
      list.appendChild(card);
    });
  }

  async function loadWorkSchedule() {
    try {
      workSchedule = await api("/api/work_schedule");
      renderWorkSchedule();
    } catch (_) {}
  }

  async function saveWorkSchedule() {
    try {
      const res = await api("/api/work_schedule", {
        method: "POST",
        body: JSON.stringify({ enabled: $("schedEnabled").checked, rules: workSchedule.rules }),
      });
      workSchedule.enabled = res.enabled;
      workSchedule.rules = res.rules;
      workSchedule.matched_rule = res.matched_rule;
      workSchedule.now = res.now || workSchedule.now;
      workSchedule.now_day = res.now_day || workSchedule.now_day;
      workSchedule.now_minutes = res.now_minutes ?? workSchedule.now_minutes;
      renderWorkSchedule();
      toast("Schedule saved");
    } catch (err) { toast(err.message); }
  }

  function addNewScheduleRule() {
    const id = "rule_" + Date.now();
    schedOpenRules.add(id);
    workSchedule.rules.unshift({
      id,
      enabled: true,
      name: "New Mode",
      days: ["mon", "tue", "wed", "thu", "fri"],
      start: "10:00",
      end: "12:00",
      kind: "gif",
      target: "09_mode_deep_focus.gif",
      brightness: 12,
    });
    saveWorkSchedule();
  }

  if ($("schedEnabled")) $("schedEnabled").onchange = () => saveWorkSchedule();
  if ($("btnSchedApplyNow")) $("btnSchedApplyNow").onclick = async () => {
    try {
      const res = await api("/api/work_schedule/apply", { method: "POST" });
      toast(`Applied: ${res.applied.name}`);
      loadWorkSchedule();
    } catch (err) { toast(err.message); }
  };
  if ($("btnSchedAdd")) $("btnSchedAdd").onclick = addNewScheduleRule;
  if ($("btnSchedAddTop")) $("btnSchedAddTop").onclick = addNewScheduleRule;
  document.querySelectorAll("[data-sched-preset]").forEach((btn) => {
    btn.onclick = async () => {
      try {
        const res = await api("/api/work_schedule/preset", { method: "POST", body: JSON.stringify({ preset: btn.dataset.schedPreset }) });
        workSchedule.rules = res.rules;
        workSchedule.matched_rule = res.matched_rule;
        workSchedule.now = res.now;
        renderWorkSchedule();
        toast(`Loaded "${btn.textContent}" preset`);
      } catch (err) { toast(err.message); }
    };
  });

  // ---------------- Image, Video, Text, QR, Procedural, Avatar ----------------
  async function runImageStudio(send) {
    const file = $("imgFile").files[0];
    if (!file) return toast("Select an image first");
    const data_b64 = bytesToBase64(new Uint8Array(await file.arrayBuffer()));
    try {
      const res = await api("/api/process_image", {
        method: "POST",
        body: JSON.stringify({
          data_b64, width: gridW, height: gridH, fit: $("imgFit").value,
          brightness: Number($("imgBri").value), contrast: Number($("imgCon").value),
          saturation: Number($("imgSat").value), colors: Number($("imgColors").value),
          dither: $("imgDither").checked, send,
        }),
      });
      frames = [base64ToBytes(res.frame_b64)]; activeFrame = 0; renderCanvas(); renderFrameStrip();
      $("imgEst").textContent = `YSTP01: ${res.ystp_bytes} B · Est. transfer: ~${res.estimated_s}s`;
      if (send) { recordSent(`Image: ${file.name}`); toast(`Sent (${res.wire_frames} BLE frames)`); }
    } catch (err) { toast(err.message); }
  }
  $("btnImgPreview").onclick = () => runImageStudio(false);
  $("btnImgSend").onclick = () => runImageStudio(true);
  $("btnImgPalette").onclick = async () => {
    const file = $("imgFile").files[0];
    if (!file) return toast("Select an image first");
    const res = await api("/api/extract_palette", { method: "POST", body: JSON.stringify({ data_b64: bytesToBase64(new Uint8Array(await file.arrayBuffer())), colors: 12 }) });
    renderPalette(res.palette); toast("Extracted 12-color palette into Pixel Art");
  };

  async function runVideoStudio(send) {
    const file = $("vidFile").files[0];
    if (!file) return toast("Select a video file first");
    $("vidEst").textContent = "Converting with local FFmpeg...";
    try {
      const res = await api("/api/upload_video", {
        method: "POST",
        body: JSON.stringify({
          data_b64: bytesToBase64(new Uint8Array(await file.arrayBuffer())),
          filename: file.name, width: gridW, height: gridH,
          start_s: Number($("vidStart").value) || 0, duration_s: Number($("vidDur").value) || 3,
          fps: Number($("vidFps").value) || 10, send,
        }),
      });
      $("vidEst").textContent = `Output GIF: ${res.gif_bytes} B · Est. transfer: ~${res.estimated_s}s`;
      if (!send) downloadB64Gif(res.gif_b64, `${file.name}.gif`);
      else { recordSent(`Video: ${file.name}`); toast(`Sent Video GIF (${res.wire_frames} frames)`); }
    } catch (err) { $("vidEst").textContent = err.message; toast(err.message); }
  }
  $("btnVidPreview").onclick = () => runVideoStudio(false);
  $("btnVidSend").onclick = () => runVideoStudio(true);

  $("btnSendText").onclick = async () => {
    try {
      const res = await api("/api/send_text", { method: "POST", body: JSON.stringify({ text: $("txtMsg").value, color: $("txtFg").value, bg: $("txtBg").value, scroll: $("txtScroll").value }) });
      recordSent(`Text: ${$("txtMsg").value}`); toast(`Sent text (${res.wire_frames} frames)`);
    } catch (err) { toast(err.message); }
  };

  function buildQrPayload() {
    const t = $("qrType").value, v1 = $("qrInput1").value.trim(), v2 = $("qrInput2").value.trim();
    if (t === "wifi") return `WIFI:S:${v1};T:WPA;P:${v2};;`;
    if (t === "vcard") return `BEGIN:VCARD\nVERSION:3.0\nFN:${v1}\nTEL:${v2}\nEND:VCARD`;
    return v1;
  }
  async function runQr(send) {
    try {
      const res = await api("/api/qrcode", { method: "POST", body: JSON.stringify({ text: buildQrPayload(), width: gridW, height: gridH, send }) });
      frames = [base64ToBytes(res.frame_b64)]; activeFrame = 0; renderCanvas(); renderFrameStrip();
      toast(send ? `QR sent (${res.wire_frames} frames)` : "QR preview loaded");
    } catch (err) { toast(err.message); }
  }
  $("btnQrPrev").onclick = () => runQr(false);
  $("btnQrSend").onclick = () => runQr(true);

  async function runSeq(send) {
    const files = Array.from($("seqFiles").files || []);
    if (!files.length) return toast("Select 2+ images first");
    const imgs = [];
    for (const f of files) imgs.push(bytesToBase64(new Uint8Array(await f.arrayBuffer())));
    try {
      const res = await api("/api/upload_sequence", { method: "POST", body: JSON.stringify({ images: imgs, width: gridW, height: gridH, delay_ms: Number($("seqDelay").value) || 400, mode: $("seqMode").value, send }) });
      frames = res.frames.map(base64ToBytes); activeFrame = 0; renderCanvas(); renderFrameStrip();
      toast(send ? `Sent sequence (${res.wire_frames} frames)` : `Loaded ${res.count} frames`);
    } catch (err) { toast(err.message); }
  }
  $("btnSeqLoad").onclick = () => runSeq(false);
  $("btnSeqSend").onclick = () => runSeq(true);

  async function runProcedural(send) {
    try {
      const res = await api("/api/procedural", {
        method: "POST",
        body: JSON.stringify({
          effect: $("procEffect").value, width: gridW, height: gridH,
          color1: $("procC1").value, color2: $("procC2").value,
          density: Number($("procDensity").value), frames: Number($("procFrames").value), send,
        }),
      });
      frames = res.frames.map(base64ToBytes); activeFrame = 0; renderCanvas(); renderFrameStrip();
      $("procEst").textContent = `GIF: ${res.gif_bytes} B · Est. transfer: ~${res.estimated_s}s`;
      if (send) { recordSent(`Procedural: ${res.effect}`); toast(`Sent (${res.wire_frames} BLE frames)`); }
    } catch (err) { toast(err.message); }
  }
  $("btnProcPreview").onclick = () => runProcedural(false);
  $("btnProcSend").onclick = () => runProcedural(true);

  let avatarSeed = 101;
  async function runAvatar(send) {
    try {
      const res = await api("/api/avatar", { method: "POST", body: JSON.stringify({ seed: avatarSeed, width: gridW, height: gridH, primary: $("avPrimary").value, accent: $("avAccent").value, bg: $("avBg").value, send }) });
      frames = [base64ToBytes(res.frame_b64)]; activeFrame = 0; renderCanvas(); renderFrameStrip();
      if (send) { recordSent(`Avatar #${avatarSeed}`); toast("Avatar sent"); }
    } catch (err) { toast(err.message); }
  }
  $("btnAvRandom").onclick = () => { avatarSeed = Math.floor(Math.random() * 99999); runAvatar(false); };
  $("btnAvSend").onclick = () => runAvatar(true);

  // ---------------- Explore: Clocks, Games, GIF Pack, Online Search ----------------
  const HW_CLOCK_CATALOG = [
    ["hw_synthwave_sun", "Synthwave Sun"],
    ["hw_neon_ring", "Neon Ring"],
    ["hw_pipboy_hud", "Sci-Fi HUD"],
    ["hw_matrix_terminal", "Hacker Terminal"],
    ["hw_gameboy_retro", "Retro Handheld"],
    ["hw_galaxy_stars", "Starlight Night"],
    ["hw_arcade_cabinet", "Arcade Board"],
    ["hw_heart_bezel", "Heartbeat EKG"],
    ["hw_gradient_pill", "Gradient Pill"],
    ["hw_flip_cards", "Flip Cards"],
    ["hw_cyber_frame", "Cyber Frame"],
    ["hw_stacked", "Giant Stacked"],
    ["hw_seconds", "HH:MM + Sec"],
    ["hw_date_time", "Date + Time"],
    ["hw_minimal", "Minimal Big"],
  ];

  function renderHwClockGallery() {
    const grid = $("hwClockGallery");
    if (!grid) return;
    const selected = $("hwClkShape").value;
    const fg = encodeURIComponent($("hwClkFg").value);
    const acc = encodeURIComponent($("hwClkAccent").value);
    grid.innerHTML = "";
    HW_CLOCK_CATALOG.forEach(([id, label]) => {
      const card = document.createElement("div");
      const active = id === selected;
      card.className = `clock-card${active ? " active" : ""}`;
      card.innerHTML = `
        <img src="/api/hw_clock_preview/${id}?color=${fg}&accent=${acc}" alt="${label}" />
        <div class="clock-card-title">${label}</div>
        <button type="button" class="btn sm ${active ? "primary" : ""} full" data-send-clk="${id}">Send</button>
      `;
      card.onclick = (e) => {
        if (e.target.closest("[data-send-clk]")) return;
        $("hwClkShape").value = id;
        renderHwClockGallery();
      };
      card.querySelector("[data-send-clk]").onclick = () => {
        $("hwClkShape").value = id;
        renderHwClockGallery();
        const freshCard = grid.querySelector(`[data-send-clk="${id}"]`)?.closest(".clock-card") || card;
        withTileProgress(freshCard, () => sendHwClock());
      };
      grid.appendChild(card);
    });
  }

  $("hwClkShape").onchange = renderHwClockGallery;
  $("hwClkFg").onchange = renderHwClockGallery;
  $("hwClkAccent").onchange = renderHwClockGallery;
  renderHwClockGallery();

  async function sendHwClock() {
    try {
      const res = await api("/api/hw_text_clock", {
        method: "POST",
        body: JSON.stringify({
          shape: $("hwClkShape").value,
          color: $("hwClkFg").value,
          accent: $("hwClkAccent").value,
          bg_gif: $("hwClkBgGif") ? $("hwClkBgGif").value : "",
          bg_mode: $("hwClkBgMode") ? $("hwClkBgMode").value : "behind",
          sync_first: true,
        }),
      });
      recordSent(`Clock: ${res.shape}`); toast(`Sent panel clock (${res.wire_frames} frames)`);
    } catch (err) { toast(err.message); }
  }
  $("btnHwClkSend").onclick = () => sendHwClock();
  $("btnFwClkApply").onclick = () => sendCtrl({ action: "clock", sync_first: true, style: Number($("fwClkFmt").value) || 0, clock_style: 0, date_style: 0, color: $("fwClkCol").value }, "Firmware clock applied");

  $("btnGameLaunch").onclick = () => {
    sendCtrl({ action: "game_launch", game_id: Number($("selGameId").value) }, "Game launched");
    openGameController();
  };
  if ($("btnGameController")) $("btnGameController").onclick = openGameController;
  document.querySelectorAll(".game-opt").forEach((b) => (b.onclick = () => sendCtrl({ action: "game_opt", opt: b.dataset.opt })));

  let exploreGifsData = [];
  let exploreGifCategories = [];
  let activeGifCat = "all";

  function renderGifCatChips() {
    const bar = $("gifCatChips");
    if (!bar) return;
    bar.innerHTML = "";
    const cats = [{ id: "all", label: "All" }, ...exploreGifCategories, { id: "mine", label: "Mine" }];
    cats.forEach((c) => {
      const btn = document.createElement("button");
      btn.type = "button";
      btn.className = `pill${activeGifCat === c.id ? " active" : ""}`;
      btn.textContent = c.label;
      btn.onclick = () => {
        activeGifCat = c.id;
        renderGifCatChips();
        renderExploreGifs();
      };
      bar.appendChild(btn);
    });
  }

  function renderExploreGifs() {
    const grid = $("exploreGifGrid");
    if (!grid) return;
    const qTokens = ($("gifFilterSearch")?.value || "").trim().toLowerCase().split(/\s+/).filter(Boolean);
    const list = exploreGifsData.filter((g) => {
      if (activeGifCat !== "all" && g.category !== activeGifCat) return false;
      if (qTokens.length) {
        const words = `${g.label || ""} ${g.blurb || ""}`.toLowerCase().split(/[^a-z0-9]+/).filter(Boolean);
        if (!qTokens.every((tok) => words.some((w) => w.startsWith(tok)))) return false;
      }
      return true;
    });
    grid.innerHTML = "";
    if (!list.length) {
      grid.innerHTML = '<p class="muted" style="grid-column:1/-1;text-align:center;padding:14px 0;">No GIFs match this filter.</p>';
      return;
    }
    list.forEach((g) => {
      const label = g.label || "Untitled";
      const tile = document.createElement("div");
      tile.className = "art-tile";
      const blurbHtml = g.blurb ? `<div class="art-tile-blurb">${esc(g.blurb)}</div>` : "";
      tile.innerHTML = `<img src="${safeUrl(g.url)}" alt="${esc(label)}" /><div class="art-tile-name">${esc(g.emoji ? `${g.emoji} ${label}` : label)}</div>${blurbHtml}`;
      const b = document.createElement("button");
      b.className = "btn sm primary full"; b.textContent = "Show";
      tile.querySelector("img")?.addEventListener("click", () => {
        if (!window.LOYUI) return;
        const { h, icon } = window.LOYUI;
        window.LOYUI.openInspector(h("div", { class: "stack" },
          h("div", { class: "row" },
            h("h2", { style: "margin:0;font-size:16px;" }, label),
            h("button", { type: "button", class: "btn sm ghost", "aria-label": "Close inspector", onclick: () => window.LOYUI.closeInspector() }, icon("i-x", "sm")),
          ),
          h("div", { class: "led", style: "width:160px;margin:0 auto;" },
            h("img", { src: safeUrl(g.url), alt: label }),
            h("div", { class: "led-grid" }),
          ),
          g.blurb ? h("p", { class: "muted", style: "font-size:12.5px;margin:0;" }, g.blurb) : null,
          h("button", {
            type: "button",
            class: "btn primary full",
            onclick: () => b.click(),
          }, "Show on Desk Panel (LED only)"),
          h("button", {
            type: "button",
            class: "btn full",
            onclick: (ev) => {
              const desk = window.LOYDesk?.getState()?.desk;
              const scenes = (desk && desk.scenes) || [];
              if (!scenes.length) return toast("Desk scenes unavailable");
              window.LOYUI.menu(ev.currentTarget, [
                { label: `Use "${label}" in scene…` },
                ...scenes.map((sc) => ({
                  text: sc.label,
                  check: sc.ledGif === g.file,
                  fn: () => window.LOYDesk.post(
                    `/api/desk/admin/scenes/${encodeURIComponent(sc.id)}/led`,
                    { ledGif: g.file },
                    `${sc.label} will show ${label} on Desk Panel`,
                  ),
                })),
              ]);
            },
          }, "Use in scene ▾"),
        ));
      });
      b.onclick = () => withTileProgress(tile, async () => {
        try {
          const res = await api("/api/gif_pack/send", { method: "POST", body: JSON.stringify({ file: g.file }) });
          recordSent(label); toast(`Sent ${label} (${res.wire_frames} frames)`);
        } catch (err) { toast(err.message); }
      });
      tile.appendChild(b); grid.appendChild(tile);
    });
  }

  if ($("gifFilterSearch")) $("gifFilterSearch").oninput = renderExploreGifs;

  async function loadExploreGifs() {
    try {
      const data = await api("/api/gif_pack");
      exploreGifsData = Array.isArray(data.gifs) ? data.gifs : [];
      exploreGifCategories = Array.isArray(data.categories) ? data.categories : [];
      const count = exploreGifsData.length;
      if ($("expGifsTabBtn")) $("expGifsTabBtn").textContent = `${count} GIFs & Games`;
      if ($("expGifsCountBadge")) $("expGifsCountBadge").textContent = `${count} Offline GIFs`;
      renderGifCatChips();
      renderExploreGifs();
    } catch (_) {}
  }

  $("btnGifSearch").onclick = async () => {
    const grid = $("gifSearchGrid");
    grid.innerHTML = '<p class="muted">Searching...</p>';
    try {
      const params = new URLSearchParams({ provider: $("gifProvider").value, api_key: $("gifApiKey").value.trim(), q: $("gifQuery").value.trim(), limit: "12" });
      const { results } = await api(`/api/gif_search?${params}`);
      grid.innerHTML = results.length ? "" : '<p class="muted">No results.</p>';
      results.forEach((g, idx) => {
        const tile = document.createElement("div");
        tile.className = "art-tile";
        tile.innerHTML = `<img src="${safeUrl(g.preview)}" />`;
        const b = document.createElement("button");
        b.className = "btn sm primary full"; b.textContent = "Select & Send";
        b.onclick = async () => {
          b.disabled = true; b.textContent = "Sending...";
          try {
            const res = await api("/api/gif_fetch_send", { method: "POST", body: JSON.stringify({ url: g.url, save_name: `web_${g.id || idx}`, width: gridW, height: gridH, send: connected }) });
            toast(connected ? `Sent (${res.gif_bytes} B)` : `Saved locally (${res.gif_bytes} B)`);
            loadExploreGifs();
          } catch (err) { toast(err.message); } finally { b.disabled = false; b.textContent = "Select & Send"; }
        };
        tile.appendChild(b); grid.appendChild(tile);
      });
    } catch (err) { grid.innerHTML = `<p class="muted">${esc(err.message)}</p>`; }
  };

  // ---------------- Library ----------------
  $("btnSaveCreation").onclick = async () => {
    const name = $("saveArtName").value.trim() || `Art ${new Date().toLocaleTimeString()}`;
    await api("/api/library", { method: "POST", body: JSON.stringify({ name, width: gridW, height: gridH, frames: frames.map(bytesToBase64) }) });
    $("saveArtName").value = ""; toast(`Saved "${name}"`); loadLibrary();
  };

  async function loadLibrary() {
    try {
      const { items } = await api("/api/library");
      const q = ($("libSearch")?.value || "").toLowerCase();
      const favOnly = $("libFavOnly")?.checked;
      const filtered = items.filter((it) => (!q || it.name.toLowerCase().includes(q)) && (!favOnly || it.favorite));

      const renderInto = (container, list) => {
        if (!container) return;
        container.innerHTML = list.length ? "" : '<p class="muted">No saved creations.</p>';
        list.forEach((it) => {
          const tile = document.createElement("div");
          tile.className = "art-tile";
          const c = document.createElement("canvas");
          c.width = it.width; c.height = it.height;
          const b0 = base64ToBytes(it.frames[0]);
          const idata = c.getContext("2d").createImageData(it.width, it.height);
          for (let p = 0; p < it.width * it.height; p++) {
            idata.data[p * 4] = b0[p * 3]; idata.data[p * 4 + 1] = b0[p * 3 + 1]; idata.data[p * 4 + 2] = b0[p * 3 + 2]; idata.data[p * 4 + 3] = 255;
          }
          c.getContext("2d").putImageData(idata, 0, 0);
          tile.appendChild(c);
          const nm = document.createElement("div"); nm.className = "art-tile-name"; nm.textContent = it.name; tile.appendChild(nm);
          const row = document.createElement("div"); row.className = "inline";
          const loadB = document.createElement("button"); loadB.className = "btn sm"; loadB.textContent = "Edit";
          loadB.onclick = () => { frames = it.frames.map(base64ToBytes); activeFrame = 0; renderCanvas(); renderFrameStrip(); switchWorkspace("wsCreate"); };
          const favB = document.createElement("button"); favB.className = "btn sm"; favB.textContent = it.favorite ? "★" : "☆";
          favB.onclick = async () => { await api("/api/library", { method: "POST", body: JSON.stringify({ ...it, favorite: !it.favorite }) }); loadLibrary(); };
          const delB = document.createElement("button"); delB.className = "btn sm danger"; delB.textContent = "×";
          delB.onclick = async () => { await api(`/api/library/${it.id}`, { method: "DELETE" }); loadLibrary(); };
          row.append(loadB, favB, delB); tile.appendChild(row); container.appendChild(tile);
        });
      };
      renderInto($("libGrid"), filtered);
      renderInto($("homeFavorites"), items.filter((x) => x.favorite));
    } catch (_) {}
  }
  $("libSearch").oninput = loadLibrary;
  $("libFavOnly").onchange = loadLibrary;
  $("btnSlotShow").onclick = () => sendCtrl({ action: "dispatch_slot", slot: Number($("slotNum").value) || 1 }, "Switched slot");
  $("btnSlotDel").onclick = () => sendCtrl({ action: "delete_slots", slots: [Number($("slotNum").value) || 1] }, "Deleted slot");
  $("btnPlaylistLoop").onclick = () => {
    const ids = $("playlistInput").value.split(",").map((x) => parseInt(x.trim(), 10)).filter((n) => !isNaN(n) && n > 0);
    if (ids.length) sendCtrl({ action: "pgm_play", model: 2, index: 0, slots: ids }, `Looping slots ${ids.join(",")}`);
  };

  // ---------------- Live Widgets ----------------
  async function refreshSystemStats() {
    try {
      const { system, now_playing } = await api("/api/system_stats");
      $("sysStatsReadout").textContent = `CPU: ${system.cpu_pct}% (load ${system.load1}) · RAM: ${system.ram_pct}%`;
      $("nowPlayingReadout").textContent = `Now Playing (${now_playing.app}): ${now_playing.track}`;
    } catch (_) {}
    refreshSmartConfig();
  }

  let trStop = null; // Transit Clock station {id, name}
  async function refreshSmartConfig() {
    try {
      const { config, context, calendars, calendar_auth, active_override, weather_cache } = await api("/api/smart_config");
      if ($("ctxCalName") && Array.isArray(calendars)) {
        const cur = config.calendar_name || "";
        const sel = $("ctxCalName");
        sel.innerHTML = `<option value="">All macOS Calendars (${calendars.length})</option>`;
        calendars.forEach((c) => {
          const opt = document.createElement("option");
          const label = c.source ? `${c.source} · ${c.title}` : c.title;
          opt.value = c.id || label;
          opt.textContent = label;
          sel.appendChild(opt);
        });
        sel.value = cur;
      }
      if ($("ctxEnabled")) {
        $("ctxEnabled").checked = Boolean(config.context_enabled);
        $("ctxOnAir").checked = Boolean(config.auto_on_air);
        $("ctxCoding").checked = Boolean(config.auto_coding_app);
        $("ctxIdle").checked = Boolean(config.auto_idle_brb);
        $("ctxIdleMin").value = config.idle_minutes ?? 5;
        $("ctxCal").checked = Boolean(config.calendar_alerts);
        if ($("ctxCalClock")) $("ctxCalClock").checked = Boolean(config.calendar_clock_enabled);
        if ($("ctxCalIcs")) $("ctxCalIcs").value = config.calendar_ics_url || "";
        $("wxCity").value = config.weather_city || "Berlin";
        $("wxAuto").checked = Boolean(config.weather_enabled);
        $("hydEnabled").checked = Boolean(config.hydration_enabled);
        $("hydMin").value = config.hydration_interval_min ?? 60;
        if ($("trAuto")) {
          $("trAuto").checked = Boolean(config.transit_enabled);
          if (document.activeElement !== $("trDirection")) $("trDirection").value = config.transit_direction || "";
          trStop = config.transit_stop_id ? { id: config.transit_stop_id, name: config.transit_stop_name || "Station" } : null;
          if (trStop && !$("trResults").childElementCount) $("trReadout").textContent = `Station: ${trStop.name}`;
        }
      }
  if ($("btnAutoCycle") && config) {
        const on = Boolean(config.auto_cycle_enabled);
        $("btnAutoCycle").classList.toggle("primary", on);
        $("btnAutoCycle").textContent = on ? "🔄 Auto-Cycle: ON" : "🔄 Auto-Cycle";
      }
      if ($("macCtxReadout") && context) {
        $("macCtxReadout").textContent = `App: ${context.front_app || "—"} · Call: ${context.in_call ? "ON AIR 🔴" : "No"} · Idle: ${context.idle_seconds}s${active_override ? ` · Override: ${active_override}` : ""}`;
      }
      if ($("ctxCalReadout") && context) {
        const ev = context.next_event;
        if (ev) {
          $("ctxCalReadout").textContent = `Next (${ev.source || "cal"}): ${ev.title} in ${ev.minutes_left}m`;
        } else if (calendar_auth === "not_determined" || calendar_auth === "write_only") {
          $("ctxCalReadout").textContent = "Tap the refresh button (↻) above to grant macOS Calendar permission";
        } else if (calendar_auth === "denied") {
          $("ctxCalReadout").textContent = "Calendar denied — enable LOY Studio in System Settings → Privacy → Calendars";
        } else {
          $("ctxCalReadout").textContent = (config.calendar_alerts || config.calendar_clock_enabled) ? "Calendar synced · No meetings in next 2h" : "Pick a macOS calendar above or paste .ics URL";
        }
      }
      if ($("wxReadout") && weather_cache) {
        $("wxReadout").textContent = `Last: ${weather_cache.city} · ${weather_cache.temp_c}°C (${weather_cache.kind})`;
      }
    } catch (_) {}
  }

  async function saveSmartConfig() {
    if (!$("ctxEnabled")) return;
    try {
      await api("/api/smart_config", {
        method: "POST",
        body: JSON.stringify({
          context_enabled: $("ctxEnabled").checked,
          auto_on_air: $("ctxOnAir").checked,
          auto_coding_app: $("ctxCoding").checked,
          auto_idle_brb: $("ctxIdle").checked,
          idle_minutes: Number($("ctxIdleMin").value) || 5,
          calendar_alerts: $("ctxCal").checked,
          calendar_clock_enabled: Boolean($("ctxCalClock")?.checked),
          calendar_name: ($("ctxCalName")?.value || "").trim(),
          calendar_ics_url: ($("ctxCalIcs")?.value || "").trim(),
          weather_enabled: $("wxAuto").checked,
          weather_city: $("wxCity").value.trim() || "Berlin",
          hydration_enabled: $("hydEnabled").checked,
          hydration_interval_min: Number($("hydMin").value) || 60,
          ...($("trAuto") ? { transit_enabled: $("trAuto").checked, transit_direction: $("trDirection").value.trim() } : {}),
        }),
      });
      toast("Smart desk settings saved");
      refreshSmartConfig();
    } catch (err) { toast(err.message); }
  }

  ["ctxEnabled", "ctxOnAir", "ctxCoding", "ctxIdle", "ctxIdleMin", "ctxCal", "ctxCalClock", "ctxCalName", "ctxCalIcs", "wxAuto", "hydEnabled", "hydMin", "trAuto", "trDirection"].forEach((id) => {
    if ($(id)) $(id).onchange = saveSmartConfig;
  });
  if ($("btnCalRefresh")) $("btnCalRefresh").onclick = async () => {
    try {
      const res = await api("/api/calendars?request=1");
      await refreshSmartConfig();
      const n = (res.calendars || []).length;
      toast(n ? `Loaded ${n} macOS calendar(s)` : `Calendar access: ${res.auth_status} (check System Settings → Privacy → Calendars)`);
    } catch (err) { toast(err.message); }
  };
  if ($("btnCalClockSend")) $("btnCalClockSend").onclick = async () => {
    try {
      const res = await api("/api/calendar_clock", {
        method: "POST",
        body: JSON.stringify({
          calendar_name: ($("ctxCalName")?.value || "").trim(),
          ics_url: ($("ctxCalIcs")?.value || "").trim(),
        }),
      });
      const ev = res.event;
      if ($("ctxCalReadout")) $("ctxCalReadout").textContent = ev ? `Live: ${ev.title} in ${ev.minutes_left}m` : "Live: No meetings today (Free)";
      toast(ev ? `Calendar Clock sent: ${ev.title} (${ev.minutes_left}m)` : "Calendar Clock sent (No upcoming meetings)");
    } catch (err) { toast(err.message); }
  };

  if ($("schedFlashStart") && !$("schedFlashStart").value) {
    $("schedFlashStart").value = new Date().toISOString().slice(0, 10);
  }
  if ($("btnSchedFlashDevice")) $("btnSchedFlashDevice").onclick = async () => {
    const ok = await window.LOYUI.dialog({
      title: "Flash schedule to display memory?",
      body: "This experimental feature writes schedules directly to the panel's internal flash (Slots 4–8). On some EXYC-A firmware versions it can show the startup logo or disturb normal slot switching.",
      confirm: "Flash anyway",
      danger: true,
    });
    if (!ok) return;
    try {
      const start_date = $("schedFlashStart")?.value || new Date().toISOString().slice(0, 10);
      const end_date = $("schedFlashEnd")?.value || "2099-12-31";
      toast("Flashing schedule into display memory...");
      const res = await api("/api/work_schedule/flash_device", {
        method: "POST",
        body: JSON.stringify({ start_date, end_date }),
      });
      toast(`Flashed ${res.flashed.length} slots (${start_date} → ${end_date})`);
    } catch (err) { toast(err.message); }
  };

  // v4.0 Now Playing Pinned Switcher + Quick Actions
  function markPinned(activeId) {
    ["pinCalClock", "pinWxClock", "pinOnAir", "pinCoding"].forEach((id) => {
      if ($(id)) $(id).classList.toggle("active", id === activeId);
    });
  }
  if ($("pinCalClock")) $("pinCalClock").onclick = () => withTileProgress($("pinCalClock"), async () => {
    markPinned("pinCalClock");
    try {
      const res = await api("/api/calendar_clock", { method: "POST", body: "{}" });
      const ev = res.event;
      toast(ev ? `Calendar Clock: ${ev.title} (${ev.minutes_left}m)` : "Calendar Clock: Free Day");
    } catch (err) { toast(err.message); }
  });
  if ($("pinWxClock")) $("pinWxClock").onclick = () => withTileProgress($("pinWxClock"), async () => {
    markPinned("pinWxClock");
    try {
      const res = await api("/api/weather_clock", { method: "POST", body: "{}" });
      toast(`Weather Clock: ${res.weather.city} ${res.weather.temp_c}°C`);
    } catch (err) { toast(err.message); }
  });
  if ($("pinOnAir")) $("pinOnAir").onclick = () => withTileProgress($("pinOnAir"), async () => {
    markPinned("pinOnAir");
    try {
      await api("/api/gif_pack/send", { method: "POST", body: JSON.stringify({ filename: "11_mode_on_air_meeting.gif" }) });
      toast("Switched → ON AIR 🔴");
    } catch (err) { toast(err.message); }
  });
  if ($("pinCoding")) $("pinCoding").onclick = () => withTileProgress($("pinCoding"), async () => {
    markPinned("pinCoding");
    try {
      await api("/api/gif_pack/send", { method: "POST", body: JSON.stringify({ filename: "10_mode_coding.gif" }) });
      toast("Switched → Coding Mode");
    } catch (err) { toast(err.message); }
  });
  if ($("btnHomeHydrate")) $("btnHomeHydrate").onclick = async () => {
    try {
      await api("/api/hydration_now", { method: "POST", body: JSON.stringify({ duration_s: 10 }) });
      toast("💧 Flashed Drink Water (10s)");
    } catch (err) { toast(err.message); }
  };
  if ($("btnAutoCycle")) $("btnAutoCycle").onclick = async () => {
    try {
      const res = await api("/api/auto_cycle", { method: "POST", body: "{}" });
      const on = Boolean(res.auto_cycle_enabled);
      $("btnAutoCycle").classList.toggle("primary", on);
      $("btnAutoCycle").textContent = on ? "🔄 Auto-Cycle: ON" : "🔄 Auto-Cycle";
      toast(on ? "Auto-Cycle ON (Calendar → Weather → Synthwave every 5m)" : "Auto-Cycle paused");
    } catch (err) { toast(err.message); }
  };
  if ($("btnWxSend")) $("btnWxSend").onclick = async () => {
    try {
      const res = await api("/api/weather_clock", { method: "POST", body: JSON.stringify({ city: $("wxCity").value.trim() || "Berlin" }) });
      $("wxReadout").textContent = `Live: ${res.weather.city} · ${res.weather.temp_c}°C (${res.weather.kind})`;
      toast(`Sent ${res.weather.city} ${res.weather.temp_c}°C Weather Clock!`);
    } catch (err) { toast(err.message); }
  };
  // --- Transit Clock (Berlin U-/S-Bahn) -------------------------------------------------------
  function renderTransitStops(stops, heading) {
    const box = $("trResults");
    if (!stops.length) { box.innerHTML = `<div class="muted">No U-/S-Bahn station found nearby.</div>`; return; }
    box.innerHTML = (heading ? `<div class="muted">${esc(heading)}</div>` : "") + stops.map((st, i) => {
      const walk = st.distance_m != null ? ` · ${st.distance_m} m · ${st.walk_min} min walk` : "";
      const lines = (st.products || []).filter((p) => p === "subway" || p === "suburban").map((p) => (p === "subway" ? "U" : "S")).join("+");
      return `<button class="btn sm" data-tr="${i}" style="justify-content:flex-start;text-align:left;">${esc(st.name.replace(/ \(Berlin\)$/, ""))}<span class="muted">&nbsp;${esc(lines)}${esc(walk)}</span></button>`;
    }).join("");
    box.querySelectorAll("[data-tr]").forEach((b) => {
      b.onclick = () => pickTransitStop(stops[Number(b.dataset.tr)]);
    });
  }
  async function pickTransitStop(st) {
    trStop = { id: st.id, name: st.name.replace(/ \(Berlin\)$/, "") };
    $("trResults").innerHTML = "";
    $("trReadout").textContent = `Station: ${trStop.name}`;
    await sendTransitClock();
  }
  async function sendTransitClock() {
    if (!trStop) { toast("Pick a station first: tap 📍 Near me or type your address"); return; }
    try {
      const res = await api("/api/transit_clock", {
        method: "POST",
        body: JSON.stringify({ stop_id: trStop.id, stop_name: trStop.name, direction: $("trDirection").value.trim() }),
      });
      const d = (res.departures || [])[0];
      $("trReadout").textContent = d ? `${trStop.name} · next ${d.line} → ${d.direction} ${d.time}` : `${trStop.name} · no departures soon`;
      toast(`Transit Clock: ${trStop.name}`);
    } catch (err) { toast(err.message); }
  }
  async function findTransit(params, heading) {
    $("trResults").innerHTML = `<div class="muted">Searching…</div>`;
    try {
      const res = await api(`/api/transit/nearby?${new URLSearchParams(params)}`);
      renderTransitStops(res.stops || [], heading || (res.address ? `Closest to ${res.address}:` : "Closest stations:"));
    } catch (err) { $("trResults").innerHTML = ""; toast(err.message); }
  }
  if ($("btnTrNear")) $("btnTrNear").onclick = () => {
    if (!navigator.geolocation) { toast("Location is not available here: type your address instead"); $("trQuery").focus(); return; }
    $("trResults").innerHTML = `<div class="muted">Finding your location…</div>`;
    navigator.geolocation.getCurrentPosition(
      (pos) => findTransit({ lat: pos.coords.latitude.toFixed(5), lon: pos.coords.longitude.toFixed(5) }, "Closest to you:"),
      () => { $("trResults").innerHTML = ""; toast("Location blocked or unavailable: type your address instead"); $("trQuery").focus(); },
      { enableHighAccuracy: false, timeout: 10000, maximumAge: 600000 },
    );
  };
  async function runTransitQuery() {
    const q = $("trQuery").value.trim();
    if (q.length < 2) { toast("Type your address (street + number) or a station name"); return; }
    if (/\d/.test(q)) return findTransit({ address: q }); // has a house number: treat it as an address
    $("trResults").innerHTML = `<div class="muted">Searching…</div>`;
    try {
      const res = await api(`/api/transit/stops?${new URLSearchParams({ q })}`);
      renderTransitStops(res.stops || [], "Stations:");
    } catch (err) { $("trResults").innerHTML = ""; toast(err.message); }
  }
  if ($("btnTrFind")) $("btnTrFind").onclick = runTransitQuery;
  if ($("trQuery")) $("trQuery").onkeydown = (e) => { if (e.key === "Enter") runTransitQuery(); };
  if ($("btnTrSend")) $("btnTrSend").onclick = sendTransitClock;

  if ($("btnNtfFlash")) $("btnNtfFlash").onclick = async () => {
    try {
      await api("/api/notify", {
        method: "POST",
        body: JSON.stringify({
          title: $("ntfTitle").value.trim() || "ALERT",
          subtitle: $("ntfSub").value.trim(),
          style: $("ntfStyle").value,
          duration_s: Number($("ntfDur").value) || 8,
        }),
      });
      toast("Alert flashed on display (auto-restores Slot 1)");
    } catch (err) { toast(err.message); }
  };
  if ($("btnHydrateNow")) $("btnHydrateNow").onclick = async () => {
    try {
      await api("/api/hydration_now", { method: "POST", body: JSON.stringify({ duration_s: 10 }) });
      toast("💧 Hydration reminder flashed!");
    } catch (err) { toast(err.message); }
  };
  $("btnSendSysWidget").onclick = () => api("/api/widget_frame", { method: "POST", body: JSON.stringify({ kind: "system", send: connected }) }).then((r) => { frames = [base64ToBytes(r.frame_b64)]; activeFrame = 0; renderCanvas(); toast("System widget rendered"); }).catch((e) => toast(e.message));
  $("btnSendNpWidget").onclick = () => api("/api/widget_frame", { method: "POST", body: JSON.stringify({ kind: "now_playing", send: connected }) }).then((r) => { frames = [base64ToBytes(r.frame_b64)]; activeFrame = 0; renderCanvas(); toast("Now Playing widget rendered"); }).catch((e) => toast(e.message));
  $("btnSendCard").onclick = () => api("/api/widget_frame", { method: "POST", body: JSON.stringify({ kind: "focus", title: $("cardTitle").value, subtitle: $("cardSub").value, accent: $("cardColor").value, send: connected }) }).then((r) => { frames = [base64ToBytes(r.frame_b64)]; activeFrame = 0; renderCanvas(); toast("Status card sent"); }).catch((e) => toast(e.message));

  let focusEndsAt = 0;
  function updateFocusReadout() {
    if (!focusEndsAt) return;
    const rem = Math.max(0, Math.round((focusEndsAt - Date.now()) / 1000));
    const mm = String(Math.floor(rem / 60)).padStart(2, "0");
    const ss = String(rem % 60).padStart(2, "0");
    if ($("pomoReadout")) $("pomoReadout").textContent = `${mm}:${ss}`;
    if (rem <= 0) {
      clearInterval(pomoTimer);
      focusEndsAt = 0;
    }
  }
  $("btnPomoStart").onclick = async () => {
    clearInterval(pomoTimer);
    const totalMin = Math.max(1, Math.min(90, Number($("pomoMin").value) || 25));
    try {
      const res = await api("/api/desk/admin/timer", {
        method: "POST",
        body: JSON.stringify({ action: "start", focusMin: totalMin }),
      });
      focusEndsAt = (res && res.timer && res.timer.endsAt) || (Date.now() + totalMin * 60000);
      updateFocusReadout();
      pomoTimer = setInterval(updateFocusReadout, 1000);
      toast(`Focus started (${totalMin}m) on all screens`);
    } catch (err) { toast(err.message); }
  };
  $("btnPomoStop").onclick = async () => {
    clearInterval(pomoTimer);
    focusEndsAt = 0;
    const mins = Math.max(1, Math.min(90, Number($("pomoMin").value) || 25));
    if ($("pomoReadout")) $("pomoReadout").textContent = `${String(mins).padStart(2, "0")}:00`;
    try {
      await api("/api/desk/admin/timer", { method: "POST", body: JSON.stringify({ action: "stop" }) });
      toast("Focus timer stopped");
    } catch (err) { toast(err.message); }
  };

  $("btnMicEnable").onclick = () => sendCtrl({ action: "music_spectrum", style: Number($("micStyle").value) || 0, use_device_mic: true }, "Mic rhythm enabled");
  $("btnAmbApply").onclick = () => sendCtrl({ action: "ambient_light", style_light: Number($("ambMode").value), color: $("ambCol").value }, "Ambient light applied");
  $("btnCdStart").onclick = () => sendCtrl({ action: "countdown", hours: 0, minutes: Number($("cdM").value) || 0, seconds: Number($("cdS").value) || 0 }, "Countdown started");
  $("btnSbSet").onclick = () => sendCtrl({ action: "scoreboard", red: Number($("sbR").value) || 0, blue: Number($("sbB").value) || 0 }, "Scoreboard updated");

  // ---------------- Developer Diagnostics ----------------
  async function refreshDiagnostics() {
    try {
      const d = await api("/api/diagnostics");
      $("diagSummary").textContent = `Profile: ${d.profile} · MTU: ${d.negotiated_mtu ?? "—"} · RSSI: ${d.last_rssi ?? "—"} · Measured: ${d.last_measured_bps ?? "—"} B/s`;
      const log = $("packetLog");
      log.innerHTML = d.recent_packets.map((p) => `<div class="pkt-row ${esc(p.dir)}"><strong>${esc(p.dir)}</strong> (${esc(p.len)}B) ${esc(String(p.hex).slice(0, 140))}</div>`).join("");
    } catch (_) {}
  }
  $("btnRefreshPkts").onclick = refreshDiagnostics;
  $("btnExportDiag").onclick = async () => {
    const d = await api("/api/diagnostics");
    const blob = new Blob([JSON.stringify(d, null, 2)], { type: "application/json" });
    const url = URL.createObjectURL(blob);
    const a = document.createElement("a"); a.href = url; a.download = "loy_studio_diagnostics.json"; a.click();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
  };
  $("btnClearFlash").onclick = async () => {
    const ok = await window.LOYUI.dialog({
      title: "Clear display flash?",
      body: "Erase all stored programs from the display's internal flash memory?",
      confirm: "Clear flash",
      danger: true,
    });
    if (ok) {
      sendCtrl({ action: "delete_all" }, "Cleared device flash");
    }
  };

  // ---------------- Connect from Phone & Real-Time WebSocket Sync ----------------
  function renderClientsList(clients) {
    if ($("clientCount")) $("clientCount").textContent = clients.length;
    if ($("connectedClientsList")) {
      $("connectedClientsList").innerHTML = clients.length
        ? clients.map((c) => `<div><strong>${esc(c.kind)}</strong> · ${esc(c.ip)} <span class="muted">(since ${esc(c.connected_at)})</span></div>`).join("")
        : "No active browser clients.";
    }
  }

  async function loadPhoneConnect() {
    try {
      const data = await api("/api/phone_connect");
      $("phoneQrImg").src = "data:image/png;base64," + data.qr_png_b64;
      $("phoneUrlBox").value = data.url;
      $("lanStatusBadge").textContent = data.lan_enabled ? `LAN Active (${data.lan_ip})` : "Localhost Only";
      $("lanStatusBadge").className = "badge " + (data.lan_enabled ? "green" : "amber");
      $("phoneLanHint").innerHTML = data.lan_enabled
        ? `Scan this QR code with your iPhone or Android camera on the same Wi-Fi — no URL token needed.`
        : `Currently bound to 127.0.0.1 only. Restart with <code>python app/server.py --lan</code> to enable phone access.`;
      if ($("lanPwdHint")) {
        $("lanPwdHint").textContent = data.password_set
          ? "Wi-Fi password protection is active. Changing it signs every phone out."
          : "Phone access is locked until you set a Wi-Fi password (6+ characters) above.";
      }
      renderClientsList(data.clients || []);
      loadLanSessions();
    } catch (_) {}
  }

  async function loadLanSessions() {
    const box = $("lanSessionsBox");
    const list = $("lanSessionsList");
    if (!box || !list) return;
    try {
      const { sessions } = await api("/api/auth/sessions"); // Mac-only endpoint (403 on phones)
      box.classList.remove("hidden");
      $("lanSessionCount").textContent = String(sessions.length);
      list.replaceChildren();
      if (!sessions.length) { list.textContent = "No phones signed in."; return; }
      sessions.forEach((s) => {
        const row = document.createElement("div");
        row.className = "inline";
        row.style.justifyContent = "space-between";
        const label = document.createElement("span");
        const seen = new Date((s.last_seen || 0) * 1000).toLocaleString();
        label.textContent = `${s.ip} · ${(s.ua || "").slice(0, 40)} · last seen ${seen}`;
        const btn = document.createElement("button");
        btn.className = "btn sm";
        btn.textContent = "Sign out";
        btn.onclick = async () => {
          try { await api("/api/auth/sessions", { method: "POST", body: JSON.stringify({ id: s.id }) }); loadLanSessions(); toast("Phone signed out"); }
          catch (err) { toast(err.message); }
        };
        row.append(label, btn);
        list.appendChild(row);
      });
    } catch (_) { box.classList.add("hidden"); }
  }
  $("btnCopyPhoneUrl").onclick = () => {
    navigator.clipboard?.writeText($("phoneUrlBox").value);
    toast("Copied URL");
  };
  if ($("btnSaveLanPwd")) $("btnSaveLanPwd").onclick = async () => {
    try {
      const pwd = $("lanPwdInput").value.trim();
      const res = await api("/api/auth/set_password", { method: "POST", body: JSON.stringify({ password: pwd }) });
      $("lanPwdInput").value = "";
      toast(res.password_enabled ? "Wi-Fi password updated: phones must sign in again" : "Phone access locked");
      loadPhoneConnect();
    } catch (err) { toast(err.message); }
  };

  if ($("authForm")) $("authForm").onsubmit = async (e) => {
    e.preventDefault();
    const pwd = $("authPwdInput").value;
    try {
      const res = await api("/api/auth/login", { method: "POST", body: JSON.stringify({ password: pwd }) });
      if (res.token) setLanToken(res.token);
      $("authPwdInput").value = "";
      hideAuthModal();
      toast("Unlocked LOY Studio");
      initAuthenticatedData();
    } catch (err) {
      showAuthModal(err.message || "Incorrect password");
    }
  };

  // ---------------- In-App Auto-Updater ----------------
  async function checkForAppUpdate(silent = false) {
    try {
      const info = await api("/api/update/check");
      if ($("updVersionBadge") && info.current_version) {
        $("updVersionBadge").textContent = `v${info.current_version}`;
      }
      if (!info.ok) {
        if ($("updStatusText")) $("updStatusText").textContent = info.error || "Unable to check updates.";
        if (!silent) toast(info.error || "Update check failed");
        return;
      }
      if (info.update_available) {
        if ($("updStatusText")) $("updStatusText").textContent = `Update available: v${info.latest_version} (current v${info.current_version})`;
        if ($("btnUpdApply")) $("btnUpdApply").classList.remove("hidden");
        if ($("updateBannerText")) $("updateBannerText").textContent = `🚀 LOY Studio v${info.latest_version} is available!`;
        if ($("updateBanner")) $("updateBanner").classList.remove("hidden");
        if (!silent) toast(`Update v${info.latest_version} available!`);
      } else {
        if ($("updStatusText")) $("updStatusText").textContent = `Up to date (v${info.current_version} · latest v${info.latest_version})`;
        if ($("btnUpdApply")) $("btnUpdApply").classList.add("hidden");
        if (!silent) toast(`You are on the latest version (v${info.current_version})`);
      }
    } catch (err) {
      if (!silent) toast(err.message);
    }
  }

  let _updatingApp = false;
  async function applyAppUpdate() {
    if (_updatingApp) return;
    _updatingApp = true;
    const btns = [$("btnUpdApply"), $("btnBannerUpdate")].filter(Boolean);
    btns.forEach((b) => { b.disabled = true; b.dataset.prevText = b.textContent; b.textContent = "Downloading..."; });
    try {
      toast("Downloading update & preparing restart...");
      if ($("updStatusText")) $("updStatusText").textContent = "Downloading latest release... please wait (~10–20s).";
      const res = await api("/api/update/apply", { method: "POST", body: "{}" });
      if (res.mode === "browser" && res.release_url) {
        window.open(res.release_url, "_blank");
        toast(res.message || "Opened GitHub Release page");
        btns.forEach((b) => { b.disabled = false; b.textContent = b.dataset.prevText || "Install Update"; });
        _updatingApp = false;
      } else if (res.restarting) {
        const where = res.install_path ? ` (${res.install_path})` : "";
        if ($("updStatusText")) $("updStatusText").textContent = `Installing v${res.latest_version}${where} — relaunching shortly...`;
        btns.forEach((b) => { b.textContent = "Restarting..."; });
        toast(`Installing v${res.latest_version} — LOY Studio will relaunch in a few seconds!`);
      }
    } catch (err) {
      toast(err.message);
      if ($("updStatusText")) $("updStatusText").textContent = `Update failed: ${err.message}`;
      btns.forEach((b) => { b.disabled = false; b.textContent = b.dataset.prevText || "Install Update"; });
      _updatingApp = false;
    }
  }

  if ($("btnUpdCheck")) $("btnUpdCheck").onclick = () => checkForAppUpdate(false);
  if ($("btnUpdApply")) $("btnUpdApply").onclick = applyAppUpdate;
  if ($("btnBannerUpdate")) $("btnBannerUpdate").onclick = applyAppUpdate;
  if ($("btnBannerDismiss")) $("btnBannerDismiss").onclick = () => $("updateBanner")?.classList.add("hidden");
  if ($("btnUpdSaveToken")) $("btnUpdSaveToken").onclick = async () => {
    try {
      const tok = ($("updTokenInput")?.value || "").trim();
      await api("/api/update/token", { method: "POST", body: JSON.stringify({ token: tok }) });
      if ($("updTokenInput")) $("updTokenInput").value = "";
      toast(tok ? "GitHub token saved — checking updates..." : "GitHub token cleared");
      if (tok) checkForAppUpdate(false);
    } catch (err) { toast(err.message); }
  };
  setTimeout(() => checkForAppUpdate(true), 2500);

  // Live ticking HH:MM overlay for Weather Clock & Calendar Clock in the Home LED Bezel
  function tickLiveClockOverlay() {
    const el = $("homeLiveClockOverlay");
    if (!el || el.classList.contains("hidden")) return;
    const now = new Date();
    const hh = String(now.getHours()).padStart(2, "0");
    const mm = String(now.getMinutes()).padStart(2, "0");
    const sep = now.getSeconds() % 2 === 0 ? ":" : " ";
    el.textContent = `${hh}${sep}${mm}`;
  }
  setInterval(tickLiveClockOverlay, 1000);
  tickLiveClockOverlay();

  let ws = null;
  let wsRetryTimer = null;
  function connectWebSocket() {
    if (ws) { try { ws.close(); } catch (_) {} }
    clearTimeout(wsRetryTimer);
    const proto = location.protocol === "https:" ? "wss:" : "ws:";
    const tok = getLanToken();
    const qs = tok ? `?token=${encodeURIComponent(tok)}` : "";
    ws = new WebSocket(`${proto}//${location.host}/ws${qs}`);
    ws.onopen = () => {
      $("offlineBanner").classList.add("hidden");
    };
    ws.onmessage = (ev) => {
      try {
        const msg = JSON.parse(ev.data);
        if (msg.event === "status_update") applyStatus(msg.data);
        else if (msg.event === "smart_config_update") refreshSmartConfig();
        else if (msg.event === "clients_update") renderClientsList(msg.data);
        else if (msg.event === "library_update") loadLibrary();
        else if (msg.event === "schedule_update") loadWorkSchedule();
        else if (msg.event === "transfer_update") {
          const t = msg.data;
          if (t.active) {
            $("transferBar").classList.remove("hidden");
            $("transferLabel").textContent = `${t.label || "Uploading"} (${t.profile})`;
            $("transferFill").style.width = `${t.percent}%`;
            $("transferMeta").textContent = `${t.sent_frames}/${t.total_frames} frames · ${t.percent}% · ETA ${t.eta_s}s`;
            if (activeSendingTile) setTileProgressText(activeSendingTile, `Sending… ${t.percent}%`);
          } else if (t.error) {
            $("transferBar").classList.add("hidden");
          } else {
            $("transferFill").style.width = "100%";
            $("transferMeta").textContent = `Done (${t.measured_bps} B/s)`;
            if (activeSendingTile) setTileProgressText(activeSendingTile, "Sending… 100%");
            setTimeout(() => $("transferBar").classList.add("hidden"), 900);
          }
        }
      } catch (_) {}
    };
    ws.onclose = async () => {
      // Check if closed due to auth vs real server offline
      try {
        const st = await api("/api/auth/status");
        if (!st.authenticated) {
          showAuthModal("");
          return;
        }
      } catch (_) {}
      $("offlineBanner").classList.remove("hidden");
      wsRetryTimer = setTimeout(connectWebSocket, 2500);
    };
    ws.onerror = () => { try { ws.close(); } catch (_) {} };
  }

  // Register PWA Service Worker when running in a secure context (localhost / HTTPS)
  if ("serviceWorker" in navigator && (location.hostname === "127.0.0.1" || location.hostname === "localhost" || location.protocol === "https:")) {
    navigator.serviceWorker.register("/static/sw.js").catch(() => {});
  }

  // ---------------- Home Quick Desk Modes ----------------
  const QUICK_DESK_MODES = [
    { label: "Deep Focus", kind: "gif", target: "09_mode_deep_focus.gif", img: "/gifs/09_mode_deep_focus.gif" },
    { label: "Coding", kind: "gif", target: "10_mode_coding.gif", img: "/gifs/10_mode_coding.gif" },
    { label: "ON AIR", kind: "gif", target: "11_mode_on_air_meeting.gif", img: "/gifs/11_mode_on_air_meeting.gif" },
    { label: "Coffee Break", kind: "gif", target: "13_mode_coffee_break.gif", img: "/gifs/13_mode_coffee_break.gif" },
    { label: "Lunch", kind: "gif", target: "19_mode_lunch.gif", img: "/gifs/19_mode_lunch.gif" },
    { label: "Ship It", kind: "gif", target: "27_mode_ship_it.gif", img: "/gifs/27_mode_ship_it.gif" },
    { label: "Out of Office", kind: "gif", target: "25_mode_out_of_office.gif", img: "/gifs/25_mode_out_of_office.gif" },
    { label: "Sleep", kind: "gif", target: "22_mode_sleep.gif", img: "/gifs/22_mode_sleep.gif" },
    { label: "Lo-Fi Vibe", kind: "gif", target: "16_mode_music_vibe.gif", img: "/gifs/16_mode_music_vibe.gif" },
    { label: "Gaming", kind: "gif", target: "15_mode_gaming_chill.gif", img: "/gifs/15_mode_gaming_chill.gif" },
    { label: "Synthwave Clock", kind: "clock", target: "hw_synthwave_sun", img: "/api/hw_clock_preview/hw_synthwave_sun" },
    { label: "Hacker Clock", kind: "clock", target: "hw_matrix_terminal", img: "/api/hw_clock_preview/hw_matrix_terminal" },
    { label: "Starlight", kind: "clock", target: "hw_galaxy_stars", img: "/api/hw_clock_preview/hw_galaxy_stars" },
  ];
  function renderQuickModes() {
    const grid = $("homeQuickModes");
    if (!grid) return;
    grid.innerHTML = "";
    QUICK_DESK_MODES.forEach((m) => {
      const btn = document.createElement("button");
      btn.type = "button";
      btn.className = "quick-mode-btn";
      btn.innerHTML = `<img src="${m.img}" alt="${m.label}" /><span>${m.label}</span>`;
      btn.onclick = () => withTileProgress(btn, async () => {
        try {
          if (m.kind === "gif") {
            await api("/api/gif_pack/send", { method: "POST", body: JSON.stringify({ file: m.target }) });
          } else {
            await api("/api/hw_text_clock", { method: "POST", body: JSON.stringify({ shape: m.target, sync_first: true }) });
          }
          recordSent(m.label);
          toast(`Switched to ${m.label}`);
        } catch (err) { toast(err.message); }
      });
      grid.appendChild(btn);
    });
  }

  // ---------------- Init ----------------
  renderQuickModes();
  try {
    const draft = JSON.parse(localStorage.getItem("loy_draft_v2") || "null");
    if (draft && draft.w === gridW && draft.h === gridH && draft.f) frames = [base64ToBytes(draft.f)];
  } catch (_) {}
  renderPalette(PALETTES.studio);
  renderRecentColors();
  updateCanvasSize();
  renderFrameStrip();
  function initAuthenticatedData() {
    api("/api/status").then(applyStatus).catch(() => {});
    loadWorkSchedule();
    loadExploreGifs();
    connectWebSocket();
  }

  api("/api/auth/status").then((st) => {
    if (st.authenticated) {
      hideAuthModal();
      initAuthenticatedData();
    } else {
      showAuthModal(st.setup_required ? "Phone access is locked. Set a Wi-Fi password on your Mac first (Device → Phone Access)." : "");
    }
  }).catch(() => initAuthenticatedData());
})();
