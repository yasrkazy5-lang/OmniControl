// OmniControl relay Worker.
//
// One Durable Object (DeviceRelay) per device ID. The Android app keeps an
// authenticated outbound WebSocket to its own object. MCP clients (ChatGPT and
// other OAuth 2.1 + PKCE clients) authorize through the public OAuth endpoints.
// The device owner approves or denies each authorization request inside the
// Android app; the browser page only waits for that decision. No pairing token
// or access token is ever copied by hand.

const JSON_HEADERS = { "content-type": "application/json; charset=utf-8", "cache-control": "no-store" };
const MAX_BODY_BYTES = 1024 * 1024;
const REQUEST_TIMEOUT_MS = 30000;
const AUTH_REQUEST_TTL_MS = 5 * 60 * 1000;
const DECISION_RETENTION_MS = 2 * 60 * 1000;
const AUTH_CODE_TTL_MS = 60 * 1000;
const ACCESS_TOKEN_TTL_MS = 60 * 60 * 1000;
const REFRESH_TOKEN_TTL_MS = 30 * 24 * 60 * 60 * 1000;
// Optional copy-paste bearer token. It is long-lived but still bounded and it
// is bound to one device, one audience and the "mcp" scope. Only its SHA-256
// hash is stored. The legacy OAuth access tokens above stay unchanged.
const BEARER_TOKEN_TTL_MS = 180 * 24 * 60 * 60 * 1000;
const BEARER_TOKEN_KEY = "bearerToken";
const MAX_PENDING_PER_DEVICE = 8;
const MAX_CLIENTS_PER_DEVICE = 64;
const encoder = new TextEncoder();

function json(body, status = 200, headers = {}) {
  return new Response(JSON.stringify(body), { status, headers: { ...JSON_HEADERS, ...headers } });
}
function bearer(request) {
  const value = request.headers.get("authorization") || "";
  return value.startsWith("Bearer ") ? value.slice(7).trim() : "";
}
async function sha256(value) {
  const digest = await crypto.subtle.digest("SHA-256", encoder.encode(value));
  return [...new Uint8Array(digest)].map((b) => b.toString(16).padStart(2, "0")).join("");
}
function randomToken(bytes = 32) {
  const data = crypto.getRandomValues(new Uint8Array(bytes));
  return btoa(String.fromCharCode(...data)).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/g, "");
}
function timingSafeEqual(a, b) {
  if (typeof a !== "string" || typeof b !== "string" || a.length !== b.length) return false;
  let diff = 0;
  for (let i = 0; i < a.length; i++) diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
  return diff === 0;
}
function escapeHtml(value) {
  return String(value).replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" })[c]);
}
function uOrigin(request) {
  return request.headers.get("x-omnicontrol-origin") || new URL(request.url).origin;
}
function isPublicClientRedirect(value) {
  try {
    const parsed = new URL(value);
    return parsed.protocol === "https:" ||
      (parsed.protocol === "http:" && ["localhost", "127.0.0.1", "[::1]"].includes(parsed.hostname));
  } catch { return false; }
}
// Short human-readable code shown both in the browser waiting page and in the
// Android approval card. It is derived from the unguessable request ID, so it
// is not a secret; it lets the owner confirm that the browser request and the
// phone prompt belong together.
async function verificationCode(deviceId, requestId) {
  const hex = await sha256(deviceId + ":" + requestId);
  const alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
  let out = "";
  for (let i = 0; i < 8; i++) out += alphabet[parseInt(hex.slice(i * 2, i * 2 + 2), 16) % alphabet.length];
  return out.slice(0, 4) + "-" + out.slice(4);
}
function publicRequest(pending) {
  return {
    id: pending.id,
    client_name: pending.clientName || "MCP client",
    scope: pending.scope,
    created_at: pending.createdAt,
    expires_at: pending.expiresAt,
    verification_code: pending.verificationCode
  };
}

function page(body, script = "") {
  return new Response(`<!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>OmniControl authorization</title><style>
  *{box-sizing:border-box}body{margin:0;background:#070b08;color:#e8f1ea;font:15px system-ui;min-height:100vh;display:grid;place-items:center;padding:22px}
  main{width:min(100%,460px);background:#101a13;border:1px solid #203629;border-radius:22px;padding:26px}h1{color:#28e879;font-size:22px;margin:0 0 8px;letter-spacing:1px}
  p{color:#a7b8ac;line-height:1.55}code{color:#e8f1ea;word-break:break-all}.code{font-size:30px;font-weight:800;letter-spacing:5px;color:#28e879;margin:18px 0;text-align:center}
  .status{display:flex;align-items:center;gap:10px;margin-top:20px;padding:14px;border-radius:12px;background:#07100a;border:1px solid #203629;color:#e8f1ea}
  .dot{width:10px;height:10px;border-radius:50%;background:#28e879;animation:pulse 1.2s infinite}@keyframes pulse{50%{opacity:.25}}
  .bad{color:#ff9b8a}.ok{color:#28e879}.hint{font-size:12px;color:#91a398}
  </style><main><h1>OMNICONTROL</h1>${body}</main>${script ? `<script>${script}</script>` : ""}</html>`, {
    headers: {
      "content-type": "text/html; charset=utf-8",
      "cache-control": "no-store",
      "x-content-type-options": "nosniff",
      "referrer-policy": "no-referrer",
      "content-security-policy": "default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; connect-src 'self'; base-uri 'none'; frame-ancestors 'none'"
    }
  });
}

