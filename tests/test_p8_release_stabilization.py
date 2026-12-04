"""P8 Release Stabilization — RB-07 backup exclusions, release flag profiles, migration/rollback & JS syntax tests."""
from __future__ import annotations

import json
import xml.etree.ElementTree as ET
from pathlib import Path

import pytest

from app.migration import migrate_data_dir, rollback_data_dir
from app.release_config import (
    EXPERIMENTAL_FLAGS,
    OPTIONAL_INTELLIGENCE_FLAGS,
    RELEASE_VERSION,
    STANDARD_RELEASE_FLAGS,
    resolve_release_flags,
)

REPO_ROOT = Path(__file__).resolve().parent.parent


def test_rb07_android_backup_exclusions_cover_stable_and_nextgen_vaults():
    """RB-07: Both data_extraction_rules.xml and full_backup_content.xml MUST exclude Next-Gen prefs & vaults."""
    required = {"desk_panel_secrets.xml", "desk_panel_secrets_next.xml", "desk_panel_next.xml"}

    der_path = REPO_ROOT / "mobile/android/app/src/main/res/xml/data_extraction_rules.xml"
    der = ET.parse(der_path).getroot()
    for section in ("cloud-backup", "device-transfer"):
        node = der.find(section)
        assert node is not None
        excluded = {el.attrib.get("path") for el in node.findall("exclude") if el.attrib.get("domain") == "sharedpref"}
        assert required.issubset(excluded), f"Missing exclusions in {section}: {required - excluded}"

    fbc_path = REPO_ROOT / "mobile/android/app/src/main/res/xml/full_backup_content.xml"
    fbc = ET.parse(fbc_path).getroot()
    excluded_fbc = {el.attrib.get("path") for el in fbc.findall("exclude") if el.attrib.get("domain") == "sharedpref"}
    assert required.issubset(excluded_fbc), f"Missing exclusions in full_backup_content.xml: {required - excluded_fbc}"


def test_release_config_standard_default_and_never_auto_enables_experimental():
    from app import server as srv
    from app.release_config import apply_release_profile_to_env

    version_txt = (REPO_ROOT / "VERSION").read_text(encoding="utf-8").strip()
    assert RELEASE_VERSION == version_txt
    assert srv.APP_VERSION == RELEASE_VERSION

    # The explicit 'legacy' profile keeps ALL flags OFF
    legacy = resolve_release_flags("legacy", env={})
    assert all(v == "0" for v in legacy.values())
    # 'nextgen_rc' is an old name for the default 'standard' profile
    assert resolve_release_flags("nextgen_rc", env={}) == resolve_release_flags(env={})

    # 'nextgen_rc' enables standard release flags only; optional intelligence OFF unless requested; experimental ALWAYS OFF
    rc = resolve_release_flags("nextgen_rc", enable_local_intelligence=False, env={})
    for f in STANDARD_RELEASE_FLAGS:
        assert rc[f] == "1", f"Expected {f}=1 in nextgen_rc"
    for f in OPTIONAL_INTELLIGENCE_FLAGS:
        assert rc[f] == "0", f"Expected optional {f}=0 when intelligence disabled"
    for f in EXPERIMENTAL_FLAGS:
        assert rc[f] == "0", f"Experimental flag {f} MUST NEVER auto-enable"

    rc_ai = resolve_release_flags("nextgen_rc", enable_local_intelligence=True, env={})
    for f in OPTIONAL_INTELLIGENCE_FLAGS:
        assert rc_ai[f] == "1"
    for f in EXPERIMENTAL_FLAGS:
        assert rc_ai[f] == "0"

    # Fail-closed security dependency check: disabling SECURITY or TLS disables dependent capabilities
    unsafe = resolve_release_flags(
        "nextgen_rc",
        enable_local_intelligence=True,
        env={"LOY_NEXTGEN_TLS": "0"},
    )
    assert unsafe["LOY_NEXTGEN_ACTIONS"] == "0"
    assert unsafe["LOY_NEXTGEN_DEV_TASKS"] == "0"
    assert unsafe["LOY_NEXTGEN_ASSISTANT"] == "0"
    assert unsafe["LOY_NEXTGEN_AUDIO_INTELLIGENCE"] == "0"

    # Startup helper applies LOY_RELEASE_PROFILE cleanly into env mapping
    fake_env = {"LOY_RELEASE_PROFILE": "nextgen_rc", "LOY_ENABLE_LOCAL_INTELLIGENCE": "1"}
    apply_release_profile_to_env(fake_env)
    assert fake_env["LOY_NEXTGEN_SECURITY"] == "1"
    assert fake_env["LOY_NEXTGEN_ASSISTANT"] == "1"
    assert fake_env["LOY_EXPERIMENTAL_NATIVE_TOUCHBAR"] == "0"


