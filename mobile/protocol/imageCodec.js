/**
 * YSTP01 image and animation container encoder. Port of protocol/image_codec.py.
 *
 * Header (15 bytes): "YSTP01" | width u16 | height u16 | frame_count u16 | len_valid u16 | bpp u8
 * Palette (bpp <= 8): 3 * (1 << bpp) bytes, R G B per entry, in first-seen order.
 * Pixels: top-down rows; bpp <= 8 packed LSB-first per row (row padded to whole bytes),
 *         bpp 24 = raw R G B.
 *
 * Pillow is replaced by pure functions: rgbaToRgb() (from canvas ImageData), resizeNearest()
 * (same sampling as Pillow's Resampling.NEAREST) and fitThumbnail() (Pillow's thumbnail()
 * size rule, used for keepAspect). Decoding PNG/JPG/GIF files is left to the platform (canvas).
 */

import { pack } from './bytes.js';

export function buildGammaLut(gamma) {
  const lut = new Uint8Array(256);
  for (let a = 0; a < 256; a++) {
    lut[a] = gamma === 1.0 ? a : Math.max(0, Math.min(255, Math.trunc(256.0 * Math.pow((a + 0.5) / 256.0, gamma) - 0.5)));
  }
  return lut;
}

/**
 * Encode one or more RGB24 frames (top-down, width * height * 3 bytes each) into YSTP01.
 * bpp is the smallest of 1/2/4/8 that fits every distinct color across all frames, else 24.
 */
export function encodeYstp01(framesRgb, width, height, { gamma = 1.0, lenValid = null, forceRgb24 = false } = {}) {
  if (!framesRgb || framesRgb.length === 0) throw new Error('framesRgb must contain at least one frame');
  const expectedLen = width * height * 3;
  framesRgb.forEach((fr, idx) => {
    if (fr.length !== expectedLen) {
      throw new Error(`Frame ${idx} has ${fr.length} bytes, expected ${expectedLen} (${width}x${height}x3)`);
    }
  });

  let processed = framesRgb;
  if (gamma !== 1.0) {
    const lut = buildGammaLut(gamma);
    processed = framesRgb.map((fr) => fr.map((b) => lut[b]));
  }

  const palette = []; // packed 0xRRGGBB, first-seen order
  const paletteMap = new Map();
  let bpp = forceRgb24 ? 24 : 1;

  if (!forceRgb24) {
    let maxColors = 1 << bpp;
    scan: for (const fr of processed) {
      for (let i = 0; i < expectedLen; i += 3) {
        const key = (fr[i] << 16) | (fr[i + 1] << 8) | fr[i + 2];
        if (paletteMap.has(key)) continue;
        paletteMap.set(key, palette.length);
        palette.push(key);
        if (palette.length > maxColors) {
          bpp <<= 1;
          if (bpp > 8) {
            bpp = 24;
            break scan;
          }
          maxColors = 1 << bpp;
        }
      }
    }
  }

  const frameCount = processed.length;
  const validLen = lenValid == null ? width : lenValid;
  const paletteBytesLen = bpp <= 8 ? 3 * (1 << bpp) : 0;
  const rowStride = bpp === 24 ? width * 3 : Math.ceil((width * bpp) / 8);
  const out = new Uint8Array(15 + paletteBytesLen + rowStride * height * frameCount);

  out.set([0x59, 0x53, 0x54, 0x50, 0x30, 0x31], 0); // "YSTP01"
  out.set(pack('HHHHB', width, height, frameCount, validLen, bpp), 6);

  if (bpp <= 8) {
    palette.forEach((key, idx) => {
      const off = 15 + 3 * idx;
      out[off] = (key >> 16) & 0xff;
      out[off + 1] = (key >> 8) & 0xff;
      out[off + 2] = key & 0xff;
    });
  }

  let pos = 15 + paletteBytesLen;
  for (const fr of processed) {
    if (bpp === 24) {
      out.set(fr, pos);
      pos += expectedLen;
      continue;
    }
    for (let y = 0; y < height; y++) {
      const rowOff = y * width * 3;
      let acc = 0;
      let bits = 0;
      for (let x = 0; x < width; x++) {
        const p = rowOff + x * 3;
        acc |= paletteMap.get((fr[p] << 16) | (fr[p + 1] << 8) | fr[p + 2]) << bits;
        bits += bpp;
        if (bits === 8) {
          out[pos++] = acc;
          acc = 0;
          bits = 0;
        }
      }
      if (bits > 0) out[pos++] = acc;
    }
  }
  return out;
}