export class DeviceRelay {
  constructor(state, env) {
    this.state = state;
    this.env = env;
    this.pending = new Map();
  }

  async fetch(request) {
    const url = new URL(request.url);
    const path = url.pathname;
    const deviceId = (request.headers.get("x-omnicontrol-device-id") || "").toUpperCase();
    if (path === "/connect") return this.connectDevice(request, deviceId);
    if (path === "/register" && request.method === "POST") return this.registerDevice(request, deviceId);
    if (path === "/pending" && request.method === "GET") return this.listPendingRequests(request, deviceId);
    if (path === "/approve" && request.method === "POST") return this.decideRequest(request, deviceId);
    if (path === "/clients" && request.method === "GET") return this.listClients(request, deviceId);
    if (path === "/revoke" && request.method === "POST") return this.revokeTokens(request, deviceId);
    if (path === "/status" && request.method === "GET") return this.deviceStatus(request, deviceId);
    if (path === "/bearer-token" && request.method === "POST") return this.issueBearerToken(request, deviceId);
    if (path === "/bearer-token" && request.method === "GET") return this.bearerTokenStatus(request, deviceId);
    if (path === "/bearer-token/revoke" && request.method === "POST") return this.revokeBearerToken(request, deviceId);
    if (path === "/oauth/register" && request.method === "POST") return this.registerClient(request);
    if (path === "/oauth/authorize" && request.method === "GET") return this.authorize(request, deviceId);
    if (path === "/oauth/consent" && request.method === "GET") return this.consentPage(request);
    if (path === "/oauth/consent/status" && request.method === "GET") return this.consentStatus(request);
    if (path === "/oauth/token" && request.method === "POST") return this.exchangeToken(request);
    if (path === "/mcp") return this.handleMcp(request, deviceId);
    return json({ error: "Not found" }, 404);
  }

  // ---- device credential authentication -----------------------------------

  // Checks the per-installation device credential. When allowClaim is true the
  // first authenticated contact binds the credential hash to this device.
  async authenticateDevice(request, allowClaim = false) {
    const token = bearer(request);
    if (!token || token.length < 32 || token.length > 256) {
      return { ok: false, response: json({ error: "unauthorized", reason: "missing_or_malformed_device_credential" }, 401) };
    }
    const tokenHash = await sha256(token);
    const storedHash = await this.state.storage.get("deviceCredentialHash");
    if (!storedHash) {
      if (!allowClaim) return { ok: false, response: json({ error: "unauthorized", reason: "device_not_registered" }, 401) };
      return { ok: true, tokenHash, firstUse: true };
    }
    if (!timingSafeEqual(storedHash, tokenHash)) {
      return { ok: false, response: json({ error: "unauthorized", reason: "device_credential_mismatch" }, 401) };
    }
    return { ok: true, tokenHash, firstUse: false };
  }

  async registerDevice(request, deviceId) {
    const auth = await this.authenticateDevice(request, true);
    if (!auth.ok) return auth.response;
    if (auth.firstUse) await this.state.storage.put("deviceCredentialHash", auth.tokenHash);
    const registeredAt = (await this.state.storage.get("registeredAt")) || Date.now();
    await this.state.storage.put("registeredAt", registeredAt);
    if (deviceId) await this.state.storage.put("deviceId", deviceId);
    return json({
      device_id: deviceId,
      registered: true,
      registered_at: registeredAt,
      relay_connected: this.openSockets().length > 0
    });
  }

  openSockets() {
    return this.state.getWebSockets().filter((socket) => socket.readyState === 1);
  }

  // ---- device WebSocket relay ---------------------------------------------

  async connectDevice(request, deviceId) {
    if ((request.headers.get("Upgrade") || "").toLowerCase() !== "websocket") {
      return json({ error: "WebSocket upgrade required" }, 426);
    }
    const auth = await this.authenticateDevice(request, true);
    if (!auth.ok) return auth.response;
    if (auth.firstUse) await this.state.storage.put("deviceCredentialHash", auth.tokenHash);
    if (deviceId) await this.state.storage.put("deviceId", deviceId);
    const pair = new WebSocketPair();
    const client = pair[0];
    const server = pair[1];
    for (const existing of this.state.getWebSockets()) {
      try { existing.close(4001, "Replaced device session"); } catch {}
    }
    this.state.acceptWebSocket(server);
    // Deliver every pending authorization request right after (re)connecting.
    // This is the recovery path when the app was closed or offline when the
    // MCP client started the authorization.
    const pending = await this.pendingRequests();
    for (const item of pending) {
      try { server.send(JSON.stringify({ type: "auth_request", request: publicRequest(item) })); } catch {}
    }
    return new Response(null, { status: 101, webSocket: client });
  }

