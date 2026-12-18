const JSON_HEADERS = { "content-type": "application/json; charset=utf-8", "cache-control": "no-store" };
const MAX_BODY_BYTES = 1024 * 1024;
const REQUEST_TIMEOUT_MS = 30000;
const encoder = new TextEncoder();

function json(body, status = 200, headers = {}) {
  return new Response(JSON.stringify(body), { status, headers: { ...JSON_HEADERS, ...headers } });
}
function bearer(request) {
  const value = request.headers.get("authorization") || "";
  return value.startsWith("Bearer ") ? value.slice(7) : "";
}
async function sha256(value) {
  const digest = await crypto.subtle.digest("SHA-256", encoder.encode(value));
  return [...new Uint8Array(digest)].map((b) => b.toString(16).padStart(2, "0")).join("");
}
function randomToken(bytes = 32) {
  const data = crypto.getRandomValues(new Uint8Array(bytes));
  return btoa(String.fromCharCode(...data)).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/g, "");
}
function html(body) {
  return new Response(`<!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>OmniControl authorization</title><style>
  *{box-sizing:border-box}body{margin:0;background:#070b08;color:#e8f1ea;font:15px system-ui;min-height:100vh;display:grid;place-items:center;padding:22px}
  main{width:min(100%,440px);background:#101a13;border:1px solid #203629;border-radius:22px;padding:26px}h1{color:#28e879;font-size:22px;margin:0 0 8px}p{color:#a7b8ac;line-height:1.55}label{display:block;margin:22px 0 8px}input{width:100%;padding:15px;border-radius:12px;border:1px solid #395443;background:#07100a;color:white;font-size:19px;letter-spacing:3px}button{width:100%;padding:14px;border:0;border-radius:12px;background:#28e879;color:#041008;font-weight:800;margin-top:16px;font-size:15px}.deny{background:#27352c;color:white}.hint{font-size:12px;color:#91a398}
  </style><main><h1>OMNICONTROL</h1><b>Authorize device access</b>${body}</main></html>`, { headers: { "content-type": "text/html; charset=utf-8", "cache-control": "no-store", "x-content-type-options": "nosniff", "content-security-policy": "default-src 'none'; style-src 'unsafe-inline'; form-action 'self'; base-uri 'none'; frame-ancestors 'none'" } });
}

export class DeviceRelay {
  constructor(state, env) {
    this.state = state; this.env = env; this.socket = null; this.pending = new Map();
  }

  async fetch(request) {
    const url = new URL(request.url);
    const path = url.pathname;
    if (path === "/connect") return this.connectDevice(request);
    if (path === "/pairing-code" && request.method === "POST") return this.createPairingCode(request);
    if (path === "/manual-token" && request.method === "POST") return this.createManualToken(request);
    if (path === "/revoke-tokens" && request.method === "POST") return this.revokeTokens(request);
    if (path === "/oauth/register" && request.method === "POST") return this.registerClient(request);
    if (path === "/oauth/authorize" && request.method === "GET") return this.authorize(request);
    if (path === "/oauth/consent" && request.method === "GET") return this.consentPage(request);
    if (path === "/oauth/consent" && request.method === "POST") return this.approve(request);
    if (path === "/oauth/token" && request.method === "POST") return this.exchangeToken(request);
    if (path === "/mcp" && request.method === "POST") return this.handleMcp(request);
    return json({ error: "Not found" }, 404);
  }

  async connectDevice(request) {
    if ((request.headers.get("Upgrade") || "").toLowerCase() !== "websocket") return json({ error: "WebSocket upgrade required" }, 426);
    const token = bearer(request);
    if (token.length < 32) return json({ error: "Unauthorized" }, 401);
    const tokenHash = await sha256(token);
    const storedHash = await this.state.storage.get("deviceCredentialHash");
    if (storedHash && storedHash !== tokenHash) return json({ error: "Device credential mismatch" }, 403);
    if (!storedHash) await this.state.storage.put("deviceCredentialHash", tokenHash);
    const pair = new WebSocketPair(), client = pair[0], server = pair[1];
    for (const existing of this.state.getWebSockets()) { try { existing.close(4001, "Replaced device session"); } catch {} }
    this.state.acceptWebSocket(server); this.socket = server;
    return new Response(null, { status: 101, webSocket: client });
  }

