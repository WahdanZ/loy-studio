#!/usr/bin/env node
/**
 * Dev server for the phone app's web layer: serves the UI exactly as the Capacitor bundle will,
 * with NO /api backend. Every /api or /ws request must be answered in the page by the local API;
 * one that reaches this server is a leak, so it is logged and answered 410.
 *
 *   node mobile/dev/serve.mjs [port]       (default 18431, or $PORT)
 */

import { createServer } from 'node:http';
import { readFile } from 'node:fs/promises';
import { extname, join, normalize, sep } from 'node:path';
import { fileURLToPath } from 'node:url';

const ROOT = fileURLToPath(new URL('../../', import.meta.url));
const PORT = Number(process.env.PORT || process.argv[2] || 18431);
const APP_TAG = /<script src="\/static\/app\.js[^"]*"><\/script>/;
const BOOT_TAG = '<script type="module" src="/mobile/web-entry.js"></script>';

const MOUNTS = [
  ['/static/', join(ROOT, 'app', 'static')],
  ['/gifs/', join(ROOT, 'gifs')],
  ['/mobile/protocol/', join(ROOT, 'mobile', 'protocol')],
  ['/mobile/localapi/', join(ROOT, 'mobile', 'localapi')],
  ['/mobile/assets/', join(ROOT, 'mobile', 'assets')],
  ['/mobile/dashboard/', join(ROOT, 'mobile', 'dashboard')],
];
const TYPES = {
  '.html': 'text/html; charset=utf-8',
  '.js': 'text/javascript; charset=utf-8',
  '.mjs': 'text/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.json': 'application/json',
  '.png': 'image/png',
  '.gif': 'image/gif',
  '.svg': 'image/svg+xml',
  '.ico': 'image/x-icon',
};

/** The phone's index.html: the stock UI with app.js swapped for the boot module. */
export async function phoneIndexHtml() {
  const html = await readFile(join(ROOT, 'app', 'static', 'index.html'), 'utf8');
  if (!APP_TAG.test(html)) throw new Error('index.html: app.js <script> tag not found');
  return html.replace(APP_TAG, BOOT_TAG);
}

function resolveFile(pathname) {
  if (['/mobile/boot.js', '/mobile/web-entry.js', '/mobile/phoneAlerts.js'].includes(pathname)) return join(ROOT, 'mobile', pathname.slice(8));
  for (const [prefix, dir] of MOUNTS) {
    if (!pathname.startsWith(prefix)) continue;
    const full = normalize(join(dir, decodeURIComponent(pathname.slice(prefix.length))));
    return full.startsWith(dir + sep) ? full : null; // no path traversal
  }
  return null;
}

const server = createServer(async (req, res) => {
  const { pathname } = new URL(req.url, 'http://localhost');
  if (pathname.startsWith('/api/') || pathname === '/ws') {
    // <img src="/api/..."> starts loading before the shim swaps it for a blob: URL. Expected; harmless.
    const imgPrefetch = req.method === 'GET' && /^image\//.test(req.headers.accept || '');
    if (imgPrefetch) console.log(`img prefetch (swapped in-page): ${pathname}`);
    else console.warn(`LEAK: ${req.method} ${pathname} reached the network (should be served in-page)`);
    res.writeHead(410, { 'Content-Type': 'application/json' });
    res.end(JSON.stringify({ error: 'No server: this request should have been handled in the page' }));
    return;
  }
  try {
    if (pathname === '/' || pathname === '/index.html') {
      res.writeHead(200, { 'Content-Type': TYPES['.html'], 'Cache-Control': 'no-store' });
      res.end(await phoneIndexHtml());
      return;
    }
    const file = resolveFile(pathname);
    if (!file) throw Object.assign(new Error('not found'), { code: 'ENOENT' });
    const body = await readFile(file);
    res.writeHead(200, { 'Content-Type': TYPES[extname(file)] || 'application/octet-stream', 'Cache-Control': 'no-store' });
    res.end(body);
  } catch (err) {
    res.writeHead(err.code === 'ENOENT' ? 404 : 500, { 'Content-Type': 'text/plain' });
    res.end(err.code === 'ENOENT' ? 'Not found' : String(err));
  }
});

server.listen(PORT, '127.0.0.1', () => {
  console.log(`LOY phone web layer (no backend) on http://127.0.0.1:${PORT}`);
});