  async pendingRequests() {
    const now = Date.now();
    const stored = await this.state.storage.list({ prefix: "auth:" });
    const out = [];
    for (const [key, value] of stored) {
      if (!value) continue;
      if (value.status === "pending" && value.expiresAt > now) out.push(value);
      else if (value.expiresAt <= now) await this.state.storage.delete(key);
    }
    return out.sort((a, b) => a.createdAt - b.createdAt);
  }

  async notifyDevice(pending) {
    const payload = JSON.stringify({ type: "auth_request", request: publicRequest(pending) });
    for (const socket of this.openSockets()) {
      try { socket.send(payload); } catch {}
    }
  }

  async notifyResolved(requestId, status) {
    const payload = JSON.stringify({ type: "auth_resolved", request_id: requestId, status });
    for (const socket of this.openSockets()) {
      try { socket.send(payload); } catch {}
    }
  }

  async listPendingRequests(request, deviceId) {
    const auth = await this.authenticateDevice(request);
    if (!auth.ok) return auth.response;
    const pending = await this.pendingRequests();
    return json({ device_id: deviceId, requests: pending.map(publicRequest), server_time: Date.now() });
  }

  async decideRequest(request, deviceId) {
    const auth = await this.authenticateDevice(request);
    if (!auth.ok) return auth.response;
    let body;
    try { body = await request.json(); } catch { return json({ error: "invalid_request" }, 400); }
    const id = typeof body?.request_id === "string" ? body.request_id : "";
    const decision = body?.decision === "approve" ? "approve" : body?.decision === "deny" ? "deny" : "";
    if (!/^[A-Za-z0-9_-]{16,64}$/.test(id) || !decision) return json({ error: "invalid_request" }, 400);
    const key = "auth:" + id;
    const pending = await this.state.storage.get(key);
    if (!pending || (deviceId && pending.deviceId !== deviceId)) return json({ error: "request_not_found" }, 404);
    if (pending.status !== "pending") {
      return json({ error: "already_decided", status: pending.status }, 409);
    }
    const now = Date.now();
    if (pending.expiresAt <= now) {
      await this.state.storage.delete(key);
      return json({ error: "request_expired" }, 410);
    }
    if (decision === "deny") {
      await this.state.storage.put(key, { ...pending, status: "denied", decidedAt: now, expiresAt: now + DECISION_RETENTION_MS });
      await this.notifyResolved(id, "denied");
      return json({ status: "denied", request_id: id });
    }
    const code = randomToken(32);
    const codeHash = await sha256(code);
    await this.state.storage.put("code:" + codeHash, {
      deviceId: pending.deviceId,
      resource: pending.resource,
      clientId: pending.clientId,
      clientName: pending.clientName,
      redirectUri: pending.redirectUri,
      challenge: pending.challenge,
      state: pending.state,
      scope: pending.scope,
      createdAt: now,
      expiresAt: now + AUTH_CODE_TTL_MS
    });
    const target = new URL(pending.redirectUri);
    target.searchParams.set("code", code);
    target.searchParams.set("state", pending.state);
    target.searchParams.set("iss", uOrigin(request) + "/oauth/" + pending.deviceId);
    await this.state.storage.put(key, {
      ...pending,
      status: "approved",
      decidedAt: now,
      redirectTo: target.toString(),
      expiresAt: now + DECISION_RETENTION_MS
    });
    await this.notifyResolved(id, "approved");
    return json({ status: "approved", request_id: id });
  }

  async listClients(request, deviceId) {
    const auth = await this.authenticateDevice(request);
    if (!auth.ok) return auth.response;
    const now = Date.now();
    const tokens = await this.state.storage.list({ prefix: "oauth-token:" });
    const refresh = await this.state.storage.list({ prefix: "oauth-refresh:" });
    const map = new Map();
    const entry = (record) => {
      let item = map.get(record.clientId);
      if (!item) {
        item = {
          client_id: record.clientId,
          name: record.clientName || "MCP client",
          scopes: new Set(),
          access_tokens: 0,
          refresh_sessions: 0,
          connected_at: record.createdAt,
          expires_at: record.expiresAt
        };
        map.set(record.clientId, item);
      }
      for (const scope of String(record.scope || "").split(/\s+/)) if (scope) item.scopes.add(scope);
      item.connected_at = Math.min(item.connected_at, record.createdAt);
      item.expires_at = Math.max(item.expires_at, record.expiresAt);
      return item;
    };
    for (const [, record] of tokens) {
      if (!record || record.expiresAt <= now) continue;
      entry(record).access_tokens += 1;
    }
    for (const [, record] of refresh) {
      if (!record || record.expiresAt <= now) continue;
      entry(record).refresh_sessions += 1;
    }
    const clients = [...map.values()]
      .map((item) => ({ ...item, scopes: [...item.scopes] }))
      .sort((a, b) => a.connected_at - b.connected_at);
    return json({ device_id: deviceId, clients, server_time: now });
  }

