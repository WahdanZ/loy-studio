/**
 * Browser shim: makes the unchanged app/static UI talk to the in-page local API instead of a server.
 *
 *   fetch('/api/...')          -> server.request(...)
 *   new WebSocket('.../ws')    -> server.subscribe(...) events (status_update, transfer_update, ...)
 *   <img src="/api/...">       -> rendered by the local API and swapped for a blob: URL
 *
 * Everything else (static files, /gifs) still goes to the real network / app bundle.
 */

/** JSON storage on localStorage, namespaced. Falls back to memory if storage is blocked. */
export function localStorageStorage(win = window, prefix = 'loy_local_') {
  const memory = {};
  const ls = (() => {
    try {
      const s = win.localStorage;
      s.setItem(`${prefix}probe`, '1');
      s.removeItem(`${prefix}probe`);
      return s;
    } catch {
      return null;
    }
  })();
  return {
    get(key) {
      try {
        const raw = ls ? ls.getItem(prefix + key) : memory[key];
        return raw == null ? null : JSON.parse(raw);
      } catch {
        return null;
      }
    },
    set(key, value) {
      const raw = JSON.stringify(value);
      try {
        if (ls) ls.setItem(prefix + key, raw);
        else memory[key] = raw;
      } catch {
        memory[key] = raw; // quota full: keep it for this session
      }
    },
  };
}

function isLocalApi(win, url, prefix) {
  try {
    const u = new URL(url, win.location.href);
    return u.origin === win.location.origin && u.pathname.startsWith(prefix) ? u : null;
  } catch {
    return null;
  }
}

/** True for the app's own /ws socket (same host), whatever the page scheme. */
export function isLocalSocket(win, url) {
  try {
    const u = new URL(String(url), win.location.href);
    return /^wss?:$/.test(u.protocol) && u.host === win.location.host && u.pathname === '/ws';
  } catch {
    return false;
  }
}

async function bodyToText(body) {
  if (body == null) return '';
  if (typeof body === 'string') return body;
  return new Response(body).text();
}

export function installLocalApi(server, { win = window } = {}) {
  // --- fetch ------------------------------------------------------------------------------
  const realFetch = win.fetch.bind(win);
  win.fetch = async (input, init = {}) => {
    const url = typeof input === 'string' || input instanceof URL ? String(input) : input.url;
    const u = isLocalApi(win, url, '/api/');
    if (!u) return realFetch(input, init);
    const method = init.method || (typeof input === 'object' && input.method) || 'GET';
    const body = init.body !== undefined ? init.body : typeof input === 'object' && input.body ? await input.text() : '';
    const res = await server.request(method, u.pathname + u.search, await bodyToText(body));
    if (res.bytes) {
      return new Response(res.bytes, { status: res.status, headers: { 'Content-Type': res.contentType } });
    }
    return new Response(JSON.stringify(res.json), {
      status: res.status,
      headers: { 'Content-Type': 'application/json' },
    });
  };

  // --- WebSocket /ws ------------------------------------------------------------------------
  const RealWebSocket = win.WebSocket;
  class LocalSocket {
    constructor(url) {
      // Match on host + path, not origin: in the Capacitor app the page is capacitor://localhost but
      // app.js builds ws://localhost/ws, so the schemes never match.
      if (!isLocalSocket(win, url)) {
        console.warn(`[LOY] WebSocket ${url} is not the local /ws (page ${win.location.href}); using the network`);
        return new RealWebSocket(url);
      }
      this.url = String(url);
      this.readyState = 0;
      this.onopen = this.onmessage = this.onclose = this.onerror = null;
      this._unsub = null;
      setTimeout(() => {
        if (this.readyState !== 0) return;
        this.readyState = 1;
        this._unsub = server.subscribe((event, data) => {
          if (this.readyState === 1 && this.onmessage) this.onmessage({ data: JSON.stringify({ event, data }) });
        });
        if (this.onopen) this.onopen({ type: 'open' });
      }, 0);
    }

    send() {
      /* the server never reads client messages */
    }

    close() {
      if (this.readyState >= 2) return;
      this.readyState = 3;
      if (this._unsub) this._unsub();
      setTimeout(() => this.onclose && this.onclose({ type: 'close', code: 1000 }), 0);
    }
  }
  LocalSocket.CONNECTING = 0;
  LocalSocket.OPEN = 1;
  LocalSocket.CLOSING = 2;
  LocalSocket.CLOSED = 3;
  win.WebSocket = LocalSocket;

  // --- <img src="/api/..."> ---------------------------------------------------------------
  const blobs = new WeakMap();
  async function resolveImg(img) {
    const src = img.getAttribute('src');
    const u = src && isLocalApi(win, src, '/api/');
    if (!u) return;
    try {
      const res = await server.request('GET', u.pathname + u.search, '');
      if (img.getAttribute('src') !== src) return; // changed while rendering
      if (!res.bytes) throw new Error(res.json && res.json.error);
      const prev = blobs.get(img);
      const blobUrl = win.URL.createObjectURL(new Blob([res.bytes], { type: res.contentType }));
      blobs.set(img, blobUrl);
      img.setAttribute('data-api-src', src);
      img.setAttribute('src', blobUrl);
      if (prev) win.URL.revokeObjectURL(prev);
    } catch {
      /* leave the broken image: same as a failed server request */
    }
  }
  const scan = (root) => {
    if (root.tagName === 'IMG') resolveImg(root);
    if (root.querySelectorAll) root.querySelectorAll('img[src^="/api/"]').forEach(resolveImg);
  };
  const observer = new win.MutationObserver((records) => {
    for (const r of records) {
      if (r.type === 'attributes') resolveImg(r.target);
      else r.addedNodes.forEach((n) => n.nodeType === 1 && scan(n));
    }
  });
  const start = () => {
    observer.observe(win.document.documentElement, { subtree: true, childList: true, attributes: true, attributeFilter: ['src'] });
    scan(win.document.documentElement);
  };
  if (win.document.documentElement) start();

  // Graceful BLE disconnect when the page goes away (CLAUDE.md constraint 5).
  win.addEventListener('pagehide', () => {
    server.shutdown().catch(() => {});
  });

  return { uninstall: () => observer.disconnect() };
}
