"""
Desk OS layouts (docs/desk-os.md, phase 3): what each display shows in each scene.

A layout is an ordered list of cards on a 4-column grid. Each card has a width (1-4 columns) and
a height (1-3 rows). Displays place the cards in order, each in the first free spot that fits
(the same "dense" packing as CSS `grid-auto-flow: dense`), so a phone, a tablet and a TV all show
the same arrangement without anyone placing x/y coordinates.

A card can also sit on a later page (`page`, 0-3; left out = the first page). Displays swipe
between pages, and a display that can't fit a page's rows moves the cards that don't fit onto an
extra page of its own (`pages()`), so nothing is squeezed too small to read.
"""
from __future__ import annotations

from typing import Any, Dict, List, Optional

GRID_COLS = 4
MAX_ROWS_PER_CARD = 3
MAX_CARDS = 16
MAX_PAGES = 4
# Auto-advance choices for a display's pages, in seconds (0 = off: swipe only).
SLIDESHOW_CHOICES = (0, 10, 20, 30, 60)

# Every card: label, which displays can show it, and its default size (w, h).
CARDS: Dict[str, Dict[str, Any]] = {
    "clock": {"label": "Clock", "kinds": ("android", "browser"), "size": (2, 2)},
    "mode": {"label": "Scene banner", "kinds": ("android", "browser"), "size": (2, 1)},
    "meeting": {"label": "Meeting", "kinds": ("android", "browser"), "size": (2, 1)},
    "agenda": {"label": "Today's meetings", "kinds": ("android",), "size": (2, 2)},
    "weather": {"label": "Weather", "kinds": ("android",), "size": (2, 1)},
    "displays": {"label": "Displays", "kinds": ("android",), "size": (2, 2)},
    "led": {"label": "LED panel", "kinds": ("android", "browser"), "size": (1, 1)},
    "controls": {"label": "Scene buttons", "kinds": ("android", "browser"), "size": (4, 1)},
    "pomodoro": {"label": "Focus timer", "kinds": ("android", "browser"), "size": (2, 2)},
    "notes": {"label": "Notes", "kinds": ("android",), "size": (2, 2)},
    "meeting_notes": {"label": "Meeting notes", "kinds": ("android",), "size": (2, 2)},
    "music": {"label": "Phone music", "kinds": ("android",), "size": (2, 1)},
    "mac_stats": {"label": "Mac stats", "kinds": ("android", "browser"), "size": (2, 1)},
    "mac_music": {"label": "Mac music", "kinds": ("android", "browser"), "size": (2, 2)},
    "mac_sessions": {"label": "Claude Code", "kinds": ("android", "browser"), "size": (2, 2)},
    "deck": {"label": "Control deck", "kinds": ("android", "browser"), "size": (2, 1)},
}


def _i(card: str, w: int, h: int, page: int = 0) -> Dict[str, Any]:
    return {"card": card, "w": w, "h": h, **({"page": page} if page else {})}


# Each page holds at most 3 rows, so it fits a phone on its side without shrinking.
DEFAULTS: Dict[str, List[Dict[str, Any]]] = {
    "coding": [_i("clock", 2, 2), _i("mac_sessions", 2, 2), _i("controls", 4, 1),
               _i("mac_stats", 4, 2, 1), _i("mode", 4, 1, 1)],
    "meeting": [_i("clock", 2, 2), _i("meeting", 2, 1), _i("deck", 2, 1), _i("controls", 4, 1),
                _i("meeting_notes", 4, 2, 1), _i("mode", 4, 1, 1)],
    "focus": [_i("pomodoro", 2, 2), _i("notes", 2, 2), _i("controls", 4, 1),
              _i("music", 4, 2, 1), _i("mode", 4, 1, 1)],
    "break": [_i("clock", 2, 2), _i("mac_music", 2, 2), _i("controls", 4, 1),
              _i("weather", 4, 2, 1), _i("mode", 4, 1, 1)],
    "away": [_i("clock", 4, 2), _i("controls", 4, 1),
             _i("meeting", 4, 2, 1), _i("weather", 4, 1, 1)],
    "night": [_i("clock", 4, 2), _i("controls", 4, 1)],
}


