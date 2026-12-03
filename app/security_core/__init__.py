"""
LOY Studio Next-Generation P1 Security Core (docs/next-generation/adrs/ADR-001-transport-auth.md).

Additive security primitives that complement `app/security.py` without breaking existing imports:
- Local ECDSA P-256 TLS identity, SPKI pinning, renewal, QR pairing URI, and SPKI-bound SAS.
- Per-device capability scopes, privacy classes, server-side state projection, and v4 -> v5 migration.
- Per-IP pairing rate limiting and token log redaction.
"""
from __future__ import annotations

from app.security_core.pairing import PairingRateLimiter, redact_secrets
from app.security_core.scopes import (
    ALL_SCOPES,
    PRIVACY_PERSONAL,
    PRIVACY_ROOM_SAFE,
    SCOPE_ADMIN_REMOTE,
    SCOPE_CONTROL_DECK,
    SCOPE_CONTROL_SCENE,
    SCOPE_DEV_TASK_RUN,
    SCOPE_NOTIF_ACK,
    SCOPE_NOTIF_DISMISS_SOURCE,
    SCOPE_NOTIF_PUBLISH,
    SCOPE_READ_PERSONAL,
    SCOPE_READ_ROOM_SAFE,
    clean_scopes,
    default_scopes_for_kind,
    device_has_scope,
    device_privacy_class,
    migrate_desk_os_file,
    project_state_for_device,
)
from app.security_core.tls import (
    HubTlsIdentity,
    build_local_client_ssl_context,
    build_pairing_qr_uri,
    compute_spki_sas,
    ensure_hub_tls_identity,
    extract_spki_sha256,
    parse_pairing_qr_uri,
)

__all__ = [
    "ALL_SCOPES",
    "HubTlsIdentity",
    "PRIVACY_PERSONAL",
    "PRIVACY_ROOM_SAFE",
    "PairingRateLimiter",
    "SCOPE_ADMIN_REMOTE",
    "SCOPE_CONTROL_DECK",
    "SCOPE_CONTROL_SCENE",
    "SCOPE_DEV_TASK_RUN",
    "SCOPE_READ_PERSONAL",
    "SCOPE_READ_ROOM_SAFE",
    "build_pairing_qr_uri",
    "clean_scopes",
    "compute_spki_sas",
    "default_scopes_for_kind",
    "device_has_scope",
    "device_privacy_class",
    "ensure_hub_tls_identity",
    "extract_spki_sha256",
    "migrate_desk_os_file",
    "parse_pairing_qr_uri",
    "project_state_for_device",
    "redact_secrets",
]