  async revokeTokens(request, deviceId) {
    const auth = await this.authenticateDevice(request);
    if (!auth.ok) return auth.response;
    let body = {};
    try { body = await request.json(); } catch {}
    const clientId = typeof body?.client_id === "string" && body.client_id ? body.client_id : "";
    const now = Date.now();
    let revoked = 0;
    for (const prefix of ["oauth-token:", "oauth-refresh:"]) {
      const records = await this.state.storage.list({ prefix });
      for (const [key, record] of records) {
        if (!clientId || record?.clientId === clientId) {
          await this.state.storage.delete(key);
          revoked += 1;
        }
      }
    }
    // Pending authorization requests for the revoked client are denied too, so
    // an in-flight browser flow cannot finish after the owner disconnected it.
    const pending = await this.state.storage.list({ prefix: "auth:" });
    for (const [key, record] of pending) {
      if (!record || record.status !== "pending") continue;
      if (clientId && record.clientId !== clientId) continue;
      await this.state.storage.put(key, { ...record, status: "denied", decidedAt: now, expiresAt: now + DECISION_RETENTION_MS });
      await this.notifyResolved(record.id, "denied");
    }
    return json({ revoked, client_id: clientId || null });
  }

  async deviceStatus(request, deviceId) {
    const auth = await this.authenticateDevice(request);
    if (!auth.ok) return auth.response;
    const pending = await this.pendingRequests();
    const now = Date.now();
    const tokens = await this.state.storage.list({ prefix: "oauth-token:" });
    const clients = new Set();
    for (const [, record] of tokens) if (record && record.expiresAt > now) clients.add(record.clientId);
    return json({
      device_id: deviceId,
      registered: true,
      registered_at: (await this.state.storage.get("registeredAt")) || null,
      relay_connected: this.openSockets().length > 0,
      pending_requests: pending.length,
      active_clients: clients.size,
      server_time: now
    });
  }

  // ---- optional device bearer token ---------------------------------------

  // Issues (or re-issues) the single copy-paste bearer token for this device.
  // The raw token is returned once so the owner can copy it; only its hash and
  // a non-secret preview are stored. Device registration is required, so a
  // bearer token can never be created before the device credential is bound.
  async issueBearerToken(request, deviceId) {
    const auth = await this.authenticateDevice(request);
    if (!auth.ok) return auth.response;
    const token = randomToken(32);
    const tokenHash = await sha256(token);
    const now = Date.now();
    const record = {
      tokenHash,
      preview: token.slice(-4),
      deviceId,
      scope: "mcp",
      aud: uOrigin(request) + "/mcp/" + deviceId,
      createdAt: now,
      expiresAt: now + BEARER_TOKEN_TTL_MS
    };
    // A new issue replaces the previous record, so the old token stops working.
    await this.state.storage.put(BEARER_TOKEN_KEY, record);
    console.log(JSON.stringify({ event: "bearer_token_issued", deviceId }));
    return json({
      token,
      token_type: "Bearer",
      scope: record.scope,
      preview: record.preview,
      created_at: now,
      expires_at: record.expiresAt,
      authorization_header: "Authorization: Bearer " + token
    }, 201);
  }

  // Reports whether a token exists, without ever returning its value. The
  // Android app uses this to refresh its status and to clear a stale local copy.
  async bearerTokenStatus(request, deviceId) {
    const auth = await this.authenticateDevice(request);
    if (!auth.ok) return auth.response;
    const record = await this.state.storage.get(BEARER_TOKEN_KEY);
    if (!record) return json({ device_id: deviceId, has_token: false });
    const now = Date.now();
    if (record.expiresAt <= now) {
      await this.state.storage.delete(BEARER_TOKEN_KEY);
      return json({ device_id: deviceId, has_token: false, expired: true });
    }
    return json({
      device_id: deviceId,
      has_token: true,
      preview: record.preview,
      scope: record.scope,
      created_at: record.createdAt,
      expires_at: record.expiresAt
    });
  }

  async revokeBearerToken(request, deviceId) {
    const auth = await this.authenticateDevice(request);
    if (!auth.ok) return auth.response;
    await this.state.storage.delete(BEARER_TOKEN_KEY);
    console.log(JSON.stringify({ event: "bearer_token_revoked", deviceId }));
    return json({ device_id: deviceId, revoked: true, has_token: false });
  }

  // ---- OAuth 2.1 authorization server --------------------------------------

  async registerClient(request) {
    let body;
    try { body = await request.json(); } catch { return json({ error: "Invalid JSON" }, 400); }
    if (body.token_endpoint_auth_method !== "none") return json({ error: "Only public PKCE clients are supported" }, 400);
    if (body.grant_types && (!Array.isArray(body.grant_types) || !body.grant_types.includes("authorization_code") || body.grant_types.some((g) => !["authorization_code", "refresh_token"].includes(g)))) return json({ error: "Unsupported grant type" }, 400);
    if (body.response_types && (body.response_types.length !== 1 || body.response_types[0] !== "code")) return json({ error: "Only code response_type is supported" }, 400);
    const redirects = Array.isArray(body.redirect_uris) ? body.redirect_uris : [];
    if (!redirects.length || redirects.length > 10 || redirects.some((value) => !isPublicClientRedirect(value))) return json({ error: "Invalid redirect_uris" }, 400);
    const existing = await this.state.storage.list({ prefix: "client:" });
    if (existing.size >= MAX_CLIENTS_PER_DEVICE) return json({ error: "Too many registered clients" }, 429);
    const clientId = randomToken(24);
    await this.state.storage.put("client:" + clientId, {
      redirectUris: redirects,
      name: String(body.client_name || "MCP client").slice(0, 80),
      createdAt: Date.now()
    });
    return json({ client_id: clientId, client_id_issued_at: Math.floor(Date.now() / 1000), redirect_uris: redirects, token_endpoint_auth_method: "none", grant_types: ["authorization_code", "refresh_token"], response_types: ["code"], application_type: "web" }, 201);
  }