def supported(kind: str) -> List[str]:
    return [cid for cid, c in CARDS.items() if kind in c["kinds"]]


def default_items(scene: Optional[str], kind: str) -> List[Dict[str, Any]]:
    """The built-in layout for a scene, without cards this kind of display can't show."""
    ok = set(supported(kind))
    return [dict(x) for x in DEFAULTS.get(scene or "coding", DEFAULTS["coding"]) if x["card"] in ok]


def clean_items(items: Any, kind: str) -> List[Dict[str, Any]]:
    """Validate a layout from the editor. Raises ValueError with a plain message."""
    if not isinstance(items, list):
        raise ValueError("A layout is a list of cards.")
    if len(items) > MAX_CARDS:
        raise ValueError(f"A layout holds up to {MAX_CARDS} cards.")
    ok = set(supported(kind))
    out: List[Dict[str, Any]] = []
    seen = set()
    for x in items:
        if not isinstance(x, dict):
            raise ValueError("A card is not valid.")
        card = str(x.get("card", ""))
        if card not in CARDS:
            raise ValueError(f"Unknown card: {card}")
        if card not in ok:
            raise ValueError(f"{CARDS[card]['label']} can't show on this display.")
        if card in seen:
            raise ValueError(f"{CARDS[card]['label']} is already on the screen.")
        seen.add(card)
        try:
            w = max(1, min(GRID_COLS, int(x.get("w", CARDS[card]["size"][0]))))
            h = max(1, min(MAX_ROWS_PER_CARD, int(x.get("h", CARDS[card]["size"][1]))))
            page = max(0, min(MAX_PAGES - 1, int(x.get("page") or 0)))
        except (TypeError, ValueError):
            raise ValueError("Card sizes are whole numbers.") from None
        out.append(_i(card, w, h, page))
    return out


def place(items: List[Dict[str, Any]], cols: int = GRID_COLS) -> List[Dict[str, int]]:
    """Dense packing: each card in the first free spot that fits, in order. Returns x, y per card.

    Displays use the same rule (Kotlin `DeskGrid.place`, CSS `grid-auto-flow: dense`) so the editor
    preview matches what the screen shows.
    """
    taken: List[List[bool]] = []
    out = []
    for it in items:
        w, h = min(it["w"], cols), it["h"]
        y = 0
        while True:
            while len(taken) < y + h:
                taken.append([False] * cols)
            spot = next((x for x in range(cols - w + 1)
                         if all(not taken[y + dy][x + dx] for dy in range(h) for dx in range(w))), None)
            if spot is not None:
                for dy in range(h):
                    for dx in range(w):
                        taken[y + dy][spot + dx] = True
                out.append({"x": spot, "y": y, "w": w, "h": h})
                break
            y += 1
    return out


def pages(items: List[Dict[str, Any]], rows_fit: int, cols: int = GRID_COLS) -> List[List[Dict[str, Any]]]:
    """Split a layout into the pages a display shows: by `page`, then cards that don't fit in
    `rows_fit` rows move to an extra page after it. A card taller than the screen gets a page alone.

    Displays use the same rule (Kotlin `DeskGrid.pages`, `pages()` in display.js).
    """
    rows_fit = max(1, rows_fit)
    out: List[List[Dict[str, Any]]] = []
    for n in sorted({int(it.get("page") or 0) for it in items}):
        rest = [it for it in items if int(it.get("page") or 0) == n]
        while rest:
            spots = place(rest, cols)
            fit = [it for it, p in zip(rest, spots) if p["y"] + p["h"] <= rows_fit] or rest[:1]
            out.append(fit)
            rest = [it for it in rest if not any(it is f for f in fit)]
    return out


def catalog() -> List[Dict[str, Any]]:
    return [{"id": cid, "label": c["label"], "kinds": list(c["kinds"]), "w": c["size"][0], "h": c["size"][1]}
            for cid, c in CARDS.items()]