  async createManualToken(request) {
    const token = bearer(request), storedHash = await this.state.storage.get("deviceCredentialHash");
    if (!storedHash || !token || await sha256(token) !== storedHash) return json({ error: "Unauthorized" }, 401);
    const accessToken = randomToken(32), tokenHash = await sha256(accessToken);
    await this.state.storage.put("oauth-token:" + tokenHash, { clientId: "manual-device-owner", scope: "mcp", aud: (request.headers.get("x-omnicontrol-origin") || uOrigin(request)) + "/mcp/" + (request.headers.get("x-omnicontrol-device-id") || ""), manual: true, createdAt: Date.now(), expiresAt: Date.now()+365*24*60*60*1000 });
    return json({ access_token: accessToken, token_type: "Bearer", expires_in: 31536000, scope: "mcp" });
  }

  async revokeTokens(request) {
    const token = bearer(request), storedHash = await this.state.storage.get("deviceCredentialHash");
    if (!storedHash || !token || await sha256(token) !== storedHash) return json({ error: "Unauthorized" }, 401);
    const access = await this.state.storage.list({ prefix: "oauth-token:" });
    const refresh = await this.state.storage.list({ prefix: "oauth-refresh:" });
    for (const key of access.keys()) await this.state.storage.delete(key);
    for (const key of refresh.keys()) await this.state.storage.delete(key);
    return json({ revoked: access.size + refresh.size });
  }

  async createPairingCode(request) {
    const token = bearer(request);
    const storedHash = await this.state.storage.get("deviceCredentialHash");
    if (!token || token.length < 32) return json({ error: "Unauthorized" }, 401);
    const tokenHash = await sha256(token);
    // The pairing action may race the WebSocket's first onOpen. Claim the
    // device credential here too, so token generation does not depend on
    // relay connection timing. Once claimed, the credential cannot change.
    if (storedHash && storedHash !== tokenHash) return json({ error: "Unauthorized" }, 401);
    if (!storedHash) await this.state.storage.put("deviceCredentialHash", tokenHash);
    const pairingToken = randomToken(32);
    const pairingHash = await sha256(pairingToken);
    const now = Date.now();
    // Keep a small set of outstanding one-time tokens. Generating a fresh
    // token must not invalidate one already copied while the UI is updating.
    const outstanding = await this.state.storage.list({ prefix: "pairing:" });
    for (const [key, value] of outstanding) {
      if (!value || value.expiresAt <= now) await this.state.storage.delete(key);
    }
    const current = await this.state.storage.list({ prefix: "pairing:" });
    if (current.size >= 5) {
      const oldest = [...current.entries()].sort((a, b) => a[1].createdAt - b[1].createdAt)[0];
      if (oldest) await this.state.storage.delete(oldest[0]);
    }
    await this.state.storage.put("pairing:" + pairingHash, { expiresAt: now + 5 * 60 * 1000, createdAt: now });
    return json({ pairing_token: pairingToken, expires_in: 300 });
  }