def test_safe_migration_preserves_user_content_strips_tokens_and_rolls_back(tmp_path):
    src = tmp_path / "loy_v46"
    dst = tmp_path / "loy_v50"
    src.mkdir()
    (src / "user_gifs").mkdir()
    (src / "user_gifs" / "custom_wave.gif").write_bytes(b"GIF89a_CUSTOM_ART")
    (src / "deck_studio.json").write_text(json.dumps({"revision": 3, "profiles": {"vscode": {}}}), encoding="utf-8")
    (src / "workspaces.json").write_text(json.dumps({
        "workspaces": [{
            "id": "ws_1",
            "name": "DemoFlutter",
            "trusted": True,
            "flutter_bin_sha256": "deadbeef1234",
            "binary_sha256": "cafebabe5678",
        }]
    }), encoding="utf-8")
    (src / "desk_os.json").write_text(json.dumps({
        "schemaVersion": 1,
        "scene": "coding",
        "password": "legacy_plaintext_pwd",
        "customScenes": [{"id": "deep", "label": "Deep Work"}],
        "displays": [
            {"id": "d1", "name": "Flip5", "kind": "android", "token": "RAW_SECRET_TOKEN", "tokenHash": "OLD_HASH"},
        ],
    }), encoding="utf-8")

    # Pre-populate target with a sentinel file to verify backup + rollback
    dst.mkdir()
    (dst / "sentinel.txt").write_text("original_target_state", encoding="utf-8")

    # Overlapping directories (same, nested child, parent) MUST be refused
    with pytest.raises(ValueError):
        migrate_data_dir(src, src)
    with pytest.raises(ValueError):
        migrate_data_dir(src, src / "nested_child")
    with pytest.raises(ValueError):
        migrate_data_dir(src, dst, backup_root=dst / "inside_target")

    res = migrate_data_dir(src, dst)
    assert res["ok"] is True
    assert res["backup_dir"] is not None
    assert res["displays_requiring_repairing"] == 1
    assert res["workspaces_requiring_reapproval"] == 1
    assert (dst / "user_gifs" / "custom_wave.gif").read_bytes() == b"GIF89a_CUSTOM_ART"
    assert json.loads((dst / "deck_studio.json").read_text())["revision"] == 3

    # Migrated workspaces MUST have execution trust reset and binary hashes stripped
    migrated_ws = json.loads((dst / "workspaces.json").read_text())["workspaces"][0]
    assert migrated_ws["trusted"] is False
    assert "flutter_bin_sha256" not in migrated_ws and "binary_sha256" not in migrated_ws

    migrated_desk = json.loads((dst / "desk_os.json").read_text())
    assert migrated_desk["schemaVersion"] == 2
    assert "password" not in migrated_desk
    assert migrated_desk["customScenes"][0]["id"] == "deep"
    assert migrated_desk["displays"] == [] and res["displays_to_pair_again"] == ["Flip5"]
    assert "RAW_SECRET_TOKEN" not in (dst / "desk_os.json").read_text()

    # Rollback restores exact pre-migration target directory
    rb = rollback_data_dir(dst, Path(res["backup_dir"]))
    assert rb["ok"] is True
    assert (dst / "sentinel.txt").read_text() == "original_target_state"
    assert not (dst / "user_gifs").exists()


