/**
 * Desk & Displays (Displays tab): unified live control for the 64x64 LED panel and every joined
 * display (phones / browsers). Uses .desk-* classes from style.css.
 */
(() => {
  "use strict";

  const LED_QUICK = [
    { label: "💻 Coding", gif: "10_mode_coding.gif", scene: "coding" },
    { label: "🔴 On Air", gif: "11_mode_on_air_meeting.gif", scene: "meeting" },
    { label: "🎯 Focus", gif: "09_mode_deep_focus.gif", scene: "focus" },
    { label: "☕ Break", gif: "13_mode_coffee_break.gif", scene: "break" },
    { label: "🚪 Away", gif: "17_mode_away_brb.gif", scene: "away" },
    { label: "⛔ DND", gif: "12_mode_do_not_disturb.gif" },
    { label: "🚀 Ship It", gif: "27_mode_ship_it.gif" },
    { label: "🕒 Clock", api: "/api/hw_text_clock", body: {} },
    { label: "🌤 Weather", api: "/api/weather_clock", body: {} },
    { label: "📅 Calendar", api: "/api/calendar_clock", body: {} },
  ];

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

  function jumpTo(wsId) {
    const btn = document.querySelector(`[data-ws="${wsId}"], [data-jump="${wsId}"]`);
    if (btn) btn.click();
  }

  let state = null;
  let ledState = null;
  let deckDraft = null;
  let card = null;
  let activeTab = "displays"; // displays | layouts | rules | deck
  let editDisplay = null;
  let editScene = null;
  let dragging = null;

  function install() {
    const host = document.getElementById("wsDesk") || document.getElementById("wsDevice");
    if (!host || document.getElementById("deskDisplaysCard")) return;
    card = h("div", { class: "card", id: "deskDisplaysCard", style: "margin-bottom:14px;" });
    host.prepend(card);
    if (window.LOYDesk) {
      // LOYDesk (home.js) owns polling and screens.js owns #wsDesk when available.
      card.classList.add("hidden");
      return;
    }
    refresh();
    poll = setInterval(() => {
      if (!card || card.classList.contains("hidden")) {
        clearInterval(poll);
        poll = null;
        return;
      }
      if (!dragging && !card.contains(document.activeElement)) refresh();
    }, 2000);
  }

  let poll = null;
  let accessKnown = false;

  /**
   * Desk settings work only on the Mac running LOY Studio. Elsewhere, hide the Screens link and stop polling.
   */
  function setMacAccess(onMac) {
    if (accessKnown) return;
    accessKnown = true;
    if (!onMac) {
      document.querySelectorAll('[data-ws="wsDesk"], [data-route="screens"]').forEach((el) => { el.style.display = "none"; });
      if (poll) clearInterval(poll);
    }
  }

  async function refresh() {
    try {
      const [deskRes, statusRes] = await Promise.all([
        call("/api/desk/admin/state"),
        call("/api/status").catch(() => null),
      ]);
      state = deskRes;
      if (statusRes) ledState = statusRes;
      setMacAccess(true);
    } catch (err) {
      if (/only available on the Mac/.test(err.message)) setMacAccess(false);
      card.replaceChildren(
        h("h2", {}, "Displays"),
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
      say(`${j.name} wants to join the desk. Open Displays to allow it.`);
    }
  }

  async function post(path, body, okMsg) {
    try {
      state = await call(path, "POST", body);
      render();
      if (okMsg) say(okMsg);
    } catch (e) { say(e.message); }
  }

  async function ledCtrl(payload, okMsg) {
    try {
      const res = await call("/api/control", "POST", payload);
      if (res && res.status) ledState = res.status;
      render();
      if (okMsg) say(okMsg);
    } catch (e) { say(e.message); }
  }

  async function ledSend(item) {
    try {
      if (item.scene) {
        state = await call("/api/desk/admin/scene", "POST", { scene: item.scene });
        const st = await call("/api/status").catch(() => null);
        if (st) ledState = st;
        render();
        say(`${item.label} on all screens`);
        return;
      }
      const path = item.gif ? "/api/gif_pack/send" : item.api;
      const body = item.gif ? { file: item.gif } : (item.body || {});
      await call(path, "POST", body);
      const st = await call("/api/status").catch(() => null);
      if (st) ledState = st;
      render();
      say(`LED only: ${item.label}`);
    } catch (e) { say(e.message); }
  }

  function render() {
    const s = state;
    const scene = s.scenes.find((x) => x.id === s.scene);
    const tabs = [
      { id: "displays", label: `Displays (${1 + s.displayList.length})` },
      { id: "layouts", label: "Layouts", disabled: !s.displayList.length },
      { id: "rules", label: `Rules${s.rules.enabled ? " · On" : ""}` },
      { id: "deck", label: "Deck" },
    ];
    if (activeTab === "layouts" && !s.displayList.length) activeTab = "displays";

    const tabBar = h("div", { class: "desk-tabs" },
      ...tabs.map((t) => h("button", {
        class: `desk-tab${activeTab === t.id ? " active" : ""}`,
        disabled: !!t.disabled,
        onclick: () => { activeTab = t.id; render(); },
      }, t.label)));

    let body = null;
    if (activeTab === "displays") body = displaysGrid(s);
    else if (activeTab === "layouts") body = layoutBlock(s);
    else if (activeTab === "rules") body = rulesBlock(s);
    else if (activeTab === "deck") body = deckEditor(s);

    const badgeEl = h(
      "span",
      { class: "desk-badge", style: "background:var(--bg-raised);color:var(--text-primary);border-color:var(--border-default);display:inline-flex;align-items:center;gap:6px;" },
      scene ? h("span", { style: `width:8px;height:8px;border-radius:50%;background:${scene.color};flex-shrink:0;` }) : null,
      scene ? `${scene.label}${s.auto ? " · Auto" : ""}` : "No scene",
    );

    card.replaceChildren(...[
      h("div", { class: "desk-header" },
        h("div", {},
          h("h2", {}, "Desk & Displays"),
          s.auto ? h("p", { class: "muted", style: "font-size:12px;margin-top:2px;" }, `Automatic: ${s.auto.reason}`) : null),
        badgeEl),
      controlsBar(s),
      ...s.joins.map(joinBlock),
      ...(s.alerts || []).map((a) => h("div", { class: "desk-alert-banner" }, `⚠ ${a.text}`)),
      tabBar,
      body,
    ].filter(Boolean));
  }

  function controlsBar(s) {
    const t = s.timer;
    const running = t.phase !== "idle";
    const left = running ? Math.max(0, Math.round((t.endsAt - Date.now()) / 60000)) : 0;
    const sleeping = s.scene === "night";
    return h("div", { class: "desk-bar" },
      ...s.scenes.map((sc) => h("button", {
        class: `btn sm${s.scene === sc.id ? " primary" : ""}`,
        onclick: () => post("/api/desk/admin/scene", { scene: s.scene === sc.id ? null : sc.id }, s.scene === sc.id ? "Scene cleared" : `${sc.label} on all displays`),
      }, sc.label)),
      h("span", { class: "desk-divider" }),
      h("button", {
        class: `btn sm${running ? " primary" : ""}`,
        onclick: () => post("/api/desk/admin/timer", { action: running ? "stop" : "start" }, running ? "Timer stopped" : "Focus started"),
      }, running ? `⏹ ${t.phase === "focus" ? "Focus" : "Break"} ${left}m` : `▶ Focus ${t.focusMin}m`),
      h("button", {
        class: `btn sm${sleeping ? " primary" : ""}`,
        onclick: () => post("/api/desk/admin/scene", { scene: sleeping ? "coding" : "night" }, sleeping ? "Desk awake" : "Desk sleeping (LED off)"),
      }, sleeping ? "☀️ Wake desk" : "🌙 Sleep desk"));
  }

  function joinBlock(j) {
    return h("div", { class: "desk-join-banner" },
      h("div", { class: "inline", style: "justify-content:space-between;gap:8px;flex-wrap:wrap;" },
        h("div", {},
          h("strong", {}, `${j.kind === "android" ? "📱" : "🖥️"} ${j.name} wants to join`),
          h("div", { class: "muted", style: "font-size:12px;" }, "Code: ", h("strong", {}, `${j.code.slice(0, 3)} ${j.code.slice(3)}`))),
        h("div", { class: "inline", style: "gap:6px;" },
          h("button", { class: "btn sm primary", onclick: () => post(`/api/desk/admin/join/${encodeURIComponent(j.id)}`, { allow: true }, `${j.name} joined`) }, "Allow"),
          h("button", { class: "btn sm", onclick: () => post(`/api/desk/admin/join/${encodeURIComponent(j.id)}`, { allow: false }, "Denied") }, "Deny"))));
  }

  function displaysGrid(s) {
    const cards = [ledDisplayCard(), ...s.displayList.map((d) => screenDisplayCard(d))];
    const link = h("code", { style: "user-select:all;" }, s.lanUrl);
    return h("div", {},
      h("div", { class: "desk-display-grid" }, ...cards),
      h("p", { class: "muted", style: "font-size:12px;margin:12px 0 0;" },
        "Add a screen: open ", link, " in a browser, or connect with LOY Desk on your phone."));
  }

  function ledDisplayCard() {
    const connected = !!(ledState && ledState.connected);
    const powerOn = ledState ? ledState.power_on !== false : true;
    const bri = ledState && typeof ledState.brightness === "number" ? ledState.brightness : 12;
    const np = ledState && ledState.now_playing ? ledState.now_playing : null;
    const playing = np ? (np.title || np.label || np.name || "") : "";
    const subtitle = np && np.subtitle ? np.subtitle : "";
    const previewUrl = np ? (np.preview_url || np.preview || null) : null;
    const devName = ledState && ledState.device_name ? ledState.device_name : "LED Panel";
    const statusText = !connected ? "Not connected" : (!powerOn ? "Screen off" : "Connected");

    const bezel = previewUrl && connected && powerOn
      ? h("img", { src: previewUrl, alt: playing || "LED preview", class: "desk-bezel" })
      : h("div", { class: "desk-bezel" }, !connected ? "Off" : (!powerOn ? "Sleep" : "LED"));

    const textInput = h("input", {
      type: "text",
      placeholder: "Send text to LED…",
      maxlength: "40",
      style: "flex:1;min-width:120px;",
    });
    const sendText = async () => {
      const txt = textInput.value.trim();
      if (!txt) return;
      try {
        await call("/api/send_text", "POST", { text: txt });
        textInput.value = "";
        const st = await call("/api/status").catch(() => null);
        if (st) ledState = st;
        render();
        say(`Sent "${txt}" to LED`);
      } catch (e) { say(e.message); }
    };

    const briSlider = h("input", {
      type: "range",
      min: "1",
      max: "15",
      value: String(bri),
      style: "flex:1;min-width:80px;accent-color:var(--accent);",
      onchange: (e) => ledCtrl({ action: "brightness", level: Number(e.target.value) }, `Brightness ${e.target.value}/15`),
    });

    const sceneChips = LED_QUICK.filter((item) => item.scene).map((item) => {
      const active = !!(previewUrl && item.gif && previewUrl.endsWith(item.gif));
      return h("button", {
        class: `desk-chip${active ? " on" : ""}`,
        disabled: !connected,
        onclick: () => ledSend(item),
      }, item.label);
    });
    const ledOnlyChips = LED_QUICK.filter((item) => !item.scene).map((item) => {
      const active = !!(previewUrl && item.gif && previewUrl.endsWith(item.gif));
      return h("button", {
        class: `desk-chip${active ? " on" : ""}`,
        disabled: !connected,
        title: "Shows on LED panel only (does not change other screens)",
        onclick: () => ledSend(item),
      }, item.label);
    });

    return h("div", { class: "desk-display-card" },
      h("div", { class: "desk-card-top" },
        h("div", { class: "inline", style: "gap:7px;min-width:0;" },
          h("span", { class: `desk-dot${connected ? " on" : ""}` }),
          h("strong", { style: "overflow:hidden;text-overflow:ellipsis;white-space:nowrap;" }, `💡 ${devName}`)),
        h("span", { class: "muted", style: "font-size:12px;" }, statusText)),

      // Live preview + Power & Brightness
      h("div", { class: "inline", style: "gap:12px;align-items:center;" },
        bezel,
        connected
          ? h("div", { style: "display:flex;flex-direction:column;gap:8px;flex:1;min-width:0;" },
            h("div", {},
              h("div", { style: "font-weight:600;font-size:13.5px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;" }, playing || "Ready"),
              subtitle ? h("div", { class: "muted", style: "font-size:11.5px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;" }, subtitle) : null),
            h("div", { class: "inline", style: "gap:6px;flex-wrap:wrap;" },
              h("button", {
                class: `btn sm${powerOn ? " primary" : ""}`,
                onclick: () => ledCtrl({ action: "power", on: !powerOn }, powerOn ? "LED off" : "LED on"),
              }, powerOn ? "Screen on" : "Screen off"),
              h("span", { class: "muted", style: "font-size:12px;" }, `☀ ${bri}/15`),
              briSlider))
          : h("div", { style: "display:flex;flex-direction:column;gap:6px;flex:1;" },
            h("span", { class: "muted", style: "font-size:12px;" }, "Connect your 64×64 LED panel to control it here and sync with scenes."),
            h("div", { class: "inline", style: "gap:6px;" },
              h("button", {
                class: "btn sm primary",
                onclick: () => { const b = document.getElementById("btnQuickScan"); if (b) b.click(); },
              }, "Connect LED")))),

      // 1-click Scenes + LED-only actions
      connected ? h("div", { style: "display:flex;flex-direction:column;gap:8px;" },
        h("div", {},
          h("div", { class: "muted", style: "font-size:11.5px;margin-bottom:5px;" }, "All screens (sets scene):"),
          h("div", { class: "desk-chips" }, ...sceneChips)),
        h("div", {},
          h("div", { class: "muted", style: "font-size:11.5px;margin-bottom:5px;" }, "LED only:"),
          h("div", { class: "desk-chips" }, ...ledOnlyChips))) : null,

      // Quick text send
      connected ? h("div", { class: "inline", style: "gap:6px;" },
        textInput,
        h("button", { class: "btn sm", onclick: sendText }, "Send")) : null,

      // Footer links
      h("div", { class: "desk-card-foot" },
        h("button", { class: "btn sm", onclick: () => jumpTo("wsExplore") }, "Gallery"),
        h("button", { class: "btn sm", onclick: () => jumpTo("wsCreate") }, "Create Studio"),
        connected ? h("button", {
          class: "btn sm danger",
          style: "margin-left:auto;",
          onclick: () => { const b = document.getElementById("btnDevDisconnect"); if (b) b.click(); },
        }, "Disconnect") : null));
  }

  function screenDisplayCard(d) {
    const s = state;
    const currentScene = s.scene || "coding";
    const sceneObj = s.scenes.find((x) => x.id === s.scene);
    const items = (d.layouts[currentScene] || []).map((x) => ({ ...x }));
    const labels = Object.fromEntries(s.catalog.map((c) => [c.id, c.label]));
    const shownIds = new Set(items.map((x) => x.card));
    const supportedCards = s.catalog.filter((c) => c.kinds.includes(d.kind));

    const toggleCard = (c) => {
      const next = shownIds.has(c.id)
        ? items.filter((x) => x.card !== c.id)
        : [...items, { card: c.id, w: c.w, h: c.h }];
      post(
        `/api/desk/admin/displays/${encodeURIComponent(d.id)}/layout`,
        { scene: currentScene, items: next },
        shownIds.has(c.id) ? `Hid ${c.label} on ${d.name}` : `Showing ${c.label} on ${d.name}`,
      );
    };

    const miniTiles = items.map((it) => {
      const isMode = it.card === "mode" && sceneObj;
      return h("div", {
        class: "desk-mini-tile",
        style: `grid-column:span ${it.w};grid-row:span ${it.h};${isMode ? `background:${sceneObj.color}28;border-color:${sceneObj.color}88;color:${sceneObj.color};` : ""}`,
      }, isMode ? sceneObj.label : (labels[it.card] || it.card));
    });

    const miniPreview = h("div", { class: "desk-mini-grid" },
      ...(miniTiles.length ? miniTiles : [h("div", { style: "grid-column:span 4;color:#64748b;font-size:11px;padding:4px;" }, "Screen is empty — tap a card below to show it.")]));

    const chips = supportedCards.map((c) => {
      const on = shownIds.has(c.id);
      return h("button", {
        class: `desk-chip${on ? " on" : ""}`,
        onclick: () => toggleCard(c),
      }, `${on ? "✓ " : "+ "}${c.label}`);
    });

    return h("div", { class: "desk-display-card" },
      h("div", { class: "desk-card-top" },
        h("div", { class: "inline", style: "gap:7px;min-width:0;" },
          h("span", { class: `desk-dot${d.online ? " on" : ""}` }),
          h("strong", { style: "overflow:hidden;text-overflow:ellipsis;white-space:nowrap;" }, `${d.kind === "android" ? "📱" : "🖥️"} ${d.name}`)),
        h("span", { class: "muted", style: "font-size:12px;flex-shrink:0;" }, d.online ? (d.role === "remote" ? "Remote" : "Connected") : "Offline")),
      miniPreview,
      h("div", {},
        h("div", { class: "muted", style: "font-size:11.5px;margin-bottom:6px;" }, `Show or hide on ${d.name} (${sceneObj ? sceneObj.label : "Default"}):`),
        h("div", { class: "desk-chips" }, ...chips)),
      h("div", { class: "desk-card-foot" },
        h("label", { class: "inline muted", style: "gap:4px;cursor:pointer;" },
          h("input", {
            type: "checkbox",
            checked: d.alerts,
            onchange: (e) => post(`/api/desk/admin/displays/${encodeURIComponent(d.id)}/alerts`, { on: e.target.checked }, e.target.checked ? `${d.name} gets alerts` : `${d.name} gets no alerts`),
          }),
          "Alerts"),
        h("label", { class: "inline muted", style: "gap:4px;cursor:pointer;" },
          h("input", {
            type: "checkbox",
            checked: d.role === "remote",
            onchange: async (e) => {
              const on = e.target.checked;
              if (on) {
                const ok = await window.LOYUI.dialog({
                  title: `Make ${d.name} a remote?`,
                  body: `${d.name} will be able to change scenes, layouts, and rules, and approve new screens.`,
                  confirm: "Make remote",
                });
                if (!ok) {
                  e.target.checked = false;
                  return;
                }
              }
              post(`/api/desk/admin/displays/${encodeURIComponent(d.id)}/role`, { role: on ? "remote" : "display" }, on ? `${d.name} is now a remote` : `${d.name} is now a display`);
            },
          }),
          "Remote"),
        h("button", {
          class: "btn sm",
          onclick: () => { editDisplay = d.id; editScene = currentScene; activeTab = "layouts"; render(); },
        }, "Resize / Order"),
        h("button", {
          class: "btn sm danger",
          style: "margin-left:auto;",
          onclick: async () => {
            const ok = await window.LOYUI.dialog({
              title: `Remove ${d.name}?`,
              body: `Remove ${d.name} from the desk? It can join again later with a new join code.`,
              confirm: "Remove screen",
              danger: true,
            });
            if (!ok) return;
            try { state = await call(`/api/desk/admin/displays/${encodeURIComponent(d.id)}`, "DELETE"); render(); } catch (e) { say(e.message); }
          },
        }, "Remove")));
  }

  // --- layout editor ----------------------------------------------------------------------
  function layoutBlock(s) {
    if (!s.displayList.length) return h("p", { class: "muted", style: "font-size:13px;" }, "Join a phone or browser display first.");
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

    const tiles = items.map((it, i) => h("div", {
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
        h("span", { style: "color:#64748b;margin-left:auto;" }, `${it.w}×${it.h}`))));

    const preview = h("div", { style: "display:grid;grid-template-columns:repeat(4,minmax(0,1fr));grid-auto-rows:64px;grid-auto-flow:dense;gap:6px;background:#05070c;border:1px solid var(--border);border-radius:14px;padding:8px;min-height:80px;" },
      ...(tiles.length ? tiles : [h("div", { style: "grid-column:span 4;color:#64748b;font-size:13px;padding:8px;" }, "Empty. Add cards below.")]));

    const used = new Set(items.map((x) => x.card));
    const palette = s.catalog.filter((c) => c.kinds.includes(d.kind) && !used.has(c.id)).map((c) =>
      h("button", { class: "desk-chip", onclick: () => change((n) => { n.push({ card: c.id, w: c.w, h: c.h }); }) }, `+ ${c.label}`));

    return h("div", {},
      h("div", { class: "inline", style: "gap:8px;flex-wrap:wrap;margin-bottom:8px;" }, displayPick,
        h("span", { class: "muted", style: "font-size:12px;" }, custom ? "Custom" : "Default"),
        custom ? h("button", { class: "btn sm", onclick: () => save(null, "Back to default layout") }, "Reset") : null,
        h("button", {
          class: "btn sm",
          onclick: async () => {
            const ok = await window.LOYUI.dialog({
              title: `Apply layout to all scenes?`,
              body: `Use this layout in every scene on ${d.name}? Custom layouts for other scenes will be replaced.`,
              confirm: "Use in every scene",
            });
            if (!ok) return;
            for (const sc of s.scenes) {
              try { state = await call(`/api/desk/admin/displays/${encodeURIComponent(d.id)}/layout`, "POST", { scene: sc.id, items }); } catch (e) { say(e.message); return; }
            }
            render();
            say("Used in every scene");
          },
        }, "Use in every scene")),
      scenePick,
      h("div", { style: "margin-top:8px;" }, preview),
      palette.length ? h("div", { class: "desk-chips", style: "margin-top:10px;" }, ...palette) : null);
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
        h("span", {}, rule.label, s.ruleNow === rule.id ? h("span", { style: "color:var(--green);margin-left:6px;font-size:12px;" }, "● active") : null),
        h("span", { class: "muted", style: "display:block;font-size:12px;" }, rule.detail)));
    const from = h("input", { type: "text", value: r.nightFrom, maxlength: "5", style: "width:64px;" });
    const to = h("input", { type: "text", value: r.nightTo, maxlength: "5", style: "width:64px;" });
    const idle = h("input", { type: "number", min: "2", max: "120", value: r.idleMinutes, style: "width:64px;" });
    const cal = s.calendarAccess;
    return h("div", {},
      h("div", { class: "inline", style: "justify-content:space-between;margin-bottom:6px;" },
        h("span", { class: "muted", style: "font-size:12px;" }, "Switch scenes automatically when events start or end."),
        h("label", { class: "inline", style: "gap:6px;cursor:pointer;" },
          h("input", { type: "checkbox", checked: r.enabled, onchange: (e) => save({ enabled: e.target.checked }, e.target.checked ? "Rules on" : "Rules off") }),
          "Run rules")),
      ...s.ruleList.map(row),
      h("div", { class: "inline", style: "gap:16px;flex-wrap:wrap;padding:6px 0;border-top:1px solid var(--border);" },
        h("label", { class: "inline", style: "gap:6px;cursor:pointer;" },
          h("input", { type: "checkbox", checked: r.alertLed, disabled: !r.enabled, onchange: (e) => save({ alertLed: e.target.checked }) }),
          "LED flashes alerts"),
        h("label", { class: "inline", style: "gap:6px;cursor:pointer;" },
          h("input", { type: "checkbox", checked: r.alertBuzz, disabled: !r.enabled, onchange: (e) => save({ alertBuzz: e.target.checked }) }),
          "Phones buzz on alerts")),
      h("div", { class: "inline", style: "gap:8px;flex-wrap:wrap;padding-top:8px;border-top:1px solid var(--border);" },
        h("span", { class: "muted", style: "font-size:12.5px;" }, "Night"), from, h("span", { class: "muted", style: "font-size:12.5px;" }, "to"), to,
        h("span", { class: "muted", style: "font-size:12.5px;margin-left:8px;" }, "Away"), idle, h("span", { class: "muted", style: "font-size:12.5px;" }, "min"),
        h("button", { class: "btn sm", onclick: () => save({ nightFrom: from.value.trim(), nightTo: to.value.trim(), idleMinutes: Number(idle.value) }, "Saved") }, "Save")),
      cal && cal !== "n/a" ? h("p", { class: "muted", style: "font-size:12px;margin-top:8px;" },
        cal === "authorized" ? "Mac calendar: allowed." :
          `Mac calendar: ${({ not_determined: "not asked yet", denied: "not allowed", restricted: "blocked", write_only: "write only" })[cal] || "not available"}. Allow LOY Studio in System Settings › Privacy › Calendars, or set an ICS link under Auto Routines.`) : null);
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
    return h("div", {},
      h("p", { class: "muted", style: "font-size:12px;margin-top:0;" }, "Buttons on your displays that trigger actions on this Mac."),
      ...rows,
      h("div", { class: "inline", style: "gap:6px;" },
        h("button", { class: "btn sm", onclick: () => { deckDraft.push({ emoji: "", label: "", kind: "app", value: "" }); render(); } }, "+ Button"),
        h("button", {
          class: "btn sm primary",
          onclick: async () => {
            try { state = await call("/api/desk/admin/deck", "POST", { deck: deckDraft }); deckDraft = state.deck.map((b) => ({ ...b })); render(); say("Deck saved"); }
            catch (e) { say(e.message); }
          },
        }, "Save deck")),
      s.lastAction ? h("p", { class: "muted", style: "font-size:12px;margin-top:8px;" }, `Last button: ${s.lastAction}`) : null);
  }

  if (document.readyState === "loading") document.addEventListener("DOMContentLoaded", install);
  else install();
})();
