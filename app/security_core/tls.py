"""
Local hub TLS identity, SPKI fingerprint extraction, QR pairing URI, and SPKI-bound SAS.

Uses system `openssl` CLI (no extra Python crypto dependencies) to generate an ECDSA P-256
self-signed certificate valid for 397 days with `0o600` private key permissions.
"""
from __future__ import annotations

import _ssl
import base64
import datetime as dt
import hashlib
import hmac
import ipaddress
import os
import secrets
import shutil
import socket
import ssl
import subprocess
import time
from dataclasses import dataclass
from pathlib import Path
from typing import Dict, Iterable, List, Optional
from urllib.parse import parse_qs, urlencode, urlsplit

CERT_VALID_DAYS = 397
RENEWAL_WINDOW_DAYS = 30
PAIRING_QR_TTL_S = 120


def _stdlib_ssl_context_cls():
    """Return the unpatched stdlib OpenSSL SSLContext class without mutating global ssl state."""
    if ssl.SSLContext.__module__.startswith("truststore"):
        try:
            from truststore._api import _original_SSLContext  # type: ignore

            return _original_SSLContext
        except Exception:
            pass
    return ssl.SSLContext


def _new_openssl_context(protocol: int) -> ssl.SSLContext:
    """Create a genuine OpenSSL SSLContext with TLSv1.2+ and zero global monkeypatch races."""
    cls = _stdlib_ssl_context_cls()
    ctx = cls(protocol)
    _ssl._SSLContext.minimum_version.__set__(ctx, ssl.TLSVersion.TLSv1_2)
    return ctx


def build_local_client_ssl_context(cert_path: Path) -> ssl.SSLContext:
    """
    Build a strict OpenSSL client SSLContext that trusts ONLY the local hub certificate
    at `cert_path`, with full certificate validation and hostname/IP verification enabled.
    """
    ctx = _new_openssl_context(ssl.PROTOCOL_TLS_CLIENT)
    _ssl._SSLContext.verify_mode.__set__(ctx, ssl.CERT_REQUIRED)
    _ssl._SSLContext.check_hostname.__set__(ctx, True)
    ctx.load_verify_locations(cafile=str(cert_path))
    return ctx


@dataclass(frozen=True)
class HubTlsIdentity:
    cert_path: Path
    key_path: Path
    spki_sha256: str
    not_after_ts: Optional[int] = None
    next_spki_sha256: Optional[str] = None

    def needs_renewal(self, now_ts: Optional[float] = None) -> bool:
        if self.not_after_ts is None:
            return False
        now = time.time() if now_ts is None else now_ts
        return (self.not_after_ts - now) <= (RENEWAL_WINDOW_DAYS * 86400)

    def build_ssl_context(self) -> ssl.SSLContext:
        ctx = _new_openssl_context(ssl.PROTOCOL_TLS_SERVER)
        ctx.load_cert_chain(certfile=str(self.cert_path), keyfile=str(self.key_path))
        return ctx


def _openssl_bin() -> str:
    path = shutil.which("openssl")
    if not path:
        raise RuntimeError("openssl binary is required for local TLS identity generation")
    return path


def _sanitize_san_entries(hosts: Iterable[str]) -> List[str]:
    entries: List[str] = ["DNS:localhost", "IP:127.0.0.1", "IP:::1"]
    seen = set(entries)
    for raw in hosts:
        h = str(raw or "").strip()
        if not h:
            continue
        try:
            ip = ipaddress.ip_address(h)
            entry = f"IP:{ip}"
        except ValueError:
            # Allow only safe hostname characters in SAN DNS entries
            if all(ch.isalnum() or ch in ".-" for ch in h) and len(h) <= 120:
                entry = f"DNS:{h}"
            else:
                continue
        if entry not in seen:
            seen.add(entry)
            entries.append(entry)
    return entries


