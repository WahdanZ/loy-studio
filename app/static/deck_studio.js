/* LOY Studio P5 — Desktop Studio Overview, Visual Deck Studio (3-Pane),
 * Physical Desk Arrangement, Integration Center & Automation Safe Simulator.
 * Pure vanilla JS reusing window.LOYDesk, window.LOYUI, and Track 01 tokens.css.
 */
(() => {
  "use strict";

  const $ = (sel, root = document) => root.querySelector(sel);
  const clone = (x) => JSON.parse(JSON.stringify(x));

  const state = {
    studio: null,
    integrations: [],
    context: null,
    dev: null,
    notifications: null,
    selectedProfileId: "android_studio",
    selectedPageIdx: 0,
    selectedSlotIdx: 0,
    orient: "landscape",
    search: "",
    category: "all",
    undo: [],
    redo: [],
    draftDirty: false,
    simResult: null,
  };

  async function api(path, method = "GET", body) {
    const res = await fetch(path, {
      method,
      headers: { "Content-Type": "application/json" },
      body: body === undefined ? undefined : JSON.stringify(body),
    });
    const data = await res.json().catch(() => ({}));
    if (!res.ok) throw new Error(data.detail || data.error || `HTTP ${res.status}`);
    return data;
  }

  function toast(msg, isErr = false) {
    if (window.LOYUI && typeof window.LOYUI.toast === "function") {
      window.LOYUI.toast(msg, isErr ? "error" : "ok");
    }
  }

  async function loadAll() {
    const [studio, integ, ctx, dev, notif] = await Promise.all([
      api("/api/desk/admin/deck-studio/state").catch(() => ({ enabled: false, action_catalog: [] })),
      api("/api/desk/admin/integrations").catch(() => ({ integrations: [] })),
      api("/api/desk/admin/context").catch(() => null),
      api("/api/desk/admin/dev/state").catch(() => null),
      api("/api/desk/admin/notifications?include_history=0").catch(() => null),
    ]);
    if (!state.draftDirty) state.studio = studio;
    state.integrations = integ.integrations || [];
    state.context = ctx;
    state.dev = dev;
    state.notifications = notif;
    renderAll();
  }

  function pushUndo() {
    if (!state.studio || !state.studio.draft_profiles) return;
    state.undo.push(clone(state.studio.draft_profiles));
    if (state.undo.length > 30) state.undo.shift();
    state.redo = [];
    state.draftDirty = true;
  }

  function doUndo() {
    if (!state.undo.length || !state.studio) return;
    state.redo.push(clone(state.studio.draft_profiles));
    state.studio.draft_profiles = state.undo.pop();
    state.draftDirty = true;
    renderDeckStudio();
  }

  function doRedo() {
    if (!state.redo.length || !state.studio) return;
    state.undo.push(clone(state.studio.draft_profiles));
    state.studio.draft_profiles = state.redo.pop();
    state.draftDirty = true;
    renderDeckStudio();
  }

  function ensureMount(parentSel, id, titleText) {
    const parent = $(parentSel);
    if (!parent) return null;
    let el = document.getElementById(id);
    if (!el) {
      el = document.createElement("section");
      el.id = id;
      el.className = "card";
      el.style.marginTop = "16px";
      if (titleText) el.setAttribute("aria-label", titleText);
      parent.appendChild(el);
    }
    return el;
  }

  // --- 1. Home Desk Overview ---------------------------------------------------------------
  function renderHomeOverview() {
    const mount = ensureMount("#wsHome", "p5HomeOverview", "Desk Ecosystem Overview");
    if (!mount) return;
    const desk = window.LOYDesk && window.LOYDesk.state ? window.LOYDesk.state() : null;
    const scene = (desk && desk.scene) || "idle";
    const appName = (state.context && state.context.context && state.context.context.app_name) || "Desktop";
    const displays = (desk && Array.isArray(desk.displays) ? desk.displays : []);
    const onlineCount = displays.filter((d) => d.online).length;
    const unread = (state.notifications && state.notifications.unread_count) || 0;
    const task = state.dev && state.dev.task;
    const nextEv = desk && Array.isArray(desk.agenda) && desk.agenda[0] ? desk.agenda[0].title : "Clear schedule";
    const healthyCount = state.integrations.filter((i) => i.status === "connected" || i.status === "ready").length;

    mount.innerHTML = `
      <div style="display:flex;justify-content:space-between;align-items:center;flex-wrap:wrap;gap:8px;margin-bottom:12px;">
        <div>
          <h3 style="margin:0;font-size:15px;">Desk Ecosystem Overview</h3>
          <p class="muted" style="margin:2px 0 0;font-size:12px;">Live scene, active Mac app, connected displays, developer status, and integration health.</p>
        </div>
        <div style="display:flex;gap:6px;">
          <button type="button" class="btn sm" data-p5-go="screens">Open Deck Studio</button>
          <button type="button" class="btn sm" data-p5-go="automations">Timeline &amp; Rules</button>
          <button type="button" class="btn sm" data-p5-go="settings">Integrations</button>
        </div>
      </div>
      <div style="display:grid;grid-template-columns:repeat(auto-fit,minmax(175px,1fr));gap:10px;">
        <div class="card" style="padding:12px;margin:0;">
          <div class="muted" style="font-size:11px;text-transform:uppercase;letter-spacing:1px;">Scene &amp; App</div>
          <div style="font-size:15px;font-weight:600;margin-top:4px;">${scene} · ${appName}</div>
        </div>
        <div class="card" style="padding:12px;margin:0;">
          <div class="muted" style="font-size:11px;text-transform:uppercase;letter-spacing:1px;">Connected Displays</div>
          <div style="font-size:15px;font-weight:600;margin-top:4px;">${onlineCount} / ${displays.length} online</div>
        </div>
        <div class="card" style="padding:12px;margin:0;">
          <div class="muted" style="font-size:11px;text-transform:uppercase;letter-spacing:1px;">Developer Task</div>
          <div style="font-size:14px;font-weight:600;margin-top:4px;">${task ? `${task.status} (${task.passed} ok)` : "Idle"}</div>
        </div>
        <div class="card" style="padding:12px;margin:0;">
          <div class="muted" style="font-size:11px;text-transform:uppercase;letter-spacing:1px;">Up Next &amp; Alerts</div>
          <div style="font-size:13px;font-weight:600;margin-top:4px;">${nextEv} · ${unread} unread</div>
        </div>
        <div class="card" style="padding:12px;margin:0;">
          <div class="muted" style="font-size:11px;text-transform:uppercase;letter-spacing:1px;">Integrations</div>
          <div style="font-size:15px;font-weight:600;margin-top:4px;">${healthyCount} / ${state.integrations.length} active</div>
        </div>
      </div>
    `;
    mount.querySelectorAll("[data-p5-go]").forEach((b) => {
      b.onclick = () => {
        const target = b.getAttribute("data-p5-go");
        if (window.LOYRouter) window.LOYRouter.go(target);
        else location.hash = target;
      };
    });
  }

  // --- 2. 3-Pane Visual Deck Studio & Physical Desk Arrangement (inside Screens) ------------
  function renderDeckStudio() {
    const mount = ensureMount("#wsDesk", "p5DeckStudio", "Visual Deck Studio");
    if (!mount) return;
    const st = state.studio;
    if (!st || !st.enabled) {
      mount.innerHTML = `
        <div style="display:flex;justify-content:space-between;align-items:center;gap:12px;flex-wrap:wrap;">
          <div>
            <h3 style="margin:0;font-size:15px;">Visual Deck Studio (P5)</h3>
            <p class="muted" style="margin:4px 0 0;font-size:12px;">Enable <code>LOY_NEXTGEN_DECK_STUDIO=1</code> (with security, TLS, actions &amp; context flags) to activate contextual 3-pane editing, device roles, and acknowledged layout publishing.</p>
          </div>
          <span class="badge">Flag OFF (default)</span>
        </div>
      `;
      return;
    }

    const profiles = st.draft_profiles || {};
    const profileIds = Object.keys(profiles);
    if (!profiles[state.selectedProfileId] && profileIds.length) state.selectedProfileId = profileIds[0];
    const prof = profiles[state.selectedProfileId];
    if (!prof) return;

    const pages = prof.pages || [{ name: "Main", slots: [] }];
    if (state.selectedPageIdx >= pages.length) state.selectedPageIdx = 0;
    const curPage = pages[state.selectedPageIdx];
    const slots = curPage.slots || [];
    if (state.selectedSlotIdx >= slots.length) state.selectedSlotIdx = Math.max(0, slots.length - 1);
    const selSlot = slots[state.selectedSlotIdx] || null;

    const catalog = st.action_catalog || [];
    const cats = ["all", ...Array.from(new Set(catalog.map((a) => a.category)))];
    const filteredActions = catalog.filter((a) => {
      if (state.category !== "all" && a.category !== state.category) return false;
      if (state.search && !(`${a.name} ${a.action_id} ${a.category}`).toLowerCase().includes(state.search.toLowerCase())) return false;
      return true;
    });

    const syncEntries = Object.entries(st.device_sync || {});
    const syncHtml = syncEntries.length
      ? syncEntries.map(([did, s]) => `<span class="badge">${did.slice(0, 8)} · ${s.status} (rev #${s.acked_revision || 0}/${s.target_revision || 0})</span>`).join(" ")
      : `<span class="muted" style="font-size:12px;">No published sync yet</span>`;

    const gridCols = state.orient === "portrait" ? 2 : (prof.layout_mode === "touch_bar" ? Math.max(1, slots.length) : 3);

    mount.innerHTML = `
      <div style="display:flex;justify-content:space-between;align-items:center;flex-wrap:wrap;gap:8px;margin-bottom:12px;">
        <div>
          <h3 style="margin:0;font-size:16px;">Visual Deck Studio</h3>
          <div style="display:flex;gap:8px;align-items:center;flex-wrap:wrap;margin-top:4px;">
            <span class="badge">Draft rev #${st.draft_revision}</span>
            <span class="badge">Published rev #${st.published_revision}</span>
            ${state.draftDirty ? `<span class="badge" style="color:var(--scene-break,#EFB066)">Unsaved changes</span>` : ""}
            ${syncHtml}
          </div>
        </div>
        <div style="display:flex;gap:6px;flex-wrap:wrap;">
          <button type="button" class="btn sm" id="p5Undo" ${state.undo.length ? "" : "disabled"}>Undo</button>
          <button type="button" class="btn sm" id="p5Redo" ${state.redo.length ? "" : "disabled"}>Redo</button>
          <button type="button" class="btn sm" id="p5Orient">${state.orient === "landscape" ? "Landscape" : "Portrait"}</button>
          <button type="button" class="btn sm" id="p5Export">Export JSON</button>
          <button type="button" class="btn sm" id="p5Rollback" ${st.can_rollback ? "" : "disabled"}>Rollback</button>
          <button type="button" class="btn sm" id="p5SaveDraft">Save Draft</button>
          <button type="button" class="btn sm primary" id="p5Publish">Publish</button>
        </div>
      </div>

      <div style="display:flex;gap:8px;align-items:center;flex-wrap:wrap;margin-bottom:12px;">
        <label style="font-size:12px;">Profile:
          <select id="p5ProfSel" style="margin-left:4px;">
            ${profileIds.map((pid) => `<option value="${pid}" ${pid === state.selectedProfileId ? "selected" : ""}>${profiles[pid].name} (${pid})</option>`).join("")}
          </select>
        </label>
        <label style="font-size:12px;">Mode:
          <select id="p5ModeSel" style="margin-left:4px;">
            ${["touch_bar", "stream_deck", "expanded"].map((m) => `<option value="${m}" ${prof.layout_mode === m ? "selected" : ""}>${m}</option>`).join("")}
          </select>
        </label>
        <button type="button" class="btn sm" id="p5DupProf">Duplicate</button>
        <button type="button" class="btn sm" id="p5ResetProf">Reset Defaults</button>
      </div>

      <div style="display:grid;grid-template-columns:repeat(auto-fit,minmax(240px,1fr));gap:12px;">
        <!-- Pane 1: Semantic Action Library -->
        <div class="card" style="padding:12px;margin:0;display:flex;flex-direction:column;gap:8px;">
          <div style="font-size:11px;font-weight:700;text-transform:uppercase;letter-spacing:1px;" class="muted">1. Semantic Action Library</div>
          <input id="p5ActSearch" type="search" placeholder="Search actions…" value="${state.search}" style="width:100%;" />
          <div style="display:flex;gap:4px;flex-wrap:wrap;">
            ${cats.map((c) => `<button type="button" class="btn sm ${state.category === c ? "primary" : ""}" data-p5-cat="${c}">${c}</button>`).join("")}
          </div>
          <div style="display:flex;flex-direction:column;gap:6px;max-height:260px;overflow:auto;">
            ${filteredActions.map((a) => `
              <button type="button" class="btn sm" draggable="true" data-p5-assign="${a.action_id}" style="display:flex;justify-content:space-between;align-items:center;text-align:left;opacity:${a.available ? 1 : 0.55};">
                <span>${a.name}</span>
                <span class="muted" style="font-size:10px;">${a.available ? a.category : a.maturity}</span>
              </button>
            `).join("")}
          </div>
        </div>

        <!-- Pane 2: Device Layout Canvas -->
        <div class="card" style="padding:12px;margin:0;display:flex;flex-direction:column;gap:10px;">
          <div style="display:flex;justify-content:space-between;align-items:center;">
            <span style="font-size:11px;font-weight:700;text-transform:uppercase;letter-spacing:1px;" class="muted">2. Layout Canvas (${state.orient})</span>
            <button type="button" class="btn sm" id="p5AddSlot">+ Slot</button>
          </div>
          <div style="background:#050507;border:1px solid var(--border-subtle,#31343a);border-radius:16px;padding:12px;max-width:${state.orient === "portrait" ? "260px" : "100%"};margin:0 auto;width:100%;">
            <div style="display:flex;justify-content:space-between;font-size:11px;color:#92939a;margin-bottom:8px;">
              <span>${prof.name}</span><span>${prof.layout_mode}</span>
            </div>
            <div style="display:grid;grid-template-columns:repeat(${gridCols},1fr);gap:8px;">
              ${slots.map((sl, idx) => `
                <button type="button" data-p5-slot="${idx}" draggable="true" style="min-height:54px;border-radius:10px;padding:8px;text-align:left;cursor:pointer;background:${idx === state.selectedSlotIdx ? "#1b2434" : "#15171c"};border:1px solid ${idx === state.selectedSlotIdx ? "#66B9F1" : "#31343a"};color:#f2f2f4;">
                  <div style="font-size:12px;font-weight:600;">${sl.label || (sl.action_id ? sl.action_id : "Empty Slot")}</div>
                  <div style="font-size:10px;color:#92939a;">${sl.action_id || "Tap action to assign"}</div>
                </button>
              `).join("")}
            </div>
            <div style="margin-top:10px;padding-top:8px;border-top:1px solid #262932;display:flex;gap:6px;flex-wrap:wrap;">
              <span style="font-size:10px;color:#92939a;">Pinned:</span>
              ${(prof.pinned || []).map((p) => `<span class="badge">${p.label || p.action_id}</span>`).join("")}
            </div>
          </div>
          <div style="display:flex;gap:6px;flex-wrap:wrap;">
            <button type="button" class="btn sm" id="p5MoveLeft">← Move Left</button>
            <button type="button" class="btn sm" id="p5MoveRight">Move Right →</button>
            <button type="button" class="btn sm" id="p5ClearSlot">Clear Slot</button>
          </div>
        </div>

        <!-- Pane 3: Selected Action Properties -->
        <div class="card" style="padding:12px;margin:0;display:flex;flex-direction:column;gap:8px;">
          <div style="font-size:11px;font-weight:700;text-transform:uppercase;letter-spacing:1px;" class="muted">3. Properties Inspector</div>
          ${selSlot ? `
            <label style="font-size:12px;">Label
              <input id="p5SlotLabel" type="text" value="${selSlot.label || ""}" style="width:100%;margin-top:4px;" />
            </label>
            <div style="font-size:12px;" class="muted">Action ID: <code>${selSlot.action_id || "none"}</code></div>
            <div style="font-size:11px;" class="muted">Presentation edits never alter server-enforced authorization scopes.</div>
          ` : `<p class="muted" style="font-size:12px;">Select a slot to inspect its properties.</p>`}
          <hr style="border:none;border-top:1px solid var(--border-subtle,#31343a);margin:6px 0;" />
          <div style="font-size:11px;font-weight:700;text-transform:uppercase;letter-spacing:1px;" class="muted">Bundle IDs</div>
          <input id="p5Bundles" type="text" value="${(prof.bundle_ids || []).join(", ")}" placeholder="com.google.android.studio" style="width:100%;" />
        </div>
      </div>
    `;

    // Wire interactions
    const byId = (id) => mount.querySelector("#" + id);
    byId("p5Undo").onclick = doUndo;
    byId("p5Redo").onclick = doRedo;
    byId("p5Orient").onclick = () => { state.orient = state.orient === "landscape" ? "portrait" : "landscape"; renderDeckStudio(); };
    byId("p5ProfSel").onchange = (e) => { state.selectedProfileId = e.target.value; state.selectedSlotIdx = 0; renderDeckStudio(); };
    byId("p5ModeSel").onchange = (e) => { pushUndo(); prof.layout_mode = e.target.value; renderDeckStudio(); };
    byId("p5ActSearch").oninput = (e) => { state.search = e.target.value; renderDeckStudio(); };
    mount.querySelectorAll("[data-p5-cat]").forEach((b) => { b.onclick = () => { state.category = b.getAttribute("data-p5-cat"); renderDeckStudio(); }; });
    mount.querySelectorAll("[data-p5-slot]").forEach((b) => {
      const idx = Number(b.getAttribute("data-p5-slot"));
      b.onclick = () => { state.selectedSlotIdx = idx; renderDeckStudio(); };
      b.ondragover = (e) => e.preventDefault();
      b.ondrop = (e) => {
        e.preventDefault();
        const aid = e.dataTransfer.getData("text/loy-action");
        if (aid) {
          const item = catalog.find((a) => a.action_id === aid);
          pushUndo();
          slots[idx] = { slot_id: slots[idx].slot_id || `s${idx + 1}`, action_id: aid, label: item ? item.name : aid, icon: item ? item.icon : "zap", span: 1 };
          state.selectedSlotIdx = idx;
          renderDeckStudio();
        }
      };
    });
    mount.querySelectorAll("[data-p5-assign]").forEach((b) => {
      const aid = b.getAttribute("data-p5-assign");
      b.ondragstart = (e) => e.dataTransfer.setData("text/loy-action", aid);
      b.onclick = () => {
        if (!slots.length) slots.push({ slot_id: "s1", action_id: null, label: "", icon: "", span: 1 });
        const item = catalog.find((a) => a.action_id === aid);
        pushUndo();
        slots[state.selectedSlotIdx] = { slot_id: slots[state.selectedSlotIdx].slot_id || `s${state.selectedSlotIdx + 1}`, action_id: aid, label: item ? item.name : aid, icon: item ? item.icon : "zap", span: 1 };
        renderDeckStudio();
      };
    });
    byId("p5AddSlot").onclick = () => { pushUndo(); slots.push({ slot_id: `s${slots.length + 1}`, action_id: null, label: "", icon: "", span: 1 }); state.selectedSlotIdx = slots.length - 1; renderDeckStudio(); };
    byId("p5MoveLeft").onclick = () => {
      const i = state.selectedSlotIdx;
      if (i > 0) { pushUndo(); [slots[i - 1], slots[i]] = [slots[i], slots[i - 1]]; state.selectedSlotIdx = i - 1; renderDeckStudio(); }
    };
    byId("p5MoveRight").onclick = () => {
      const i = state.selectedSlotIdx;
      if (i < slots.length - 1) { pushUndo(); [slots[i + 1], slots[i]] = [slots[i], slots[i + 1]]; state.selectedSlotIdx = i + 1; renderDeckStudio(); }
    };
    byId("p5ClearSlot").onclick = () => {
      if (slots[state.selectedSlotIdx]) { pushUndo(); slots[state.selectedSlotIdx].action_id = null; slots[state.selectedSlotIdx].label = ""; renderDeckStudio(); }
    };
    if (byId("p5SlotLabel")) {
      byId("p5SlotLabel").onchange = (e) => { pushUndo(); selSlot.label = e.target.value; renderDeckStudio(); };
    }
    if (byId("p5Bundles")) {
      byId("p5Bundles").onchange = (e) => { pushUndo(); prof.bundle_ids = e.target.value.split(",").map((s) => s.trim()).filter(Boolean); renderDeckStudio(); };
    }
    byId("p5DupProf").onclick = async () => {
      const nid = `${prof.profile_id}_copy_${Date.now() % 1000}`;
      try {
        await api("/api/desk/admin/deck-studio/duplicate", "POST", { source_id: prof.profile_id, new_id: nid, new_name: `${prof.name} Copy` });
        state.selectedProfileId = nid;
        state.draftDirty = false;
        toast("Profile duplicated");
        await loadAll();
      } catch (err) { toast(err.message, true); }
    };
    byId("p5ResetProf").onclick = async () => {
      try {
        await api("/api/desk/admin/deck-studio/reset", "POST", {});
        state.draftDirty = false;
        toast("Draft reset to defaults");
        await loadAll();
      } catch (err) { toast(err.message, true); }
    };
    byId("p5SaveDraft").onclick = async () => {
      try {
        await api("/api/desk/admin/deck-studio/draft", "POST", { profiles: st.draft_profiles, base_revision: st.draft_revision });
        state.draftDirty = false;
        toast("Draft saved");
        await loadAll();
      } catch (err) { toast(err.message, true); }
    };
    byId("p5Publish").onclick = async () => {
      try {
        if (state.draftDirty) {
          await api("/api/desk/admin/deck-studio/draft", "POST", { profiles: st.draft_profiles, base_revision: st.draft_revision });
          state.draftDirty = false;
        }
        const res = await api("/api/desk/admin/deck-studio/publish", "POST", {});
        toast(`Published rev #${res.published_revision} — waiting for device ack`);
        await loadAll();
      } catch (err) { toast(err.message, true); }
    };
    byId("p5Rollback").onclick = async () => {
      try {
        const res = await api("/api/desk/admin/deck-studio/rollback", "POST", {});
        state.draftDirty = false;
        toast(`Rolled back to rev #${res.published_revision}`);
        await loadAll();
      } catch (err) { toast(err.message, true); }
    };
    byId("p5Export").onclick = async () => {
      try {
        const exp = await api("/api/desk/admin/deck-studio/export");
        const blob = new Blob([JSON.stringify(exp, null, 2)], { type: "application/json" });
        const a = document.createElement("a");
        a.href = URL.createObjectURL(blob);
        a.download = "loy-deck-studio-export.json";
        a.click();
        toast("Exported secret-free Deck Studio config");
      } catch (err) { toast(err.message, true); }
    };
  }

  // --- 3. Integration Center (inside Settings) ---------------------------------------------
  function renderIntegrationCenter() {
    const mount = ensureMount("#wsDevice", "p5IntegrationCenter", "Integration Center");
    if (!mount) return;
    mount.innerHTML = `
      <div style="margin-bottom:10px;">
        <h3 style="margin:0;font-size:15px;">Integration Center</h3>
        <p class="muted" style="margin:3px 0 0;font-size:12px;">Truthful live status for real LOY adapters. Planned or unavailable adapters are never reported as connected.</p>
      </div>
      <div style="display:grid;grid-template-columns:repeat(auto-fit,minmax(240px,1fr));gap:8px;">
        ${state.integrations.map((it) => `
          <div class="card" style="padding:10px;margin:0;display:flex;justify-content:space-between;align-items:center;gap:8px;">
            <div>
              <div style="font-size:13px;font-weight:600;">${it.name}</div>
              <div class="muted" style="font-size:11px;">${it.detail}</div>
            </div>
            <span class="badge">${it.status}</span>
          </div>
        `).join("")}
      </div>
    `;
  }

  // --- 4. Automation Studio Safe Simulator (inside Automations) ----------------------------
  function renderAutomationSim() {
    const mount = ensureMount("#liveRoutines", "p5AutoSim", "Automation Studio Simulator");
    if (!mount) return;
    mount.innerHTML = `
      <div style="display:flex;justify-content:space-between;align-items:center;flex-wrap:wrap;gap:8px;margin-bottom:10px;">
        <div>
          <h3 style="margin:0;font-size:15px;">Automation Studio — Safe Rule Simulator</h3>
          <p class="muted" style="margin:2px 0 0;font-size:12px;">Test trigger priority and conditions with simulated inputs without changing live desk state.</p>
        </div>
      </div>
      <div style="display:flex;gap:8px;flex-wrap:wrap;align-items:center;">
        <label style="font-size:12px;">App <input id="p5SimApp" type="text" value="Android Studio" style="width:140px;" /></label>
        <label style="font-size:12px;">Hour <input id="p5SimHour" type="number" min="0" max="23" value="14" style="width:64px;" /></label>
        <label style="font-size:12px;"><input id="p5SimMtg" type="checkbox" /> In Meeting</label>
        <button type="button" class="btn sm primary" id="p5SimRun">Simulate</button>
      </div>
      ${state.simResult ? `<div class="card" style="margin-top:10px;padding:10px;font-size:12px;"><strong>Matched:</strong> ${state.simResult.matched_rule || "None"} → Scene <code>${state.simResult.scene || "unchanged"}</code> · ${state.simResult.reason}</div>` : ""}
    `;
    const btn = mount.querySelector("#p5SimRun");
    if (btn) {
      btn.onclick = async () => {
        try {
          state.simResult = await api("/api/desk/admin/automations/simulate", "POST", {
            app: mount.querySelector("#p5SimApp").value,
            hour: Number(mount.querySelector("#p5SimHour").value),
            meeting: mount.querySelector("#p5SimMtg").checked,
          });
          renderAutomationSim();
        } catch (err) { toast(err.message, true); }
      };
    }
  }

  function renderAll() {
    renderHomeOverview();
    renderDeckStudio();
    renderIntegrationCenter();
    renderAutomationSim();
  }

  document.addEventListener("keydown", (e) => {
    if (["INPUT", "TEXTAREA", "SELECT"].includes(document.activeElement?.tagName)) return;
    if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === "z" && state.studio && state.studio.enabled) {
      if (e.shiftKey) doRedo(); else doUndo();
    }
  });

  if (window.LOYDesk && typeof window.LOYDesk.subscribe === "function") {
    window.LOYDesk.subscribe(() => renderHomeOverview());
  }
  window.LOYDeckStudio = { reload: loadAll, state: () => state };
  document.addEventListener("DOMContentLoaded", () => {
    loadAll();
    setInterval(loadAll, 8000);
  });
})();