/** 1-frame solid color YSTP01 payload. */
export function encodeSolidColorYstp01(width, height, r, g, b, gamma = 1.0) {
  const frame = new Uint8Array(width * height * 3);
  for (let i = 0; i < frame.length; i += 3) {
    frame[i] = r & 0xff;
    frame[i + 1] = g & 0xff;
    frame[i + 2] = b & 0xff;
  }
  return encodeYstp01([frame], width, height, { gamma });
}

/** Drop the alpha channel of RGBA pixels (canvas ImageData.data), like Pillow convert("RGB"). */
export function rgbaToRgb(rgba) {
  const n = rgba.length / 4;
  const out = new Uint8Array(n * 3);
  for (let i = 0, j = 0; i < n; i++, j += 4) {
    out[i * 3] = rgba[j];
    out[i * 3 + 1] = rgba[j + 1];
    out[i * 3 + 2] = rgba[j + 2];
  }
  return out;
}

/** Source index table for one axis, using Pillow's affine nearest sampling (accumulated centers). */
function nearestTable(srcSize, dstSize) {
  const scale = srcSize / dstSize;
  const table = new Int32Array(dstSize);
  let pos = scale * 0.5;
  for (let i = 0; i < dstSize; i++) {
    table[i] = Math.min(srcSize - 1, Math.trunc(pos));
    pos += scale;
  }
  return table;
}

/** Nearest-neighbour resize of an RGB24 buffer; matches Pillow resize(..., NEAREST). */
export function resizeNearest(rgb, srcW, srcH, dstW, dstH) {
  if (srcW === dstW && srcH === dstH) return rgb.slice();
  const xs = nearestTable(srcW, dstW);
  const ys = nearestTable(srcH, dstH);
  const out = new Uint8Array(dstW * dstH * 3);
  let o = 0;
  for (let y = 0; y < dstH; y++) {
    const row = ys[y] * srcW;
    for (let x = 0; x < dstW; x++) {
      const p = (row + xs[x]) * 3;
      out[o++] = rgb[p];
      out[o++] = rgb[p + 1];
      out[o++] = rgb[p + 2];
    }
  }
  return out;
}

/** Pillow Image.thumbnail() target size: keeps aspect, never upscales. Returns [w, h]. */
export function fitThumbnail(srcW, srcH, maxW, maxH) {
  if (maxW >= srcW && maxH >= srcH) return [srcW, srcH];
  const aspect = srcW / srcH;
  const roundAspect = (number, key) => {
    const lo = Math.floor(number);
    const hi = Math.ceil(number);
    return Math.max(key(lo) <= key(hi) ? lo : hi, 1);
  };
  let x = maxW;
  let y = maxH;
  if (x / y >= aspect) x = roundAspect(y * aspect, (n) => Math.abs(aspect - n / y));
  else y = roundAspect(x / aspect, (n) => (n === 0 ? 0 : Math.abs(aspect - x / n)));
  return [x, y];
}

/**
 * Scale one RGB24 frame to width x height, like pil_image_to_ystp01's per-frame step.
 * keepAspect: thumbnail-fit and center on black; otherwise stretch.
 */
export function fitFrame(rgb, srcW, srcH, width, height, { keepAspect = false } = {}) {
  if (!keepAspect) return resizeNearest(rgb, srcW, srcH, width, height);
  const [tw, th] = fitThumbnail(srcW, srcH, width, height);
  const scaled = resizeNearest(rgb, srcW, srcH, tw, th);
  const canvas = new Uint8Array(width * height * 3);
  const ox = Math.floor((width - tw) / 2);
  const oy = Math.floor((height - th) / 2);
  for (let y = 0; y < th; y++) {
    const dy = oy + y;
    if (dy < 0 || dy >= height) continue;
    for (let x = 0; x < tw; x++) {
      const dx = ox + x;
      if (dx < 0 || dx >= width) continue;
      const s = (y * tw + x) * 3;
      const d = (dy * width + dx) * 3;
      canvas[d] = scaled[s];
      canvas[d + 1] = scaled[s + 1];
      canvas[d + 2] = scaled[s + 2];
    }
  }
  return canvas;
}

/**
 * Encode decoded frames ({ rgb, width, height }) as YSTP01 at the panel size.
 * JS equivalent of pil_image_to_ystp01(); the caller decodes the image (canvas / ImageDecoder).
 */
export function framesToYstp01(frames, width, height, { gamma = 1.0, keepAspect = false } = {}) {
  const scaled = frames.map((f) => fitFrame(f.rgb, f.width, f.height, width, height, { keepAspect }));
  return encodeYstp01(scaled, width, height, { gamma });
}
