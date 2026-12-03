/* P6C Contextual Desk Assistant — extends desktop topbar / command palette without extra sidebar nav. */
(function () {
  "use strict";

  let assistantState = null;
  let modalEl = null;
  let pendingIntent = null;
  let lastResult = null;
  let utterance = "";
  let resolving = false;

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
      .replace(/&/g, "&amp;")
      .replace(/</g, "&lt;")
      .replace(/>/g, "&gt;")
      .replace(/"/g, "&quot;");
  }

  function mountTopbarButton() {
    const palBtn = document.getElementById("btnOpenPalette");
    if (!palBtn || document.getElementById("btnOpenAssistant")) return;
    const btn = document.createElement("button");
    btn.id = "btnOpenAssistant";
    btn.type = "button";
    btn.className = "btn sm ghost desk-only";
    btn.title = "LOY Contextual Assistant (⌘J)";
    btn.innerHTML = `<span>✦ Assistant</span> <span class="kbd">⌘J</span>`;
    btn.addEventListener("click", openModal);
    palBtn.parentNode.insertBefore(btn, palBtn.nextSibling);
  }

  async function loadState() {
    try {
      assistantState = await api("/api/desk/admin/assistant/state");
      if (assistantState && assistantState.enabled) mountTopbarButton();
    } catch (_) {}
  }

  function closeModal() {
    if (modalEl) { modalEl.remove(); modalEl = null; }
  }

  async function openModal() {
    await loadState();
    if (!assistantState || !assistantState.enabled) return;
    if (!modalEl) {
      modalEl = document.createElement("div");
      modalEl.className = "ui-palette-back";
      modalEl.addEventListener("click", (e) => { if (e.target === modalEl) closeModal(); });
      document.body.appendChild(modalEl);
    }
    renderModal();
  }

  function renderModal() {
    if (!modalEl || !assistantState) return;
    const sugs = assistantState.suggestions || [];
    const llm = assistantState.llm || {};
    const cat = assistantState.catalog || [];

    modalEl.innerHTML = `
      <div class="ui-palette" role="dialog" aria-modal="true" aria-label="LOY Contextual Assistant" style="max-width:640px;padding:16px;">
        <div class="inline" style="justify-content:space-between;align-items:center;margin-bottom:10px;">
          <div>
            <strong style="font-size:15px;">✦ LOY Contextual Assistant (Local)</strong>
            <div style="font-size:11px;opacity:.7;">
              Rev #${assistantState.context_revision} · Deterministic + ${llm.available ? `Ollama (${(llm.models || []).length} local models)` : "Deterministic only (Ollama offline)"}
            </div>
          </div>
          <button id="p6cClose" type="button" class="btn sm ghost">✕</button>
        </div>

        <div class="inline" style="gap:8px;margin-bottom:10px;">
          <input id="p6cInput" type="text" value="${esc(utterance)}" placeholder="Try: Run my Flutter tests · Start focus · Next meeting · Show desk status…" style="flex:1;" />
          <button id="p6cResolve" type="button" class="btn sm primary" ${resolving ? "disabled" : ""}>${resolving ? "Resolving…" : "Resolve"}</button>
        </div>

        ${pendingIntent ? `
          <div style="border:1px solid rgba(99,102,241,.4);border-radius:10px;padding:10px;margin-bottom:10px;background:rgba(15,23,42,.5);font-size:12px;">
            <div class="inline" style="justify-content:space-between;margin-bottom:4px;">
              <strong>${esc(pendingIntent.label)}</strong>
              <span class="badge">${esc(pendingIntent.resolution_path)} · ${pendingIntent.latency_ms}ms · ${esc(pendingIntent.risk_level)}</span>
            </div>
            <div style="opacity:.8;margin-bottom:6px;">${esc(pendingIntent.explanation || pendingIntent.clarification || "")}</div>
            ${pendingIntent.supported ? `
              <div style="opacity:.7;margin-bottom:8px;">
                Action: <code>${esc(pendingIntent.intent_id)}</code> · Scopes: <code>${esc((pendingIntent.required_scopes || []).join(", ") || "none")}</code> · Rev #${pendingIntent.context_revision}
              </div>
              <div class="inline" style="gap:8px;">
                <button id="p6cConfirmExec" type="button" class="btn sm primary">${pendingIntent.requires_confirmation ? "Confirm & Execute" : "Execute Now"}</button>
                <button id="p6cCancelIntent" type="button" class="btn sm ghost">Cancel</button>
              </div>
            ` : `
              <div style="color:#fca5a5;">${esc(pendingIntent.clarification || "Command not supported or blocked.")}</div>
            `}
          </div>
        ` : ""}

        ${lastResult ? `
          <div style="border:1px solid rgba(255,255,255,.1);border-radius:10px;padding:10px;margin-bottom:10px;font-size:12px;">
            <span class="badge" style="${lastResult.ok ? "background:#065f46;color:#a7f3d0;" : "background:#7f1d1d;color:#fecaca;"}">
              ${lastResult.ok ? "SUCCEEDED" : esc(lastResult.status || "REJECTED")}
            </span>
            <span style="margin-left:6px;opacity:.7;">${lastResult.execution_ms || 0}ms${lastResult.duplicate ? " · deduplicated" : ""}</span>
            <div style="margin-top:6px;">${esc(lastResult.summary || lastResult.error || "")}</div>
          </div>
        ` : ""}

        ${sugs.length ? `
          <div style="margin-bottom:10px;font-size:12px;">
            <strong>Contextual Suggestions</strong>
            ${sugs.map((s) => `
              <div class="inline" style="justify-content:space-between;gap:6px;padding:6px 8px;border:1px solid rgba(255,255,255,.08);border-radius:8px;margin-top:4px;">
                <div>
                  <div><strong>${esc(s.title)}</strong></div>
                  <div style="opacity:.7;font-size:11px;">${esc(s.reason)}</div>
                </div>
                <div class="inline" style="gap:4px;">
                  <button type="button" class="btn sm primary p6c-sug-run" data-iid="${esc(s.intent_id)}">Preview</button>
                  <button type="button" class="btn sm ghost p6c-sug-snooze" data-sid="${esc(s.suggestion_id)}">Snooze</button>
                  <button type="button" class="btn sm ghost p6c-sug-dismiss" data-sid="${esc(s.suggestion_id)}">Dismiss</button>
                </div>
              </div>
            `).join("")}
          </div>
        ` : ""}

        <div style="font-size:11px;opacity:.72;max-height:130px;overflow-y:auto;border-top:1px solid rgba(255,255,255,.08);padding-top:8px;">
          <strong>Supported Actions (${cat.length}):</strong>
          ${cat.map((c) => `<span style="display:inline-block;margin:2px 4px 2px 0;padding:2px 6px;border:1px solid rgba(255,255,255,.12);border-radius:6px;">${esc(c.label)}</span>`).join("")}
        </div>
      </div>
    `;

    const q = (id) => modalEl.querySelector(id);
    q("#p6cClose")?.addEventListener("click", closeModal);
    q("#p6cInput")?.addEventListener("input", (e) => { utterance = e.target.value; });
    q("#p6cInput")?.addEventListener("keydown", (e) => { if (e.key === "Enter") doResolve(); });
    q("#p6cResolve")?.addEventListener("click", doResolve);
    q("#p6cCancelIntent")?.addEventListener("click", () => { pendingIntent = null; renderModal(); });
    q("#p6cConfirmExec")?.addEventListener("click", doExecute);
    modalEl.querySelectorAll(".p6c-sug-dismiss").forEach((b) => b.addEventListener("click", async () => {
      await api("/api/desk/admin/assistant/suggestions", { method: "POST", body: JSON.stringify({ op: "dismiss", suggestion_id: b.getAttribute("data-sid") }) });
      await openModal();
    }));
    modalEl.querySelectorAll(".p6c-sug-snooze").forEach((b) => b.addEventListener("click", async () => {
      await api("/api/desk/admin/assistant/suggestions", { method: "POST", body: JSON.stringify({ op: "snooze", suggestion_id: b.getAttribute("data-sid"), minutes: 30 }) });
      await openModal();
    }));
    modalEl.querySelectorAll(".p6c-sug-run").forEach((b) => b.addEventListener("click", () => {
      utterance = b.getAttribute("data-iid");
      doResolve();
    }));
    q("#p6cInput")?.focus();
  }

  async function doResolve() {
    if (!utterance.trim()) return;
    resolving = true; lastResult = null; renderModal();
    try {
      const r = await api("/api/desk/admin/assistant/resolve", { method: "POST", body: JSON.stringify({ utterance }) });
      pendingIntent = r.intent;
      if (pendingIntent && pendingIntent.supported && !pendingIntent.requires_confirmation) {
        await doExecute();
        return;
      }
    } catch (err) {
      lastResult = { ok: false, status: "error", error: err.message };
    }
    resolving = false; renderModal();
  }

  async function doExecute() {
    if (!pendingIntent || !pendingIntent.supported) return;
    try {
      lastResult = await api("/api/desk/admin/assistant/execute", {
        method: "POST",
        body: JSON.stringify({
          intent_id: pendingIntent.intent_id,
          params: pendingIntent.params || {},
          request_id: pendingIntent.request_id,
          context_revision: pendingIntent.context_revision,
          confirmed: true,
          confirmation_token: pendingIntent.confirmation_token || null,
        }),
      });
      pendingIntent = null;
    } catch (err) {
      lastResult = { ok: false, status: "error", error: err.message };
    }
    resolving = false; renderModal();
  }

  document.addEventListener("keydown", (e) => {
    if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === "j") {
      e.preventDefault();
      openModal();
    }
  });

  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", loadState);
  } else {
    loadState();
  }
})();
