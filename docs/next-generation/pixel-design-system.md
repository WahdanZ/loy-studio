# LOY Studio — Native 64×64 Pixel Design System (P7)

Built directly on Track 01 (`app/pixel_design.py`) and extended in `app/pixel_display/icons_and_fonts.py`.

## 1. Core Principles (Apple-Inspired Calm Hardware Craft)
- **Native 64×64 Only:** Every glyph, icon, ring, and animation is authored directly on the 64×64 integer pixel grid — zero high-resolution downscaling or fuzzy anti-aliasing.
- **True Black Negative Space:** Background is always `#000000` (LED off) to maximize contrast, reduce eye strain, and lower panel power draw.
- **Semantic Color Discipline:**
  - `Coding / Success / Available`: `#57D7A1` (Green)
  - `Focus / Developer Active / Info`: `#66B9F1` (Blue)
  - `Meeting / Recording / Failure`: `#FA574F` (Red)
  - `Break / Attention / Review / Priority`: `#EFB066` (Amber)
  - `AI Agent / Media`: `#AB96E5` (Purple)
  - `Primary Ink`: `#E2E9ED` (Dark) / `#FFF4DC` (Day) / `#A52B20` (Red Night)
  - `Red Night Mode`: Strictly zero blue light (`B <= 40`, `G <= 55`) for dark bedrooms/desks.
- **Privacy by Design:** Never renders private notification message bodies, sender names, or private meeting transcript text on the 64×64 LED matrix.
- **Honest Visual Signals:**
  - Developer test bars render an indeterminate shimmer when `total_tests == 0` (never fabricating percentages).
  - Music mode bars are explicitly labeled as decorative ambient rhythm (never represented as real audio FFT).

## 2. Typography Hierarchy
| Font | Cell Size | Advance | Usage |
| :--- | :---: | :---: | :--- |
| **`FONT_7X11`** (`icons_and_fonts.py`) | 7×11 px | 9 px (2 px gap) | Hero clock hours/minutes, editorial stacked digits, weather temperature |
| **`FONT_5X7`** (`pixel_design.py`) | 5×7 px | 6 px | Status titles (`PASSED`, `FAILED`, `ON AIR`, `REC`, `AI WORK`, `PRIORITY`), countdown `MM:SS` |
| **`FONT_3X5`** (`pixel_design.py`) | 3×5 px | 4 px | Dates (`THU 03 DEC`), secondary captions (`12 TESTS OK`, `IN 5 MIN`, `FLUTTER`, `DEV READY`) |

## 3. Native Iconography (`PIXEL_ICONS`)
Hand-crafted 1-bit integer matrices (`11×11` to `13×11`): `sun`, `moon`, `cloud`, `bell`, `note`, `cup`, `calendar`, `code`, `spark` — rendered crisp at 1× scale with semantic foreground colors and optional restrained pulse halos.

## 4. BLE Bandwidth & Frame Budget
All 37 redesigned modes quantize to <= 48 adaptive palette colors with Pillow GIF optimization:
- **Average GIF payload:** **`1,084 bytes`** (~0.57 s at 1.9 KB/s BLE)
- **Maximum GIF payload:** **`4,611 bytes`** (~2.4 s at 1.9 KB/s BLE, well under the 12 KB ceiling)
- **Anti-flicker:** `PixelDisplayOrchestrator` enforces SHA-256 deduplication + `1.5 s` minimum push interval so identical or rapid overlapping states never thrash the BLE link.