def test_migration_rejects_symlinks_corrupted_backups_and_preserves_data_on_copy_failure(tmp_path, monkeypatch):
    import shutil as _shutil

    src = tmp_path / "src_sym"
    dst = tmp_path / "dst_safe"
    src.mkdir()
    (src / "desk_os.json").write_text(json.dumps({"scene": "coding"}), encoding="utf-8")
    dst.mkdir()
    (dst / "desk_os.json").write_text(json.dumps({"scene": "focus"}), encoding="utf-8")

    # 1. Unsafe symlink inside source MUST be rejected without touching dst
    secret_outside = tmp_path / "outside_secret.txt"
    secret_outside.write_text("do-not-copy", encoding="utf-8")
    (src / "user_gifs").mkdir()
    (src / "user_gifs" / "evil_link.gif").symlink_to(secret_outside)
    with pytest.raises(ValueError, match="symlink"):
        migrate_data_dir(src, dst)
    assert json.loads((dst / "desk_os.json").read_text())["scene"] == "focus"
    (src / "user_gifs" / "evil_link.gif").unlink()
    (src / "user_gifs" / "ok.gif").write_bytes(b"GIF89a")

    # 2. Interrupted / failing copy during staging MUST preserve original dst intact
    def _boom(*_a, **_kw):
        raise OSError("disk full during copy")

    monkeypatch.setattr(_shutil, "copy2", _boom)
    with pytest.raises(OSError, match="disk full"):
        migrate_data_dir(src, dst)
    assert json.loads((dst / "desk_os.json").read_text())["scene"] == "focus"

    # 3. Corrupted backup JSON or empty backup MUST be rejected before touching dst
    bad_bkp = tmp_path / "corrupted_bkp"
    bad_bkp.mkdir()
    (bad_bkp / "desk_os.json").write_text("{corrupted json!!!", encoding="utf-8")
    with pytest.raises(ValueError, match="Corrupted"):
        rollback_data_dir(dst, bad_bkp)
    assert json.loads((dst / "desk_os.json").read_text())["scene"] == "focus"

    empty_bkp = tmp_path / "empty_bkp"
    empty_bkp.mkdir()
    with pytest.raises(ValueError, match="empty"):
        rollback_data_dir(dst, empty_bkp)
    assert json.loads((dst / "desk_os.json").read_text())["scene"] == "focus"


def test_migration_against_real_workspace_and_desk_schemas(tmp_path, monkeypatch):
    """Round-trip through the real writers/readers: WorkspaceRegistry.save() -> migrate -> WorkspaceRegistry.load(),
    and a DeskOS-written desk_os.json -> migrate -> DeskOS.load()."""
    from app.actions import workspaces as W
    from app.actions.workspaces import WorkspaceRegistry
    from app.desk_os import DeskOS

    src, dst = tmp_path / "old", tmp_path / "new"
    src.mkdir()
    proj = tmp_path / "proj"
    proj.mkdir()
    (proj / "pubspec.yaml").write_text("name: demo\n", encoding="utf-8")
    fake_bin = tmp_path / "flutter"
    fake_bin.write_bytes(b"#!/bin/sh\n")
    monkeypatch.setattr(W, "validate_flutter_workspace", lambda p, explicit_bin=None: (True, None, str(fake_bin), None))

    reg = WorkspaceRegistry(src / "workspaces.json")
    rec = reg.register(str(proj), name="Demo", trusted=True)
    assert rec.trusted and rec.trusted_bin_sha256
    raw_ws = json.loads((src / "workspaces.json").read_text())["workspaces"][0]
    assert raw_ws["trusted_bin_sha256"]  # the field name the registry really writes

    desk = DeskOS(src / "desk_os.json", "Mac", lambda *a, **k: None)
    desk.displays = [{"id": "d1", "name": "Flip5", "kind": "android", "role": "display", "tokenHash": "h" * 64}]
    desk.save()
    (src / "local_library.json").write_text(json.dumps([{"id": "art_1", "name": "Wave", "frames": []}]), encoding="utf-8")
    (src / ".lan_auth.json").write_text("{}", encoding="utf-8")
    (src / ".github_token").write_text("ghp_x", encoding="utf-8")

    res = migrate_data_dir(src, dst)

    out_ws = json.loads((dst / "workspaces.json").read_text())["workspaces"][0]
    assert "trusted_bin_sha256" not in out_ws and out_ws["trusted"] is False
    assert out_ws["workspace_id"] == rec.workspace_id and out_ws["root_path"] == rec.root_path
    loaded = WorkspaceRegistry(dst / "workspaces.json").get(rec.workspace_id)
    assert loaded is not None and loaded.trusted is False and loaded.trusted_bin_sha256 is None

    assert res["displays_to_pair_again"] == ["Flip5"]
    desk2 = DeskOS(dst / "desk_os.json", "Mac", lambda *a, **k: None)
    assert desk2.displays == []
    assert "local_library.json" in res["copied_files"]
    assert json.loads((dst / "local_library.json").read_text())[0]["id"] == "art_1"
    assert not (dst / ".lan_auth.json").exists() and not (dst / ".github_token").exists()


