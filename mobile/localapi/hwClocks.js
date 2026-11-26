/**
 * Hardware RTC clock layouts. Port of app/server.py `_build_hw_clock_regions` and the
 * `/api/hw_clock_preview` renderer. Bezel backgrounds come pre-rendered from Python
 * (mobile/assets/hw_clock_bg.json, default colors) because they are drawn with Pillow.
 */

/** Multi-region text_clock layout for a shape, or null for the single-template "custom" clock. */
export function buildHwClockRegions(shape, w, h, fg, accent, bg) {
  const fd = (n) => Math.floor(n);
  const big = (a, b) => (w >= 64 ? a : b);
  switch (shape) {
    case 'hw_minimal':
      return [{ template: '{hh}:{mm}', x: 0, y: 0, w, h, color: fg, bg_color: bg, font_size: big(24, 16) }];
    case 'hw_seconds':
      return [
        { template: '{hh}:{mm}', x: 0, y: 4, w, h: fd(h / 2), color: fg, bg_color: bg, font_size: big(20, 12) },
        { template: '{ss}', x: 0, y: fd(h / 2), w, h: fd(h / 2) - 4, color: accent, bg_color: bg, font_size: big(16, 12) },
      ];
    case 'hw_date_time':
      return [
        { template: '{MM}/{DD}', x: 0, y: 4, w, h: fd(h / 3), color: accent, bg_color: bg, font_size: 12 },
        { template: '{hh}:{mm}:{ss}', x: 0, y: fd(h / 3), w, h: fd((h * 2) / 3) - 4, color: fg, bg_color: bg, font_size: 16 },
      ];
    case 'hw_stacked':
      return [
        { template: '{hh}', x: 0, y: 0, w, h: fd(h / 2), color: fg, bg_color: bg, font_size: big(24, 16) },
        { template: '{mm}', x: 0, y: fd(h / 2), w, h: fd(h / 2), color: accent, bg_color: bg, font_size: big(24, 16) },
      ];
    case 'hw_neon_ring':
      return [
        { template: '{hh}:{mm}', x: 6, y: fd(h / 4), w: w - 12, h: fd(h / 3), color: fg, bg_color: bg, font_size: 16 },
        { template: '{MM}/{DD}', x: 10, y: fd((h * 7) / 12), w: w - 20, h: fd(h / 4), color: accent, bg_color: bg, font_size: 12 },
      ];
    case 'hw_flip_cards': {
      const mid = fd(w / 2);
      const card = [18, 24, 40];
      return [
        { template: '{hh}', x: 3, y: 10, w: mid - 6, h: h - 22, color: fg, bg_color: card, font_size: big(20, 12) },
        { template: '{mm}', x: mid + 3, y: 10, w: mid - 6, h: h - 22, color: accent, bg_color: card, font_size: big(20, 12) },
      ];
    }
    case 'hw_cyber_frame':
      return [
        { template: '{hh}:{mm}:{ss}', x: 6, y: 12, w: w - 12, h: fd(h / 2) - 4, color: fg, bg_color: bg, font_size: 16 },
        { template: '{YYYY}-{MM}-{DD}', x: 6, y: fd(h / 2) + 6, w: w - 12, h: fd(h / 3), color: accent, bg_color: bg, font_size: 12 },
      ];
    case 'hw_synthwave_sun':
      return [
        { template: '{hh}:{mm}', x: 4, y: 14, w: w - 8, h: 22, color: [255, 245, 160], bg_color: bg, font_size: 16 },
        { template: '{MM}/{DD}', x: 8, y: 44, w: w - 16, h: 16, color: [5, 240, 255], bg_color: bg, font_size: 12 },
      ];
    case 'hw_pipboy_hud':
      return [
        { template: '{hh}:{mm}:{ss}', x: 4, y: 13, w: w - 8, h: 22, color: [50, 255, 130], bg_color: bg, font_size: 16 },
        { template: '{YYYY}-{MM}-{DD}', x: 4, y: 40, w: w - 8, h: 18, color: [20, 200, 100], bg_color: bg, font_size: 12 },
      ];
    case 'hw_gameboy_retro':
      return [
        { template: '{hh}:{mm}', x: 11, y: 14, w: w - 18, h: 22, color: [155, 240, 95], bg_color: [12, 30, 14], font_size: 16 },
        { template: '{MM}/{DD}', x: 11, y: 37, w: w - 18, h: 14, color: [105, 195, 75], bg_color: [12, 30, 14], font_size: 12 },
      ];
    case 'hw_matrix_terminal':
      return [
        { template: '{hh}:{mm}:{ss}', x: 5, y: 17, w: w - 10, h: 22, color: [60, 255, 140], bg_color: [4, 10, 8], font_size: 16 },
        { template: '{MM}/{DD}', x: 5, y: 41, w: w - 10, h: 16, color: [5, 217, 232], bg_color: [4, 10, 8], font_size: 12 },
      ];
    case 'hw_galaxy_stars':
      return [
        { template: '{hh}:{mm}', x: 4, y: 17, w: w - 8, h: 22, color: [255, 235, 150], bg_color: [2, 4, 14], font_size: 16 },
        { template: '{MM}/{DD}', x: 8, y: 41, w: w - 16, h: 14, color: [155, 190, 255], bg_color: [2, 4, 14], font_size: 12 },
      ];
    case 'hw_arcade_cabinet':
      return [
        { template: '{hh}:{mm}', x: 6, y: 14, w: w - 12, h: 24, color: [255, 215, 45], bg_color: bg, font_size: 16 },
        { template: '{ss}s', x: 8, y: 45, w: w - 16, h: 13, color: [5, 230, 255], bg_color: bg, font_size: 12 },
      ];
    case 'hw_heart_bezel':
      return [
        { template: '{hh}:{mm}', x: 6, y: 11, w: w - 12, h: 20, color: fg, bg_color: bg, font_size: 16 },
        { template: '{MM}/{DD}', x: 10, y: 42, w: w - 20, h: 15, color: accent, bg_color: bg, font_size: 12 },
      ];
    case 'hw_gradient_pill':
      return [
        { template: '{hh}:{mm}', x: 8, y: 15, w: w - 16, h: 22, color: [255, 255, 255], bg_color: bg, font_size: 16 },
        { template: ':{ss}', x: 12, y: 39, w: w - 24, h: 15, color: [5, 230, 255], bg_color: bg, font_size: 12 },
      ];
    default:
      return null;
  }
}

