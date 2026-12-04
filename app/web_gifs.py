"""
Web GIF search and safe download (public HTTPS hosts only, size-capped) plus resizing for the panel.
"""
import asyncio
import io
import ipaddress
import math
import socket
import urllib.parse
from typing import Any, Dict, List

from aiohttp import ClientSession, ClientTimeout, web
from PIL import Image, ImageSequence

def _resize_gif_bytes(raw_gif: bytes, width: int, height: int, max_frames: int = 36) -> bytes:
    """Resize an arbitrary web GIF down to (width, height) for fast BLE transfer."""
    with Image.open(io.BytesIO(raw_gif)) as img:
        frames_out: List[Image.Image] = []
        durations: List[int] = []
        total = getattr(img, "n_frames", 1)
        step = max(1, math.ceil(total / max_frames))
        for idx, frame in enumerate(ImageSequence.Iterator(img)):
            if idx % step != 0:
                continue
            dur = int(frame.info.get("duration", 100)) * step
            durations.append(max(40, min(2000, dur)))
            rgb = frame.convert("RGB")
            # Center-crop to square/target aspect ratio before resizing
            src_w, src_h = rgb.size
            target_ratio = width / height
            src_ratio = src_w / max(1, src_h)
            if src_ratio > target_ratio:
                new_w = int(src_h * target_ratio)
                left = (src_w - new_w) // 2
                rgb = rgb.crop((left, 0, left + new_w, src_h))
            else:
                new_h = int(src_w / target_ratio)
                top = (src_h - new_h) // 2
                rgb = rgb.crop((0, top, src_w, top + new_h))
            resized = rgb.resize((width, height), Image.Resampling.BILINEAR)
            frames_out.append(resized.convert("P", palette=Image.Palette.ADAPTIVE))
        if not frames_out:
            raise ValueError("GIF contained no readable frames")
        buf = io.BytesIO()
        frames_out[0].save(
            buf,
            format="GIF",
            save_all=True,
            append_images=frames_out[1:],
            duration=durations if len(durations) > 1 else durations[0],
            loop=0,
            disposal=2,
        )
        return buf.getvalue()


