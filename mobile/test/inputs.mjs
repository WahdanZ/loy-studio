// Deterministic test inputs. Must match the generators in tools/gen_js_fixtures.py exactly.

/** k > 0: palette of k colors; k == 0: gradient with thousands of colors. */
export function genFrame(w, h, f, k) {
  const out = new Uint8Array(w * h * 3);
  let o = 0;
  for (let y = 0; y < h; y++) {
    for (let x = 0; x < w; x++) {
      if (k === 0) {
        out[o++] = (x * 4) & 0xff;
        out[o++] = (y * 4) & 0xff;
        out[o++] = (f * 16 + x + y) & 0xff;
      } else {
        const idx = (x * 3 + y * 5 + f * 7) % k;
        out[o++] = (idx * 37) & 0xff;
        out[o++] = (idx * 91) & 0xff;
        out[o++] = (idx * 53) & 0xff;
      }
    }
  }
  return out;
}

export function genSource(w, h) {
  const out = new Uint8Array(w * h * 3);
  let o = 0;
  for (let y = 0; y < h; y++) {
    for (let x = 0; x < w; x++) {
      out[o++] = (x * 5) & 0xff;
      out[o++] = (y * 7) & 0xff;
      out[o++] = (x * y) & 0xff;
    }
  }
  return out;
}

export function fakeGif(n) {
  const out = new Uint8Array(6 + n);
  out.set([0x47, 0x49, 0x46, 0x38, 0x39, 0x61], 0); // "GIF89a"
  for (let i = 0; i < n; i++) out[6 + i] = (i * 7) & 0xff;
  return out;
}