const FONT_3X5 = {
  0: ['###', '#.#', '#.#', '#.#', '###'],
  1: ['.#.', '##.', '.#.', '.#.', '###'],
  2: ['###', '..#', '###', '#..', '###'],
  3: ['###', '..#', '###', '..#', '###'],
  4: ['#.#', '#.#', '###', '..#', '..#'],
  5: ['###', '#..', '###', '..#', '###'],
  6: ['###', '#..', '###', '#.#', '###'],
  7: ['###', '..#', '..#', '..#', '..#'],
  8: ['###', '#.#', '###', '#.#', '###'],
  9: ['###', '#.#', '###', '..#', '###'],
  ':': ['...', '.#.', '...', '.#.', '...'],
  '/': ['..#', '..#', '.#.', '#..', '#..'],
  '-': ['...', '...', '###', '...', '...'],
  s: ['...', '.##', '#..', '.#.', '##.'],
  ' ': ['...', '...', '...', '...', '...'],
};

/** Python `_draw_preview_text`: 3x5 bitmap font, 2x scale when it fits, centered in the region. */
export function drawPreviewText(rgb, imgW, imgH, text, rx, ry, rw, rh, color, fontSize) {
  const scale = fontSize >= 16 && text.length * 8 <= rw + 2 ? 2 : 1;
  const chW = 3 * scale;
  const chH = 5 * scale;
  const totalW = text.length * (chW + scale) - scale;
  const sx = rx + Math.max(0, Math.floor((rw - totalW) / 2));
  const sy = ry + Math.max(0, Math.floor((rh - chH) / 2));
  [...text].forEach((ch, i) => {
    const glyph = FONT_3X5[ch] || FONT_3X5[' '];
    const gx = sx + i * (chW + scale);
    glyph.forEach((row, ri) => {
      [...row].forEach((bit, ci) => {
        if (bit !== '#') return;
        for (let dy = 0; dy < scale; dy++) {
          for (let dx = 0; dx < scale; dx++) {
            const tx = gx + ci * scale + dx;
            const ty = sy + ri * scale + dy;
            if (tx >= 0 && tx < imgW && ty >= 0 && ty < imgH) rgb.set(color, (ty * imgW + tx) * 3);
          }
        }
      });
    });
  });
}

const pad2 = (n) => String(n).padStart(2, '0');

/** Fill a text_clock template with the current local time (preview only). */
export function fillTemplate(template, now = new Date()) {
  return template
    .replaceAll('{YYYY}', String(now.getFullYear()))
    .replaceAll('{YY}', pad2(now.getFullYear() % 100))
    .replaceAll('{MM}', pad2(now.getMonth() + 1))
    .replaceAll('{DD}', pad2(now.getDate()))
    .replaceAll('{hh}', pad2(now.getHours()))
    .replaceAll('{mm}', pad2(now.getMinutes()))
    .replaceAll('{ss}', pad2(now.getSeconds()));
}