  async resolveClient(clientId) {
    const registered = await this.state.storage.get("client:" + clientId);
    if (registered) return registered;

    // ChatGPT may identify itself with a Client ID Metadata Document (CIMD)
    // instead of calling our Dynamic Client Registration endpoint.
    let metadataUrl;
    try {
      metadataUrl = new URL(clientId);
      if (metadataUrl.protocol !== "https:" || metadataUrl.hostname !== "chatgpt.com" ||
          !metadataUrl.pathname.startsWith("/oauth/") || metadataUrl.search || metadataUrl.hash) return null;
    } catch { return null; }

    try {
      const response = await fetch(metadataUrl.toString(), {
        headers: { accept: "application/json" },
        signal: AbortSignal.timeout(5000)
      });
      if (!response.ok) {
        console.warn(JSON.stringify({ event: "oauth_cimd_rejected", reason: "metadata_http_error", status: response.status }));
        return null;
      }
      const metadata = await response.json();
      const methods = Array.isArray(metadata.token_endpoint_auth_methods_supported)
        ? metadata.token_endpoint_auth_methods_supported
        : [metadata.token_endpoint_auth_method || "none"];
      const redirects = Array.isArray(metadata.redirect_uris) ? metadata.redirect_uris : [];
      const invalid = metadata.client_id !== clientId || !methods.includes("none") ||
        !redirects.length || redirects.length > 10 || redirects.some((value) => !isPublicClientRedirect(value));
      if (invalid) {
        console.warn(JSON.stringify({ event: "oauth_cimd_rejected", reason: "metadata_validation_failed", hasClientId: metadata.client_id === clientId, supportsPublicClient: methods.includes("none"), redirectCount: redirects.length }));
        return null;
      }
      const client = {
        redirectUris: redirects,
        name: String(metadata.client_name || metadata.name || "ChatGPT").slice(0, 80),
        createdAt: Date.now(),
        cimd: true
      };
      await this.state.storage.put("client:" + clientId, client);
      return client;
    } catch (error) {
      console.warn(JSON.stringify({ event: "oauth_cimd_rejected", reason: error?.name === "TimeoutError" ? "metadata_fetch_timeout" : "metadata_fetch_failed", errorType: String(error?.name || "Error").slice(0, 40) }));
      return null;
    }
  }

  async authorize(request, deviceId) {
    const u = new URL(request.url);
    const clientId = u.searchParams.get("client_id") || "";
    const publicOrigin = uOrigin(request);
    const expectedResource = publicOrigin + "/mcp/" + deviceId;
    const resource = u.searchParams.get("resource") || expectedResource;
    const redirectUri = u.searchParams.get("redirect_uri") || "";
    const challenge = u.searchParams.get("code_challenge") || "";
    const state = u.searchParams.get("state") || "";
    const requestedScopes = (u.searchParams.get("scope") || "mcp").split(/\s+/).filter(Boolean);
    // Log only categorical validation outcomes. Never log client IDs, redirect
    // URIs, state, authorization codes, bearer credentials, or PKCE material.
    const reject = (error, reason, extra = {}) => {
      console.warn(JSON.stringify({ event: "oauth_authorize_rejected", reason, deviceId, hasClientId: !!clientId, hasRedirectUri: !!redirectUri, hasChallenge: !!challenge, hasState: !!state, ...extra }));
      return json({ error, reason }, 400);
    };
    if (!deviceId) return reject("invalid_request", "missing_device_context");
    if (resource !== expectedResource) return reject("invalid_target", "resource_mismatch");
    if (!requestedScopes.includes("mcp") || requestedScopes.some((scope) => !["mcp", "offline_access"].includes(scope))) {
      return reject("invalid_scope", "unsupported_or_missing_scope");
    }
    const responseType = u.searchParams.get("response_type");
    if (responseType !== "code") {
      const safeResponseType = responseType == null ? null : responseType.slice(0, 40).replace(/[^A-Za-z0-9 _.-]/g, "?");
      return reject("unsupported_response_type", "response_type_not_code", { receivedResponseType: safeResponseType });
    }
    const client = await this.resolveClient(clientId);
    if (!client) return reject("invalid_client", "client_metadata_unavailable_or_invalid");
    if (!redirectUri || !client.redirectUris.includes(redirectUri)) return reject("invalid_request", "redirect_uri_not_registered", { registeredRedirectCount: client.redirectUris.length });
    if (u.searchParams.get("code_challenge_method") !== "S256") return reject("invalid_request", "pkce_method_must_be_s256");
    if (!/^[A-Za-z0-9_-]{43,128}$/.test(challenge)) return reject("invalid_request", "pkce_challenge_missing_or_malformed", { challengeLength: challenge.length });
    if (!state || state.length > 512) return reject("invalid_request", "state_missing_or_too_long", { stateLength: state.length });

    const pending = await this.pendingRequests();
    if (pending.length >= MAX_PENDING_PER_DEVICE) {
      console.warn(JSON.stringify({ event: "oauth_authorize_rejected", reason: "too_many_pending_requests", deviceId, pendingCount: pending.length }));
      return json({ error: "too_many_requests", reason: "too_many_pending_requests" }, 429);
    }

    const now = Date.now();
    const requestId = randomToken(24);
    const record = {
      id: requestId,
      deviceId,
      resource,
      clientId,
      clientName: client.name,
      redirectUri,
      challenge,
      state,
      scope: requestedScopes.join(" "),
      createdAt: now,
      expiresAt: now + AUTH_REQUEST_TTL_MS,
      status: "pending",
      verificationCode: await verificationCode(deviceId, requestId)
    };
    await this.state.storage.put("auth:" + requestId, record);
    await this.notifyDevice(record);
    console.log(JSON.stringify({ event: "oauth_authorization_pending", deviceId, requestId, relayConnected: this.openSockets().length > 0 }));
    return Response.redirect(new URL("/oauth/" + encodeURIComponent(deviceId) + "/consent?request_id=" + encodeURIComponent(requestId), publicOrigin), 303);
  }

