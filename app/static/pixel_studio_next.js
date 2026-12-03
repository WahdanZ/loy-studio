/* P7 Premium 64x64 Pixel Display Studio — extends desktop topbar without extra sidebar nav.
 * Provides crisp nearest-neighbor 64x64 preview, configurable pixel grid, zoom, brightness preview,
 * semantic color controls, simulation (clearly separated from live hardware), BLE push, and import/export. */
(function () {
  "use strict";

  let pixelState = null;
  let modalEl = null;
  let selectedMode = "clock.minimal";
  let selectedCategory = "clock";
  let showGrid = true;
  let zoomScale = 4; // 4x (256px) | 6x (384px)
  let previewBrightness = 100;
  let isSimulating = false;
  let statusMsg = "";

  const CATS = [
    ["clock", "Clocks"],
    ["developer", "Developer"],
    ["ai_agent", "AI Agent"],
    ["notification", "Notifications"],
    ["focus_meeting", "Focus & Meeting"],
    ["media_weather", "Media & Weather"],
    ["ambient", "Ambient"],
  ];

  const SWATCHES = ["#66B9F1", "#57D7A1", "#FA574F", "#EFB066", "#AB96E5", "#A52B20"];

  async function api(path, opts) {
    const o = Object.assign({ headers: { "Content-Type": "application/json" } }, opts || {});
    const res = await fetch(path, o);
    const txt = await res.text();
    let json = null;
    try { json = JSON.parse(txt); } catch (_) {}
    if (!res.ok) throw new Error((json && json.error) || `HTTP ${res.status}`);
    return json;
  }

  function esc(s) {
    return String(s == null ? "" : s)
      .replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;").replace(/"/g, "&quot;");
  }

  function mountTopbarButton() {
    const anchor = document.getElementById("btnOpenAssistant") || document.getElementById("btnOpenPalette");
    if (!anchor || document.getElementById("btnOpenPixelStudio")) return;
    const btn = document.createElement("button");
    btn.id = "btnOpenPixelStudio";
    btn.type = "button";
    btn.className = "btn sm ghost desk-only";
    btn.title = "64×64 Pixel Display Studio (P7)";
    btn.innerHTML = `<span>▦ 64×64 Studio</span>`;
    btn.addEventListener("click", openModal);
    anchor.parentNode.insertBefore(btn, anchor.nextSibling);
  }

  async function loadState() {
    try {
      pixelState = await api("/api/desk/admin/pixel/state");
      if (pixelState && pixelState.enabled) mountTopbarButton();
    } catch (_) {}
  }

  function closeModal() {
    if (modalEl) { modalEl.remove(); modalEl = null; }
  }

  async function openModal() {
    await loadState();
    if (!pixelState || !pixelState.enabled) return;
    const cfg = pixelState.orchestrator?.config || {};
    selectedMode = cfg.manual_mode_id || cfg.base_clock_mode || "clock.minimal";
    previewBrightness = cfg.brightness_pct || 80;
    if (!modalEl) {
      modalEl = document.createElement("div");
      modalEl.className = "ui-palette-back";
      modalEl.addEventListener("click", (e) => { if (e.target === modalEl) closeModal(); });
      document.body.appendChild(modalEl);
    }
    renderModal();
  }

  function previewUrl(modeId) {
    const cfg = pixelState?.orchestrator?.config || {};
    const q = new URLSearchParams({
      appearance: cfg.appearance || "dark",
      accent: cfg.accent_hex || "#66B9F1",
      brightness: String(previewBrightness),
      speed: String(cfg.animation_speed || 1.0),
      t: String(Date.now()),
    });
    return `/api/desk/admin/pixel/preview/${encodeURIComponent(modeId)}?${q.toString()}`;
  }

  function renderModal() {
    if (!modalEl || !pixelState) return;
    const cfg = pixelState.orchestrator?.config || {};
    const tel = pixelState.orchestrator?.telemetry || {};
    const hw = pixelState.hardware || {};
    const cat = (pixelState.catalog || []).filter((m) => m.category === selectedCategory);
    const activeSpec = (pixelState.catalog || []).find((m) => m.mode_id === selectedMode);
    const hwModes = pixelState.orchestrator?.hardware_modes || [];
    const onPanel = hwModes.includes(selectedMode);
    const ticks = (pixelState.orchestrator?.rtc_modes || []).includes(selectedMode);
    const role = activeSpec?.role || (onPanel ? "manual" : "preview");
    const roleLabel = role === "automatic" ? `Automatic · ${activeSpec?.trigger || "event"}`
      : role === "preview" ? "Preview only"
      : `Manual${activeSpec?.trigger ? ` · ${activeSpec.trigger}` : " · push from here"}`;
    const pxSize = 64 * zoomScale;

    modalEl.innerHTML = `
      <div class="ui-palette" role="dialog" aria-modal="true" aria-label="64x64 Pixel Display Studio" style="max-width:780px;padding:16px;">
        <div class="inline" style="justify-content:space-between;align-items:center;margin-bottom:10px;">
          <div>
            <strong style="font-size:15px;">▦ 64×64 Pixel Display Studio (P7)</strong>
            <div style="font-size:11px;opacity:.75;">
              BLE Hardware: <strong style="color:${hw.connected ? "#57D7A1" : "#EFB066"};">${hw.connected ? esc(hw.device_name || "Connected") : "Disconnected (Local Preview Only)"}</strong>
              · Uploads: ${tel.total_uploads || 0} · Last: ${tel.last_upload_ms || 0}ms (${tel.last_payload_bytes || 0} B)
            </div>
          </div>
          <button id="p7Close" type="button" class="btn sm ghost">✕</button>
        </div>

        <div style="display:grid;grid-template-columns:280px 1fr;gap:14px;align-items:start;">
          <div style="display:flex;flex-direction:column;align-items:center;gap:8px;padding:12px;border:1px solid rgba(255,255,255,.1);border-radius:12px;background:#050608;">
            <div style="font-size:11px;opacity:.75;">
              ${isSimulating ? '<span class="badge" style="background:#7c2d12;color:#fed7aa;">SIMULATED EVENT PREVIEW</span>' : '<span class="badge">LIVE 64×64 NATIVE PREVIEW</span>'}
            </div>
            <div style="position:relative;width:${Math.min(256, pxSize)}px;height:${Math.min(256, pxSize)}px;background:#000;border:1px solid rgba(255,255,255,.18);overflow:hidden;">
              <img id="p7PreviewImg" src="${previewUrl(selectedMode)}" width="${Math.min(256, pxSize)}" height="${Math.min(256, pxSize)}" style="image-rendering:pixelated;display:block;" alt="64x64 pixel preview" />
              ${showGrid ? `<div style="position:absolute;inset:0;pointer-events:none;background-image:linear-gradient(to right, rgba(255,255,255,.07) 1px, transparent 1px),linear-gradient(to bottom, rgba(255,255,255,.07) 1px, transparent 1px);background-size:${Math.min(256, pxSize)/64}px ${Math.min(256, pxSize)/64}px;"></div>` : ""}
            </div>
            <div style="font-size:12px;text-align:center;">
              <strong>${esc(activeSpec?.label || selectedMode)}</strong>
              <div style="font-size:11px;opacity:.7;">${esc(activeSpec?.description || "")}</div>
              <div style="font-size:11px;opacity:.7;">${ticks ? "Keeps time on the panel's own clock" : (onPanel ? "" : "Preview only on the panel")}</div>
              <div style="font-size:11px;opacity:.85;"><span class="badge">${esc(roleLabel)}</span></div>
            </div>
            <div class="inline" style="gap:6px;flex-wrap:wrap;justify-content:center;">
              <button id="p7ToggleGrid" type="button" class="btn sm ghost">${showGrid ? "Grid: ON" : "Grid: OFF"}</button>
              <button id="p7Push" type="button" class="btn sm primary" ${hw.connected && onPanel ? "" : "disabled"} title="${onPanel ? "" : "Preview only: this mode would freeze its time on the panel"}">Push to 64×64 LED</button>
            </div>
            <div style="width:100%;font-size:11px;">
              <label>Brightness Preview: <strong>${previewBrightness}%</strong></label>
              <input id="p7Bright" type="range" min="15" max="100" step="5" value="${previewBrightness}" style="width:100%;" />
            </div>
            ${statusMsg ? `<div style="font-size:11px;color:#a7f3d0;text-align:center;">${esc(statusMsg)}</div>` : ""}
          </div>

          <div style="display:flex;flex-direction:column;gap:10px;">
            <div class="inline" style="gap:4px;flex-wrap:wrap;">
              ${CATS.map(([cid, lbl]) => `<button type="button" class="btn sm ${selectedCategory === cid ? "primary" : "ghost"} p7-cat" data-cat="${cid}">${lbl}</button>`).join("")}
            </div>

            <div style="display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:6px;max-height:190px;overflow-y:auto;">
              ${cat.map((m) => `
                <button type="button" class="btn sm ${selectedMode === m.mode_id ? "primary" : "ghost"} p7-mode" data-mid="${esc(m.mode_id)}" style="justify-content:flex-start;text-align:left;">
                  ${esc(m.label)}${m.role === "automatic" ? " (auto)" : (m.role === "preview" ? " (preview)" : "")}
                </button>
              `).join("")}
            </div>

            <div style="border-top:1px solid rgba(255,255,255,.08);padding-top:8px;font-size:11px;display:flex;flex-direction:column;gap:6px;">
              <div class="inline" style="gap:6px;align-items:center;flex-wrap:wrap;">
                <span>Appearance:</span>
                ${["dark", "day", "red_night"].map((ap) => `<button type="button" class="btn sm ${cfg.appearance === ap ? "primary" : "ghost"} p7-app" data-app="${ap}">${ap}</button>`).join("")}
                <span style="margin-left:6px;">Accent:</span>
                ${SWATCHES.map((hx) => `<button type="button" class="p7-swatch" data-hex="${hx}" style="width:16px;height:16px;border-radius:4px;border:${cfg.accent_hex === hx ? "2px solid #fff" : "1px solid rgba(255,255,255,.3)"};background:${hx};cursor:pointer;"></button>`).join("")}
              </div>
              <div class="inline" style="gap:6px;flex-wrap:wrap;">
                <span>Simulate Event (Preview Only):</span>
                <button type="button" class="btn sm ghost p7-sim" data-mid="dev.passed">Tests Passed</button>
                <button type="button" class="btn sm ghost p7-sim" data-mid="dev.failed">Tests Failed</button>
                <button type="button" class="btn sm ghost p7-sim" data-mid="agent.review_required">AI Review</button>
                <button type="button" class="btn sm ghost p7-sim" data-mid="notif.priority">Priority Alert</button>
                <button type="button" class="btn sm ghost p7-sim" data-mid="mode.recording">Recording</button>
              </div>
              <div class="inline" style="gap:6px;flex-wrap:wrap;">
                <button id="p7SetBase" type="button" class="btn sm ghost" ${onPanel && selectedMode.startsWith("clock.") ? "" : "disabled"}>Set as Base Clock</button>
                <button id="p7Restore" type="button" class="btn sm ghost">Restore Defaults</button>
                <button id="p7Export" type="button" class="btn sm ghost">Export Config JSON</button>
              </div>
            </div>
          </div>
        </div>
      </div>
    `;

    const q = (s) => modalEl.querySelector(s);
    q("#p7Close")?.addEventListener("click", closeModal);
    q("#p7ToggleGrid")?.addEventListener("click", () => { showGrid = !showGrid; renderModal(); });
    q("#p7Bright")?.addEventListener("change", (e) => { previewBrightness = Number(e.target.value); renderModal(); });
    modalEl.querySelectorAll(".p7-cat").forEach((b) => b.addEventListener("click", () => {
      selectedCategory = b.getAttribute("data-cat");
      renderModal();
    }));
    modalEl.querySelectorAll(".p7-mode").forEach((b) => b.addEventListener("click", () => {
      selectedMode = b.getAttribute("data-mid");
      isSimulating = false;
      statusMsg = "";
      renderModal();
    }));
    modalEl.querySelectorAll(".p7-sim").forEach((b) => b.addEventListener("click", () => {
      selectedMode = b.getAttribute("data-mid");
      isSimulating = true;
      statusMsg = "Simulated locally — live hardware & developer tasks untouched.";
      renderModal();
    }));
    modalEl.querySelectorAll(".p7-app").forEach((b) => b.addEventListener("click", async () => {
      await api("/api/desk/admin/pixel/config", { method: "POST", body: JSON.stringify({ appearance: b.getAttribute("data-app") }) });
      await openModal();
    }));
    modalEl.querySelectorAll(".p7-swatch").forEach((b) => b.addEventListener("click", async () => {
      await api("/api/desk/admin/pixel/config", { method: "POST", body: JSON.stringify({ accent_hex: b.getAttribute("data-hex") }) });
      await openModal();
    }));
    q("#p7SetBase")?.addEventListener("click", async () => {
      await api("/api/desk/admin/pixel/config", { method: "POST", body: JSON.stringify({ base_clock_mode: selectedMode, manual_mode_id: null }) });
      statusMsg = `Base mode set to ${selectedMode}`;
      await openModal();
    });
    q("#p7Restore")?.addEventListener("click", async () => {
      await api("/api/desk/admin/pixel/config", { method: "POST", body: JSON.stringify({ restore_defaults: true }) });
      statusMsg = "Restored P7 defaults.";
      await openModal();
    });
    q("#p7Export")?.addEventListener("click", () => {
      const blob = new Blob([JSON.stringify(pixelState.orchestrator?.config || {}, null, 2)], { type: "application/json" });
      const a = document.createElement("a");
      a.href = URL.createObjectURL(blob);
      a.download = "loy-pixel-display-config.json";
      a.click();
    });
    q("#p7Push")?.addEventListener("click", async () => {
      statusMsg = "Uploading to 64×64 LED…";
      renderModal();
      try {
        const r = await api("/api/desk/admin/pixel/push", { method: "POST", body: JSON.stringify({ mode_id: selectedMode, force: true }) });
        statusMsg = r.uploaded ? `On the panel${r.rtc ? " · ticking on its own clock" : ""}` : (r.skipped ? "Already on the panel" : `Error: ${r.error}`);
      } catch (err) {
        statusMsg = `Upload failed: ${err.message}`;
      }
      await openModal();
    });
  }

  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", loadState);
  } else {
    loadState();
  }
})();
