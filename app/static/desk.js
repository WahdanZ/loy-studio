/**
 * Desk displays (Device tab): add Desk Panel phones as displays next to the LED panel, choose what
 * each one shows, set a mode on all of them, and edit the Control deck buttons.
 * Backend: app/desk_hub.py, /api/desk/* (Mac only).
 */
(() => {
  "use strict";

  const MODES = [
    { id: "coding", label: "💻 Coding" },
    { id: "on_air", label: "🔴 ON AIR" },
    { id: "focus", label: "🎯 Focus" },
    { id: "break", label: "☕ Break" },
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

  let state = null;
  let deckDraft = null; // unsaved deck edits
  let card = null;

  function install() {
    const device = document.getElementById("wsDevice");
    if (!device || document.getElementById("deskDisplaysCard")) return;
    card = h("div", { class: "card", id: "deskDisplaysCard", style: "margin-bottom:14px;" });
    device.prepend(card);
    refresh();
    setInterval(() => { if (device.classList.contains("active") && !card.contains(document.activeElement)) refresh(); }, 5000);
  }

  async function refresh() {
    try {
      state = await call("/api/desk/displays");
    } catch (err) {
      card.replaceChildren(
        h("h2", {}, "Desk displays"),
        h("p", { class: "muted" }, /only available on the Mac/.test(err.message)
          ? "Manage desk displays in LOY Studio on the Mac."
          : `Desk displays are unavailable: ${err.message}`),
      );
      return;
    }
    if (!deckDraft) deckDraft = state.deck.map((b) => ({ ...b }));
    render();
  }

  function render() {
    const s = state;
    card.replaceChildren(...[
      h("div", { class: "card-header" },
        h("h2", {}, "Desk displays"),
        h("span", { class: "muted", style: "font-size:12px;" }, `${s.displays.length} phone${s.displays.length === 1 ? "" : "s"}`)),
      h("p", { class: "muted", style: "font-size:12.5px;" },
        "Phones running Desk Panel become displays next to the LED panel. A mode goes to all of them. Choose what each phone shows, and which Control deck buttons it gets."),
      modeRow(s),
      ...s.displays.map(displayBlock),
      addForm(),
      deckEditor(s),
      s.lastAction ? h("p", { class: "muted", style: "font-size:12px;" }, `Last button: ${s.lastAction}`) : null,
    ].filter(Boolean));
  }

  function modeRow(s) {
    const btn = (id, label) => h("button", {
      class: `btn sm${id && s.mode === id ? " primary" : ""}`,
      onclick: async () => {
        try { state = await call("/api/desk/mode", "POST", { mode: id }); render(); say(id ? `${label} on every display` : "Mode cleared"); }
        catch (e) { say(e.message); }
      },
    }, label);
    return h("div", { class: "inline", style: "flex-wrap:wrap;gap:6px;margin-bottom:10px;" },
      ...MODES.map((m) => btn(m.id, m.label)), btn(null, "Clear"));
  }

  function displayBlock(d) {
    const status = d.online ? "Online" : d.online === false ? (d.error || "Not reachable") : "Connecting…";
    const boxes = state.cards.map((c) => h("label", { class: "muted", style: "display:inline-flex;gap:4px;align-items:center;font-size:12.5px;margin-right:10px;" },
      h("input", {
        type: "checkbox", checked: d.cards.includes(c.id),
        onchange: async (e) => {
          const cards = e.target.checked ? [...d.cards, c.id] : d.cards.filter((x) => x !== c.id);
          try { state = await call(`/api/desk/displays/${encodeURIComponent(d.id)}/cards`, "POST", { cards }); render(); }
          catch (err) { say(err.message); refresh(); }
        },
      }), c.label));
    return h("div", { style: "border-top:1px solid var(--border);padding:10px 0;" },
      h("div", { class: "inline", style: "justify-content:space-between;" },
        h("div", {},
          h("strong", {}, `📱 ${d.name}`),
          h("div", { class: "muted", style: "font-size:12px;" }, `${d.url.replace("http://", "")} · ${status}`)),
        h("button", {
          class: "btn sm danger",
          onclick: async () => {
            if (!confirm(`Remove ${d.name}? You can add it again with a new code.`)) return;
            state = await call(`/api/desk/displays/${encodeURIComponent(d.id)}`, "DELETE"); render();
          },
        }, "Remove")),
      h("div", { style: "margin-top:6px;" }, h("div", { class: "muted", style: "font-size:12px;margin-bottom:4px;" }, "Shows:"), boxes));
  }

  function addForm() {
    const addr = h("input", { type: "text", placeholder: "Phone address, e.g. 192.168.1.20", style: "flex:2;min-width:180px;" });
    const code = h("input", { type: "text", inputmode: "numeric", placeholder: "Code", maxlength: "7", style: "flex:1;min-width:80px;" });
    const go = h("button", { class: "btn sm primary" }, "Add phone");
    go.onclick = async () => {
      go.disabled = true;
      try {
        state = await call("/api/desk/displays", "POST", { address: addr.value, code: code.value });
        say(`Added ${state.name}`);
        render();
      } catch (e) { say(e.message); go.disabled = false; }
    };
    return h("div", { style: "border-top:1px solid var(--border);padding-top:10px;" },
      h("h3", {}, "Add a phone"),
      h("p", { class: "muted", style: "font-size:12px;" },
        "On the phone: Desk Panel › Settings › Wi-Fi display, turn it on. Type the address and code it shows."),
      h("div", { class: "inline", style: "gap:6px;flex-wrap:wrap;" }, addr, code, go));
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
      h("p", { class: "muted", style: "font-size:12px;" }, "Buttons on the phones' Mac page. They run here on the Mac; a phone only says which button was tapped."),
      ...rows,
      h("div", { class: "inline", style: "gap:6px;" },
        h("button", { class: "btn sm", onclick: () => { deckDraft.push({ emoji: "", label: "", kind: "app", value: "" }); render(); } }, "+ Button"),
        h("button", {
          class: "btn sm primary",
          onclick: async () => {
            try { state = await call("/api/desk/deck", "POST", { deck: deckDraft }); deckDraft = state.deck.map((b) => ({ ...b })); render(); say("Deck saved"); }
            catch (e) { say(e.message); }
          },
        }, "Save deck")));
  }

  if (document.readyState === "loading") document.addEventListener("DOMContentLoaded", install);
  else install();
})();
