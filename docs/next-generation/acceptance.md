# Verification, Acceptance Criteria & Delivery Gates

- **Status Vocabulary (Truthful Reporting Only):** `Proposed` | `In progress` | `Implemented-unverified` | `Verified` | `Blocked` | `Deferred`
- **Invariant:** Never mark a feature `Verified` from UI mockups, unit mocks, or Linux-only runs. Physical Mac + Android + BLE checks are required for hardware gates.

---

## 1. Automated Verification Matrix

| Layer | Required Automated Tests | Command / Tooling |
| :--- | :--- | :--- |
| **Context & Rules** | Pure precedence (`lock > safety > meeting/focus > active app > idle`), debounce, fake clock, explanation strings, planned vs observed timeline, overlap, DST transitions | `.venv/bin/pytest tests/test_context_*.py tests/test_desk_rules.py` |
| **Security & Actions** | Schema bounds, enum validation, stale `context_revision`, unauthorized device scope (`TV`/`A17` denied), expired/revoked token, duplicate `request_id` (same & conflicting payload), timeout, cancellation, crash recovery `unknown`, command/path injection fuzzing, zero `agent.approve` actions | `.venv/bin/pytest tests/test_security_*.py tests/test_actions_*.py` |
| **Protocol & Privacy** | Python ↔ Kotlin golden wire fixtures, version negotiation (`v1` & `v0`), stream sequence monotonicity, gap resync, duplicate delta ignore, oversize/malformed frame rejection, **wire-level privacy assertion** (encoded TV/LED JSON contains zero private strings) | `.venv/bin/pytest tests/test_protocol_v1.py` + Gradle `:desk:testDebugUnitTest` |
| **Notifications** | Posted/updated/removed/expired lifecycle, dedup grouping, source-key reuse, per-package opt-in/revoke, `ack != dismiss`, source dismiss denied, Focus hold without exit burst, offline resync, self-loop suppression | `.venv/bin/pytest tests/test_notifications.py` + Gradle `:desk:testDebugUnitTest` |
| **Migrations & Storage** | `desk_os.json` v1 → v2 backup & migration preserving pairings/scenes/layouts, SQLite rollback, bounded retention pruning, token log redaction | `.venv/bin/pytest tests/test_migrations.py` |
| **BLE & Legacy Regression** | `swnd = 1` invariant, Slot 1↔2 Flash double-buffer, Slot 3 RAM alert restore, OTA blocked, existing StandBy pages, Android Host & Remote roles, offline transcription | `.venv/bin/pytest -q tests/` + Gradle `:desk:testDebugUnitTest :intelligence:testDebugUnitTest` |

---

## 2. Provisional Performance & Thermal Budgets (Validate on Hardware)

| Metric | Provisional Target | Measurement Method |
| :--- | :---: | :--- |
| Foreground app → Flip5 profile settle (after 300ms debounce) | `< 1.0 s` (p95) | Timestamped Mac `NSWorkspace` event → Flip5 Compose render log (N ≥ 20 switches) |
| Event delivery on healthy local Wi-Fi (excluding task duration) | `< 1.0 s` (p95) | Hub emit timestamp → A17/Flip5 receipt timestamp (N ≥ 50 events) |
| Timeline delta update | Zero full-screen flicker; scroll anchor preserved | Compose UI test + physical A17 scroll check |
| Idle thermal & battery impact | No runaway CPU/heat; OLED pixel drift + night dim active | 2-hour desk session on SM-A175F & Flip5 recording battery temp & CPU% |

---

## 3. Physical Hardware Acceptance Script (Slice 1 & P1–P6)

1. **Pairing & Least Privilege:** Pair A17 (Info) and Flip5 (Scoped Control) via 6-digit code + TLS fingerprint match; pair browser `/display` (Room-Safe). Inspect packets/logs to confirm zero private titles on browser. Revoke Flip5 → verify immediate disconnect and denial.
2. **Context Switching:** Re-pair Flip5 with `developer.task.run`. Switch Mac foreground between Android Studio, Safari, Meeting app, and Idle. Verify Flip5 profile & explanation update without jitter; test Profile Lock.
3. **End-to-End Task Execution:** Tap **Run tests** on Flip5 for registered Flutter workspace. Verify Pending → Running → Passed/Failed on Flip5, A17 Dev + Timeline, LED Slot 3 flash + scene restore, and single Inbox alert. Test Cancel, app switch mid-tap (`stale_context`), and Wi-Fi drop/reconnect (no duplicate run).
4. **Notifications & Focus (P3):** Opt in one test messaging app; verify private body redacted on LAN, `Ack` does not dismiss on phone, Focus holds normal alerts without burst on exit.
5. **Accessibility, Orientation & Endurance (P6):** Rotate A17 portrait ↔ landscape, test large system font (`1.3×`), TalkBack labels, ≥48dp touch targets, Red Night mode, and 2-hour charging temperature.
6. **Offline AI & BLE Regression:** Verify Sherpa-ONNX live captions in Airplane Mode with explicit consent/stop/delete, and verify physical 64×64 LED BLE upload/reconnect with zero flicker.
7. **Upgrade & Rollback Rehearsal:** Upgrade from `v4.6.0` settings backup; verify rollback via feature flag preserves read-only sync without re-enabling plaintext control.
