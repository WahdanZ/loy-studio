/**
 * HTTP(S) client for the LOY Studio hub, used by the Matter bridge.
 *
 * The hub serves HTTPS with its own certificate (app/release_config.py standard profile). Without
 * LOY_URL, the bridge talks to https://127.0.0.1:18420 and trusts ONLY the hub certificates found on
 * this Mac (LOY_CERT, LOY_DATA_DIR, the installed app's data folder, the repo's dev data folder),
 * with full hostname checking. With no certificate found it falls back to http (TLS turned off).
 * createHubClient() re-detects the scheme and certificate when the hub stops answering, so the
 * bridge follows a hub that restarts on the other scheme or with a renewed certificate.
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
        if (res.statusCode >= 400) {
          const err = new Error(`HTTP ${res.statusCode}: ${text.slice(0, 200)}`);
          err.httpStatus = res.statusCode;
          return reject(err);
        }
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

// Failures that happen before the hub could act on the request: nothing is sent twice when we retry.
function isConnectFailure(err) {
  const code = String((err && err.code) || "");
  return ["ECONNREFUSED", "ECONNRESET", "EPROTO", "DEPTH_ZERO_SELF_SIGNED_CERT", "SELF_SIGNED_CERT_IN_CHAIN",
    "UNABLE_TO_VERIFY_LEAF_SIGNATURE", "CERT_HAS_EXPIRED", "ERR_TLS_CERT_ALTNAME_INVALID"].includes(code)
    || code.startsWith("ERR_SSL_");
}

function otherScheme(base) {
  const url = new URL(base);
  url.protocol = url.protocol === "https:" ? "http:" : "https:";
  return url.origin;
}

/**
 * A hub client that keeps working when the hub switches between HTTP and HTTPS or renews its
 * certificate: on a connection or TLS failure it re-reads the certificates and tries the
 * other scheme, then keeps whichever answers. LOY_URL pins the address and turns this off.
 */
export function createHubClient(env = process.env) {
  const hub = hubEndpoint(env);
  const pinned = Boolean(env.LOY_URL);
  const sameHub = (a, b) => a.base === b.base && a.ca.join("") === b.ca.join("");

  async function request(method, endpoint, payload, opts) {
    try {
      return await hubRequest(hub, method, endpoint, payload, opts);
    } catch (err) {
      if (pinned || !isConnectFailure(err)) throw err;
      const fresh = hubEndpoint(env);
      const candidates = [fresh, { base: otherScheme(hub.base), ca: fresh.ca }].filter((c) => !sameHub(c, hub));
      for (const cand of candidates) {
        try {
          const res = await hubRequest(cand, method, endpoint, payload, opts);
          Object.assign(hub, cand);
          return res;
        } catch (retryErr) {
          if (!isConnectFailure(retryErr)) {
            Object.assign(hub, cand); // the hub answered on this scheme
            throw retryErr;
          }
        }
      }
      throw err;
    }
  }
  return { hub, request };
}

// `node matter/loy_client.mjs /api/status` prints the hub status (used by tests and for troubleshooting).
if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const { hub, request } = createHubClient();
  request("GET", process.argv[2] || "/api/status", undefined, { timeoutMs: 10_000 })
    .then((json) => { console.log(JSON.stringify({ base: hub.base, ok: true, status: json })); })
    .catch((err) => { console.error(JSON.stringify({ base: hub.base, ok: false, error: err.message })); process.exit(1); });
}