  async registerClient(request) {
    let body; try { body = await request.json(); } catch { return json({ error: "Invalid JSON" }, 400); }
    if (body.token_endpoint_auth_method !== "none") return json({ error: "Only public PKCE clients are supported" }, 400);
    if (body.grant_types && (!Array.isArray(body.grant_types) || !body.grant_types.includes("authorization_code") || body.grant_types.some((g) => !["authorization_code", "refresh_token"].includes(g)))) return json({ error: "Unsupported grant type" }, 400);
    if (body.response_types && (body.response_types.length !== 1 || body.response_types[0] !== "code")) return json({ error: "Only code response_type is supported" }, 400);
    const redirects = Array.isArray(body.redirect_uris) ? body.redirect_uris : [];
    if (!redirects.length || redirects.length > 10 || redirects.some((value) => { try { const parsed = new URL(value); return parsed.protocol !== "https:" && !(parsed.protocol === "http:" && ["localhost", "127.0.0.1", "[::1]"].includes(parsed.hostname)); } catch { return true; } })) return json({ error: "Invalid redirect_uris" }, 400);
    const clientId = randomToken(24);
    await this.state.storage.put("client:" + clientId, { redirectUris: redirects, name: String(body.client_name || "MCP client").slice(0, 80), createdAt: Date.now() });
    return json({ client_id: clientId, client_id_issued_at: Math.floor(Date.now()/1000), redirect_uris: redirects, token_endpoint_auth_method: "none", grant_types: ["authorization_code", "refresh_token"], response_types: ["code"], application_type: "web" }, 201);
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
        !redirects.length || redirects.length > 10 ||
        redirects.some((value) => {
          try {
            const parsed = new URL(value);
            return parsed.protocol !== "https:" &&
              !(parsed.protocol === "http:" && ["localhost", "127.0.0.1", "[::1]"].includes(parsed.hostname));
          } catch { return true; }
        });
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

  async authorize(request) {
    const u = new URL(request.url), clientId = u.searchParams.get("client_id") || "";
    const client = await this.resolveClient(clientId);
    const deviceId = request.headers.get("x-omnicontrol-device-id") || "";
    const publicOrigin = request.headers.get("x-omnicontrol-origin") || u.origin;
    const expectedResource = publicOrigin + "/mcp/" + deviceId;
    const resource = u.searchParams.get("resource") || expectedResource;
    const redirectUri = u.searchParams.get("redirect_uri") || "";
    const challenge = u.searchParams.get("code_challenge") || "";
    const state = u.searchParams.get("state") || "";
    const requestedScopes = (u.searchParams.get("scope") || "mcp").split(/\s+/).filter(Boolean);
    // Log only categorical validation outcomes. Never log client IDs, redirect URIs,
    // state, authorization codes, bearer credentials, or PKCE material.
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
    if (!client) return reject("invalid_client", "client_metadata_unavailable_or_invalid");
    if (!redirectUri || !client.redirectUris.includes(redirectUri)) return reject("invalid_request", "redirect_uri_not_registered", { registeredRedirectCount: client.redirectUris.length });
    if (u.searchParams.get("code_challenge_method") !== "S256") return reject("invalid_request", "pkce_method_must_be_s256");
    if (!/^[A-Za-z0-9_-]{43,128}$/.test(challenge)) return reject("invalid_request", "pkce_challenge_missing_or_malformed", { challengeLength: challenge.length });
    if (!state || state.length > 512) return reject("invalid_request", "state_missing_or_too_long", { stateLength: state.length });
    const requestId = randomToken(24);
    await this.state.storage.put("auth:" + requestId, { deviceId, resource, clientId, redirectUri, challenge, state, scope: requestedScopes.join(" "), createdAt: Date.now(), expiresAt: Date.now()+5*60*1000 });
    return Response.redirect(new URL("/oauth/" + encodeURIComponent(deviceId) + "/consent?request_id=" + encodeURIComponent(requestId), publicOrigin), 303);
  }

  async consentPage(request) {
    const id = new URL(request.url).searchParams.get("request_id") || "";
    const pending = await this.state.storage.get("auth:" + id);
    if (!pending || pending.expiresAt < Date.now()) return html("<p>This authorization request expired. Return to your MCP client and try again.</p>");
    const client = await this.state.storage.get("client:" + pending.clientId);
    return html(`<p><strong>${escapeHtml(client?.name || "MCP client")}</strong> wants to connect to this device:</p><p><code>${escapeHtml(pending.deviceId)}</code></p><p>Requested permissions: <strong>${escapeHtml(pending.scope)}</strong> (tools and device actions remain subject to Android safety settings).</p>
      <p>Paste the one-time authorization token generated inside the OmniControl Android app. The token expires after five minutes.</p>
      <form method="post" action="/oauth/${escapeHtml(pending.deviceId)}/consent"><input type="hidden" name="request_id" value="${escapeHtml(id)}"><label for="token">Token</label><input id="token" name="pairing_token" type="text" inputmode="text" autocapitalize="off" autocorrect="off" required maxlength="64" autocomplete="off" spellcheck="false"><button name="decision" value="approve">Approve &amp; Connect</button><button class="deny" name="decision" value="deny">Deny</button></form><p class="hint">Only approve if you started this connection from your own MCP client.</p>`);
  }

  async approve(request) {
    const form = await request.formData(), id = String(form.get("request_id") || "");
    const pending = await this.state.storage.get("auth:" + id);
    if (!pending || pending.expiresAt < Date.now()) return html("<p>Authorization request expired. Start again from your MCP client.</p>");
    if (form.get("decision") !== "approve") {
      await this.state.storage.delete("auth:" + id);
      return html("<p>Connection denied. You can close this page.</p>");
    }
    const supplied = String(form.get("pairing_token") || "").trim();
    const suppliedHash = /^[A-Za-z0-9_-]{40,64}$/.test(supplied) ? await sha256(supplied) : "";
    const pairingKey = suppliedHash ? "pairing:" + suppliedHash : "";
    const pairing = pairingKey ? await this.state.storage.get(pairingKey) : null;
    const attemptWindow = await this.state.storage.get("pairingAttemptWindow") || { startedAt: Date.now(), count: 0 };
    if (Date.now() - attemptWindow.startedAt > 5 * 60 * 1000) { attemptWindow.startedAt = Date.now(); attemptWindow.count = 0; }
    if (attemptWindow.count >= 20) return html("<p>Too many code attempts on this device. Wait five minutes and generate a new pairing code.</p>");
    if (!pairing || pairing.expiresAt <= Date.now()) {
      const reason = !supplied ? "TOKEN_EMPTY" : !suppliedHash ? "TOKEN_FORMAT_INVALID" : !pairing ? "TOKEN_NOT_FOUND_FOR_THIS_DEVICE" : "TOKEN_EXPIRED";
      console.warn(JSON.stringify({ event: "oauth_pairing_rejected", reason, deviceId: pending.deviceId, requestId: id, suppliedLength: supplied.length }));
      pending.attempts = (pending.attempts || 0) + 1;
      attemptWindow.count += 1;
      await this.state.storage.put("pairingAttemptWindow", attemptWindow);
      if (pending.attempts >= 5) await this.state.storage.delete("auth:" + id);
      else await this.state.storage.put("auth:" + id, pending);
      return html(pending.attempts >= 5
        ? "<p>Too many attempts. Start a new authorization request.</p>"
        : "<p>Pairing check failed: <strong>" + reason + "</strong>. Copy a fresh token from the same device and paste it without changing it.</p>");
    }
    await this.state.storage.delete(pairingKey);
    const code = randomToken(32);
    await this.state.storage.put("code:" + await sha256(code), { ...pending, expiresAt: Date.now()+60*1000 });
    await this.state.storage.delete("auth:" + id);
    const target = new URL(pending.redirectUri);
    target.searchParams.set("code", code); target.searchParams.set("state", pending.state); target.searchParams.set("iss", uOrigin(request) + "/oauth/" + pending.deviceId);
    return Response.redirect(target.toString(), 303);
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
    const key = "code:" + await sha256(code), record = await this.state.storage.get(key);
    if (!record || record.expiresAt < Date.now() || record.clientId !== clientId || record.redirectUri !== redirectUri ||
        (requestedResource && requestedResource !== record.resource)) return json({ error: "invalid_grant" }, 400);
    const digest = await crypto.subtle.digest("SHA-256", encoder.encode(verifier));
    const challenge = btoa(String.fromCharCode(...new Uint8Array(digest))).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/g, "");
    if (challenge !== record.challenge) return json({ error: "invalid_grant" }, 400);
    await this.state.storage.delete(key);
    return this.issueTokens(record);
  }