def extract_spki_sha256(cert_path: Path) -> str:
    """Return `sha256/<base64>` of the certificate's SubjectPublicKeyInfo (DER)."""
    openssl = _openssl_bin()
    pubkey_pem = subprocess.check_output(
        [openssl, "x509", "-in", str(cert_path), "-pubkey", "-noout"],
        stderr=subprocess.DEVNULL,
        timeout=5,
    )
    spki_der = subprocess.check_output(
        [openssl, "pkey", "-pubin", "-outform", "DER"],
        input=pubkey_pem,
        stderr=subprocess.DEVNULL,
        timeout=5,
    )
    digest = hashlib.sha256(spki_der).digest()
    return "sha256/" + base64.b64encode(digest).decode("ascii")


def _extract_not_after_ts(cert_path: Path) -> Optional[int]:
    openssl = _openssl_bin()
    try:
        out = subprocess.check_output(
            [openssl, "x509", "-in", str(cert_path), "-enddate", "-noout"],
            text=True,
            stderr=subprocess.DEVNULL,
            timeout=5,
        ).strip()
        # Format: notAfter=Jan  1 00:00:00 2028 GMT
        if "=" in out:
            raw = out.split("=", 1)[1].strip()
            parsed = dt.datetime.strptime(raw, "%b %d %H:%M:%S %Y %Z").replace(tzinfo=dt.timezone.utc)
            return int(parsed.timestamp())
    except Exception:
        return None
    return None


def _generate_self_signed_ecdsa(
    cert_path: Path, key_path: Path, san_hosts: Iterable[str], *, reuse_key: bool = False
) -> None:
    """Write a new self-signed certificate. With reuse_key, re-issue it for the existing key:
    the SPKI fingerprint that paired displays pin stays the same, only the validity moves."""
    openssl = _openssl_bin()
    cert_path.parent.mkdir(parents=True, exist_ok=True)
    san_value = ",".join(_sanitize_san_entries(san_hosts))
    tmp_key = key_path.with_suffix(".key.tmp")
    tmp_crt = cert_path.with_suffix(".crt.tmp")
    key_args = (
        ["-key", str(key_path)] if reuse_key
        else ["-newkey", "ec", "-pkeyopt", "ec_paramgen_curve:prime256v1", "-keyout", str(tmp_key)]
    )
    try:
        subprocess.check_call(
            [
                openssl, "req", "-x509",
                *key_args,
                "-nodes",
                "-sha256",
                "-days", str(CERT_VALID_DAYS),
                "-subj", "/CN=LOY Studio Local Hub",
                "-addext", f"subjectAltName={san_value}",
                "-addext", "basicConstraints=critical,CA:FALSE",
                "-addext", "keyUsage=critical,digitalSignature,keyEncipherment",
                "-addext", "extendedKeyUsage=serverAuth",
                "-out", str(tmp_crt),
            ],
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
            timeout=15,
        )
        os.chmod(tmp_crt, 0o644)
        if not reuse_key:
            os.chmod(tmp_key, 0o600)
            tmp_key.replace(key_path)
        tmp_crt.replace(cert_path)
    finally:
        for p in (tmp_key, tmp_crt):
            if p.exists():
                try:
                    p.unlink()
                except OSError:
                    pass


def ensure_hub_tls_identity(
    tls_dir: Path,
    *,
    san_hosts: Optional[Iterable[str]] = None,
) -> HubTlsIdentity:
    """Load or generate the local hub ECDSA P-256 TLS keypair and return its SPKI identity."""
    tls_dir = Path(tls_dir)
    cert_path = tls_dir / "hub.crt"
    key_path = tls_dir / "hub.key"
    hosts = list(san_hosts or [])
    hostname = socket.gethostname()
    if hostname:
        hosts.append(hostname)
        if not hostname.endswith(".local"):
            hosts.append(f"{hostname}.local")
    if not cert_path.exists() or not key_path.exists():
        _generate_self_signed_ecdsa(cert_path, key_path, hosts)
    else:
        os.chmod(key_path, 0o600)
        not_after = _extract_not_after_ts(cert_path)
        if not_after is None or (not_after - time.time()) <= RENEWAL_WINDOW_DAYS * 86400:
            # Expired, expiring within the renewal window, or unreadable: re-issue for the same key.
            _generate_self_signed_ecdsa(cert_path, key_path, hosts, reuse_key=True)

    spki = extract_spki_sha256(cert_path)
    not_after = _extract_not_after_ts(cert_path)
    next_crt = tls_dir / "hub.next.crt"
    next_spki = extract_spki_sha256(next_crt) if next_crt.exists() else None
    return HubTlsIdentity(
        cert_path=cert_path,
        key_path=key_path,
        spki_sha256=spki,
        not_after_ts=not_after,
        next_spki_sha256=next_spki,
    )


