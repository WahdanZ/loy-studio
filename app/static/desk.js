/**
 * Desk (Device tab): unified control for the LED panel and joined displays (phones/browsers).
 * Keeps the main view focused on Scenes, Timer, and side-by-side Display cards; tucks Layouts,
 * Rules, and Control Deck into clean tabs. Backend: app/desk_os.py (/api/desk/admin/*) & /api/status.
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
  let ledState = null;
  let deckDraft = null;
  let card = null;
  let activeTab = "displays"; // displays | layouts | rules | deck
  let editDisplay = null;
  let editScene = null;
  let dragging = null;

  function install() {
    const device = document.getElementById("wsDevice");
    if (!device || document.getElementById("deskDisplaysCard")) return;
    card = h("div", { class: "card", id: "deskDisplaysCard", style: "margin-bottom:14px;" });
    device.prepend(card);
    refresh();
    setInterval(() => { if (!dragging && !card.contains(document.activeElement)) refresh(); }, 2000);
  }

  async function refresh() {
    try {
      const [deskRes, statusRes] = await Promise.all([
        call("/api/desk/admin/state"),
        call("/api/status").catch(() => null),
      ]);
      state = deskRes;
      if (statusRes) ledState = statusRes;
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

  async function ledCtrl(payload, okMsg) {
    try {
      const res = await call("/api/control", "POST", payload);
      if (res && res.status) ledState = res.status;
      render();
      if (okMsg) say(okMsg);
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

    const tabBar = h("div", {
      class: "inline",
      style: "gap:6px;flex-wrap:wrap;border-top:1px solid var(--border);border-bottom:1px solid var(--border);padding:8px 0;margin:10px 0;",
    }, ...tabs.map((t) => h("button", {
      class: `btn sm${activeTab === t.id ? " primary" : ""}`,
      disabled: !!t.disabled,
      onclick: () => { activeTab = t.id; render(); },
    }, t.label)));

    let body = null;
    if (activeTab === "displays") body = displaysGrid(s);
    else if (activeTab === "layouts") body = layoutBlock(s);
    else if (activeTab === "rules") body = rulesBlock(s);
    else if (activeTab === "deck") body = deckEditor(s);

    card.replaceChildren(...[
      h("div", { class: "card-header", style: "margin-bottom:8px;" },
        h("h2", {}, "Desk"),
        h("span", {
          style: `font-size:12px;padding:3px 9px;border-radius:999px;background:${scene ? `${scene.color}22` : "rgba(148,163,184,.14)"};color:${scene ? scene.color : "var(--muted)"};border:1px solid ${scene ? `${scene.color}55` : "var(--border)"};`,
        }, scene ? `${scene.label}${s.auto ? ` · Auto` : ""}` : "No scene")),
      s.auto ? h("p", { class: "muted", style: "font-size:12px;margin:-2px 0 8px;" }, `Automatic: ${s.auto.reason}`) : null,
      controlsBar(s),
      ...s.joins.map(joinBlock),
      ...(s.alerts || []).map((a) => h("div", {
        style: "border:1px solid #f59e0b;border-radius:10px;padding:8px 12px;margin:8px 0;color:#f59e0b;font-size:13px;",
      }, `⚠ ${a.text}`)),
      tabBar,
      body,
    ].filter(Boolean));
  }

  function controlsBar(s) {
    const t = s.timer;
    const running = t.phase !== "idle";
    const left = running ? Math.max(0, Math.round((t.endsAt - Date.now()) / 60000)) : 0;
    return h("div", { class: "inline", style: "flex-wrap:wrap;gap:6px;align-items:center;" },
      ...s.scenes.map((sc) => h("button", {
        class: `btn sm${s.scene === sc.id ? " primary" : ""}`,
        onclick: () => post("/api/desk/admin/scene", { scene: s.scene === sc.id ? null : sc.id }, s.scene === sc.id ? "Scene cleared" : `${sc.label} on all displays`),
      }, sc.label)),
      h("span", { style: "width:1px;height:18px;background:var(--border);margin:0 2px;" }),
      h("button", {
        class: `btn sm${running ? " primary" : ""}`,
        onclick: () => post("/api/desk/admin/timer", { action: running ? "stop" : "start" }, running ? "Timer stopped" : "Focus started"),
      }, running ? `⏹ ${t.phase === "focus" ? "Focus" : "Break"} ${left}m` : `▶ Focus ${t.focusMin}m`));
  }

  function joinBlock(j) {
    return h("div", { style: "border:1px solid var(--accent, #3b82f6);border-radius:10px;padding:10px 12px;margin:8px 0;background:rgba(59,130,246,.08);" },
      h("div", { class: "inline", style: "justify-content:space-between;gap:8px;flex-wrap:wrap;" },
        h("div", {},
          h("strong", {}, `${j.kind === "android" ? "📱" : "🖥️"} ${j.name} wants to join`),
          h("div", { class: "muted", style: "font-size:12px;" }, `Code: `, h("strong", {}, `${j.code.slice(0, 3)} ${j.code.slice(3)}`))),
        h("div", { class: "inline", style: "gap:6px;" },
          h("button", { class: "btn sm primary", onclick: () => post(`/api/desk/admin/join/${encodeURIComponent(j.id)}`, { allow: true }, `${j.name} joined`) }, "Allow"),
          h("button", { class: "btn sm", onclick: () => post(`/api/desk/admin/join/${encodeURIComponent(j.id)}`, { allow: false }, "Denied") }, "Deny"))));
  }

  function displaysGrid(s) {
    const cards = [ledDisplayCard(), ...s.displayList.map((d) => screenDisplayCard(d))];
    const link = h("code", { style: "user-select:all;" }, s.lanUrl);
    return h("div", {},
      h("div", { style: "display:grid;grid-template-columns:repeat(auto-fit,minmax(250px,1fr));gap:10px;" }, ...cards),
      h("p", { class: "muted", style: "font-size:12px;margin:10px 0 0;" },
        "Add a screen: open ", link, " in a browser, or connect with LOY Desk on your phone."));
  }

  function ledDisplayCard() {
    const connected = !!(ledState && ledState.connected);
    const powerOn = ledState ? ledState.power_on !== false : true;
    const bri = ledState && typeof ledState.brightness === "number" ? ledState.brightness : 12;
    const np = ledState && ledState.now_playing ? ledState.now_playing : null;
    const playing = np ? (np.label || np.name || "") : "";
    const previewUrl = np && np.preview ? np.preview : null;
    const statusText = !connected
      ? "Not connected"
      : !powerOn ? "Screen off" : (playing ? `▶ ${playing}` : "Connected");

    const bezel = previewUrl && connected && powerOn
      ? h("img", {
        src: previewUrl,
        alt: playing || "LED preview",
        style: "width:72px;height:72px;image-rendering:pixelated;border-radius:10px;border:1px solid var(--border);background:#000;object-fit:contain;flex-shrink:0;",
      })
      : h("div", {
        style: "width:72px;height:72px;border-radius:10px;border:1px solid var(--border);background:#000;display:flex;align-items:center;justify-content:center;color:#64748b;font-size:11px;text-align:center;flex-shrink:0;",
      }, !connected ? "Off" : (!powerOn ? "Sleep" : "LED"));

    return h("div", { style: "border:1px solid var(--border);border-radius:12px;padding:12px;background:rgba(15,23,42,.45);display:flex;flex-direction:column;gap:10px;" },
      h("div", { class: "inline", style: "justify-content:space-between;gap:8px;" },
        h("div", { class: "inline", style: "gap:6px;" },
          h("span", { style: `display:inline-block;width:9px;height:9px;border-radius:50%;background:${connected ? "#22c55e" : "#64748b"};` }),
          h("strong", {}, "💡 LED Panel")),
        h("span", { class: "muted", style: "font-size:12px;" }, statusText)),
      h("div", { class: "inline", style: "gap:12px;align-items:center;" },
        bezel,
        connected
          ? h("div", { style: "display:flex;flex-direction:column;gap:8px;flex:1;" },
            h("div", { class: "inline", style: "gap:6px;flex-wrap:wrap;" },
              h("button", {
                class: `btn sm${powerOn ? " primary" : ""}`,
                onclick: () => ledCtrl({ action: "power", on: !powerOn }, powerOn ? "LED off" : "LED on"),
              }, powerOn ? "Screen on" : "Screen off")),
            h("div", { class: "inline", style: "gap:6px;" },
              h("button", {
                class: "btn sm",
                disabled: bri <= 1,
                onclick: () => ledCtrl({ action: "brightness", level: Math.max(1, bri - 2) }, `Brightness ${Math.max(1, bri - 2)}/15`),
              }, "☀ −"),
              h("span", { class: "muted", style: "font-size:12px;min-width:34px;text-align:center;" }, `${bri}/15`),
              h("button", {
                class: "btn sm",
                disabled: bri >= 15,
                onclick: () => ledCtrl({ action: "brightness", level: Math.min(15, bri + 2) }, `Brightness ${Math.min(15, bri + 2)}/15`),
              }, "☀ +")))
          : h("div", { style: "display:flex;flex-direction:column;gap:6px;flex:1;" },
            h("span", { class: "muted", style: "font-size:12px;" }, "Follows the active scene automatically once connected."),
            h("div", { class: "inline", style: "gap:6px;" },
              h("button", {
                class: "btn sm primary",
                onclick: () => { const b = document.getElementById("btnDevScan"); if (b) b.click(); },
              }, "Connect LED")))));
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
        style: `grid-column:span ${it.w};grid-row:span ${it.h};border-radius:6px;padding:3px 6px;font-size:10.5px;display:flex;align-items:center;overflow:hidden;white-space:nowrap;text-overflow:ellipsis;background:${isMode ? `${sceneObj.color}28` : "#0f172a"};border:1px solid ${isMode ? `${sceneObj.color}88` : "#1e293b"};color:${isMode ? sceneObj.color : "#cbd5e1"};`,
      }, isMode ? sceneObj.label : (labels[it.card] || it.card));
    });

    const miniPreview = h("div", {
      style: "display:grid;grid-template-columns:repeat(4,minmax(0,1fr));grid-auto-rows:24px;grid-auto-flow:dense;gap:4px;background:#000;border-radius:10px;padding:6px;border:1px solid var(--border);",
    }, ...(miniTiles.length ? miniTiles : [h("div", { style: "grid-column:span 4;color:#64748b;font-size:11px;padding:2px 4px;" }, "Screen is empty — tap a card below to show it.")]));

    const chips = supportedCards.map((c) => {
      const on = shownIds.has(c.id);
      return h("button", {
        class: `btn sm${on ? " primary" : ""}`,
        style: `padding:2px 8px;font-size:11.5px;${on ? "" : "opacity:0.65;"}`,
        onclick: () => toggleCard(c),
      }, `${on ? "✓ " : "+ "}${c.label}`);
    });

    return h("div", { style: "border:1px solid var(--border);border-radius:12px;padding:12px;background:rgba(15,23,42,.45);display:flex;flex-direction:column;gap:10px;" },
      h("div", { class: "inline", style: "justify-content:space-between;gap:8px;" },
        h("div", { class: "inline", style: "gap:6px;min-width:0;" },
          h("span", { style: `display:inline-block;width:9px;height:9px;border-radius:50%;flex-shrink:0;background:${d.online ? "#22c55e" : "#64748b"};` }),
          h("strong", { style: "overflow:hidden;text-overflow:ellipsis;white-space:nowrap;" }, `${d.kind === "android" ? "📱" : "🖥️"} ${d.name}`)),
        h("span", { class: "muted", style: "font-size:12px;flex-shrink:0;" }, d.online ? (d.role === "remote" ? "Remote" : "Connected") : "Offline")),
      miniPreview,
      h("div", {},
        h("div", { class: "muted", style: "font-size:11.5px;margin-bottom:5px;" }, `Show or hide on ${d.name} (${sceneObj ? sceneObj.label : "Default"}):`),
        h("div", { class: "inline", style: "gap:5px;flex-wrap:wrap;" }, ...chips)),
      h("div", { class: "inline", style: "gap:12px;flex-wrap:wrap;font-size:12px;border-top:1px solid var(--border);padding-top:8px;" },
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
            onchange: (e) => {
              const on = e.target.checked;
              if (on && !confirm(`${d.name} can then change scenes, layouts and rules, and allow new screens.`)) {
                e.target.checked = false;
                return;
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
            if (!confirm(`Remove ${d.name} from the desk? It can join again later.`)) return;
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

    const preview = h("div", { style: "display:grid;grid-template-columns:repeat(4,minmax(0,1fr));grid-auto-rows:64px;grid-auto-flow:dense;gap:6px;background:#000;border-radius:14px;padding:8px;min-height:80px;" },
      ...(tiles.length ? tiles : [h("div", { style: "grid-column:span 4;color:#64748b;font-size:13px;padding:8px;" }, "Empty. Add cards below.")]));

    const used = new Set(items.map((x) => x.card));
    const palette = s.catalog.filter((c) => c.kinds.includes(d.kind) && !used.has(c.id)).map((c) =>
      h("button", { class: "btn sm", onclick: () => change((n) => { n.push({ card: c.id, w: c.w, h: c.h }); }) }, `+ ${c.label}`));

    return h("div", {},
      h("div", { class: "inline", style: "gap:8px;flex-wrap:wrap;margin-bottom:6px;" }, displayPick,
        h("span", { class: "muted", style: "font-size:12px;" }, custom ? "Custom" : "Default"),
        custom ? h("button", { class: "btn sm", onclick: () => save(null, "Back to default layout") }, "Reset") : null,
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
