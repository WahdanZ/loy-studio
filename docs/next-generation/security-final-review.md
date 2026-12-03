# LOY Studio `v5.0.0-rc.1` — Final Security & Privacy Review

## Consolidated Security Verification

| Domain | Mechanism | Verification Status |
| :--- | :--- | :---: |
| **Authentication & Pairing** | SPKI-bound TLS SAS pairing (`joinWithSas`), single-use QR nonces, per-IP rate limiting, zero silent HTTPS→HTTP downgrade (`PairingTransportPolicy.kt`) | **Verified** (`test_p1_security_core.py`, `HubClientPairingPolicyTest.kt`, physical Flip5) |
| **TLS & Pinning** | ECDSA P-256 self-signed LAN identity, SPKI pin verification, `wss://` mandatory when TLS enabled | **Verified** (`test_p1c_e2e_tls.py`) |
| **Per-Device Capability Scopes** | Least-privilege scopes (`read.room_safe`, `read.personal`, `control.scene`, `control.deck`, `developer.task.run`, `notifications.*`, `audio.captions.view`, `meeting.summary.view`, `touchbar.native.*`) | **Verified** (`test_p1_security_core.py`, `test_p6c_contextual_assistant.py`) |
| **Revocation** | Mid-session WebSocket teardown, token invalidation, immediate Android state wipe (`resetHostBoundState`) | **Automated Verified** (physical Flip5 check open in RB-03) |
| **Embedded WebView Loopback Listener** | Strictly `127.0.0.1` ephemeral listener, exact `Host` DNS-rebinding check, `Origin` + `Sec-Fetch-Site` CSRF guard, one-time bootstrap `HttpOnly; SameSite=Strict` cookie, `403` isolation blocking `/api/desk/ws`, `/api/desk/join*`, `/display` | **Verified** (`test_webview_loopback_security.py`) |
| **Contextual Assistant Confirmation** | Server-minted single-use `confirmation_token` (`45s` TTL) bound to `(actor_id, intent_id, canonical_params, context_revision)`; `confirmed=True` alone rejected; negative/hypothetical/quoted guard; LLM has `tools_enabled=False` | **Verified** (`test_p6c_contextual_assistant.py`) |
| **Audio & Meeting Storage Privacy** | Explicit consent required; unsaved transcripts never persisted to SQLite/WAL/logs; local loopback Ollama only (`_LOCAL_OPENER` blocks 3xx redirects, zero cloud fallback); prompt-injection quarantine preserving original transcript | **Verified** (`test_p6a_audio_intelligence.py`, `test_p6b_meeting_intelligence.py`) |
| **Notification & Shared Display Privacy** | Server-side `PRIVACY_ROOM_SAFE` projection strips personal titles, notifications, transcripts, meeting summaries, and assistant suggestions before serialization; 64×64 LED renders privacy-safe icons only | **Verified** (`test_p3a_notification_engine.py`, `test_p7_pixel_display.py`) |
| **Native Touch Bar Mirror** | Strictly experimental & opt-in (`LOY_EXPERIMENTAL_NATIVE_TOUCHBAR=0` default, NEVER auto-enabled by release profiles), separate `touchbar.native.{view,interact}` scopes, personal-only, TLS-only, 60/s rate limit, stale-context check | **Verified** (`test_native_touchbar_security.py`) |
| **Android Backup Exclusions (RB-07)** | `data_extraction_rules.xml` & `full_backup_content.xml` exclude `desk_panel_secrets.xml`, `desk_panel_secrets_next.xml`, and `desk_panel_next.xml` | **Resolved & Verified** (`test_p8_release_stabilization.py`) |
| **Migration Credential Safety** | `app/migration.py` strips raw tokens, hashes, and legacy passwords, forcing clean TLS/SAS re-pairing (`requiresRepairing=True`) | **Verified** (`test_p8_release_stabilization.py`) |
| **Config Exports** | Deck Studio & Pixel Studio JSON exports contain layout/visual preferences only (zero secrets/tokens/host paths) | **Verified** |

**Open Critical/High Security Defects:** **0** (all code-level security gates pass; physical-device revocation/rotation confirmation remains tracked in RB-03).