  async issueTokens(record) {
    const accessToken = randomToken(32), tokenHash = await sha256(accessToken);
    await this.state.storage.put("oauth-token:" + tokenHash, {
      clientId: record.clientId, scope: record.scope, aud: record.resource,
      createdAt: Date.now(), expiresAt: Date.now()+60*60*1000
    });
    const response = { access_token: accessToken, token_type: "Bearer", expires_in: 3600, scope: record.scope };
    if (record.scope.split(/\s+/).includes("offline_access")) {
      const refreshToken = randomToken(48);
      await this.state.storage.put("oauth-refresh:" + await sha256(refreshToken), {
        clientId: record.clientId, resource: record.resource, scope: record.scope,
        createdAt: Date.now(), expiresAt: Date.now()+30*24*60*60*1000
      });
      response.refresh_token = refreshToken;
    }
    return json(response);
  }

  async handleMcp(request) {
    const token = bearer(request);
    if (!token) { const deviceId = request.headers.get("x-omnicontrol-device-id") || ""; const publicOrigin = request.headers.get("x-omnicontrol-origin") || new URL(request.url).origin; return json({ error: "invalid_token" }, 401, { "www-authenticate": `Bearer resource_metadata="${publicOrigin}/.well-known/oauth-protected-resource/mcp/${deviceId}"` }); }
    const hash = await sha256(token), record = await this.state.storage.get("oauth-token:" + hash);
    const deviceId = request.headers.get("x-omnicontrol-device-id") || "";
    const publicOrigin = request.headers.get("x-omnicontrol-origin") || new URL(request.url).origin;
    if (!record || record.expiresAt < Date.now() || (record.aud && record.aud !== publicOrigin + "/mcp/" + deviceId)) return json({ error: "invalid_token" }, 401, { "www-authenticate": `Bearer resource_metadata="${publicOrigin}/.well-known/oauth-protected-resource/mcp/${deviceId}"` });
    const activeSocket = this.state.getWebSockets().find((s) => s.readyState === WebSocket.OPEN);
    if (!activeSocket) return json({ error: "Android device is offline" }, 503);
    const body = await request.text();
    if (encoder.encode(body).byteLength > MAX_BODY_BYTES) return json({ error: "Request body too large" }, 413);
    const requestId = crypto.randomUUID();
    return await new Promise((resolve) => {
      const timeout = setTimeout(() => { this.pending.delete(requestId); resolve(json({ error: "Android device request timed out" }, 504)); }, REQUEST_TIMEOUT_MS);
      this.pending.set(requestId, { resolve, timeout });
      try { activeSocket.send(JSON.stringify({ type: "request", id: requestId, body })); }
      catch { clearTimeout(timeout); this.pending.delete(requestId); resolve(json({ error: "Device relay connection failed" }, 503)); }
    });
  }