def build_pairing_qr_uri(
    host: str,
    port: int,
    spki_sha256: str,
    *,
    ttl_s: int = PAIRING_QR_TTL_S,
    now_ts: Optional[float] = None,
    nonce: Optional[str] = None,
) -> Dict[str, object]:
    """Build an out-of-band pairing QR URI committing to the hub's SPKI fingerprint."""
    if not spki_sha256.startswith("sha256/"):
        raise ValueError("spki_sha256 must start with 'sha256/'")
    now = int(time.time() if now_ts is None else now_ts)
    exp = now + max(15, min(300, int(ttl_s)))
    pair_nonce = nonce or secrets.token_urlsafe(16)
    query = urlencode({
        "host": str(host).strip(),
        "port": int(port),
        "spki": spki_sha256,
        "nonce": pair_nonce,
        "exp": exp,
    })
    return {
        "uri": f"loy-pair://v1?{query}",
        "host": str(host).strip(),
        "port": int(port),
        "spki": spki_sha256,
        "nonce": pair_nonce,
        "expiresAt": exp,
    }


def parse_pairing_qr_uri(uri: str, *, now_ts: Optional[float] = None) -> Dict[str, object]:
    """Parse and validate a `loy-pair://v1` URI. Raises ValueError if malformed or expired."""
    parts = urlsplit(str(uri or "").strip())
    if parts.scheme != "loy-pair" or parts.netloc != "v1":
        raise ValueError("Unsupported pairing URI scheme or version")
    qs = parse_qs(parts.query, strict_parsing=True)
    host = (qs.get("host") or [""])[0].strip()
    spki = (qs.get("spki") or [""])[0].strip()
    nonce = (qs.get("nonce") or [""])[0].strip()
    try:
        port = int((qs.get("port") or ["0"])[0])
        exp = int((qs.get("exp") or ["0"])[0])
    except ValueError as exc:
        raise ValueError("Invalid port or expiry in pairing URI") from exc
    if not host or not (1 <= port <= 65535) or not spki.startswith("sha256/") or len(nonce) < 16:
        raise ValueError("Missing or invalid pairing URI fields")
    now = int(time.time() if now_ts is None else now_ts)
    if exp < now:
        raise ValueError("Pairing QR code has expired")
    return {"host": host, "port": port, "spki": spki, "nonce": nonce, "expiresAt": exp}


def compute_spki_sas(
    join_id: str,
    spki_sha256: str,
    client_nonce: str,
    server_nonce: str,
) -> str:
    """
    Compute a 6-digit Short Authentication String (SAS) cryptographically bound to the
    hub's SPKI fingerprint and both pairing nonces. A MITM substituting a different TLS cert
    produces a different 6-digit code, failing out-of-band visual verification.
    """
    if not join_id or not spki_sha256.startswith("sha256/") or not client_nonce or not server_nonce:
        raise ValueError("join_id, spki_sha256, client_nonce, and server_nonce are required")
    msg = f"{spki_sha256}|{client_nonce}|{server_nonce}".encode("utf-8")
    mac = hmac.new(join_id.encode("utf-8"), msg, hashlib.sha256).digest()
    num = int.from_bytes(mac[:4], "big") % 900_000 + 100_000
    return f"{num:06d}"