  // Browser waiting page. It never approves anything: it only shows the request
  // and polls for the decision that the device owner makes in the Android app.
  async consentPage(request) {
    const id = new URL(request.url).searchParams.get("request_id") || "";
    const pending = /^[A-Za-z0-9_-]{16,64}$/.test(id) ? await this.state.storage.get("auth:" + id) : null;
    if (!pending || (pending.status === "pending" && pending.expiresAt <= Date.now())) {
      return page(`<p class="bad">This authorization request expired. Return to your MCP client and start again.</p>`);
    }
    if (pending.status === "denied") {
      return page(`<p class="bad">Connection denied on the device. You can close this page.</p>`);
    }
    const script = `
      (function(){
        var id = new URLSearchParams(location.search).get("request_id") || "";
        var statusEl = document.getElementById("status");
        var textEl = document.getElementById("status-text");
        function render(state, data){
          if (state === "approved" && data.redirect_to) { textEl.textContent = "Approved. Redirecting to your MCP client…"; location.replace(data.redirect_to); return; }
          if (state === "denied") { statusEl.className = "status bad"; textEl.textContent = "Connection denied on the device. You can close this page."; return; }
          if (state === "expired") { statusEl.className = "status bad"; textEl.textContent = "Request expired. Start again from your MCP client."; return; }
          textEl.textContent = "Waiting for approval in the OmniControl app…";
        }
        function poll(){
          fetch("consent/status?request_id=" + encodeURIComponent(id), { cache: "no-store" })
            .then(function(r){ return r.json(); })
            .then(function(data){ render(data.status, data); if (data.status === "pending") setTimeout(poll, 2000); })
            .catch(function(){ setTimeout(poll, 3000); });
        }
        poll();
      })();`;
    return page(
      `<p><strong>${escapeHtml(pending.clientName || "MCP client")}</strong> wants to connect to this OmniControl device:</p>
       <p><code>${escapeHtml(pending.deviceId)}</code></p>
       <p>Requested permissions: <strong>${escapeHtml(pending.scope)}</strong> (device actions stay subject to Android safety settings).</p>
       <p>Open <strong>OmniControl</strong> on your phone and approve this request. Check that the code on your phone matches:</p>
       <div class="code">${escapeHtml(pending.verificationCode)}</div>
       <div class="status" id="status"><span class="dot"></span><span id="status-text">Waiting for approval in the OmniControl app…</span></div>
       <p class="hint">This page cannot approve the connection. Only the device owner can approve it inside the OmniControl app. The request expires after five minutes.</p>`,
      script
    );
  }

  async consentStatus(request) {
    const id = new URL(request.url).searchParams.get("request_id") || "";
    if (!/^[A-Za-z0-9_-]{16,64}$/.test(id)) return json({ status: "expired" });
    const key = "auth:" + id;
    const pending = await this.state.storage.get(key);
    if (!pending) return json({ status: "expired" });
    const now = Date.now();
    if (pending.status === "pending") {
      if (pending.expiresAt <= now) {
        await this.state.storage.delete(key);
        return json({ status: "expired" });
      }
      return json({ status: "pending", expires_at: pending.expiresAt, verification_code: pending.verificationCode });
    }
    if (pending.status === "approved") {
      if (pending.expiresAt <= now) {
        await this.state.storage.delete(key);
        return json({ status: "expired" });
      }
      return json({ status: "approved", redirect_to: pending.redirectTo });
    }
    if (pending.status === "denied") return json({ status: "denied" });
    return json({ status: "expired" });
  }

