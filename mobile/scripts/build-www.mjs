#!/usr/bin/env node
/**
 * Assemble mobile/www (the Capacitor web bundle) from the repo, without changing the desktop UI:
 *
 *   www/index.html        app/static/index.html with app.js swapped for /mobile/native.js
 *   www/static/           app/static (unchanged UI, loaded by boot.js after the shim is installed)
 *   www/gifs/             bundled GIF pack
 *   www/mobile/assets/    catalogue + clock bezels (tools/gen_mobile_assets.py)
 *   www/mobile/native.js  native-entry.js + protocol + localapi + BleClient, bundled by esbuild
 *
 *   node scripts/build-www.mjs     (then: npx cap sync ios)
 */

import { cp, mkdir, readFile, readdir, rm, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { build } from 'esbuild';

const MOBILE = fileURLToPath(new URL('../', import.meta.url));
const ROOT = join(MOBILE, '..');
const WWW = join(MOBILE, 'www');
const APP_TAG = /<script src="\/static\/app\.js[^"]*"><\/script>/;

async function appVersion() {
  try {
    const raw = (await readFile(join(ROOT, 'VERSION'), 'utf8')).trim();
    if (raw) return raw;
  } catch {
    // Fallback to app/server.py if VERSION is absent
  }
  const src = await readFile(join(ROOT, 'app', 'server.py'), 'utf8');
  const m = src.match(/^APP_VERSION = "([^"]+)"/m);
  if (!m) throw new Error('APP_VERSION not found in VERSION or app/server.py');
  return m[1];
}

async function main() {
  const version = await appVersion();
  await rm(WWW, { recursive: true, force: true });
  await mkdir(join(WWW, 'mobile'), { recursive: true });

  const html = await readFile(join(ROOT, 'app', 'static', 'index.html'), 'utf8');
  if (!APP_TAG.test(html)) throw new Error('index.html: app.js <script> tag not found');
  await writeFile(join(WWW, 'index.html'), html.replace(APP_TAG, '<script type="module" src="/mobile/native.js"></script>'));

  await cp(join(ROOT, 'app', 'static'), join(WWW, 'static'), { recursive: true });
  await mkdir(join(WWW, 'gifs'));
  const gifs = (await readdir(join(ROOT, 'gifs'))).filter((f) => f.endsWith('.gif'));
  await Promise.all(gifs.map((f) => cp(join(ROOT, 'gifs', f), join(WWW, 'gifs', f))));
  await cp(join(MOBILE, 'assets'), join(WWW, 'mobile', 'assets'), { recursive: true });

  await build({
    entryPoints: [join(MOBILE, 'native-entry.js')],
    outfile: join(WWW, 'mobile', 'native.js'),
    bundle: true,
    format: 'esm',
    target: ['safari15'],
    minify: false, // readable stack traces in Safari Web Inspector
    sourcemap: 'linked',
    define: { __APP_VERSION__: JSON.stringify(`${version} (phone)`) },
    logLevel: 'warning',
  });

  console.log(`www ready: LOY Studio ${version}, ${gifs.length} GIFs`);
}

main().catch((err) => {
  console.error(err);
  process.exit(1);
});
