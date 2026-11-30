/* LOY Studio Screens Master/Detail View (P3-04, P3-06).
 * Capability-driven detail for LED panel and joined phone/browser screens.
 * Opens LOYBuilder for draft layout editing.
 */
(() => {
  "use strict";

  // A link straight to one screen (#screens/<id>) can arrive before this file loads, so read it here too.
  let selectedId = (/^#\/?screens\/([\w-]+)/.exec(window.location.hash) || [])[1] || "led";
  let deckDraft = null; // Control Deck edits not saved yet (survives the 2.5 s re-render)
  let deckBase = ""; // the saved deck the draft was copied from

  const deckFields = (b) => ({ emoji: b.emoji || "", label: b.label || "", kind: b.kind || "app", value: b.value || "" });

  // --- Panel content per scene ------------------------------------------------------------------
  let gifList = null; // [{file, url, label, emoji}] from /api/gif_pack, loaded once
  let gifListLoading = null;

  function loadGifList() {
    if (gifList || gifListLoading) return gifListLoading || Promise.resolve(gifList);
    gifListLoading = window.LOYDesk.apiJson("/api/gif_pack")
      .then((d) => { gifList = Array.isArray(d.gifs) ? d.gifs : []; return gifList; })
      .catch(() => { gifList = null; return []; })
      .finally(() => { gifListLoading = null; });
    return gifListLoading;
  }

  /** "27_mode_ship_it.gif" -> "Ship It" (catalog label when loaded, else a tidy file name). */
  function gifName(file) {
    const hit = (gifList || []).find((g) => g.file === file);
    if (hit) return hit.label;
    return String(file).replace(/\.gif$/i, "").replace(/^\d+_/, "").replace(/^mode_/, "").replace(/_/g, " ");
  }

  /** What a scene shows on the panel when it has no GIF of its own. */
  function builtInText(sc) {
    if (sc.id === "night") return "Screen off";
    return sc.mode ? `Built-in ${sc.label} animation` : "Keeps what's showing";
  }

  async function openScenePicker(sc) {
    const { h } = window.LOYUI;
    const gifs = await loadGifList();
    const choose = async (file, close) => {
      try {
        await window.LOYDesk.post(`/api/desk/admin/scenes/${encodeURIComponent(sc.id)}/led`, { ledGif: file },
          file ? `${sc.label} shows ${gifName(file)} on the Desk Panel` : `${sc.label} back to: ${builtInText(sc)}`);
        close();
      } catch (_) { /* the toast already says why */ }
    };
    let close = () => {};
    const tile = (file, label, img) => h("button", {
      type: "button",
      class: "gif-pick",
      "aria-pressed": (sc.ledGif || null) === file ? "true" : "false",
      onclick: () => choose(file, close),
    },
      img ? h("img", { src: img, alt: "", loading: "lazy" }) : h("span", { class: "gif-pick-none", "aria-hidden": "true" }, "↺"),
      h("span", {}, label),
    );
    const content = h("div", { class: "stack" },
      h("p", { class: "ui-dialog-body" }, `What the Desk Panel shows while the desk is in ${sc.label}. Phones and browser screens follow their own layouts.`),
      h("div", { class: "gif-pick-grid", role: "group", "aria-label": `GIFs for ${sc.label}` },
        tile(null, builtInText(sc), null),
        ...gifs.map((g) => tile(g.file, g.label, g.url)),
      ),
    );
    close = window.LOYUI.sheet({ title: `Desk Panel in ${sc.label}`, content });
  }

  function renderDeckDetail(s, rerender) {
    const { h } = window.LOYUI;
    const savedJson = JSON.stringify((s.deck || []).map(deckFields));
    const untouched = deckDraft !== null && JSON.stringify(deckDraft.map(deckFields)) === deckBase;
    if (deckDraft === null || (untouched && savedJson !== deckBase)) {
      // Nothing edited here, so follow the server (another window or a remote may have changed it).
      deckDraft = (s.deck || []).map((b) => ({ ...b }));
      deckBase = savedJson;
    }
    const dirty = JSON.stringify(deckDraft.map(deckFields)) !== savedJson;
    const kinds = s.deckKinds || {};
    const placeholders = { app: "App name", url: "https://…", shortcut: "Shortcut name" };

    const rows = deckDraft.map((b, i) => {
      const set = (k) => (e) => { deckDraft[i][k] = e.target.value; };
      const needsValue = ["app", "url", "shortcut", "media"].includes(b.kind);
      const value = b.kind === "media"
        ? h("select", { "aria-label": "Media action", onchange: set("value") },
            ...["playpause", "next", "previous"].map((v) => h("option", { value: v, selected: b.value === v }, v)))
        : h("input", { type: "text", value: b.value || "", "aria-label": "Action value", placeholder: placeholders[b.kind] || "", oninput: set("value"), style: "flex:1;min-width:120px;" });
      return h("div", { class: "inline", style: "gap:6px;flex-wrap:wrap;padding:8px 0;border-top:1px solid var(--border-subtle);" },
        h("input", { type: "text", value: b.emoji || "", maxlength: "4", "aria-label": "Emoji", style: "width:44px;", oninput: set("emoji") }),
        h("input", { type: "text", value: b.label || "", maxlength: "24", "aria-label": "Label", placeholder: "Label", style: "width:130px;", oninput: set("label") }),
        h("select", { "aria-label": "Action", onchange: (e) => { set("kind")(e); rerender(); } },
          ...Object.entries(kinds).map(([k, label]) => h("option", { value: k, selected: b.kind === k }, label))),
        needsValue ? value : null,
        h("button", { type: "button", class: "btn sm ghost", "aria-label": `Remove ${b.label || "button"}`, onclick: () => { deckDraft.splice(i, 1); rerender(); } }, "✕"),
      );
    });

    return h("div", { class: "stack" },
      h("div", {},
        h("h2", {}, "Control Deck"),
        h("p", { class: "muted", style: "font-size:13px;margin:4px 0 0;" }, "Buttons on your phones and browser screens that run actions on this Mac. Every screen shares the same deck; its layout decides where it shows."),
      ),
      h("div", { class: "card" },
        rows.length ? rows : h("p", { class: "muted", style: "font-size:13px;" }, "No buttons yet."),
        h("div", { class: "inline", style: "gap:8px;flex-wrap:wrap;padding-top:10px;border-top:1px solid var(--border-subtle);" },
          h("button", { type: "button", class: "btn sm", onclick: () => { deckDraft.push({ emoji: "", label: "", kind: "app", value: "" }); rerender(); } }, "+ Button"),
          dirty ? h("span", { class: "inline", style: "gap:5px;font-size:12px;color:var(--status-warning);margin-left:auto;" }, h("span", { class: "dirty-dot" }), "Unsaved") : null,
          h("button", { type: "button", class: "btn sm", disabled: !dirty, style: dirty ? "" : "margin-left:auto;", onclick: () => { deckDraft = null; rerender(); } }, "Cancel"),
          h("button", {
            type: "button",
            class: "btn sm primary",
            disabled: !dirty,
            onclick: async () => {
              const draft = deckDraft;
              deckDraft = null; // the refreshed state re-seeds the editor from what the server kept
              try {
                await window.LOYDesk.post("/api/desk/admin/deck", { deck: draft }, "Deck saved");
              } catch (_) {
                deckDraft = draft; // keep the edits so the user can fix and retry
                rerender();
              }
            },
          }, "Save deck"),
        ),
      ),
      s.lastAction ? h("p", { class: "muted", style: "font-size:12px;" }, `Last button: ${s.lastAction}`) : null,
    );
  }

  function selectScreen(id) {
    selectedId = id || "led";
    const { desk, led, available } = window.LOYDesk.getState();
    render(desk, led, available);
  }

  function renderLedDetail(s, led) {
    const { h, switchEl } = window.LOYUI;
    const connected = !!(led && led.connected);
    const powerOn = led ? led.power_on !== false : true;
    const bri = led && typeof led.brightness === "number" ? led.brightness : 12;
    const np = led && led.now_playing ? led.now_playing : null;
    const previewUrl = np ? (np.preview_url || "") : "";
    const devName = (led && led.device_name) || "Desk Panel";
    const override = s.led && s.led.override ? s.led.override : null;
    const ledStateCls = !connected ? "disconnected" : (!powerOn ? "off" : "");

    const textInput = h("input", { type: "text", placeholder: "Send scrolling text to LED…", maxlength: "80", style: "flex:1;" });
    const sendText = async () => {
      const txt = textInput.value.trim();
      if (!txt) return;
      try {
        await window.LOYDesk.apiJson("/api/send_text", "POST", { text: txt });
        textInput.value = "";
        await window.LOYDesk.refresh();
        window.LOYUI.toast(`Sent "${txt}" to LED`);
      } catch (e) { window.LOYUI.toast(e.message); }
    };

    const ledCtrl = async (payload, okMsg) => {
      try {
        await window.LOYDesk.apiJson("/api/control", "POST", payload);
        await window.LOYDesk.refresh();
        if (okMsg) window.LOYUI.toast(okMsg);
      } catch (e) { window.LOYUI.toast(e.message); }
    };

    const ledOnlyItems = [
      { label: "DND", api: "/api/gif_pack/send", body: { file: "12_mode_do_not_disturb.gif" } },
      { label: "Ship It", api: "/api/gif_pack/send", body: { file: "27_mode_ship_it.gif" } },
      { label: "Panel Clock", api: "/api/hw_text_clock", body: {} },
      { label: "Weather Clock", api: "/api/weather_clock", body: {} },
      { label: "Calendar Clock", api: "/api/calendar_clock", body: {} },
    ];

    return h("div", { class: "stack" },
      h("div", { class: "detail-head" },
        h("div", { class: `led ${ledStateCls}` },
          previewUrl ? h("img", { src: previewUrl, alt: np?.title || "LED preview" }) : null,
          h("div", { class: "led-grid" }),
        ),
        h("div", { style: "min-width:0;flex:1;" },
          h("h2", {}, devName),
          h("div", { class: "inline", style: "gap:8px;margin-bottom:10px;flex-wrap:wrap;" },
            h("span", { class: `badge ${connected ? "online" : "offline"}` }, connected ? (powerOn ? "Connected" : "Screen off") : "Not connected"),
            connected && led.width ? h("span", { class: "muted", style: "font-size:12px;" }, `${led.width}×${led.height} · ${String(led.mode || "").toUpperCase()}`) : null,
          ),
          h("p", { class: "muted", style: "font-size:13px;margin:0 0 12px;" }, connected ? (np?.title || "Synced with desk scene") : "Connect your 64×64 LED matrix via Bluetooth or start the Simulator."),
          h("div", { class: "inline", style: "gap:8px;flex-wrap:wrap;" },
            !connected
              ? h("button", { type: "button", class: "btn sm primary", onclick: () => document.getElementById("btnQuickScan")?.click() }, "Scan Bluetooth")
              : null,
            !connected
              ? h("button", { type: "button", class: "btn sm", onclick: () => document.getElementById("btnQuickMock")?.click() }, "Connect Simulator")
              : null,
            connected
              ? h("button", { type: "button", class: "btn sm", onclick: () => ledCtrl({ action: "sync_time" }, "Panel clock synced") }, "Sync clock")
              : null,
            connected
              ? h("button", { type: "button", class: "btn sm", onclick: () => document.getElementById("btnDevDisconnect")?.click() }, "Disconnect")
              : null,
          ),
        ),
      ),

      override
        ? h("div", { class: "callout warning", style: "justify-content:space-between;flex-wrap:wrap;" },
            h("div", {},
              h("strong", {}, `LED override active: ${override.label}`),
              h("div", { class: "muted", style: "font-size:12px;" }, "Only the Desk Panel is showing this. It clears automatically on the next scene change."),
            ),
            h("button", {
              type: "button",
              class: "btn sm",
              onclick: () => window.LOYDesk.post("/api/desk/admin/led/override/clear", {}, "Restored desk scene on LED"),
            }, "Clear override"),
          )
        : null,

      connected
        ? h("div", { class: "card" },
            h("div", { class: "prop-grid" },
              h("span", { class: "k" }, "Power"),
              switchEl({
                checked: powerOn,
                label: powerOn ? "Screen on" : "Screen off",
                onChange: (on) => ledCtrl({ action: "power", on }, on ? "LED on" : "LED off"),
              }),
              h("span", { class: "k" }, `Brightness (${bri}/15)`),
              h("input", {
                type: "range",
                min: "1",
                max: "15",
                value: String(bri),
                onchange: (e) => ledCtrl({ action: "brightness", level: Number(e.target.value) }, `Brightness ${e.target.value}/15`),
              }),
              h("span", { class: "k" }, "LED-only actions"),
              h("div", { class: "inline", style: "gap:6px;flex-wrap:wrap;" },
                ...ledOnlyItems.map((it) => h("button", {
                  type: "button",
                  class: "btn sm",
                  onclick: async () => {
                    try {
                      await window.LOYDesk.apiJson(it.api, "POST", it.body);
                      await window.LOYDesk.refresh();
                      window.LOYUI.toast(`LED only: ${it.label}`);
                    } catch (e) { window.LOYUI.toast(e.message); }
                  },
                }, it.label)),
              ),
              h("span", { class: "k" }, "Quick text"),
              h("div", { class: "inline", style: "gap:6px;" },
                textInput,
                h("button", { type: "button", class: "btn sm", onclick: sendText }, "Send"),
              ),
            ),
          )
        : null,

      h("div", { class: "card" },
        h("div", { class: "section-head scene-content-head" },
          h("h2", {}, "Content per scene"),
        ),
        h("div", { class: "stack scene-content-list" },
          ...(s.scenes || []).map((sc) => {
            const dot = h("span", { class: "scene-content-dot", "aria-hidden": "true" });
            dot.style.background = sc.color;
            const isNight = sc.id === "night"; // Night turns the panel off, so it has nothing to choose
            return h("div", { class: "list-row scene-content-row" },
              dot,
              h("strong", { class: "scene-content-name" }, sc.label),
              h("span", { class: "muted scene-content-what" }, sc.ledGif ? gifName(sc.ledGif) : builtInText(sc)),
              isNight ? null : h("button", {
                type: "button",
                class: "btn sm",
                "data-focus-key": `scene-content:${sc.id}`,
                "aria-label": `Change what the Desk Panel shows in ${sc.label}`,
                onclick: () => openScenePicker(sc),
              }, "Change"),
            );
          }),
        ),
      ),

      h("details", { class: "advanced" },
        h("summary", {}, "Advanced panel maintenance"),
        h("div", { class: "card", style: "margin-top:8px;" },
          h("p", { class: "muted", style: "font-size:12px;" }, "Use Repair panel if a switch shows briefly and jumps back. Both actions erase programs stored on the panel."),
          h("div", { class: "inline", style: "gap:8px;flex-wrap:wrap;" },
            h("button", { type: "button", class: "btn sm danger", onclick: () => document.getElementById("btnRepairDisplay")?.click() }, "Repair panel"),
            h("button", { type: "button", class: "btn sm danger", onclick: () => document.getElementById("btnClearFlash")?.click() }, "Clear flash"),
            h("button", { type: "button", class: "btn sm", onclick: () => window.LOYRouter?.go("settings") }, "BLE & Diagnostics →"),
          ),
        ),
      ),
    );
  }

  function renderDisplayDetail(s, d) {
    const { h, switchEl } = window.LOYUI;
    const labelMap = Object.fromEntries((s.catalog || []).map((c) => [c.id, c.label]));
    const activeScene = s.scenes.find((x) => x.id === (s.scene || "coding"));
    const scColor = activeScene ? activeScene.color : "#3b82f6";
    const curItems = (d.layouts && d.layouts[s.scene || "coding"]) || [];

    return h("div", { class: "stack" },
      h("div", { class: "detail-head" },
        h("div", { class: `phone-frame${d.online ? "" : " screen-off"}` }, window.LOYDesk.miniGrid(curItems, scColor, labelMap)),
        h("div", { style: "min-width:0;flex:1;" },
          h("h2", {}, d.name),
          h("div", { class: "inline", style: "gap:8px;margin-bottom:10px;flex-wrap:wrap;" },
            h("span", { class: `badge ${d.online ? "online" : "offline"}` }, d.online ? "Online" : `Offline · ${window.LOYDesk.formatLastSeen(d.lastSeen)}`),
            h("span", { class: "muted", style: "font-size:12px;" }, d.kind === "android" ? "Phone · LOY Desk" : "Browser display"),
            d.role === "remote" ? h("span", { class: "badge accent" }, "Remote") : null,
          ),
          h("button", {
            type: "button",
            class: "btn sm primary",
            onclick: () => window.LOYBuilder.open(d.id, s.scene || "coding", () => window.LOYDesk.refresh()),
          }, "Edit current layout"),
        ),
      ),

      !d.online
        ? h("div", { class: "callout", style: "font-size:12.5px;" },
            "This screen is offline. Open LOY Desk on the phone or reload /display on the same Wi-Fi to reconnect. Layout edits saved here will apply as soon as it reconnects.",
          )
        : null,

      h("div", { class: "card" },
        h("div", { class: "section-head", style: "margin-bottom:12px;" },
          h("h2", {}, "Scene Layouts"),
          h("span", { class: "muted", style: "font-size:12px;margin-left:auto;" }, "Click any scene to open Layout Builder"),
        ),
        h("div", { class: "scene-layouts" },
          ...s.scenes.map((sc) => {
            const items = (d.layouts && d.layouts[sc.id]) || [];
            const isCustom = (d.custom || []).includes(sc.id);
            return h("button", {
              type: "button",
              class: "scene-layout",
              onclick: () => window.LOYBuilder.open(d.id, sc.id, () => window.LOYDesk.refresh()),
            },
              h("div", { class: "phone-frame" }, window.LOYDesk.miniGrid(items, sc.color, labelMap)),
              h("div", { class: "inline", style: "justify-content:space-between;width:100%;" },
                h("span", { style: "font-size:12px;font-weight:600;" }, sc.label),
                isCustom ? h("span", { class: "muted", style: "font-size:10px;" }, "Custom") : null,
              ),
            );
          }),
        ),
      ),

      h("div", { class: "card" },
        h("div", { class: "prop-grid" },
          h("span", { class: "k" }, "Flip pages"),
          h("select", {
            "aria-label": `How often ${d.name} flips to its next page`,
            "data-focus-key": `slideshow:${d.id}`,
            onchange: (e) => {
              const seconds = Number(e.target.value);
              window.LOYDesk.post(`/api/desk/admin/displays/${encodeURIComponent(d.id)}/slideshow`, { seconds },
                seconds ? `${d.name} flips pages every ${seconds} s` : `${d.name}: swipe to change pages`);
            },
          }, ...[[0, "Off (swipe only)"], [10, "Every 10 s"], [20, "Every 20 s"], [30, "Every 30 s"], [60, "Every minute"]]
            .map(([v, label]) => h("option", { value: String(v), selected: (d.slideshow || 0) === v }, label))),
          h("span", { class: "k" }, "Desk alerts"),
          switchEl({
            checked: Boolean(d.alerts),
            label: d.alerts ? "Receives meeting & Claude alerts" : "Muted",
            onChange: (on) => window.LOYDesk.post(`/api/desk/admin/displays/${encodeURIComponent(d.id)}/alerts`, { on }, on ? `${d.name} gets alerts` : `${d.name} muted`),
          }),
          h("span", { class: "k" }, "Remote rights"),
          switchEl({
            checked: d.role === "remote",
            label: d.role === "remote" ? "Can control scenes, layouts, rules & joins" : "Display only",
            onChange: async (on, btn) => {
              if (on) {
                const ok = await window.LOYUI.dialog({
                  title: `Make ${d.name} a remote?`,
                  body: `${d.name} will be able to change scenes, layouts, and rules, and approve new screens.`,
                  confirm: "Make remote",
                });
                if (!ok) { btn.setAttribute("aria-checked", "false"); return; }
              }
              await window.LOYDesk.post(`/api/desk/admin/displays/${encodeURIComponent(d.id)}/role`, { role: on ? "remote" : "display" }, on ? `${d.name} is now a remote` : `${d.name} is now a display`);
            },
          }),
        ),
      ),

      h("div", { class: "row" },
        h("button", {
          type: "button",
          class: "btn sm danger",
          onclick: async () => {
            const ok = await window.LOYUI.dialog({
              title: `Remove ${d.name}?`,
              body: `Remove ${d.name} from the desk? It can join again later with a new join code.`,
              confirm: "Remove screen",
              danger: true,
            });
            if (!ok) return;
            await window.LOYDesk.del(`/api/desk/admin/displays/${encodeURIComponent(d.id)}`, `Removed ${d.name}`);
            selectedId = "led";
          },
        }, "Remove screen"),
      ),
    );
  }

  function render(s, led, available) {
    const mount = document.getElementById("screensMount");
    const legacyCard = document.getElementById("deskDisplaysCard");
    if (!mount) return;
    if (window.LOYBuilder && window.LOYBuilder.isOpen()) return;
    // The old desk.js card no longer loads data once LOYDesk exists, so it stays hidden either way.
    if (legacyCard) legacyCard.classList.add("hidden");
    if (!available) {
      const { h } = window.LOYUI;
      mount.replaceChildren(
        h("div", { class: "card" },
          h("h2", {}, "Screens"),
          h("p", { class: "muted" }, "Manage the desk and its screens in LOY Studio on the Mac."),
        ),
      );
      return;
    }
    if (!s) {
      mount.replaceChildren(); // first refresh still on its way
      return;
    }

    const { h, icon } = window.LOYUI;
    const displays = s.displayList || [];
    if (selectedId !== "led" && selectedId !== "deck" && !displays.some((d) => d.id === selectedId)) {
      selectedId = "led";
    }

    const ledConnected = !!(led && led.connected);
    const ledName = (led && led.device_name) || "Desk Panel";

    const listRows = [
      h("button", {
        type: "button",
        class: "list-row clickable",
        "data-focus-key": "screen:led",
        "aria-selected": selectedId === "led" ? "true" : "false",
        onclick: () => { selectedId = "led"; render(s, led, available); },
      },
        h("span", { class: `dot ${ledConnected ? "online" : ""}` }),
        h("div", { style: "min-width:0;flex:1;text-align:left;" },
          h("div", { style: "font-weight:600;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;" }, ledName),
          h("div", { class: "muted", style: "font-size:11.5px;" }, ledConnected ? "LED panel · Connected" : "LED panel · Not connected"),
        ),
      ),
      ...displays.map((d) => h("button", {
        type: "button",
        class: "list-row clickable",
        "data-focus-key": `screen:${d.id}`,
        "aria-selected": selectedId === d.id ? "true" : "false",
        onclick: () => { selectedId = d.id; render(s, led, available); },
      },
        h("span", { class: `dot ${d.online ? "online" : ""}` }),
        h("div", { style: "min-width:0;flex:1;text-align:left;" },
          h("div", { style: "font-weight:600;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;" }, d.name),
          h("div", { class: "muted", style: "font-size:11.5px;" }, d.online ? "Online" : `Offline · ${window.LOYDesk.formatLastSeen(d.lastSeen)}`),
        ),
      )),
      h("button", {
        type: "button",
        class: "list-row clickable",
        "data-focus-key": "screen:deck",
        style: "margin-top:8px;border-top:1px solid var(--border-subtle);",
        "aria-selected": selectedId === "deck" ? "true" : "false",
        onclick: () => { selectedId = "deck"; render(s, led, available); },
      },
        h("span", { class: "dot", "aria-hidden": "true" }),
        h("div", { style: "min-width:0;flex:1;text-align:left;" },
          h("div", { style: "font-weight:600;" }, "Control Deck"),
          h("div", { class: "muted", style: "font-size:11.5px;" }, `${(s.deck || []).length} buttons · shared by all screens`),
        ),
      ),
    ];

    if (selectedId === "led" && !gifList && !gifListLoading && (s.scenes || []).some((sc) => sc.ledGif)) {
      // Names for the "Content per scene" list; draw again once they are in.
      loadGifList().then(() => {
        const st = window.LOYDesk.getState();
        render(st.desk, st.led, st.available);
      });
    }
    const detail = selectedId === "led"
      ? renderLedDetail(s, led)
      : selectedId === "deck"
        ? renderDeckDetail(s, () => render(s, led, available))
        : renderDisplayDetail(s, displays.find((d) => d.id === selectedId));

    window.LOYDesk.preserveFocus(mount, () => {
      mount.replaceChildren(
        ...(s.joins || []).map(window.LOYDesk.renderJoinBanner),
        h("div", { class: "screens-md" },
          h("div", { class: "md-list" },
            h("div", { class: "row", style: "margin-bottom:10px;" },
              h("strong", { style: "font-size:13px;" }, `Screens (${1 + displays.length})`),
              h("button", {
                type: "button",
                class: "btn sm primary",
                "data-focus-key": "screens:add",
                onclick: () => window.LOYDesk.openAddScreenSheet(s),
              }, icon("i-plus", "sm"), "Add"),
            ),
            h("div", { class: "stack", style: "gap:4px;" }, ...listRows),
          ),
          h("div", { class: "md-detail" }, detail),
        ),
      );
    });
  }

  window.LOYScreens = { selectScreen };

  if (window.LOYDesk) {
    window.LOYDesk.subscribe(render);
    window.LOYDesk.setBusyGuard(() => Boolean(window.LOYBuilder && window.LOYBuilder.isOpen()));
  }
})();
