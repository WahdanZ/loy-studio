/**
 * Desk display: any browser becomes a display of the desk (docs/desk-os.md).
 * Joins once with approval in LOY Studio on the Mac, then keeps a WebSocket open and shows the
 * desk scene, the focus timer and the cards the hub picks. Taps go back to the hub.
 */
(() => {
  "use strict";
  const app = document.getElementById("app");
  const KEY = "desk_display_token";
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
      h("div", { class: "muted" }, "In LOY Studio on the Mac, open Device and tap Allow. Check the code:"),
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
  let ws = null, retry = 1000;
  let st = null, layout = { cards: [], deck: [] }, feed = null;
  let wakeLock = null;

  function connect() {
    const token = store.get();
    if (!token) { showJoin(); return; }
    ws = new WebSocket(`${location.protocol === "https:" ? "wss" : "ws"}://${location.host}/api/desk/ws`);
    ws.onopen = () => { retry = 1000; ws.send(JSON.stringify({ type: "hello", token, caps: ["cards"], screen: [innerWidth, innerHeight] })); };
    ws.onmessage = (e) => {
      let m; try { m = JSON.parse(e.data); } catch (_) { return; }
      if (m.type === "error" && m.error === "not_paired") { store.set(null); ws.onclose = null; showJoin("This screen was removed from the desk. Join again."); return; }
      if (m.type === "state") st = m;
      else if (m.type === "layout") layout = m;
      else if (m.type === "feed") feed = m;
      render();
    };
    ws.onclose = () => { setStatus("Reconnecting…"); setTimeout(connect, retry); retry = Math.min(retry * 2, 30000); };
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

  const has = (id) => layout.cards.includes(id);
  const pad = (n) => String(n).padStart(2, "0");

  function render() {
    if (!st) return;
    setStatus(`${st.hub} · connected`);
    const now = new Date();
    const scene = st.scenes.find((s) => s.id === st.scene);
    const left = [
      h("div", { class: "time" }, `${pad(now.getHours())}:${pad(now.getMinutes())}`),
      h("div", { class: "date" }, now.toLocaleDateString(undefined, { weekday: "long", day: "numeric", month: "long" })),
    ];
    if (scene && has("mode")) left.push(h("div", { class: "scene", style: `color:${scene.color};background:${scene.color}22;border:1px solid ${scene.color}99` }, scene.label));
    if (st.auto && st.auto.reason) left.push(h("div", { class: "muted", style: "margin-top:8px;font-size:16px" }, `Automatic: ${st.auto.reason}`));
    if (st.meeting && has("meeting")) {
      const min = Math.max(0, Math.round((st.meeting.endsAt - Date.now()) / 60000));
      left.push(h("div", { style: "margin-top:14px;font-size:clamp(18px,2.6vw,24px);color:#f472b6" },
        `🔴 ${st.meeting.title || "In a meeting"}`, h("span", { class: "dim", style: "font-size:.8em;margin-left:8px" }, `ends in ${min} min`)));
    }
    if (st.timer.phase !== "idle") {
      const s = Math.max(0, Math.round((st.timer.endsAt - Date.now()) / 1000));
      left.push(h("div", { class: "timer", style: `color:${st.timer.phase === "focus" ? "#c084fc" : "#fbbf24"}` }, `${Math.floor(s / 60)}:${pad(s % 60)}`));
    }

    const right = [];
    const stale = !feed;
    if (has("mac_stats") && feed && feed.stats) {
      const x = feed.stats;
      right.push(h("div", { class: "panel" }, h("h3", {}, feed.hub || "Mac"),
        h("div", { class: "stats" },
          h("div", {}, h("b", {}, `${x.cpu}%`), h("span", { class: "muted" }, "CPU")),
          h("div", {}, h("b", {}, `${x.ram}%`), h("span", { class: "muted" }, "Memory")),
          x.battery != null ? h("div", {}, h("b", {}, `${x.battery}%`), h("span", { class: "muted" }, x.charging ? "Battery ⚡" : "Battery")) : null)));
    }
    if (has("mac_music") && feed && feed.music) {
      const m = feed.music;
      right.push(h("div", { class: "panel" }, h("h3", {}, "Playing on the Mac"),
        h("div", { style: "font-size:20px;font-weight:600" }, m.title), h("div", { class: "muted" }, `${m.artist} · ${m.app}`),
        h("div", { class: "row", style: "margin-top:10px" },
          h("button", { onclick: () => tap({ kind: "media", action: "previous" }) }, "⏮"),
          h("button", { onclick: () => tap({ kind: "media", action: "playpause" }) }, m.playing ? "⏸" : "▶"),
          h("button", { onclick: () => tap({ kind: "media", action: "next" }) }, "⏭"))));
    }
    if (has("mac_sessions") && feed && (feed.sessions || []).length) {
      right.push(h("div", { class: "panel" }, h("h3", {}, "Claude Code"),
        ...feed.sessions.map((x) => h("div", { style: "padding:4px 0" },
          h("span", { class: "dot", style: `background:${x.status === "working" ? "#22c55e" : (x.status === "waiting" || x.status === "needs_you") ? "#f59e0b" : "#475569"}` }),
          `${x.project}${x.branch ? " · " + x.branch : ""}`,
          h("span", { class: "muted" }, `  ${x.status === "working" ? "Working" + (x.detail ? ": " + x.detail : "") : x.status === "needs_you" ? "Needs you" + (x.detail ? ": " + x.detail : "") : x.status === "waiting" ? "Done, your turn" : "Idle"}`)))));
    }
    if (has("deck") && layout.deck.length) {
      right.push(h("div", { class: "panel" }, h("h3", {}, "Control deck"),
        h("div", { class: "row" }, ...layout.deck.map((b) => h("button", { onclick: () => tap({ kind: "deck", id: b.id }) }, `${b.emoji} ${b.label}`.trim())))));
    }
    if (has("pomodoro")) {
      const running = st.timer.phase !== "idle";
      right.push(h("div", { class: "panel" }, h("h3", {}, "Focus timer"),
        h("button", { onclick: () => tap({ kind: "timer", action: running ? "stop" : "start" }) },
          running ? "■ Stop" : `▶ Start ${st.timer.focusMin} min focus`)));
    }
    if (stale && right.length === 0) right.push(h("div", { class: "dim" }, ""));

    const bottom = has("controls") ? st.scenes.map((s) =>
      h("button", { class: s.id === st.scene ? "on" : "", onclick: () => tap({ kind: "scene", scene: s.id === st.scene ? null : s.id }) }, s.label)) : [];

    app.classList.toggle("night", st.scene === "night");
    const alerts = (st.alerts || []).map((a) => h("div", { class: "alert" }, `⚠ ${a.text}`));
    app.replaceChildren(...alerts.length ? [h("div", { class: "alerts" }, ...alerts)] : [], h("div", { class: "grid" },
      h("div", { class: "left" }, ...left),
      h("div", { class: "right" }, ...right),
      h("div", { class: "bottom" }, ...bottom)));
  }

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
