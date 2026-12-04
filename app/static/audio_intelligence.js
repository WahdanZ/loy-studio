/* P6A/P6B Local Audio & Meeting Intelligence Workspace — vanilla JS inside existing Settings (#wsDevice) IA. */
(function () {
  "use strict";

  const POLL_MS = 2500;
  let pollTimer = null;
  let stateCache = null;
  let llmInfo = { enabled: false, available: false, models: [] };
  let searchQuery = "";
  let consentChecked = false;
  let selectedSource = "mac_mic";
  let selectedProcessor = "mac_metal";
  let selectedModel = "";
  let selectedLanguage = "auto";
  let selectedLlm = "llama3.2:latest";
  let localFilePath = "";
  let sessionTitle = "";
  let bookmarkLabel = "";
  let statusNotice = "";

  // Selected saved session inspector (P6B)
  let inspectSessionId = null;
  let inspectSession = null;
  let inspectArtifact = null;
  let inspectGenerating = false;
  let highlightSeq = null;
  let qaQuestion = "";
  let qaResult = null;
  let qaLoading = false;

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

  function fmtMs(ms) {
    const sec = Math.max(0, Math.floor((ms || 0) / 1000));
    const m = Math.floor(sec / 60);
    const s = sec % 60;
    return `${String(m).padStart(2, "0")}:${String(s).padStart(2, "0")}`;
  }

  function ensureCard() {
    const ws = document.getElementById("wsDevice");
    if (!ws) return null;
    let el = document.getElementById("p6aAudioIntelligence");
    if (!el) {
      el = document.createElement("section");
      el.id = "p6aAudioIntelligence";
      el.className = "card";
      el.style.marginTop = "16px";
      ws.appendChild(el);
    }
    return el;
  }

  function renderEvidenceChips(evList) {
    if (!evList || !evList.length) return "";
    return evList.map((e) =>
      `<button type="button" class="btn sm ghost p6b-ev-chip" data-seq="${e.seq}" title="${esc(e.excerpt)}" style="padding:1px 6px;font-size:11px;margin-left:4px;">[${esc(e.timestamp)} #${e.seq}]</button>`
    ).join("");
  }

  function renderMeetingInspector() {
    if (!inspectSession) return "";
    const art = inspectArtifact;
    const p = (art && art.payload) || {};
    const ais = (art && art.action_items) || [];
    const llmModels = llmInfo.models || [];
    const segs = inspectSession.segments || [];

    return `
      <div id="p6bMeetingWorkspace" style="border:1px solid rgba(99,102,241,.35);border-radius:14px;padding:14px;margin-top:12px;margin-bottom:14px;background:rgba(15,23,42,.45);">
        <div class="inline" style="justify-content:space-between;align-items:center;flex-wrap:wrap;gap:8px;margin-bottom:10px;">
          <div>
            <strong style="font-size:15px;">Meeting Intelligence · ${esc(inspectSession.title)}</strong>
            <div style="font-size:11px;opacity:.72;">
              ${esc(inspectSession.session_id)} · ${segs.length} transcript segments · ${fmtMs(inspectSession.duration_ms)}
              ${art ? ` · Model: ${esc(art.model_id)} (${art.reviewed ? "Reviewed ✓" : "Unreviewed"})` : ""}
            </div>
          </div>
          <div class="inline" style="gap:6px;flex-wrap:wrap;">
            <select id="p6bLlmModel" style="font-size:12px;">
              ${llmModels.length
                ? llmModels.map((m) => `<option value="${esc(m.id)}" ${m.id === selectedLlm ? "selected" : ""}>${esc(m.id)} (${m.size_gb} GB)</option>`).join("")
                : `<option value="${esc(selectedLlm)}">${esc(selectedLlm)} (${llmInfo.available ? "ready" : "Ollama offline"})</option>`}
            </select>
            <button id="p6bBtnGen" type="button" class="btn sm primary" ${inspectGenerating ? "disabled" : ""}>${inspectGenerating ? "Generating…" : (art ? "Regenerate" : "Generate Summary")}</button>
            ${inspectGenerating ? `<button id="p6bBtnCancelGen" type="button" class="btn sm ghost">Cancel</button>` : ""}
            <a class="btn sm ghost" href="/api/desk/admin/audio/sessions/${encodeURIComponent(inspectSession.session_id)}/export?format=md" target="_blank">Export Notes</a>
            ${art ? `<a class="btn sm ghost" href="/api/desk/admin/audio/sessions/${encodeURIComponent(inspectSession.session_id)}/actions/export?format=md" target="_blank">Export Confirmed Actions</a>` : ""}
            <button id="p6bBtnCloseInspect" type="button" class="btn sm ghost">Close</button>
          </div>
        </div>

        ${(p.security_warnings || []).length ? `
          <div class="badge" style="background:#78350f;color:#fde68a;margin-bottom:10px;display:block;white-space:normal;">
            ⚠ Security Notice: ${esc(p.security_warnings.join(" | "))}
          </div>
        ` : ""}

        ${art ? `
          <div style="margin-bottom:12px;">
            <div class="inline" style="justify-content:space-between;margin-bottom:4px;">
              <strong style="font-size:13px;">Executive Summary (Editable)</strong>
              <div class="inline" style="gap:6px;">
                <button id="p6bBtnSaveSummary" type="button" class="btn sm">Save Edit</button>
                <button id="p6bBtnApprove" type="button" class="btn sm primary">${art.reviewed ? "Approved ✓" : "Mark Reviewed & Approved"}</button>
              </div>
            </div>
            <textarea id="p6bSummaryEdit" rows="3" style="width:100%;font-size:13px;border-radius:8px;padding:8px;">${esc(p.executive_summary || "")}</textarea>
          </div>

          <div style="display:grid;grid-template-columns:repeat(auto-fit,minmax(260px,1fr));gap:10px;margin-bottom:12px;font-size:12px;">
            <div style="border:1px solid rgba(255,255,255,.08);border-radius:10px;padding:10px;">
              <strong>Decisions (${(p.decisions || []).length})</strong>
              ${(p.decisions || []).length ? p.decisions.map((d) => `<div style="margin-top:5px;">• ${esc(d.text)} ${renderEvidenceChips(d.evidence)}</div>`).join("") : `<div style="opacity:.6;margin-top:4px;">No explicit decisions recorded.</div>`}
            </div>
            <div style="border:1px solid rgba(255,255,255,.08);border-radius:10px;padding:10px;">
              <strong>Open Questions (${(p.open_questions || []).length}) &amp; Risks (${(p.risks || []).length})</strong>
              ${(p.open_questions || []).map((q) => `<div style="margin-top:5px;">? ${esc(q.question)} ${renderEvidenceChips(q.evidence)}</div>`).join("")}
              ${(p.risks || []).map((r) => `<div style="margin-top:5px;color:#fca5a5;">! ${esc(r.risk)} ${renderEvidenceChips(r.evidence)}</div>`).join("")}
              ${!(p.open_questions || []).length && !(p.risks || []).length ? `<div style="opacity:.6;margin-top:4px;">None identified.</div>` : ""}
            </div>
          </div>

          <div style="border:1px solid rgba(255,255,255,.08);border-radius:10px;padding:10px;margin-bottom:12px;font-size:12px;">
            <strong>Action Items (${ais.length}) — Confirm &amp; Edit Before Exporting</strong>
            ${ais.length ? ais.map((a) => `
              <div style="border-top:1px solid rgba(255,255,255,.06);padding-top:6px;margin-top:6px;">
                <div class="inline" style="gap:6px;flex-wrap:wrap;align-items:center;">
                  <input type="checkbox" class="p6b-act-done" data-aid="${esc(a.item_id)}" ${a.completed ? "checked" : ""} title="Completed" />
                  <input type="text" class="p6b-act-desc" data-aid="${esc(a.item_id)}" value="${esc(a.description)}" style="flex:1;min-width:180px;font-size:12px;" />
                  <input type="text" class="p6b-act-owner" data-aid="${esc(a.item_id)}" value="${esc(a.owner || "")}" placeholder="Unassigned" style="width:110px;font-size:12px;" />
                  <input type="text" class="p6b-act-dl" data-aid="${esc(a.item_id)}" value="${esc(a.deadline || "")}" placeholder="No deadline" style="width:110px;font-size:12px;" />
                  <button type="button" class="btn sm ${a.confirmed ? "primary" : ""} p6b-act-confirm" data-aid="${esc(a.item_id)}">${a.confirmed ? "Confirmed ✓" : "Confirm"}</button>
                  <button type="button" class="btn sm ghost p6b-act-save" data-aid="${esc(a.item_id)}">Save</button>
                </div>
                <div style="margin-top:3px;opacity:.75;">Refs: ${(a.segment_seqs || []).map((s) => `<button type="button" class="btn sm ghost p6b-ev-chip" data-seq="${s}" style="padding:1px 5px;font-size:11px;">#${s}</button>`).join(" ")}</div>
              </div>
            `).join("") : `<div style="opacity:.6;margin-top:4px;">No action items extracted.</div>`}
          </div>
        ` : `<div style="font-size:12px;opacity:.75;margin-bottom:12px;">Click <strong>Generate Summary</strong> to run local offline LLM extraction on this saved transcript (explicitly user-triggered).</div>`}

        <div style="border:1px solid rgba(255,255,255,.08);border-radius:10px;padding:10px;margin-bottom:12px;">
          <strong style="font-size:13px;">Ask This Meeting (Grounded Local Q&amp;A)</strong>
          <div class="inline" style="gap:6px;margin-top:6px;">
            <input id="p6bQaInput" type="text" value="${esc(qaQuestion)}" placeholder="Ask a question grounded strictly in this transcript…" style="flex:1;" />
            <button id="p6bBtnAsk" type="button" class="btn sm primary" ${qaLoading ? "disabled" : ""}>${qaLoading ? "Thinking…" : "Ask"}</button>
          </div>
          ${qaResult ? `
            <div style="margin-top:8px;font-size:12px;padding:8px;border-radius:8px;background:rgba(0,0,0,.25);">
              <div style="margin-bottom:4px;">
                <span class="badge" style="${qaResult.sufficient_evidence ? "background:#065f46;color:#a7f3d0;" : "background:#78350f;color:#fde68a;"}">
                  ${qaResult.sufficient_evidence ? "Grounded in transcript" : "Insufficient transcript evidence"}
                </span>
                <span style="opacity:.65;margin-left:6px;">${esc(qaResult.model_id)} · ${qaResult.latency_ms || 0}ms</span>
              </div>
              <div>${esc(qaResult.answer)} ${renderEvidenceChips(qaResult.evidence)}</div>
            </div>
          ` : ""}
        </div>

        <div style="border:1px solid rgba(255,255,255,.08);border-radius:10px;padding:10px;">
          <strong style="font-size:12px;">Original Preserved Transcript (Click any evidence badge above to highlight)</strong>
          <div id="p6bTranscriptBox" style="max-height:170px;overflow-y:auto;margin-top:6px;font-size:12px;line-height:1.5;">
            ${segs.map((sg) => `
              <div id="p6bSeg_${sg.seq}" style="padding:3px 6px;border-radius:6px;${highlightSeq === sg.seq ? "background:rgba(99,102,241,.32);border-left:3px solid #818cf8;" : ""}">
                <span style="opacity:.55;">[${fmtMs(sg.start_ms)} #${sg.seq}]</span> ${esc(sg.text)}
              </div>
            `).join("")}
          </div>
        </div>
      </div>
    `;
  }

  function render() {
    const el = ensureCard();
    if (!el || !stateCache) return;
    if (!stateCache.enabled) {
      renderMeetingsOnly(el);
      return;
    }
    el.style.display = "";

    const models = stateCache.models || [];
    if (!selectedModel && models.length) selectedModel = models[0].id;
    const sources = stateCache.sources || [];
    const procs = stateCache.processors || [];
    const privacy = stateCache.privacy || {};
    const active = stateCache.active_session;
    const sessions = stateCache.sessions || [];
    const isRec = active && active.state === "recording";
    const isPaused = active && active.state === "paused";

    el.innerHTML = `
      <div class="inline" style="justify-content:space-between;align-items:center;margin-bottom:10px;">
        <div>
          <h2 style="margin:0;font-size:16px;">Local Audio &amp; Meeting Intelligence (P6A/P6B · Offline)</h2>
          <div style="font-size:12px;opacity:.72;">100% local whisper.cpp / Ollama / Sherpa-ONNX · Zero cloud upload · Zero raw-audio retention by default</div>
        </div>
        <span class="badge" style="${isRec ? "background:#dc2626;color:#fff;" : ""}">
          ${isRec ? "● RECORDING " + fmtMs(active.duration_ms) : isPaused ? "❚❚ PAUSED " + fmtMs(active.duration_ms) : "● IDLE"}
        </span>
      </div>

      ${statusNotice ? `<div class="badge" style="margin-bottom:10px;display:inline-block;">${esc(statusNotice)}</div>` : ""}
      ${active && active.error ? `<div class="badge" style="margin-bottom:10px;background:#7f1d1d;color:#fecaca;">Error: ${esc(active.error)}</div>` : ""}

      <div style="display:grid;grid-template-columns:repeat(auto-fit,minmax(220px,1fr));gap:10px;margin-bottom:12px;">
        <label class="field">
          <span style="font-size:12px;opacity:.8;">Audio Source</span>
          <select id="p6aSource">
            ${sources.map((s) => `<option value="${esc(s.id)}" ${s.id === selectedSource ? "selected" : ""} ${s.os_restricted ? "disabled" : ""}>${esc(s.label)}${s.os_restricted ? " (OS Restricted)" : ""}</option>`).join("")}
          </select>
        </label>
        <label class="field">
          <span style="font-size:12px;opacity:.8;">Processing Device</span>
          <select id="p6aProcessor">
            ${procs.map((p) => `<option value="${esc(p.id)}" ${p.id === selectedProcessor ? "selected" : ""} ${!p.available ? "disabled" : ""}>${esc(p.label)}</option>`).join("")}
          </select>
        </label>
        <label class="field">
          <span style="font-size:12px;opacity:.8;">Local ASR Model (${models.length} installed)</span>
          <select id="p6aModel">
            ${models.map((m) => `<option value="${esc(m.id)}" ${m.id === selectedModel ? "selected" : ""}>${esc(m.name)} (${m.size_mb} MB · ${esc(m.license)})</option>`).join("") || `<option value="">No GGML model installed</option>`}
          </select>
        </label>
        <label class="field">
          <span style="font-size:12px;opacity:.8;">Language</span>
          <select id="p6aLang">
            ${[["auto", "Auto-detect"], ["en", "English"], ["de", "German"], ["ar", "Arabic"]].map(([k, v]) => `<option value="${k}" ${k === selectedLanguage ? "selected" : ""}>${v}</option>`).join("")}
          </select>
        </label>
      </div>

      ${selectedSource === "local_file" ? `
        <div class="inline" style="gap:8px;margin-bottom:10px;">
          <input id="p6aFilePath" type="text" value="${esc(localFilePath)}" placeholder="/path/to/audio.wav (ephemeral temp chunk deleted immediately)" style="flex:1;" />
        </div>
      ` : ""}

      <label class="inline" style="gap:8px;margin-bottom:10px;font-size:12px;cursor:pointer;">
        <input id="p6aConsent" type="checkbox" ${consentChecked ? "checked" : ""} />
        <span>Explicit consent: Start local offline transcription now (recording indicator stays visible; never automatic).</span>
      </label>

      <div class="inline" style="gap:8px;flex-wrap:wrap;margin-bottom:12px;">
        <button id="p6aBtnStart" type="button" class="btn sm primary" ${isRec || isPaused || !consentChecked ? "disabled" : ""}>Start Session</button>
        <button id="p6aBtnPause" type="button" class="btn sm" ${!isRec ? "disabled" : ""}>Pause</button>
        <button id="p6aBtnResume" type="button" class="btn sm" ${!isPaused ? "disabled" : ""}>Resume</button>
        <button id="p6aBtnStop" type="button" class="btn sm" ${!(isRec || isPaused) ? "disabled" : ""}>Stop</button>
        <button id="p6aBtnCancel" type="button" class="btn sm ghost" ${!active ? "disabled" : ""}>Cancel</button>
      </div>

      ${active ? `
        <div style="border:1px solid rgba(255,255,255,.1);border-radius:12px;padding:12px;margin-bottom:14px;background:rgba(0,0,0,.22);">
          <div class="inline" style="justify-content:space-between;margin-bottom:8px;flex-wrap:wrap;gap:6px;">
            <strong>${esc(active.title)}</strong>
            <span style="font-size:12px;opacity:.75;">
              ${esc(active.model_id)} · ${esc(active.processor_id)} · RTF ${active.last_rtf || "—"} · ${active.last_latency_ms || 0}ms
            </span>
          </div>
          <div style="max-height:160px;overflow-y:auto;font-size:13px;line-height:1.5;margin-bottom:10px;">
            ${(active.segments || []).length
              ? active.segments.map((sg) => `<div><span style="opacity:.55;">[${fmtMs(sg.start_ms)}]</span> ${esc(sg.text)}</div>`).join("")
              : `<div style="opacity:.6;">${isRec ? "Listening / transcribing locally…" : "No speech segments captured yet."}</div>`}
          </div>
          <div class="inline" style="gap:8px;flex-wrap:wrap;">
            <input id="p6aBmLabel" type="text" value="${esc(bookmarkLabel)}" placeholder="Bookmark label" style="width:170px;" />
            <button id="p6aBtnBm" type="button" class="btn sm">Add Bookmark</button>
            <input id="p6aTitle" type="text" value="${esc(sessionTitle || active.title)}" placeholder="Session title" style="flex:1;min-width:160px;" />
            <button id="p6aBtnSave" type="button" class="btn sm primary">${active.saved ? "Saved ✓" : "Save Transcript"}</button>
            <button id="p6aBtnDiscard" type="button" class="btn sm ghost">Discard</button>
          </div>
        </div>
      ` : ""}

      <div style="border-top:1px solid rgba(255,255,255,.08);padding-top:12px;margin-bottom:12px;">
        <div class="inline" style="justify-content:space-between;margin-bottom:8px;gap:8px;flex-wrap:wrap;">
          <strong style="font-size:13px;">Saved Meeting History (${sessions.length})</strong>
          <div class="inline" style="gap:6px;">
            <input id="p6aSearch" type="text" value="${esc(searchQuery)}" placeholder="Search transcripts & bookmarks…" style="width:220px;" />
            <button id="p6aBtnSearch" type="button" class="btn sm">Search</button>
          </div>
        </div>
        <div style="display:flex;flex-direction:column;gap:8px;max-height:200px;overflow-y:auto;">
          ${sessions.length ? sessions.map((s) => `
            <div style="border:1px solid rgba(255,255,255,.08);border-radius:10px;padding:8px 10px;">
              <div class="inline" style="justify-content:space-between;gap:8px;flex-wrap:wrap;">
                <div>
                  <strong>${esc(s.title)}</strong>
                  <span style="font-size:11px;opacity:.7;margin-left:6px;">${esc(s.model_id)} · ${fmtMs(s.duration_ms)} · ${s.segment_count} segs · ${s.bookmark_count} bookmarks</span>
                </div>
                <div class="inline" style="gap:6px;">
                  <button type="button" class="btn sm primary p6b-inspect" data-sid="${esc(s.session_id)}">Meeting Workspace</button>
                  <a class="btn sm ghost" href="/api/desk/admin/audio/sessions/${encodeURIComponent(s.session_id)}/export?format=md" target="_blank">Export MD</a>
                  <button type="button" class="btn sm ghost p6a-del" data-sid="${esc(s.session_id)}">Delete</button>
                </div>
              </div>
              ${s.preview ? `<div style="font-size:12px;opacity:.78;margin-top:4px;">${esc(s.preview)}</div>` : ""}
            </div>
          `).join("") : `<div style="font-size:12px;opacity:.6;">No saved sessions. Transcripts are only persisted when you explicitly click Save.</div>`}
        </div>
      </div>

      ${renderMeetingInspector()}

      <div style="border-top:1px solid rgba(255,255,255,.08);padding-top:10px;font-size:12px;">
        <strong>Privacy &amp; Retention</strong>
        <div class="inline" style="gap:14px;flex-wrap:wrap;margin-top:6px;">
          <label class="inline" style="gap:5px;"><input id="p6aPrivRaw" type="checkbox" ${privacy.raw_audio_retention ? "checked" : ""} disabled /> Raw audio retention (OFF)</label>
          <label class="inline" style="gap:5px;"><input id="p6aPrivAutoSave" type="checkbox" ${privacy.auto_save_transcripts ? "checked" : ""} /> Auto-save transcripts</label>
          <label class="inline" style="gap:5px;"><input id="p6aPrivShare" type="checkbox" ${privacy.share_captions_to_personal_displays ? "checked" : ""} /> Share live captions to personal displays</label>
          <label class="inline" style="gap:5px;"><input id="p6bPrivShareSum" type="checkbox" ${privacy.share_meeting_summaries_to_personal_displays ? "checked" : ""} /> Share meeting summaries to personal displays</label>
          <label class="inline" style="gap:5px;">Transcript (days): <input id="p6aRetTx" type="number" min="1" max="365" value="${privacy.transcript_retention_days || 30}" style="width:58px;" /></label>
          <label class="inline" style="gap:5px;">Metadata (days): <input id="p6aRetMeta" type="number" min="1" max="365" value="${privacy.metadata_retention_days || 90}" style="width:58px;" /></label>
          <button id="p6aBtnSavePriv" type="button" class="btn sm">Save Privacy</button>
        </div>
      </div>
    `;

    bindEvents(el);
  }

  async function openInspector(sid) {
    inspectSessionId = sid;
    qaResult = null;
    highlightSeq = null;
    const [sRes, aRes] = await Promise.all([
      api(`/api/desk/admin/audio/sessions/${encodeURIComponent(sid)}`),
      api(`/api/desk/admin/audio/sessions/${encodeURIComponent(sid)}/artifact`),
    ]);
    inspectSession = sRes.session;
    inspectArtifact = aRes.artifact;
    render();
  }

  function bindEvents(el) {
    const q = (id) => el.querySelector(id);
    q("#p6aSource")?.addEventListener("change", (e) => { selectedSource = e.target.value; render(); });
    q("#p6aProcessor")?.addEventListener("change", (e) => { selectedProcessor = e.target.value; });
    q("#p6aModel")?.addEventListener("change", (e) => { selectedModel = e.target.value; });
    q("#p6aLang")?.addEventListener("change", (e) => { selectedLanguage = e.target.value; });
    q("#p6aFilePath")?.addEventListener("input", (e) => { localFilePath = e.target.value; });
    q("#p6aConsent")?.addEventListener("change", (e) => { consentChecked = e.target.checked; render(); });
    q("#p6aBmLabel")?.addEventListener("input", (e) => { bookmarkLabel = e.target.value; });
    q("#p6aTitle")?.addEventListener("input", (e) => { sessionTitle = e.target.value; });
    q("#p6aSearch")?.addEventListener("input", (e) => { searchQuery = e.target.value; });
    q("#p6bLlmModel")?.addEventListener("change", (e) => { selectedLlm = e.target.value; });
    q("#p6bQaInput")?.addEventListener("input", (e) => { qaQuestion = e.target.value; });

    q("#p6aBtnStart")?.addEventListener("click", async () => {
      try {
        statusNotice = "";
        await api("/api/desk/admin/audio/session/start", {
          method: "POST",
          body: JSON.stringify({
            consent: consentChecked,
            source: selectedSource,
            processor_id: selectedProcessor,
            model_id: selectedModel || undefined,
            language: selectedLanguage,
            file_path: selectedSource === "local_file" ? localFilePath : undefined,
          }),
        });
        await refresh();
      } catch (err) { statusNotice = err.message; render(); }
    });
    q("#p6aBtnPause")?.addEventListener("click", async () => { await api("/api/desk/admin/audio/session/pause", { method: "POST", body: "{}" }); await refresh(); });
    q("#p6aBtnResume")?.addEventListener("click", async () => { await api("/api/desk/admin/audio/session/resume", { method: "POST", body: "{}" }); await refresh(); });
    q("#p6aBtnStop")?.addEventListener("click", async () => { await api("/api/desk/admin/audio/session/stop", { method: "POST", body: "{}" }); await refresh(); });
    q("#p6aBtnCancel")?.addEventListener("click", async () => { await api("/api/desk/admin/audio/session/cancel", { method: "POST", body: "{}" }); await refresh(); });
    q("#p6aBtnBm")?.addEventListener("click", async () => {
      await api("/api/desk/admin/audio/session/bookmark", { method: "POST", body: JSON.stringify({ label: bookmarkLabel || "Bookmark" }) });
      bookmarkLabel = "";
      await refresh();
    });
    q("#p6aBtnSave")?.addEventListener("click", async () => {
      await api("/api/desk/admin/audio/session/save", { method: "POST", body: JSON.stringify({ title: sessionTitle }) });
      statusNotice = "Transcript saved locally to isolated audio_sessions.db";
      await refresh();
    });
    q("#p6aBtnDiscard")?.addEventListener("click", async () => {
      await api("/api/desk/admin/audio/session/discard", { method: "POST", body: "{}" });
      statusNotice = "Session discarded (zero raw audio retained)";
      await refresh();
    });
    q("#p6aBtnSearch")?.addEventListener("click", async () => { await refresh(); });
    q("#p6aBtnSavePriv")?.addEventListener("click", async () => {
      await api("/api/desk/admin/audio/privacy", {
        method: "POST",
        body: JSON.stringify({
          auto_save_transcripts: !!q("#p6aPrivAutoSave")?.checked,
          share_captions_to_personal_displays: !!q("#p6aPrivShare")?.checked,
          share_meeting_summaries_to_personal_displays: !!q("#p6bPrivShareSum")?.checked,
          transcript_retention_days: parseInt(q("#p6aRetTx")?.value || "30", 10),
          metadata_retention_days: parseInt(q("#p6aRetMeta")?.value || "90", 10),
        }),
      });
      statusNotice = "Privacy & retention preferences saved";
      await refresh();
    });
    el.querySelectorAll(".p6a-del").forEach((btn) => {
      btn.addEventListener("click", async () => {
        const sid = btn.getAttribute("data-sid");
        await api(`/api/desk/admin/audio/sessions/${encodeURIComponent(sid)}`, { method: "DELETE" });
        if (inspectSessionId === sid) { inspectSessionId = null; inspectSession = null; inspectArtifact = null; }
        statusNotice = "Session and generated artifacts deleted";
        await refresh();
      });
    });
    el.querySelectorAll(".p6b-inspect").forEach((btn) => {
      btn.addEventListener("click", () => openInspector(btn.getAttribute("data-sid")));
    });

    // P6B Meeting Workspace bindings
    q("#p6bBtnCloseInspect")?.addEventListener("click", () => {
      inspectSessionId = null; inspectSession = null; inspectArtifact = null; render();
    });
    q("#p6bBtnGen")?.addEventListener("click", async () => {
      if (!inspectSessionId) return;
      inspectGenerating = true; render();
      try {
        const r = await api(`/api/desk/admin/audio/sessions/${encodeURIComponent(inspectSessionId)}/generate`, {
          method: "POST", body: JSON.stringify({ model_id: selectedLlm }),
        });
        inspectArtifact = r.artifact;
        statusNotice = `Generated offline summary via ${selectedLlm}`;
      } catch (err) { statusNotice = err.message; }
      inspectGenerating = false; render();
    });
    q("#p6bBtnCancelGen")?.addEventListener("click", async () => {
      if (!inspectSessionId) return;
      await api(`/api/desk/admin/audio/sessions/${encodeURIComponent(inspectSessionId)}/generate/cancel`, { method: "POST", body: "{}" });
      inspectGenerating = false; statusNotice = "Generation cancelled"; render();
    });
    q("#p6bBtnSaveSummary")?.addEventListener("click", async () => {
      const txt = q("#p6bSummaryEdit")?.value || "";
      const r = await api(`/api/desk/admin/audio/sessions/${encodeURIComponent(inspectSessionId)}/artifact`, {
        method: "POST", body: JSON.stringify({ executive_summary: txt }),
      });
      inspectArtifact = r.artifact; statusNotice = "Summary updated"; render();
    });
    q("#p6bBtnApprove")?.addEventListener("click", async () => {
      const txt = q("#p6bSummaryEdit")?.value || "";
      const r = await api(`/api/desk/admin/audio/sessions/${encodeURIComponent(inspectSessionId)}/artifact`, {
        method: "POST", body: JSON.stringify({ executive_summary: txt, reviewed: true }),
      });
      inspectArtifact = r.artifact; statusNotice = "Meeting intelligence marked reviewed & approved"; render();
    });
    q("#p6bBtnAsk")?.addEventListener("click", async () => {
      if (!inspectSessionId || !qaQuestion.trim()) return;
      qaLoading = true; render();
      try {
        qaResult = await api(`/api/desk/admin/audio/sessions/${encodeURIComponent(inspectSessionId)}/ask`, {
          method: "POST", body: JSON.stringify({ question: qaQuestion, model_id: selectedLlm }),
        });
      } catch (err) { statusNotice = err.message; }
      qaLoading = false; render();
    });
    el.querySelectorAll(".p6b-ev-chip").forEach((chip) => {
      chip.addEventListener("click", () => {
        highlightSeq = parseInt(chip.getAttribute("data-seq"), 10);
        render();
        document.getElementById(`p6bSeg_${highlightSeq}`)?.scrollIntoView({ behavior: "smooth", block: "center" });
      });
    });
    el.querySelectorAll(".p6b-act-confirm").forEach((btn) => {
      btn.addEventListener("click", async () => {
        const aid = btn.getAttribute("data-aid");
        const cur = (inspectArtifact?.action_items || []).find((x) => x.item_id === aid);
        await api(`/api/desk/admin/audio/sessions/${encodeURIComponent(inspectSessionId)}/actions/${encodeURIComponent(aid)}`, {
          method: "POST", body: JSON.stringify({ confirmed: !(cur && cur.confirmed) }),
        });
        await openInspector(inspectSessionId);
      });
    });
    el.querySelectorAll(".p6b-act-save").forEach((btn) => {
      btn.addEventListener("click", async () => {
        const aid = btn.getAttribute("data-aid");
        const desc = el.querySelector(`.p6b-act-desc[data-aid="${aid}"]`)?.value || "";
        const owner = el.querySelector(`.p6b-act-owner[data-aid="${aid}"]`)?.value || null;
        const dl = el.querySelector(`.p6b-act-dl[data-aid="${aid}"]`)?.value || null;
        const done = !!el.querySelector(`.p6b-act-done[data-aid="${aid}"]`)?.checked;
        await api(`/api/desk/admin/audio/sessions/${encodeURIComponent(inspectSessionId)}/actions/${encodeURIComponent(aid)}`, {
          method: "POST", body: JSON.stringify({ description: desc, owner, deadline: dl, completed: done }),
        });
        statusNotice = "Action item saved";
        await openInspector(inspectSessionId);
      });
    });
  }

  // With live recording off, this card still lists the meetings saved on the Mac (sent from a phone).
  let meetingsOnly = null;
  let meetingsKey = "";
  let readingId = null;
  let readingText = "";

  function renderMeetingsOnly(el) {
    const list = meetingsOnly || [];
    const key = JSON.stringify(list) + "|" + readingId + "|" + readingText.length;
    if (key === meetingsKey && el.style.display !== "none") return; // unchanged: keep scroll and selection
    meetingsKey = key;
    if (!list.length) {
      el.style.display = "none";
      return;
    }
    el.style.display = "";
    const when = (ms) => new Date(ms).toLocaleString([], { dateStyle: "medium", timeStyle: "short" });
    el.innerHTML = `
      <h2 style="margin-top:0;">Meetings (${list.length})</h2>
      <p class="muted" style="font-size:12px;margin-top:0;">Saved on this Mac. On a phone, open a meeting in LOY Desk and tap Send to Mac.</p>
      ${list.map((m) => {
        const id = encodeURIComponent(m.id);
        const open = readingId === m.id;
        return `
        <div style="border:1px solid var(--border-default);border-radius:10px;padding:10px 12px;margin-bottom:8px;">
          <div style="display:flex;gap:8px;flex-wrap:wrap;align-items:center;">
            <div style="flex:1;min-width:180px;">
              <strong>${esc(m.title)}</strong>
              <div class="muted" style="font-size:12px;">${esc(when(m.startedAt))} · ${Math.max(1, Math.round(m.durationMs / 60000))} min · ${m.lines} lines${m.source === "phone" ? " · from phone" : ""}</div>
            </div>
            <button class="btn sm" data-mtg-read="${esc(m.id)}">${open ? "Close" : "Read"}</button>
            <a class="btn sm ghost" href="/api/desk/admin/meetings/${id}/export?format=md&download=1">.md</a>
            <a class="btn sm ghost" href="/api/desk/admin/meetings/${id}/export?format=txt&download=1">.txt</a>
            <button class="btn sm ghost" data-mtg-del="${esc(m.id)}" data-mtg-title="${esc(m.title)}">Delete</button>
          </div>
          ${open ? `<pre style="white-space:pre-wrap;max-height:360px;overflow:auto;font-size:12px;margin:10px 0 0;">${esc(readingText)}</pre>` : ""}
        </div>`;
      }).join("")}`;
    el.querySelectorAll("[data-mtg-read]").forEach((b) => b.addEventListener("click", async () => {
      const mid = b.getAttribute("data-mtg-read");
      if (readingId === mid) { readingId = null; readingText = ""; render(); return; }
      try {
        const res = await fetch(`/api/desk/admin/meetings/${encodeURIComponent(mid)}/export?format=txt`);
        if (!res.ok) throw new Error(`HTTP ${res.status}`);
        readingId = mid;
        readingText = await res.text();
      } catch (_) { readingId = null; readingText = ""; }
      render();
    }));
    el.querySelectorAll("[data-mtg-del]").forEach((b) => b.addEventListener("click", async () => {
      const mid = b.getAttribute("data-mtg-del");
      if (!confirm(`Delete "${b.getAttribute("data-mtg-title")}" from this Mac? Its transcript and notes are removed. The copy on the phone stays.`)) return;
      try { await api(`/api/desk/admin/meetings/${encodeURIComponent(mid)}`, { method: "DELETE" }); } catch (_) {}
      if (readingId === mid) { readingId = null; readingText = ""; }
      await refresh();
    }));
  }

  async function refresh() {
    try {
      const [st, lm] = await Promise.all([
        api("/api/desk/admin/audio/state"),
        api("/api/desk/admin/audio/meetings/models").catch(() => llmInfo),
      ]);
      if (st && st.enabled && searchQuery.trim()) {
        const sr = await api(`/api/desk/admin/audio/sessions?q=${encodeURIComponent(searchQuery.trim())}`);
        st.sessions = sr.sessions || [];
      }
      if (st && !st.enabled) {
        meetingsOnly = (await api("/api/desk/admin/meetings").catch(() => ({ meetings: [] }))).meetings || [];
      }
      stateCache = st;
      llmInfo = lm || llmInfo;
      if (llmInfo.models && llmInfo.models.length && !llmInfo.models.some((m) => m.id === selectedLlm)) {
        selectedLlm = llmInfo.models[0].id;
      }
      render();
    } catch (_) {}
  }

  function init() {
    refresh();
    pollTimer = setInterval(refresh, POLL_MS);
  }

  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", init);
  } else {
    init();
  }
})();