  webSocketMessage(_socket, message) {
    let packet; try { packet = JSON.parse(typeof message === "string" ? message : new TextDecoder().decode(message)); } catch { return; }
    if (packet?.type !== "response" || typeof packet.id !== "string") return;
    const pending = this.pending.get(packet.id); if (!pending) return;
    clearTimeout(pending.timeout); this.pending.delete(packet.id);
    pending.resolve(new Response(packet.body || "", { status: Number.isInteger(packet.status) ? packet.status : 200, headers: JSON_HEADERS }));
  }
  webSocketClose(socket, code, reason) { if (this.socket === socket) { this.socket = null; this.rejectPending(503, reason || "Device disconnected (" + code + ")"); } }
  webSocketError(socket) { if (this.socket === socket) { this.socket = null; this.rejectPending(503, "Device WebSocket error"); } }
  rejectPending(status, message) { for (const [id, item] of this.pending) { clearTimeout(item.timeout); item.resolve(json({ error: message }, status)); this.pending.delete(id); } }
}
function uOrigin(request) { return request.headers.get("x-omnicontrol-origin") || new URL(request.url).origin; }
function escapeHtml(value) { return String(value).replace(/[&<>"']/g, (c) => ({ "&":"&amp;", "<":"&lt;", ">":"&gt;", '"':"&quot;", "'":"&#39;" })[c]); }

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (url.pathname === "/health") return json({ status: "ok", service: "OmniControl Relay" });
    const resourceMeta = url.pathname.match(/^\/\.well-known\/oauth-protected-resource\/mcp\/(OC-[A-F0-9]{32})$/i);
    const serverMeta = url.pathname.match(/^\/\.well-known\/oauth-authorization-server\/oauth\/(OC-[A-F0-9]{32})$/i);
    const oauth = url.pathname.match(/^\/oauth\/(OC-[A-F0-9]{32})\/(register|authorize|consent|token)$/i);
    const pairing = url.pathname.match(/^\/device\/(OC-[A-F0-9]{32})\/(pairing-code|manual-token|revoke-tokens)$/i);
    const connect = url.pathname.match(/^\/device\/(OC-[A-F0-9]{32})\/connect$/i);
    const mcp = url.pathname.match(/^\/mcp\/(OC-[A-F0-9]{32})$/i);
    const deviceId = resourceMeta?.[1] || serverMeta?.[1] || oauth?.[1] || pairing?.[1] || connect?.[1] || mcp?.[1];
    if (!deviceId) return json({ error: "Not found" }, 404);
    const origin = url.origin, id = env.DEVICE_RELAY.idFromName(deviceId.toUpperCase()), stub = env.DEVICE_RELAY.get(id);
    if (resourceMeta) return json({ resource: origin + "/mcp/" + deviceId, authorization_servers: [origin + "/oauth/" + deviceId], bearer_methods_supported: ["header"], scopes_supported: ["mcp"] });
    if (serverMeta) return json({ issuer: origin + "/oauth/" + deviceId, authorization_response_iss_parameter_supported: true, client_id_metadata_document_supported: true, authorization_endpoint: origin + "/oauth/" + deviceId + "/authorize", token_endpoint: origin + "/oauth/" + deviceId + "/token", registration_endpoint: origin + "/oauth/" + deviceId + "/register", response_types_supported: ["code"], grant_types_supported: ["authorization_code", "refresh_token"], code_challenge_methods_supported: ["S256"], token_endpoint_auth_methods_supported: ["none"], scopes_supported: ["mcp", "offline_access"] });
    if (oauth) { const forwarded = new Request("https://device" + ({register:"/oauth/register",authorize:"/oauth/authorize",consent:"/oauth/consent",token:"/oauth/token"}[oauth[2]]) + url.search, request); forwarded.headers.set("x-omnicontrol-device-id", deviceId); forwarded.headers.set("x-omnicontrol-origin", origin); return stub.fetch(forwarded); }
    if (pairing) { const forwarded = new Request("https://device/" + pairing[2], request); forwarded.headers.set("x-omnicontrol-device-id", deviceId); forwarded.headers.set("x-omnicontrol-origin", origin); return stub.fetch(forwarded); }
    if (connect) return stub.fetch(new Request("https://device/connect", request));
    if (mcp) { const forwarded = new Request("https://device/mcp", request); forwarded.headers.set("x-omnicontrol-device-id", deviceId); forwarded.headers.set("x-omnicontrol-origin", origin); return stub.fetch(forwarded); }
    return json({ error: "Not found" }, 404);
  }
};