def test_migration_cli(tmp_path, capsys):
    from app.migration import main

    src, dst = tmp_path / "a", tmp_path / "b"
    src.mkdir()
    (src / "smart_config.json").write_text("{}", encoding="utf-8")
    assert main(["--from", str(src), "--to", str(dst)]) == 0
    assert json.loads(capsys.readouterr().out)["copied_files"] == ["smart_config.json"]


def test_desktop_and_headless_start_with_the_same_features():
    """B6: no profile set -> the standard feature set, the same for desktop_app.py and app/server.py."""
    from app.release_config import Features, apply_release_profile_to_env

    env: dict = {}
    resolved = apply_release_profile_to_env(env)
    assert env["LOY_RELEASE_PROFILE"] == "standard"
    assert all(resolved[f] == "1" for f in STANDARD_RELEASE_FLAGS)
    assert all(resolved[f] == "0" for f in OPTIONAL_INTELLIGENCE_FLAGS + EXPERIMENTAL_FLAGS)
    feats = Features.from_env(env)
    assert feats.security and feats.tls and feats.actions and feats.dev_tasks and feats.deck_studio and feats.pixel_display
    assert not (feats.audio_intelligence or feats.assistant or feats.native_touchbar or feats.device_schedule)

    # Old env flags keep working: an explicit 0 turns one feature off, 1 opts in, unknown profiles fall back.
    env = {"LOY_NEXTGEN_PIXEL_DISPLAY": "0", "LOY_EXPERIMENTAL_NATIVE_TOUCHBAR": "1", "LOY_RELEASE_PROFILE": "bogus"}
    apply_release_profile_to_env(env)
    feats = Features.from_env(env)
    assert not feats.pixel_display and feats.native_touchbar and env["LOY_RELEASE_PROFILE"] == "standard"

    for path in ("desktop_app.py", "app/server.py"):
        assert "nextgen_rc" not in (REPO_ROOT / path).read_text(encoding="utf-8"), path


def test_features_fail_closed_in_one_place():
    from app.release_config import Features

    assert Features(actions=True, dev_tasks=True, deck_studio=True).normalized() == Features()
    assert Features.from_env({}, notifications=True).notifications is False  # needs events
    assert Features.from_env({}, security=True, audio_intelligence=True, meeting_intelligence=True).meeting_intelligence
    on = Features.from_env({}, security=True, tls=True, actions=True, context=True, deck_studio=True, assistant=True)
    assert on.deck_studio and on.assistant
    assert not Features.from_env({}, security=True, tls=True, deck_studio=True).deck_studio  # needs actions + context