async def handle_gif_search(req: web.Request) -> web.Response:
    """
    Opt-in online GIF search (Tenor or GIPHY). Zero outbound requests unless explicitly called.
    Query params: q, provider (tenor|giphy), api_key (optional for tenor v1), limit (default 12).
    """
    q = (req.query.get("q") or "").strip()
    provider = (req.query.get("provider") or "wikimedia").lower()
    api_key = (req.query.get("api_key") or "").strip()
    limit = max(1, min(24, int(req.query.get("limit", "12"))))

    timeout = ClientTimeout(total=12)
    results: List[Dict[str, Any]] = []
    headers = {"User-Agent": "LOYStudio/1.0 (local offline pixel controller)"}
    try:
        async with ClientSession(timeout=timeout, headers=headers) as session:
            if provider == "wikimedia":
                search_term = f"{q} animation" if q else "pixel art animation"
                params = {
                    "action": "query",
                    "generator": "search",
                    "gsrsearch": f"filetype:bitmap {search_term} gif",
                    "gsrnamespace": "6",
                    "gsrlimit": str(min(30, limit * 2)),
                    "prop": "imageinfo",
                    "iiprop": "url|mime|size",
                    "format": "json",
                }
                async with session.get("https://commons.wikimedia.org/w/api.php", params=params) as resp:
                    data = await resp.json()
                    pages = (data.get("query") or {}).get("pages") or {}
                    for page in pages.values():
                        ii = (page.get("imageinfo") or [{}])[0]
                        url = ii.get("url", "")
                        if ii.get("mime") == "image/gif" and url:
                            title = (page.get("title") or "GIF").replace("File:", "")
                            results.append({"id": str(page.get("pageid", "")), "title": title, "preview": url, "url": url})
                            if len(results) >= limit:
                                break
            elif provider == "giphy":
                if not api_key:
                    return web.json_response(
                        {"error": "Enter a free GIPHY API key (from developers.giphy.com) or switch provider to Tenor."},
                        status=400,
                    )
                endpoint = "https://api.giphy.com/v1/gifs/search" if q else "https://api.giphy.com/v1/gifs/trending"
                params = {"api_key": api_key, "limit": str(limit), "rating": "g"}
                if q:
                    params["q"] = q
                async with session.get(endpoint, params=params) as resp:
                    data = await resp.json()
                    if resp.status != 200:
                        return web.json_response({"error": data.get("meta", {}).get("msg", f"GIPHY HTTP {resp.status}")}, status=resp.status)
                    for item in data.get("data", []):
                        imgs = item.get("images", {})
                        preview = (imgs.get("fixed_width_small") or imgs.get("fixed_width") or imgs.get("original") or {}).get("url")
                        full = (imgs.get("fixed_width") or imgs.get("original") or {}).get("url")
                        if preview and full:
                            results.append({"id": item.get("id", ""), "title": item.get("title") or "GIF", "preview": preview, "url": full})
            else:
                # Tenor v2 if user supplied a Google Tenor key; otherwise Tenor v1 public demo key
                if api_key and len(api_key) > 20:
                    endpoint = "https://tenor.googleapis.com/v2/search" if q else "https://tenor.googleapis.com/v2/featured"
                    params = {"key": api_key, "limit": str(limit), "media_filter": "tinygif,gif"}
                    if q:
                        params["q"] = q
                    async with session.get(endpoint, params=params) as resp:
                        data = await resp.json()
                        if resp.status != 200:
                            return web.json_response({"error": str(data.get("error", f"Tenor HTTP {resp.status}"))}, status=resp.status)
                        for item in data.get("results", []):
                            mf = item.get("media_formats", {})
                            preview = (mf.get("tinygif") or mf.get("gif") or {}).get("url")
                            full = (mf.get("tinygif") or mf.get("gif") or {}).get("url")
                            if preview and full:
                                results.append({"id": item.get("id", ""), "title": item.get("content_description") or "GIF", "preview": preview, "url": full})
                else:
                    key = api_key or "LIVDSRZULELA"
                    endpoint = "https://g.tenor.com/v1/search" if q else "https://g.tenor.com/v1/trending"
                    params = {"key": key, "limit": str(limit), "media_filter": "minimal"}
                    if q:
                        params["q"] = q
                    async with session.get(endpoint, params=params) as resp:
                        data = await resp.json()
                        if resp.status != 200:
                            return web.json_response({"error": f"Tenor HTTP {resp.status}"}, status=resp.status)
                        for item in data.get("results", []):
                            media = (item.get("media") or [{}])[0]
                            preview = (media.get("tinygif") or media.get("gif") or {}).get("url")
                            full = (media.get("tinygif") or media.get("gif") or {}).get("url")
                            if preview and full:
                                results.append({"id": item.get("id", ""), "title": item.get("content_description") or "GIF", "preview": preview, "url": full})
        return web.json_response({"ok": True, "provider": provider, "results": results})
    except Exception as exc:
        return web.json_response({"error": f"GIF API request failed: {exc}"}, status=502)


MAX_REMOTE_GIF_BYTES = 12 * 1024 * 1024


def _assert_public_host(host: str) -> None:
    """Block SSRF: refuse hosts that resolve to loopback/private/link-local/reserved addresses."""
    if not host:
        raise ValueError("URL has no host")
    infos = socket.getaddrinfo(host, 443, proto=socket.IPPROTO_TCP)
    for info in infos:
        addr = ipaddress.ip_address(info[4][0])
        if (addr.is_private or addr.is_loopback or addr.is_link_local or addr.is_reserved
                or addr.is_multicast or addr.is_unspecified):
            raise ValueError(f"Refusing to fetch from a local/private address ({host})")


async def _fetch_public_https(url: str, max_bytes: int = MAX_REMOTE_GIF_BYTES) -> bytes:
    """Download a public HTTPS resource with SSRF checks on every redirect hop and a size cap."""
    async with ClientSession(timeout=ClientTimeout(total=20)) as session:
        for _hop in range(4):
            parts = urllib.parse.urlsplit(url)
            if parts.scheme != "https":
                raise ValueError("Only https:// GIF URLs are allowed")
            await asyncio.to_thread(_assert_public_host, parts.hostname or "")
            async with session.get(url, allow_redirects=False) as resp:
                if resp.status in (301, 302, 303, 307, 308) and resp.headers.get("Location"):
                    url = urllib.parse.urljoin(url, resp.headers["Location"])
                    continue
                if resp.status != 200:
                    raise ValueError(f"Failed to fetch GIF (HTTP {resp.status})")
                buf = bytearray()
                async for chunk in resp.content.iter_chunked(65536):
                    buf.extend(chunk)
                    if len(buf) > max_bytes:
                        raise ValueError(f"GIF is larger than {max_bytes // (1024 * 1024)} MB")
                return bytes(buf)
        raise ValueError("Too many redirects")
