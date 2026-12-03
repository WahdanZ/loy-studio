# PR 6B Review — Local Meeting Intelligence

- **Branch:** `feat/nextgen-p6-meeting-intelligence` (stacked on P6A `623922c`, committed locally after final approval gate)
- **Feature Flag:** `LOY_NEXTGEN_MEETING_INTELLIGENCE=0` globally by default (enabled only in `scripts/loy-next.sh`).

## 1. Automated, Security, & Live Verification Evidence
- **Security Boundary (Non-Keyword):** The local LLM (`Ollama` on `127.0.0.1:11434` via `_NoRedirectHandler` blocking all 3xx redirects) has **`tools_enabled: False`**, zero executable tools, and zero authority to change scopes or trigger commands. Original transcript segments are preserved verbatim (never silently deleted); suspected instruction-like segments are flagged `[UNTRUSTED_FLAGGED]` and quarantined into `quarantined_items` for user inspection.
- **Semantic Evidence Grounding:** `validate_and_ground_extraction()` checks both valid `segment_seqs` AND meaningful semantic token overlap with cited segment text, rejecting fabricated conclusions even when citing a real segment ID (`test_semantic_grounding_rejects_fabricated_conclusion_with_valid_segment_id`).
- **Token-Aware Long Meetings:** `chunk_segments(..., max_tokens=2000)` verified across **30-min (450 segs)**, **60-min (900 segs)**, and **120-min (1800 segs)** transcripts with 100% segment preservation, chronological ordering, and deduplication.
- **Unreviewed Draft Privacy:** Unreviewed generated artifacts (`reviewed=False`) are NOT broadcast to Android until explicitly approved (`reviewed=True`); revoking `meeting.summary.view` immediately sends `meeting.summary.revoked`.
- **Android Verification Scope:** Android `HubClient` (`meeting.summary.update` / `meeting.summary.revoked` / `resetHostBoundState`) and `StandByScreen` (`Summary` top-bar pill + on-demand overlay) were verified via Kotlin compilation, unit tests (`:desk:testDebugUnitTest`, `:intelligence:testDebugUnitTest` `BUILD SUCCESSFUL`), and server protocol tests. Physical unlocked Flip5 tap-through of the `Summary` overlay remains pending unlock (explicitly distinguished from protocol verification).
- **Expanded 10-Segment Egyptian Arabic + English Benchmark (`llama3.2:latest`, `39.6 tok/s`, `16.24 s`):** Extracted 2/2 decisions (including Friday→postpone contradiction), rejected casual theme suggestion (`seg=5`), extracted 2/2 action items (kept `owner=null, deadline=null` on `seg=6`, extracted Arabic owner `"طارق"` on `seg=3`, missed Arabic deadline `"يوم الاحد الجاي"`), 1/1 open question (`seg=7`), and 1/1 BLE LED risk (`seg=4`).
- **Python Full Regression Suite (`pytest -q`):** **181 passed, 0 failed**, including 6 tests in [test_p6b_meeting_intelligence.py](file://$HOME/loy-studio/tests/test_p6b_meeting_intelligence.py) (semantic grounding, 30/60/120-min token chunking, HTTP 302 redirect blocking, mid-inference session deletion, cancellation, malformed JSON, cascading delete, and privacy/revocation).
- **P6A Baseline Confirmed:** Stacked directly on P6A final approval commit `623922c`; all 7 open release blockers remain preserved in [release-blockers.md](file://$HOME/loy-studio/docs/next-generation/release-blockers.md).
- **Real 10-Step Live Demonstration (`LOY Next (Mac)` + `whisper-small` + `llama3.2:latest`):**
  1. Transcribed controlled synthetic meeting (`aud_579ea9b1c5`, 6 segments).
  2. Explicitly saved transcript.
  3. Generated real local summary via `llama3.2:latest` (`14.17 s`, `35.5 tok/s`).
  4. Marked summary reviewed & approved.
  5. Verified decision evidence citation (`00:00 #2`).
  6. Confirmed & edited action item (`owner=Sarah`, `deadline=Thursday`).
  7. Asked grounded question → `sufficient_evidence=True`, `refs=[4, 6]`.
  8. Asked unanswerable Q4 budget question → `sufficient_evidence=False` (`"Not enough information"`).
  9. Exported reviewed meeting notes (`1309 B`) and confirmed actions (`155 B`).
  10. Deleted session and confirmed `meeting_artifacts` + `action_items` cascaded cleanly.
- **Preserved Release Blockers:** All 7 open release blockers remain documented in [release-blockers.md](file://$HOME/loy-studio/docs/next-generation/release-blockers.md) (none silently closed).

---

## 2. Concise Proposal — P6C Contextual Assistant (Do Not Start Without Approval)
- **Goal:** Non-autonomous, local-only contextual suggestions & explicitly confirmed safe quick actions:
  1. **Local Daily Digest:** User-triggered local synthesis of observed developer test runs, focus sessions, and acknowledged notifications (strictly respecting privacy classes & retention windows).
  2. **Smart Deck & Profile Suggestions:** Suggest Deck Studio pinned actions or app profiles from local usage frequency — always requiring explicit user confirmation before touching any draft or published layout.
  3. **Confirmed Safe Voice/Quick Intents:** Optional local intent parsing mapped strictly to the existing P1 `ActionRegistry` allowlist (e.g. `scene.set`, `focus.start`, `dev.tests.run`) — **always** presenting a confirmation step before execution, never auto-replying or executing unrestricted shell commands.
