/**
 * HTTP(S) client for the LOY Studio hub, used by the Matter bridge.
 *
 * The hub serves HTTPS with its own certificate (app/release_config.py standard profile). Without
 * LOY_URL, the bridge talks to https://127.0.0.1:18420 and trusts ONLY the hub certificates found on
 * this Mac (LOY_CERT, LOY_DATA_DIR, the installed app's data folder, the repo's dev data folder),
 * with full hostname checking. With no certificate found it falls back to http (TLS turned off).
 */
import fs from "node:fs";
import http from "node:http";
import https from "node:https";
import os from "node:os";
import path from "node:path";
import { fileURLToPath } from "node:url";

const REPO_ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");

export function hubCertificates(env = process.env) {
  const candidates = [
    env.LOY_CERT,
    env.LOY_DATA_DIR && path.join(env.LOY_DATA_DIR, "tls", "hub.crt"),
    path.join(os.homedir(), "Library", "Application Support", "LOY Studio", "tls", "hub.crt"),
    path.join(REPO_ROOT, "app", "tls", "hub.crt"),
  ].filter(Boolean);
  const certs = [];
  for (const file of candidates) {
    try {
      certs.push(fs.readFileSync(file, "utf8"));
    } catch (_) {}
  }
  return certs;
}

export function hubEndpoint(env = process.env) {
  const ca = hubCertificates(env);
  const port = env.LOY_PORT || "18420";
  const base = env.LOY_URL || (ca.length ? `https://127.0.0.1:${port}` : `http://127.0.0.1:${port}`);
  return { base, ca };
}

/** Request `endpoint` on the hub; resolves to the parsed JSON body, rejects on HTTP >= 400. */
export function hubRequest({ base, ca }, method, endpoint, payload, { timeoutMs = 45_000, headers = {} } = {}) {
  const url = new URL(endpoint, base);
  const body = payload === undefined ? undefined : JSON.stringify(payload);
  const secure = url.protocol === "https:";
  const options = {
    method,
    headers: { "Content-Type": "application/json", ...headers, ...(body ? { "Content-Length": Buffer.byteLength(body) } : {}) },
    timeout: timeoutMs,
    ...(secure && ca.length ? { ca } : {}),
  };
  return new Promise((resolve, reject) => {
    const req = (secure ? https : http).request(url, options, (res) => {
      let text = "";
      res.setEncoding("utf8");
      res.on("data", (chunk) => { text += chunk; });
      res.on("end", () => {
        if (res.statusCode >= 400) return reject(new Error(`HTTP ${res.statusCode}: ${text.slice(0, 200)}`));
        try {
          resolve(text ? JSON.parse(text) : {});
        } catch (err) {
          reject(err);
        }
      });
    });
    req.on("timeout", () => req.destroy(new Error(`timed out after ${timeoutMs} ms`)));
    req.on("error", reject);
    if (body) req.write(body);
    req.end();
  });
}

// `node matter/loy_client.mjs /api/status` prints the hub status (used by tests and for troubleshooting).
if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const hub = hubEndpoint();
  hubRequest(hub, "GET", process.argv[2] || "/api/status", undefined, { timeoutMs: 10_000 })
    .then((json) => { console.log(JSON.stringify({ base: hub.base, ok: true, status: json })); })
    .catch((err) => { console.error(JSON.stringify({ base: hub.base, ok: false, error: err.message })); process.exit(1); });
}