  async exchangeToken(request) {
    const form = await request.formData();
    const grantType = String(form.get("grant_type") || "");
    const clientId = String(form.get("client_id") || "");
    const requestedResource = form.get("resource");

    if (grantType === "refresh_token") {
      const rawRefreshToken = String(form.get("refresh_token") || "");
      if (!rawRefreshToken || !clientId) return json({ error: "invalid_request" }, 400);
      const refreshKey = "oauth-refresh:" + await sha256(rawRefreshToken);
      const record = await this.state.storage.get(refreshKey);
      if (!record || record.expiresAt < Date.now() || record.clientId !== clientId ||
          (requestedResource && requestedResource !== record.resource)) return json({ error: "invalid_grant" }, 400);
      await this.state.storage.delete(refreshKey);
      return this.issueTokens(record);
    }

    if (grantType !== "authorization_code") return json({ error: "unsupported_grant_type" }, 400);
    const code = String(form.get("code") || "");
    const verifier = String(form.get("code_verifier") || "");
    const redirectUri = String(form.get("redirect_uri") || "");
    if (!code || !clientId || !/^[A-Za-z0-9._~-]{43,128}$/.test(verifier)) return json({ error: "invalid_request" }, 400);
    const key = "code:" + await sha256(code);
    const record = await this.state.storage.get(key);
    if (!record || record.expiresAt < Date.now() || record.clientId !== clientId || record.redirectUri !== redirectUri ||
        (requestedResource && requestedResource !== record.resource)) return json({ error: "invalid_grant" }, 400);
    const digest = await crypto.subtle.digest("SHA-256", encoder.encode(verifier));
    const challenge = btoa(String.fromCharCode(...new Uint8Array(digest))).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/g, "");
    if (!timingSafeEqual(challenge, record.challenge)) return json({ error: "invalid_grant" }, 400);
    await this.state.storage.delete(key);
    return this.issueTokens(record);
  }

  async issueTokens(record) {
    const now = Date.now();
    const accessToken = randomToken(32);
    const tokenHash = await sha256(accessToken);
    await this.state.storage.put("oauth-token:" + tokenHash, {
      clientId: record.clientId,
      clientName: record.clientName || "MCP client",
      scope: record.scope,
      aud: record.resource,
      createdAt: now,
      expiresAt: now + ACCESS_TOKEN_TTL_MS
    });
    const response = { access_token: accessToken, token_type: "Bearer", expires_in: ACCESS_TOKEN_TTL_MS / 1000, scope: record.scope };
    if (record.scope.split(/\s+/).includes("offline_access")) {
      const refreshToken = randomToken(48);
      await this.state.storage.put("oauth-refresh:" + await sha256(refreshToken), {
        clientId: record.clientId,
        clientName: record.clientName || "MCP client",
        resource: record.resource,
        scope: record.scope,
        createdAt: now,
        expiresAt: now + REFRESH_TOKEN_TTL_MS
      });
      response.refresh_token = refreshToken;
    }
    return json(response);
  }

  // ---- MCP resource server -------------------------------------------------

  async handleMcp(request, deviceId) {
    const publicOrigin = uOrigin(request);
    const challenge = () => json({ error: "invalid_token" }, 401, {
      "www-authenticate": `Bearer resource_metadata="${publicOrigin}/.well-known/oauth-protected-resource/mcp/${deviceId}"`
    });
    if (request.method !== "POST") return json({ error: "method_not_allowed" }, 405, { allow: "POST" });
    const token = bearer(request);
    if (!token) return challenge();
    const audience = publicOrigin + "/mcp/" + deviceId;
    const hash = await sha256(token);
    // Method 1 (legacy): OAuth 2.1 access token. This path is unchanged.
    const record = await this.state.storage.get("oauth-token:" + hash);
    const oauthOk = !!record && record.expiresAt >= Date.now() && record.aud === audience &&
      String(record.scope || "").split(/\s+/).includes("mcp");
    // Method 2 (optional): device bearer token. It is checked only when no OAuth
    // token matched, so existing OAuth clients keep working exactly as before.
    let bearerOk = false;
    if (!oauthOk) {
      const bearerRecord = await this.state.storage.get(BEARER_TOKEN_KEY);
      bearerOk = !!bearerRecord &&
        bearerRecord.expiresAt >= Date.now() &&
        bearerRecord.deviceId === deviceId &&
        bearerRecord.aud === audience &&
        String(bearerRecord.scope || "").split(/\s+/).includes("mcp") &&
        timingSafeEqual(bearerRecord.tokenHash, hash);
    }
    if (!oauthOk && !bearerOk) return challenge();
    const activeSocket = this.openSockets()[0];
    if (!activeSocket) return json({ error: "Android device is offline" }, 503);
    const body = await request.text();
    if (encoder.encode(body).byteLength > MAX_BODY_BYTES) return json({ error: "Request body too large" }, 413);
    // MCP 2026-07-28 mirrors method and protocol version into headers and the
    // server must validate them against the body. The Android local server
    // sits behind this relay, so forward the standard MCP headers unchanged.
    const headers = {};
    for (const name of ["mcp-protocol-version", "mcp-method", "mcp-name", "accept", "content-type"]) {
      const value = request.headers.get(name);
      if (value) headers[name] = value;
    }
    const requestId = crypto.randomUUID();
    return await new Promise((resolve) => {
      const timeout = setTimeout(() => {
        this.pending.delete(requestId);
        resolve(json({ error: "Android device request timed out" }, 504));
      }, REQUEST_TIMEOUT_MS);
      this.pending.set(requestId, { resolve, timeout });
      try {
        activeSocket.send(JSON.stringify({ type: "request", id: requestId, body, headers }));
      } catch {
        clearTimeout(timeout);
        this.pending.delete(requestId);
        resolve(json({ error: "Device relay connection failed" }, 503));
      }
    });
  }

  webSocketMessage(_socket, message) {
    let packet;
    try { packet = JSON.parse(typeof message === "string" ? message : new TextDecoder().decode(message)); } catch { return; }
    if (packet?.type !== "response" || typeof packet.id !== "string") return;
    const pending = this.pending.get(packet.id);
    if (!pending) return;
    clearTimeout(pending.timeout);
    this.pending.delete(packet.id);
    pending.resolve(new Response(packet.body || "", {
      status: Number.isInteger(packet.status) ? packet.status : 200,
      headers: JSON_HEADERS
    }));
  }

  webSocketClose(_socket, code, reason) {
    this.rejectPending(503, reason || "Device disconnected (" + code + ")");
  }

  webSocketError(_socket) {
    this.rejectPending(503, "Device WebSocket error");
  }

  rejectPending(status, message) {
    for (const [id, item] of this.pending) {
      clearTimeout(item.timeout);
      item.resolve(json({ error: message }, status));
      this.pending.delete(id);
    }
  }
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (url.pathname === "/health") {
      return json({ status: "ok", service: "OmniControl Relay", version: "2.0.0", time: new Date().toISOString() });
    }
    const resourceMeta = url.pathname.match(/^\/\.well-known\/oauth-protected-resource\/mcp\/(OC-[A-F0-9]{32})$/i);
    const serverMeta = url.pathname.match(/^\/\.well-known\/oauth-authorization-server\/oauth\/(OC-[A-F0-9]{32})$/i);
    const oauth = url.pathname.match(/^\/oauth\/(OC-[A-F0-9]{32})\/(register|authorize|consent|consent\/status|token)$/i);
    const device = url.pathname.match(/^\/device\/(OC-[A-F0-9]{32})\/(register|pending|approve|clients|revoke|status|connect)$/i);
    const bearerToken = url.pathname.match(/^\/device\/(OC-[A-F0-9]{32})\/bearer-token(\/revoke)?$/i);
    const mcp = url.pathname.match(/^\/mcp\/(OC-[A-F0-9]{32})$/i);
    const deviceId = (resourceMeta?.[1] || serverMeta?.[1] || oauth?.[1] || device?.[1] || bearerToken?.[1] || mcp?.[1] || "").toUpperCase();
    if (!deviceId) return json({ error: "Not found" }, 404);
    const origin = url.origin;
    const stub = env.DEVICE_RELAY.get(env.DEVICE_RELAY.idFromName(deviceId));
    if (resourceMeta) {
      return json({
        resource: origin + "/mcp/" + deviceId,
        authorization_servers: [origin + "/oauth/" + deviceId],
        bearer_methods_supported: ["header"],
        scopes_supported: ["mcp"]
      });
    }
    if (serverMeta) {
      return json({
        issuer: origin + "/oauth/" + deviceId,
        authorization_response_iss_parameter_supported: true,
        client_id_metadata_document_supported: true,
        authorization_endpoint: origin + "/oauth/" + deviceId + "/authorize",
        token_endpoint: origin + "/oauth/" + deviceId + "/token",
        registration_endpoint: origin + "/oauth/" + deviceId + "/register",
        response_types_supported: ["code"],
        grant_types_supported: ["authorization_code", "refresh_token"],
        code_challenge_methods_supported: ["S256"],
        token_endpoint_auth_methods_supported: ["none"],
        scopes_supported: ["mcp", "offline_access"]
      });
    }
    const forward = (path) => {
      const forwarded = new Request("https://device" + path + url.search, request);
      forwarded.headers.set("x-omnicontrol-device-id", deviceId);
      forwarded.headers.set("x-omnicontrol-origin", origin);
      return stub.fetch(forwarded);
    };
    if (oauth) {
      const map = { register: "/oauth/register", authorize: "/oauth/authorize", consent: "/oauth/consent", "consent/status": "/oauth/consent/status", token: "/oauth/token" };
      return forward(map[oauth[2]]);
    }
    if (device) {
      const map = { register: "/register", pending: "/pending", approve: "/approve", clients: "/clients", revoke: "/revoke", status: "/status", connect: "/connect" };
      return forward(map[device[2]]);
    }
    if (bearerToken) return forward(bearerToken[2] ? "/bearer-token/revoke" : "/bearer-token");
    if (mcp) return forward("/mcp");
    return json({ error: "Not found" }, 404);
  }
};
