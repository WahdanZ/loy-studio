# LOY Studio `v4.6.x → v5.0.0-rc.1` — Migration & Rollback Guide

## Guarantees
- **Non-Destructive:** `app/migration.py` (`migrate_data_dir`) refuses in-place migration (`source_dir == target_dir`) and NEVER modifies your existing `~/Library/Application Support/LOY Studio` installation.
- **Preserved User Content:** Scenes, custom scenes, automation rules, timer preferences, `deck_studio.json`, `work_schedule.json`, `workspaces.json`, `pixel_config.json`, `smart_config.json`, and `user_gifs/`.
- **Credential Hygiene:** Strips all legacy plaintext passwords, raw auth tokens, and `tokenHash` entries from `desk_os.json` and marks migrated paired displays with `"requiresRepairing": true` so devices re-pair over SPKI-pinned TLS/SAS (`joinWithSas`).
- **Automatic Timestamped Backup & Deterministic Rollback:** If `target_dir` already exists, a full backup is created before writing; `rollback_data_dir(target_dir, backup_dir)` restores the exact prior state.

## Safe Migration Procedure (Isolated Target First)
```bash
.venv/bin/python -c '
from pathlib import Path
from app.migration import migrate_data_dir
res = migrate_data_dir(
    Path.home() / "Library/Application Support/LOY Studio",
    Path.home() / "Library/Application Support/LOY Studio Next",
)
print(res)
'
```

## Rollback Procedure
```bash
.venv/bin/python -c '
from pathlib import Path
from app.migration import rollback_data_dir
print(rollback_data_dir(
    Path.home() / "Library/Application Support/LOY Studio Next",
    Path("<backup_dir_printed_above>"),
))
'
```
Your stable `v4.6.0` Mac installation (`~/Library/Application Support/LOY Studio`, port `18420`) and stable Android app (`io.github.wahdanz.loystudio`) remain untouched throughout.
