/**
 * Desk display: any browser becomes a display of the desk (docs/desk-os.md).
 * Joins once with approval in LOY Studio on the Mac, then keeps a WebSocket open and shows the
 * desk scene, the focus timer and the cards the hub picks. Taps go back to the hub.
 */
(() => {
  "use strict";
  const app = document.getElementById("app");
  const KEY = "desk_display_token";
  let ledImg = null; // kept across renders so the LED GIF doesn't restart
  const store = {
    get() { try { return localStorage.getItem(KEY); } catch (_) { return null; } },
    set(v) { try { v ? localStorage.setItem(KEY, v) : localStorage.removeItem(KEY); } catch (_) { /* private mode */ } },
  };

  function h(tag, attrs = {}, ...kids) {
    const el = document.createElement(tag);
    for (const [k, v] of Object.entries(attrs)) {
      if (k === "class") el.className = v;
      else if (k === "style") el.style.cssText = v;
      else if (k.startsWith("on")) el.addEventListener(k.slice(2), v);
      else if (v !== false && v != null) el.setAttribute(k, v);
    }
    for (const kid of kids.flat()) if (kid != null && kid !== false) el.append(kid instanceof Node ? kid : String(kid));
    return el;
  }

  // --- joining ------------------------------------------------------------------------------
  function guessName() {
    const ua = navigator.userAgent;
    if (/iPad/.test(ua)) return "iPad";
    if (/Android/.test(ua)) return /Mobile/.test(ua) ? "Android phone" : "Android tablet";
    if (/iPhone/.test(ua)) return "iPhone";
    if (/Macintosh/.test(ua)) return "Mac browser";
    if (/Windows/.test(ua)) return "Windows browser";
    return "Browser";
  }

  function showJoin(message) {
    const name = h("input", { type: "text", value: guessName(), maxlength: "40", "aria-label": "Name for this screen" });
    const err = h("div", { class: "muted" }, message || "");
    const go = h("button", { class: "on" }, "Join the desk");
    go.onclick = async () => {
      go.disabled = true;
      try {
        const r = await fetch("/api/desk/join", { method: "POST", headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ name: name.value.trim() || guessName(), kind: "browser" }) });
        const j = await r.json();
        if (!r.ok) throw new Error(j.error || `HTTP ${r.status}`);
        waitForApproval(j.id, j.code);
      } catch (e) { err.textContent = e.message; go.disabled = false; }
    };
    app.replaceChildren(h("div", { class: "center" },
      h("div", { style: "font-size:28px;font-weight:700" }, "Make this screen a desk display"),
      h("div", { class: "muted" }, "It shows the desk scene, the time and the cards you choose in LOY Studio."),
      name, go, err));
  }

  function waitForApproval(id, code) {
    app.replaceChildren(h("div", { class: "center" },
      h("div", { class: "muted" }, "In LOY Studio on the Mac, open Home or Screens and tap Allow. Check the code:"),
      h("div", { class: "code" }, `${code.slice(0, 3)} ${code.slice(3)}`),
      h("div", { class: "dim" }, "Waiting for the Mac…")));
    const poll = async () => {
      try {
        const r = await fetch(`/api/desk/join/${encodeURIComponent(id)}`);
        const j = await r.json();
        if (j.status === "allowed") { store.set(j.token); connect(); return; }
        if (j.status === "denied") { showJoin("The Mac said no."); return; }
        if (j.status === "expired") { showJoin("The request timed out. Try again."); return; }
      } catch (_) { /* keep trying */ }
      setTimeout(poll, 2000);
    };
    poll();
  }

  // --- live desk ----------------------------------------------------------------------------
  let ws = null, retry = 1000, dropTimer = null;
  let st = null, layout = { cards: [], deck: [] }, feed = null;
  let wakeLock = null;
  // Pages: the Mac's `page` per card, plus extra pages for cards that don't fit this screen.
  let page = 0, pageScene = null, lastTouch = 0, lastFlip = Date.now(), pageCount = 1;
  // Live Captions state (received over `/api/desk/ws` when authorized on the hub).
  const cap = { sessionId: "", lastSeq: -1, state: "stopped", partial: "", history: [], lang: "", source: "", pos: "bottom", size: "m" };
  try {
    cap.pos = localStorage.getItem("loy_cap_pos") || "bottom";
    cap.size = localStorage.getItem("loy_cap_size") || "m";
  } catch (_) {}

  function isRtlText(s) {
    return /[\u0600-\u06FF\u0750-\u077F\u08A0-\u08FF]/.test(s || "");
  }

  function onTranscription(m) {
    if (!m || !m.sessionId) return;
    if (m.sessionId !== cap.sessionId) {
      cap.sessionId = m.sessionId;
      cap.lastSeq = -1;
      cap.history = [];
      cap.partial = "";
    }
    const seq = Number(m.sequence || 0);
    if (seq <= cap.lastSeq) return;
    cap.lastSeq = seq;
    cap.state = m.state || "listening";
    cap.lang = m.language || cap.lang;
    cap.source = m.source || cap.source;
    const text = (m.text || "").trim();
    if (cap.state === "stopped") {
      cap.partial = "";
      renderCaptions();
      return;
    }
    if (text) {
      if (m.isFinal) {
        cap.partial = "";
        cap.history.push({ text, lang: cap.lang });
        if (cap.history.length > 40) cap.history.shift();
      } else {
        cap.partial = text;
      }
    }
    renderCaptions();
  }

  function renderCaptions() {
    let el = document.getElementById("captionsOverlay");
    const active = cap.state === "listening" || cap.state === "paused";
    if (!active && !cap.partial) {
      if (el) el.remove();
      return;
    }
    if (!el) {
      el = document.createElement("div");
      el.id = "captionsOverlay";
      el.setAttribute("role", "region");
      el.setAttribute("aria-live", "polite");
      document.body.append(el);
    }
    el.className = `captions-overlay pos-${cap.pos} sz-${cap.size}`;
    const cyclePos = () => {
      const order = ["bottom", "top", "full"];
      cap.pos = order[(order.indexOf(cap.pos) + 1) % order.length];
      try { localStorage.setItem("loy_cap_pos", cap.pos); } catch (_) {}
      renderCaptions();
    };
    const cycleSize = () => {
      const order = ["s", "m", "l", "xl"];
      cap.size = order[(order.indexOf(cap.size) + 1) % order.length];
      try { localStorage.setItem("loy_cap_size", cap.size); } catch (_) {}
      renderCaptions();
    };
    const latestFinal = cap.history.length ? cap.history[cap.history.length - 1].text : "";
    const primary = cap.partial || latestFinal || (cap.state === "paused" ? "Captions paused" : "Listening on-device…");
    const prior = cap.pos === "full"
      ? cap.history.slice(0, cap.partial ? cap.history.length : Math.max(0, cap.history.length - 1))
      : cap.history.slice(cap.partial ? -2 : -3, cap.partial ? cap.history.length : Math.max(0, cap.history.length - 1));
    const rtl = isRtlText(primary);
    el.replaceChildren(
      h("div", { class: "captions-bar" },
        h("span", { class: "captions-pill" },
          h("span", { class: "live-dot" }),
          `Live Captions · On-Device${cap.source ? " · " + cap.source : ""}${cap.lang ? " · " + cap.lang.toUpperCase() : ""}`),
        h("div", { class: "captions-controls" },
          h("button", { onclick: cycleSize, title: "Subtitle size" }, `Aa ${cap.size.toUpperCase()}`),
          h("button", { onclick: cyclePos, title: "Subtitle layout" }, cap.pos === "full" ? "Full" : cap.pos === "top" ? "Top" : "Bottom"))),
      prior.length ? h("div", { class: "captions-history" }, ...prior.map((x) =>
        h("div", { dir: isRtlText(x.text) ? "rtl" : "ltr" }, x.text))) : null,
      h("div", { class: `captions-current${cap.partial ? " partial" : ""}`, dir: rtl ? "rtl" : "ltr" }, primary),
    );
  }

  function showReconnectOverlay(show) {
    let el = document.getElementById("reconnectOverlay");
    if (show) {
      if (!el) {
        el = h("div", { id: "reconnectOverlay", class: "reconnect-overlay", role: "status" },
          h("div", { class: "reconnect-box" },
            h("strong", {}, "Reconnecting to desk host…"),
            h("div", { class: "muted", style: "font-size:14px;margin-top:4px;" }, "Waiting for LOY Studio on the Mac"),
          ),
        );
        document.body.append(el);
      }
    } else if (el) {
      el.remove();
    }
  }

  function connect() {
    const token = store.get();
    if (!token) { showJoin(); return; }
    ws = new WebSocket(`${location.protocol === "https:" ? "wss" : "ws"}://${location.host}/api/desk/ws`);
    ws.onopen = () => {
      retry = 1000;
      clearTimeout(dropTimer);
      dropTimer = null;
      showReconnectOverlay(false);
      setStatus("");
      keepAwake();
      ws.send(JSON.stringify({ type: "hello", token, caps: ["cards"], screen: [innerWidth, innerHeight] }));
    };
    ws.onmessage = (e) => {
      let m; try { m = JSON.parse(e.data); } catch (_) { return; }
      if (m.type === "error" && m.error === "not_paired") { store.set(null); ws.onclose = null; showReconnectOverlay(false); showJoin("This screen was removed from the desk. Join again."); return; }
      if (m.type === "state") st = m;
      else if (m.type === "layout") layout = m;
      else if (m.type === "feed") feed = m;
      else if (m.type === "ai.transcription") { onTranscription(m); return; }
      render();
    };
    ws.onclose = () => {
      setStatus("Reconnecting…");
      if (!dropTimer) dropTimer = setTimeout(() => showReconnectOverlay(true), 2500);
      setTimeout(connect, retry);
      retry = Math.min(retry * 2, 30000);
    };
  }

  function tap(msg) {
    if (ws && ws.readyState === 1) ws.send(JSON.stringify({ type: "tap", ...msg }));
    keepAwake();
  }

  async function keepAwake() {
    try { if (!wakeLock && navigator.wakeLock) { wakeLock = await navigator.wakeLock.request("screen"); wakeLock.onrelease = () => { wakeLock = null; }; } } catch (_) { /* not allowed */ }
  }
  document.addEventListener("visibilitychange", () => { if (document.visibilityState === "visible") keepAwake(); });

  function setStatus(text) {
    let el = document.querySelector(".status");
    if (!el) { el = h("div", { class: "status" }); document.body.append(el); }
    el.textContent = text;
  }

  const pad = (n) => String(n).padStart(2, "0");

  // Same packing as the hub and the phone: each card in the first free spot that fits, in order.
  function spotsFor(items, cols = 4) {
    const taken = [];
    const fits = (x, y, w, h) => { for (let dy = 0; dy < h; dy++) for (let dx = 0; dx < w; dx++) if ((taken[y + dy] || [])[x + dx]) return false; return true; };
    return items.map((it) => {
      const w = Math.min(it.w, cols), h = it.h;
      for (let y = 0; ; y++) {
        let spot = -1;
        for (let x = 0; x <= cols - w; x++) if (fits(x, y, w, h)) { spot = x; break; }
        if (spot < 0) continue;
        for (let dy = 0; dy < h; dy++) { taken[y + dy] = taken[y + dy] || []; for (let dx = 0; dx < w; dx++) taken[y + dy][spot + dx] = true; }
        return { x: spot, y, w, h };
      }
    });
  }
  function place(items, cols = 4) {
    return spotsFor(items, cols).reduce((rows, p) => Math.max(rows, p.y + p.h), 0);
  }

  // Same rule as the hub (desk_layout.pages) and the phone (DeskGrid.pages): group by `page`, then
  // cards that don't fit in rowsFit rows move to an extra page after it. A too-tall card gets its own page.
  function pages(items, rowsFit, cols) {
    const out = [];
    const nums = [...new Set(items.map((it) => it.page || 0))].sort((a, b) => a - b);
    for (const n of nums) {
      let rest = items.filter((it) => (it.page || 0) === n);
      while (rest.length) {
        const spots = spotsFor(rest, cols);
        let fit = rest.filter((_, i) => spots[i].y + spots[i].h <= rowsFit);
        if (!fit.length) fit = rest.slice(0, 1);
        out.push(fit);
        rest = rest.filter((it) => !fit.includes(it));
      }
    }
    return out;
  }

  const MIN_ROW_PX = 130, GAP_PX = 14, CHROME_PX = 22;
  function rowsThatFit() {
    const cs = getComputedStyle(app);
    const hpx = app.clientHeight - parseFloat(cs.paddingTop) - parseFloat(cs.paddingBottom) - CHROME_PX;
    return Math.max(1, Math.floor((hpx + GAP_PX) / (MIN_ROW_PX + GAP_PX)));
  }

  function goPage(n) {
    if (pageCount < 2) return;
    page = ((n % pageCount) + pageCount) % pageCount;
    lastFlip = Date.now();
    render();
  }

  function sessionLine(x) {
    const color = x.status === "working" ? "#22c55e" : (x.status === "waiting" || x.status === "needs_you") ? "#f59e0b" : "#475569";
    const what = x.status === "working" ? "Working" + (x.detail ? ": " + x.detail : "") : x.status === "needs_you" ? "Needs you" + (x.detail ? ": " + x.detail : "") : x.status === "waiting" ? "Done, your turn" : "Idle";
    return h("div", { style: "padding:3px 0" }, h("span", { class: "dot", style: `background:${color}` }),
      `${x.project}${x.branch ? " · " + x.branch : ""}`, h("span", { class: "muted" }, `  ${what}`));
  }

  // One card's content. Returns null for cards this browser can't show.
  function cardView(id, now) {
    const scene = st.scenes.find((s) => s.id === st.scene);
    const timerOn = st.timer.phase !== "idle";
    switch (id) {
      case "clock":
        return h("div", { class: "c-clock" },
          h("div", { class: "time" }, `${pad(now.getHours())}:${pad(now.getMinutes())}`),
          h("div", { class: "date" }, now.toLocaleDateString(undefined, { weekday: "long", day: "numeric", month: "long" })));
      case "mode":
        return h("div", { class: "c-center" },
          scene ? h("div", { class: "scene", style: `color:${scene.color};background:${scene.color}22;border:1px solid ${scene.color}99` }, scene.label)
            : h("div", { class: "dim" }, "No scene"),
          st.auto && st.auto.reason ? h("div", { class: "muted", style: "margin-top:8px" }, `Automatic: ${st.auto.reason}`) : null);
      case "meeting": {
        if (!st.meeting) return h("div", { class: "c-center dim" }, "No meeting now");
        const min = Math.max(0, Math.round((st.meeting.endsAt - Date.now()) / 60000));
        return h("div", { class: "c-center", style: "color:#f472b6;font-size:clamp(18px,2.6vw,26px)" },
          `🔴 ${st.meeting.title || "In a meeting"}`, h("div", { class: "dim", style: "font-size:.75em" }, `ends in ${min} min`));
      }
      case "controls":
        return h("div", { class: "c-row" }, ...st.scenes.map((s) =>
          h("button", { class: s.id === st.scene ? "on" : "", onclick: () => tap({ kind: "scene", scene: s.id === st.scene ? null : s.id }) }, s.label)));
      case "pomodoro": {
        const sec = timerOn ? Math.max(0, Math.round((st.timer.endsAt - Date.now()) / 1000)) : 0;
        return h("div", { class: "c-center" },
          h("h3", {}, "Focus timer"),
          timerOn ? h("div", { class: "timer", style: `color:${st.timer.phase === "focus" ? "#c084fc" : "#fbbf24"}` }, `${Math.floor(sec / 60)}:${pad(sec % 60)}`) : null,
          h("button", { onclick: () => tap({ kind: "timer", action: timerOn ? "stop" : "start" }) }, timerOn ? "■ Stop" : `▶ Start ${st.timer.focusMin} min focus`));
      }
      case "mac_stats": {
        if (!feed || !feed.stats) return h("div", { class: "dim" }, "Waiting for the Mac…");
        const x = feed.stats;
        return h("div", {}, h("h3", {}, feed.hub || "Mac"), h("div", { class: "stats" },
          h("div", {}, h("b", {}, `${x.cpu}%`), h("span", { class: "muted" }, "CPU")),
          h("div", {}, h("b", {}, `${x.ram}%`), h("span", { class: "muted" }, "Memory")),
          x.battery != null ? h("div", {}, h("b", {}, `${x.battery}%`), h("span", { class: "muted" }, x.charging ? "Battery ⚡" : "Battery")) : null));
      }
      case "mac_music": {
        const m = feed && feed.music;
        return h("div", {}, h("h3", {}, "Playing on the Mac"),
          m ? h("div", { style: "font-size:20px;font-weight:600;overflow:hidden;text-overflow:ellipsis;white-space:nowrap" }, m.title) : h("div", { class: "dim" }, "Nothing playing"),
          m ? h("div", { class: "muted" }, `${m.artist} · ${m.app}`) : null,
          h("div", { class: "row", style: "margin-top:8px" },
            h("button", { onclick: () => tap({ kind: "media", action: "previous" }) }, "⏮"),
            h("button", { onclick: () => tap({ kind: "media", action: "playpause" }) }, m && m.playing ? "⏸" : "▶"),
            h("button", { onclick: () => tap({ kind: "media", action: "next" }) }, "⏭")));
      }
      case "mac_sessions": {
        const list = (feed && feed.sessions) || [];
        return h("div", {}, h("h3", {}, "Claude Code"), list.length ? list.map(sessionLine) : h("div", { class: "dim" }, "No sessions in the last 2 hours"));
      }
      case "deck":
        return h("div", {}, h("h3", {}, "Control deck"), h("div", { class: "row" },
          ...layout.deck.map((b) => h("button", { onclick: () => tap({ kind: "deck", id: b.id }) }, `${b.emoji} ${b.label}`.trim()))));
      case "led": {
        const led = st.led;
        if (!led || !led.connected) {
          return h("div", { class: "c-led" }, h("div", { class: "dim" }, "LED not connected"));
        }
        const off = !led.powerOn;
        if (!led.preview) {
          return h("div", { class: "c-led" }, h("div", { class: "dim" }, off ? "LED panel off" : "Nothing playing"));
        }
        const label = off ? "LED panel off" : (led.nowPlaying || "");
        // The screen is rebuilt on every message (feed every 3 s); reusing the same <img> keeps the
        // GIF playing instead of restarting it from the first frame each time.
        if (!ledImg || ledImg.getAttribute("src") !== led.preview) {
          ledImg = h("img", { class: "led-img", src: led.preview });
        }
        ledImg.alt = led.nowPlaying || "LED panel";
        return h("div", { class: "c-led" },
          h("div", { class: `led-box${off ? " led-off" : ""}` }, ledImg),
          label ? h("div", { class: "led-label" }, label) : null);
      }
      default:
        return null;
    }
  }

  function render() {
    if (!st) return;
    setStatus(`${st.hub} · connected`);
    const now = new Date();
    // Narrow screens (a phone's browser) get 2 columns that scroll; wide cards take the full width.
    const narrow = window.innerWidth < NARROW_PX;
    const cols = narrow ? 2 : 4;
    const items = (layout.items || [])
      .filter((it) => it.card !== "weather" && it.card !== "notes" && it.card !== "music" && it.card !== "displays")
      .map((it) => ({ ...it, w: Math.min(it.w, cols) }));
    // A phone's browser scrolls, so only the Mac's own pages split it; bigger screens also move what
    // doesn't fit onto extra pages. A new scene starts on its first page.
    const groups = pages(items, narrow ? Infinity : rowsThatFit(), cols);
    if (st.scene !== pageScene) { pageScene = st.scene; page = 0; lastFlip = Date.now(); }
    pageCount = Math.max(1, groups.length);
    if (page >= pageCount) page = 0;
    const shown = groups[page] || [];
    const rows = Math.max(1, place(shown, cols));
    const cells = shown.map((it) => {
      const view = cardView(it.card, now);
      if (!view) return null;
      const bare = it.card === "clock" || it.card === "mode" || it.card === "controls";
      return h("div", { class: `cell${bare ? "" : " panel"}`, style: `grid-column:span ${it.w};grid-row:span ${it.h}` }, view);
    }).filter(Boolean);
    app.classList.toggle("night", st.scene === "night");
    app.classList.toggle("narrow", narrow);
    const alerts = (st.alerts || []).map((a) => h("div", { class: "alert" }, `⚠ ${a.text}`));
    const rowSize = narrow ? `minmax(${NARROW_ROW_PX}px,1fr)` : "minmax(0,1fr)";
    const scene = (st.scenes || []).find((x) => x.id === st.scene);
    const strip = h("div", { class: "scene-strip", style: scene ? `background:${scene.color}` : "display:none" });
    const dots = pageCount > 1
      ? h("div", { class: "pdots", role: "tablist", "aria-label": "Pages" }, ...groups.map((_, i) =>
          h("button", { class: i === page ? "on" : "", "aria-label": `Page ${i + 1}`, "aria-selected": i === page ? "true" : "false", onclick: () => goPage(i) })))
      : null;
    const foot = h("div", { class: "desk-foot" },
      scene ? h("span", { class: "foot-scene" }, h("span", { class: "dot", style: `background:${scene.color}` }), scene.label) : h("span"),
      dots || h("span"),
      h("span"));
    app.replaceChildren(...alerts.length ? [h("div", { class: "alerts" }, ...alerts)] : [],
      h("div", { class: "desk", style: `grid-template-columns:repeat(${cols},minmax(0,1fr));grid-template-rows:repeat(${rows},${rowSize})` }, ...cells),
      foot);
    document.querySelector(".scene-strip")?.remove();
    document.body.append(strip);
  }

  // Swipe or arrow keys move between pages; any touch pauses the slideshow for two minutes.
  let downX = null;
  app.addEventListener("pointerdown", (e) => { downX = e.clientX; lastTouch = Date.now(); });
  app.addEventListener("pointerup", (e) => {
    if (downX !== null && Math.abs(e.clientX - downX) > 60) goPage(page + (e.clientX < downX ? 1 : -1));
    downX = null;
  });
  document.addEventListener("keydown", (e) => {
    lastTouch = Date.now();
    if (e.key === "ArrowRight" || e.key === "PageDown") goPage(page + 1);
    else if (e.key === "ArrowLeft" || e.key === "PageUp") goPage(page - 1);
  });
  setInterval(() => {
    const every = (layout && layout.slideshow) || 0;
    const now = Date.now();
    if (every > 0 && pageCount > 1 && now - lastTouch > 120000 && now - lastFlip >= every * 1000) goPage(page + 1);
  }, 1000);
  const NARROW_PX = 700;
  const NARROW_ROW_PX = 150;
  let lastNarrow = window.innerWidth < NARROW_PX;
  window.addEventListener("resize", () => {
    lastNarrow = window.innerWidth < NARROW_PX;
    render(); // the rows that fit change with the window, so the pages can too
  });

  // Clock, countdown and burn-in drift.
  const DRIFT = [[0, 0], [1, 0], [2, 1], [1, 2], [0, 2], [-1, 1], [-2, 0], [-1, -1], [0, -2], [1, -1]];
  setInterval(() => {
    if (st && st.timer.phase !== "idle") render();
    const d = new Date();
    const [x, y] = DRIFT[(d.getHours() * 60 + d.getMinutes()) % DRIFT.length];
    app.style.transform = `translate(${x * 5}px, ${y * 5}px)`;
  }, 1000);
  setInterval(render, 15000);

  connect();
})();
