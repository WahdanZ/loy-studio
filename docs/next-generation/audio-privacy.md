# LOY Studio — Local Audio Intelligence Privacy & Data Lifecycle (P6A)

## 1. Core Privacy Invariants
1. **Zero Cloud Fallback:** All speech recognition runs 100% locally (`whisper.cpp` Metal/CPU on Mac, `Sherpa-ONNX` on Android). No audio or transcript bytes ever leave the local network or contact third-party APIs.
2. **Explicit User Consent & Visible Recording Indicators:**
   - Automatic recording when meetings start is **strictly prohibited**.
   - `/api/desk/admin/audio/session/start` rejects any request without `consent: true`.
   - Active sessions display a red `● RECORDING MM:SS` indicator in Desktop Studio and `LIVE CC` / foreground notification on Android.
3. **Zero Raw-Audio Retention by Default:**
   - `raw_audio_retention` defaults to `false`.
   - Captured mic chunks and normalized imported file chunks live only inside a private per-session temporary directory (`loy_p6a_ephemeral_*`), are unlinked immediately after each chunk is decoded, and the directory is wiped on `stop`, `cancel`, `discard`, or server shutdown.
4. **Explicit Opt-In Transcript Saving:**
   - `auto_save_transcripts` defaults to `false`.
   - Active transcripts remain ephemeral in memory until the user clicks **Save Transcript**; clicking **Discard** or **Cancel** wipes them completely.
5. **Strict Storage Isolation:**
   - Saved transcripts, segments, bookmarks, and privacy preferences are stored exclusively in `audio_sessions.db` (`AudioSessionStore`), **never** in the general `EventStore` (`desk_events.db`) and **never** written to Python/Android debug logs.
6. **Separate Retention Windows:**
   - `transcript_retention_days` (default `30` days): `purge_expired()` deletes transcript segments older than this threshold.
   - `metadata_retention_days` (default `90` days): deletes session metadata headers older than this threshold.
7. **Authorized Personal-Display Caption Sync & Instant Revocation:**
   - `share_captions_to_personal_displays` defaults to `false`.
   - When enabled, `DeskOS.broadcast_local_caption` and `handle_transcription` stream `ai.transcription` **only** to displays that hold `PRIVACY_PERSONAL` + `audio.captions.view` + TLS (`wss://`).
   - TV, browser (`/display`), `room_safe` shared displays, and 64×64 BLE LED panels **never** receive private transcript content.
   - Revoking `audio.captions.view` or `read.personal` immediately sends `ai.transcription.revoked`, causing Android `HubClient` to clear `_remoteCaption` in memory.
8. **No Unrestricted Remote Recording Commands:**
   - All `/api/desk/admin/audio/*` endpoints are strictly loopback-only (`LOOPBACK_ONLY_PREFIXES` + `WEBVIEW_LOOPBACK_KEY`). Remote devices cannot start or stop Mac microphone capture.

## 2. Complete Data Lifecycle & Realistic Deletion Guarantees
`Capture (Explicit Consent)` → `Ephemeral 4s PCM16 Chunk` → `Local whisper.cpp / Sherpa-ONNX Decode` → `Immediate Chunk Unlink` → `In-Memory Session + Optional Authorized Personal-Display Caption` → `User Action: Save (isolated audio_sessions.db) OR Discard (memory wiped)` → `Retention Purge / User Delete (cascades segments + bookmarks)`.

### Realistic Deletion & Persistence Boundaries
- **Unsaved sessions:** Never written to `audio_sessions.db`, `desk_events.db`, search indexes, or application logs. Ephemeral temp WAV chunks are unlinked immediately after decode and the temp directory is removed on stop/cancel/discard/shutdown.
- **Deleted sessions:** `AudioSessionStore.delete_session()` executes `DELETE` (cascading `segments` and `bookmarks`), followed by `PRAGMA wal_checkpoint(TRUNCATE)` and `VACUUM` to remove plaintext rows from both the active SQLite database file and WAL at the application layer (verified by `test_unsaved_transcript_not_persisted_and_delete_vacuums_sqlite_and_missing_deps_graceful`).
- **Non-claim on forensic erasure:** Application-level `unlink`, `WAL truncate`, and `VACUUM` do **not** guarantee forensic erasure across APFS snapshots, Time Machine backups, or SSD wear-leveling blocks; rely on macOS FileVault full-disk encryption for hardware-level protection.
- **Android backup exclusion gap (tracked):** Isolated `LOY Next` preference/vault backup exclusions (`desk_panel_next.xml`, `desk_panel_secrets_next.xml`) remain explicitly open as **RB-07** in `release-blockers.md`.
- **P6B Meeting Artifacts & Q&A Isolation:** Generated summaries and action items live in `meeting_artifacts` and `action_items` inside `audio_sessions.db` with `ON DELETE CASCADE` on `sessions(session_id)`, strictly separated from `EventStore`. Prompt injections inside transcripts are pre-screened and post-quarantined so spoken instructions can never authorize commands or alter security policies. Private summaries require both `meeting.summary.view` scope and `share_meeting_summaries_to_personal_displays=true` (both OFF by default) and never auto-display on StandBy.
