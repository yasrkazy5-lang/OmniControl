import test from "node:test";
import assert from "node:assert/strict";
import { webcrypto } from "node:crypto";
import Worker, { DeviceRelay } from "./worker.js";

if (!globalThis.crypto) globalThis.crypto = webcrypto;

const DEVICE_ID = "OC-0123456789ABCDEF0123456789ABCDEF";
const OTHER_DEVICE_ID = "OC-FEDCBA9876543210FEDCBA9876543210";
const PUBLIC_ORIGIN = "https://omnicontrol-relay-staging.yasrkazy5.workers.dev";
const DEVICE_CREDENTIAL = "device-credential-test-value-0123456789";
const OTHER_CREDENTIAL = "other-device-credential-9876543210abcdef";
const REDIRECT_URI = "https://client.example/callback";
const VERIFIER = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-._~";

class FakeSocket {
  constructor() {
    this.readyState = 1;
    this.sent = [];
    this.closedWith = null;
  }
  send(value) {
    if (this.readyState !== 1) throw new Error("socket is closed");
    this.sent.push(String(value));
  }
  close(code, reason) {
    this.readyState = 3;
    this.closedWith = { code, reason };
  }
  packets() {
    return this.sent.map((item) => JSON.parse(item));
  }
}

async function hash(value) {
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(value));
  return [...new Uint8Array(digest)].map((b) => b.toString(16).padStart(2, "0")).join("");
}
function challengeFor(verifier) {
  return crypto.subtle.digest("SHA-256", new TextEncoder().encode(verifier)).then((digest) =>
    Buffer.from(digest).toString("base64url")
  );
}
function createStorage() {
  const values = new Map();
  return {
    values,
    get: async (key) => values.get(key),
    put: async (key, value) => { values.set(key, structuredClone(value)); },
    delete: async (key) => values.delete(key),
    list: async ({ prefix = "" } = {}) => new Map(
      [...values.entries()].filter(([key]) => key.startsWith(prefix)).map(([key, value]) => [key, structuredClone(value)])
    )
  };
}
function createRelay(storage = createStorage()) {
  const sockets = [];
  const state = {
    storage,
    getWebSockets: () => sockets,
    acceptWebSocket: (socket) => { sockets.push(socket); }
  };
  return { relay: new DeviceRelay(state, {}), storage, sockets };
}

// DeviceRelay.connectDevice uses Cloudflare's WebSocketPair and a 101 Response.
// Node has neither, so tests provide small equivalents and read the accepted
// server side socket from the fake state.
async function connectDevice(relay, credential = DEVICE_CREDENTIAL, deviceId = DEVICE_ID) {
  const serverSocket = new FakeSocket();
  const OriginalResponse = globalThis.Response;
  globalThis.WebSocketPair = class {
    constructor() { return [new FakeSocket(), serverSocket]; }
  };
  globalThis.Response = class extends OriginalResponse {
    constructor(body, init) {
      super(body, init && init.status === 101 ? { ...init, status: 200 } : init);
    }
  };
  try {
    const response = await relay.fetch(new Request("https://device/connect", {
      headers: {
        Upgrade: "websocket",
        Authorization: "Bearer " + credential,
        "x-omnicontrol-device-id": deviceId,
        "x-omnicontrol-origin": PUBLIC_ORIGIN
      }
    }));
    return { status: response.status, socket: serverSocket };
  } finally {
    globalThis.Response = OriginalResponse;
  }
}

function deviceRequest(relay, path, { method = "GET", credential = DEVICE_CREDENTIAL, deviceId = DEVICE_ID, body } = {}) {
  const headers = {
    "x-omnicontrol-device-id": deviceId,
    "x-omnicontrol-origin": PUBLIC_ORIGIN
  };
  if (credential) headers.authorization = "Bearer " + credential;
  if (body !== undefined) headers["content-type"] = "application/json";
  return relay.fetch(new Request("https://device" + path, {
    method,
    headers,
    body: body === undefined ? undefined : JSON.stringify(body)
  }));
}

async function registerClient(relay, overrides = {}) {
  const response = await relay.registerClient(new Request("https://device/oauth/register", {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({
      client_name: "OmniControl OAuth Test",
      token_endpoint_auth_method: "none",
      redirect_uris: [REDIRECT_URI],
      ...overrides
    })
  }));
  assert.equal(response.status, 201);
  return (await response.json()).client_id;
}

async function startAuthorization(relay, clientId, {
  verifier = VERIFIER,
  deviceId = DEVICE_ID,
  redirectUri = REDIRECT_URI,
  scope = "mcp offline_access",
  state = "test-state",
  clientIdOverride
} = {}) {
  const params = new URLSearchParams({
    response_type: "code",
    client_id: clientIdOverride || clientId,
    redirect_uri: redirectUri,
    code_challenge: await challengeFor(verifier),
    code_challenge_method: "S256",
    state,
    resource: PUBLIC_ORIGIN + "/mcp/" + deviceId,
    scope
  });
  const response = await relay.fetch(new Request("https://device/oauth/authorize?" + params, {
    headers: { "x-omnicontrol-device-id": deviceId, "x-omnicontrol-origin": PUBLIC_ORIGIN }
  }));
  assert.equal(response.status, 303);
  const consentUrl = new URL(response.headers.get("location"));
  return { requestId: consentUrl.searchParams.get("request_id"), consentUrl };
}

function decide(relay, requestId, decision, { credential = DEVICE_CREDENTIAL, deviceId = DEVICE_ID } = {}) {
  return deviceRequest(relay, "/approve", {
    method: "POST", credential, deviceId, body: { request_id: requestId, decision }
  });
}

async function statusOf(relay, requestId) {
  const response = await relay.fetch(new Request("https://device/oauth/consent/status?request_id=" + encodeURIComponent(requestId)));
  assert.equal(response.status, 200);
  return response.json();
}

async function approveAndGetCode(relay, requestId, options = {}) {
  const decided = await decide(relay, requestId, "approve", options);
  assert.equal(decided.status, 200);
  const status = await statusOf(relay, requestId);
  assert.equal(status.status, "approved");
  const callback = new URL(status.redirect_to);
  return callback.searchParams.get("code");
}

function exchange(relay, form) {
  return relay.fetch(new Request("https://device/oauth/token", {
    method: "POST",
    headers: { "content-type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams(form)
  }));
}

async function fullToken(relay, { clientId, code, verifier = VERIFIER, redirectUri = REDIRECT_URI }) {
  const response = await exchange(relay, {
    grant_type: "authorization_code", code, client_id: clientId, redirect_uri: redirectUri, code_verifier: verifier
  });
  assert.equal(response.status, 200);
  return response.json();
}

function mcpRequest(relay, token, { deviceId = DEVICE_ID, body = "{}" } = {}) {
  return relay.fetch(new Request("https://device/mcp", {
    method: "POST",
    headers: {
      authorization: "Bearer " + token,
      "x-omnicontrol-device-id": deviceId,
      "x-omnicontrol-origin": PUBLIC_ORIGIN,
      "content-type": "application/json"
    },
    body
  }));
}

// ---------------------------------------------------------------------------
// 1-3. Device registration, persistent identity, credential authentication
// ---------------------------------------------------------------------------

test("new device registration binds a credential and rejects a different credential", async () => {
  const { relay, storage } = createRelay();
  const first = await deviceRequest(relay, "/register", { method: "POST", body: {} });
  assert.equal(first.status, 200);
  const payload = await first.json();
  assert.equal(payload.device_id, DEVICE_ID);
  assert.equal(payload.registered, true);
  assert.equal(payload.relay_connected, false);
  assert.equal(await storage.get("deviceCredentialHash"), await hash(DEVICE_CREDENTIAL));

  const again = await deviceRequest(relay, "/register", { method: "POST", body: {} });
  assert.equal(again.status, 200);
  const hijack = await deviceRequest(relay, "/register", { method: "POST", credential: OTHER_CREDENTIAL, body: {} });
  assert.equal(hijack.status, 401);
  assert.equal((await hijack.json()).reason, "device_credential_mismatch");
  assert.equal(await storage.get("deviceCredentialHash"), await hash(DEVICE_CREDENTIAL));
});

test("device identity and credential binding survive a Durable Object restart and phone reboot", async () => {
  const storage = createStorage();
  const firstRun = createRelay(storage);
  await deviceRequest(firstRun.relay, "/register", { method: "POST", body: {} });
  const registeredAt = await storage.get("registeredAt");
  assert.ok(registeredAt > 0);

  // A new Durable Object instance over the same persistent storage simulates an
  // eviction/restart (or the app and phone rebooting).
  const secondRun = createRelay(storage);
  const status = await deviceRequest(secondRun.relay, "/status");
  assert.equal(status.status, 200);
  const info = await status.json();
  assert.equal(info.device_id, DEVICE_ID);
  assert.equal(info.registered, true);
  assert.equal(info.registered_at, registeredAt);
  assert.equal(await storage.get("deviceId"), DEVICE_ID);
  const rejected = await deviceRequest(secondRun.relay, "/status", { credential: OTHER_CREDENTIAL });
  assert.equal(rejected.status, 401);
});

test("device endpoints require the registered device credential", async () => {
  const { relay } = createRelay();
  // Before registration nothing is accepted except the first registration.
  for (const path of ["/pending", "/clients", "/status"]) {
    const response = await deviceRequest(relay, path);
    assert.equal(response.status, 401, path);
  }
  await deviceRequest(relay, "/register", { method: "POST", body: {} });
  for (const [path, method] of [["/pending", "GET"], ["/clients", "GET"], ["/status", "GET"], ["/approve", "POST"], ["/revoke", "POST"], ["/register", "POST"]]) {
    for (const credential of ["", OTHER_CREDENTIAL, DEVICE_CREDENTIAL.slice(0, 31)]) {
      const response = await deviceRequest(relay, path, { method, credential, body: method === "POST" ? {} : undefined });
      assert.equal(response.status, 401, `${method} ${path} with credential length ${credential.length}`);
    }
  }
  const missing = await relay.fetch(new Request("https://device/status", {
    headers: { "x-omnicontrol-device-id": DEVICE_ID, "x-omnicontrol-origin": PUBLIC_ORIGIN }
  }));
  assert.equal(missing.status, 401);
});

// ---------------------------------------------------------------------------
// 4. Automatic authorization request delivery
// ---------------------------------------------------------------------------

test("authorization request is pushed automatically to the connected device", async () => {
  const { relay, sockets } = createRelay();
  const connected = await connectDevice(relay);
  assert.equal(connected.socket.readyState, 1);
  const clientId = await registerClient(relay);
  const { requestId } = await startAuthorization(relay, clientId);

  const pushed = connected.socket.packets().filter((p) => p.type === "auth_request");
  assert.equal(pushed.length, 1);
  assert.equal(pushed[0].request.id, requestId);
  assert.equal(pushed[0].request.client_name, "OmniControl OAuth Test");
  assert.equal(pushed[0].request.scope, "mcp offline_access");
  assert.match(pushed[0].request.verification_code, /^[A-Z2-9]{4}-[A-Z2-9]{4}$/);
  assert.ok(pushed[0].request.expires_at > Date.now());
  assert.ok(pushed[0].request.expires_at <= Date.now() + 5 * 60 * 1000);
  // Sensitive OAuth material is never sent to the device prompt.
  for (const secret of ["redirectUri", "challenge", "state", "redirect_uri", "code_challenge", "clientId", "client_id"]) {
    assert.equal(secret in pushed[0].request, false, secret);
  }
  // The pushed prompt matches the owner-only pending list.
  const pending = await (await deviceRequest(relay, "/pending")).json();
  assert.equal(pending.requests.length, 1);
  assert.deepEqual(pending.requests[0], pushed[0].request);
});

test("pending authorization is delivered when the device reconnects after being offline", async () => {
  const { relay, sockets } = createRelay();
  await deviceRequest(relay, "/register", { method: "POST", body: {} });
  const clientId = await registerClient(relay);
  const { requestId } = await startAuthorization(relay, clientId);
  // No socket was connected when the client started authorization.
  const before = await (await deviceRequest(relay, "/pending")).json();
  assert.equal(before.requests.length, 1);

  const connected = await connectDevice(relay);
  const pushed = connected.socket.packets().filter((p) => p.type === "auth_request");
  assert.equal(pushed.length, 1);
  assert.equal(pushed[0].request.id, requestId);
  assert.equal(sockets.length, 1);

  // A second reconnect replaces the old session and delivers the request again.
  const reconnected = await connectDevice(relay);
  assert.equal(connected.socket.readyState, 3);
  assert.equal(connected.socket.closedWith.code, 4001);
  assert.equal(reconnected.socket.packets().filter((p) => p.type === "auth_request").length, 1);
});

// ---------------------------------------------------------------------------
// 5-6. Device-owner approval and denial
// ---------------------------------------------------------------------------

test("device-owner approval issues a redirect with an authorization code and resolves the pending request", async () => {
  const { relay, storage } = createRelay();
  const connected = await connectDevice(relay);
  const clientId = await registerClient(relay);
  const { requestId } = await startAuthorization(relay, clientId);

  const pendingStatus = await statusOf(relay, requestId);
  assert.equal(pendingStatus.status, "pending");
  assert.match(pendingStatus.verification_code, /^[A-Z2-9]{4}-[A-Z2-9]{4}$/);

  const decided = await decide(relay, requestId, "approve");
  assert.equal(decided.status, 200);
  assert.deepEqual(await decided.json(), { status: "approved", request_id: requestId });

  const resolved = connected.socket.packets().filter((p) => p.type === "auth_resolved");
  assert.deepEqual(resolved, [{ type: "auth_resolved", request_id: requestId, status: "approved" }]);

  const approved = await statusOf(relay, requestId);
  assert.equal(approved.status, "approved");
  const callback = new URL(approved.redirect_to);
  assert.equal(callback.origin + callback.pathname, REDIRECT_URI);
  assert.equal(callback.searchParams.get("state"), "test-state");
  assert.equal(callback.searchParams.get("iss"), PUBLIC_ORIGIN + "/oauth/" + DEVICE_ID);
  assert.ok(callback.searchParams.get("code"));

  const codeRecord = await storage.get("code:" + await hash(callback.searchParams.get("code")));
  assert.ok(codeRecord);
  assert.ok(codeRecord.expiresAt - codeRecord.createdAt <= 60 * 1000);

  const pending = await (await deviceRequest(relay, "/pending")).json();
  assert.equal(pending.requests.length, 0);
  const status = await (await deviceRequest(relay, "/status")).json();
  assert.equal(status.pending_requests, 0);
});

test("device-owner denial rejects the request and never issues a code", async () => {
  const { relay, storage } = createRelay();
  const connected = await connectDevice(relay);
  const clientId = await registerClient(relay);
  const { requestId } = await startAuthorization(relay, clientId);

  const decided = await decide(relay, requestId, "deny");
  assert.equal(decided.status, 200);
  assert.deepEqual(await decided.json(), { status: "denied", request_id: requestId });
  const denied = await statusOf(relay, requestId);
  assert.equal(denied.status, "denied");
  assert.equal(denied.redirect_to, undefined);
  assert.equal((await storage.list({ prefix: "code:" })).size, 0);
  assert.deepEqual(
    connected.socket.packets().filter((p) => p.type === "auth_resolved"),
    [{ type: "auth_resolved", request_id: requestId, status: "denied" }]
  );
  // The request cannot be approved afterwards.
  const late = await decide(relay, requestId, "approve");
  assert.equal(late.status, 409);
  assert.equal((await storage.list({ prefix: "code:" })).size, 0);
});

test("approval is explicit on the device: a browser visitor cannot approve through the consent page", async () => {
  const { relay } = createRelay();
  const clientId = await registerClient(relay);
  const { requestId, consentUrl } = await startAuthorization(relay, clientId);

  const pageResponse = await relay.consentPage(new Request(consentUrl));
  assert.equal(pageResponse.status, 200);
  const html = await pageResponse.text();
  assert.match(html, /OmniControl OAuth Test/);
  assert.match(html, new RegExp(DEVICE_ID));
  assert.match(html, /consent\/status\?request_id=/);
  // No approval form and no manual token field on the page.
  assert.equal(/<form/i.test(html), false);
  assert.equal(/pairing_token|pairing_token|access_token/i.test(html), false);
  assert.equal(/<input/i.test(html), false);

  // Posting a forged approval form to the old consent endpoint does nothing.
  const forged = await relay.fetch(new Request("https://device/oauth/consent", {
    method: "POST",
    headers: { "content-type": "application/x-www-form-urlencoded", "x-omnicontrol-device-id": DEVICE_ID, "x-omnicontrol-origin": PUBLIC_ORIGIN },
    body: new URLSearchParams({ request_id: requestId, decision: "approve" })
  }));
  assert.equal(forged.status, 404);
  assert.equal((await statusOf(relay, requestId)).status, "pending");
});

test("unknown or malformed approval requests are rejected", async () => {
  const { relay } = createRelay();
  await deviceRequest(relay, "/register", { method: "POST", body: {} });
  const unknown = await decide(relay, "A".repeat(32), "approve");
  assert.equal(unknown.status, 404);
  assert.equal((await unknown.json()).error, "request_not_found");
  const badId = await decide(relay, "short", "approve");
  assert.equal(badId.status, 400);
  const badDecision = await decide(relay, "A".repeat(32), "maybe");
  assert.equal(badDecision.status, 400);
  const noBody = await relay.fetch(new Request("https://device/approve", {
    method: "POST",
    headers: { authorization: "Bearer " + DEVICE_CREDENTIAL, "x-omnicontrol-device-id": DEVICE_ID, "x-omnicontrol-origin": PUBLIC_ORIGIN },
    body: "not-json"
  }));
  assert.equal(noBody.status, 400);
});

// ---------------------------------------------------------------------------
// 7-10. OAuth token lifecycle: exchange, PKCE, expiry, revocation
// ---------------------------------------------------------------------------

test("OAuth authorization code exchange with PKCE and rotating refresh tokens", async () => {
  const { relay, storage } = createRelay();
  await deviceRequest(relay, "/register", { method: "POST", body: {} });
  const clientId = await registerClient(relay);
  const { requestId } = await startAuthorization(relay, clientId);
  const code = await approveAndGetCode(relay, requestId);

  const token = await fullToken(relay, { clientId, code });
  assert.equal(token.token_type, "Bearer");
  assert.equal(token.expires_in, 3600);
  assert.equal(token.scope, "mcp offline_access");
  assert.ok(token.access_token);
  assert.ok(token.refresh_token);

  const stored = await storage.get("oauth-token:" + await hash(token.access_token));
  assert.equal(stored.aud, PUBLIC_ORIGIN + "/mcp/" + DEVICE_ID);
  assert.equal(stored.clientId, clientId);
  assert.equal(stored.clientName, "OmniControl OAuth Test");
  assert.ok(stored.expiresAt - stored.createdAt <= 3600 * 1000);

  // Authorization code replay fails.
  const replay = await exchange(relay, { grant_type: "authorization_code", code, client_id: clientId, redirect_uri: REDIRECT_URI, code_verifier: VERIFIER });
  assert.equal(replay.status, 400);

  // Refresh rotates and the old refresh token cannot be reused.
  const refreshForm = { grant_type: "refresh_token", client_id: clientId, refresh_token: token.refresh_token, resource: PUBLIC_ORIGIN + "/mcp/" + DEVICE_ID };
  const refreshed = await exchange(relay, refreshForm);
  assert.equal(refreshed.status, 200);
  const rotated = await refreshed.json();
  assert.ok(rotated.access_token);
  assert.ok(rotated.refresh_token);
  assert.notEqual(rotated.refresh_token, token.refresh_token);
  assert.notEqual(rotated.access_token, token.access_token);
  const refreshReplay = await exchange(relay, refreshForm);
  assert.equal(refreshReplay.status, 400);
});

test("PKCE verification rejects wrong verifiers, missing verifier and non-S256 methods", async () => {
  const { relay, storage } = createRelay();
  await deviceRequest(relay, "/register", { method: "POST", body: {} });
  const clientId = await registerClient(relay);
  const { requestId } = await startAuthorization(relay, clientId);
  const code = await approveAndGetCode(relay, requestId);

  const wrongVerifier = "wrong-verifier-wrong-verifier-wrong-verifier-wrong-0000";
  const wrong = await exchange(relay, { grant_type: "authorization_code", code, client_id: clientId, redirect_uri: REDIRECT_URI, code_verifier: wrongVerifier });
  assert.equal(wrong.status, 400);
  assert.equal((await wrong.json()).error, "invalid_grant");
  // A failed PKCE attempt must not consume the code.
  assert.ok(await storage.get("code:" + await hash(code)));

  const wrongClient = await exchange(relay, { grant_type: "authorization_code", code, client_id: "another-client", redirect_uri: REDIRECT_URI, code_verifier: VERIFIER });
  assert.equal(wrongClient.status, 400);
  const wrongRedirect = await exchange(relay, { grant_type: "authorization_code", code, client_id: clientId, redirect_uri: "https://client.example/other", code_verifier: VERIFIER });
  assert.equal(wrongRedirect.status, 400);
  const shortVerifier = await exchange(relay, { grant_type: "authorization_code", code, client_id: clientId, redirect_uri: REDIRECT_URI, code_verifier: "too-short" });
  assert.equal(shortVerifier.status, 400);

  // The correct exchange still succeeds once.
  const ok = await fullToken(relay, { clientId, code });
  assert.ok(ok.access_token);

  const params = new URLSearchParams({
    response_type: "code", client_id: clientId, redirect_uri: REDIRECT_URI,
    code_challenge: await challengeFor(VERIFIER), code_challenge_method: "plain",
    state: "s", resource: PUBLIC_ORIGIN + "/mcp/" + DEVICE_ID, scope: "mcp"
  });
  const plain = await relay.fetch(new Request("https://device/oauth/authorize?" + params, {
    headers: { "x-omnicontrol-device-id": DEVICE_ID, "x-omnicontrol-origin": PUBLIC_ORIGIN }
  }));
  assert.equal(plain.status, 400);
  assert.equal((await plain.json()).reason, "pkce_method_must_be_s256");
});

test("expired authorization requests, codes and access tokens are rejected", async () => {
  const { relay, storage } = createRelay();
  await deviceRequest(relay, "/register", { method: "POST", body: {} });
  const clientId = await registerClient(relay);

  // Expired pending authorization request.
  const { requestId } = await startAuthorization(relay, clientId);
  const key = "auth:" + requestId;
  const record = await storage.get(key);
  await storage.put(key, { ...record, expiresAt: Date.now() - 1 });
  const expiredApproval = await decide(relay, requestId, "approve");
  assert.equal(expiredApproval.status, 410);
  assert.equal((await statusOf(relay, requestId)).status, "expired");

  // Expired authorization code.
  const second = await startAuthorization(relay, clientId);
  const code = await approveAndGetCode(relay, second.requestId);
  const codeKey = "code:" + await hash(code);
  const codeRecord = await storage.get(codeKey);
  await storage.put(codeKey, { ...codeRecord, expiresAt: Date.now() - 1 });
  const expiredCode = await exchange(relay, { grant_type: "authorization_code", code, client_id: clientId, redirect_uri: REDIRECT_URI, code_verifier: VERIFIER });
  assert.equal(expiredCode.status, 400);

  // Expired access token is rejected by the MCP endpoint with a 401 challenge.
  const third = await startAuthorization(relay, clientId);
  const liveCode = await approveAndGetCode(relay, third.requestId);
  const token = await fullToken(relay, { clientId, code: liveCode });
  const tokenKey = "oauth-token:" + await hash(token.access_token);
  const tokenRecord = await storage.get(tokenKey);
  await storage.put(tokenKey, { ...tokenRecord, expiresAt: Date.now() - 1 });
  const mcp = await mcpRequest(relay, token.access_token);
  assert.equal(mcp.status, 401);
  assert.match(mcp.headers.get("www-authenticate"), /oauth-protected-resource\/mcp\//);

  // Expired refresh token is rejected.
  const refreshKey = "oauth-refresh:" + await hash(token.refresh_token);
  const refreshRecord = await storage.get(refreshKey);
  await storage.put(refreshKey, { ...refreshRecord, expiresAt: Date.now() - 1 });
  const refresh = await exchange(relay, { grant_type: "refresh_token", client_id: clientId, refresh_token: token.refresh_token });
  assert.equal(refresh.status, 400);
});

test("owner revocation invalidates access and refresh tokens and lists connected clients", async () => {
  const { relay, storage } = createRelay();
  await deviceRequest(relay, "/register", { method: "POST", body: {} });
  const clientA = await registerClient(relay, { client_name: "ChatGPT" });
  const clientB = await registerClient(relay, { client_name: "Other Client" });
  const codeA = await approveAndGetCode(relay, (await startAuthorization(relay, clientA)).requestId);
  const codeB = await approveAndGetCode(relay, (await startAuthorization(relay, clientB)).requestId);
  const tokenA = await fullToken(relay, { clientId: clientA, code: codeA });
  const tokenB = await fullToken(relay, { clientId: clientB, code: codeB });

  const listed = await (await deviceRequest(relay, "/clients")).json();
  assert.equal(listed.clients.length, 2);
  const chatgpt = listed.clients.find((c) => c.client_id === clientA);
  assert.equal(chatgpt.name, "ChatGPT");
  assert.deepEqual(chatgpt.scopes.sort(), ["mcp", "offline_access"]);
  assert.equal(chatgpt.access_tokens, 1);
  assert.equal(chatgpt.refresh_sessions, 1);
  const status = await (await deviceRequest(relay, "/status")).json();
  assert.equal(status.active_clients, 2);

  // Revoke only client A.
  const single = await deviceRequest(relay, "/revoke", { method: "POST", body: { client_id: clientA } });
  assert.equal(single.status, 200);
  assert.equal((await single.json()).revoked, 2);
  assert.equal((await mcpRequest(relay, tokenA.access_token)).status, 401);
  const refreshA = await exchange(relay, { grant_type: "refresh_token", client_id: clientA, refresh_token: tokenA.refresh_token });
  assert.equal(refreshA.status, 400);
  // Client B is still valid (device socket is absent, so 503 means token accepted).
  assert.equal((await mcpRequest(relay, tokenB.access_token)).status, 503);

  // Revoke all.
  const all = await deviceRequest(relay, "/revoke", { method: "POST", body: {} });
  assert.equal(all.status, 200);
  assert.ok((await all.json()).revoked >= 2);
  assert.equal((await mcpRequest(relay, tokenB.access_token)).status, 401);
  assert.equal((await (await deviceRequest(relay, "/clients")).json()).clients.length, 0);
  assert.equal((await storage.list({ prefix: "oauth-token:" })).size, 0);
  assert.equal((await storage.list({ prefix: "oauth-refresh:" })).size, 0);
});

// ---------------------------------------------------------------------------
// 11-13. Two devices, isolation, unauthorized access
// ---------------------------------------------------------------------------

function createWorkerEnv() {
  const relays = new Map();
  const env = {
    DEVICE_RELAY: {
      idFromName: (name) => name,
      get: (name) => {
        if (!relays.has(name)) relays.set(name, createRelay());
        return { fetch: (request) => relays.get(name).relay.fetch(request) };
      }
    }
  };
  return { env, relays };
}

test("two devices connect simultaneously and stay fully isolated", async () => {
  const { env, relays } = createWorkerEnv();
  const origin = PUBLIC_ORIGIN;
  const idA = DEVICE_ID, idB = OTHER_DEVICE_ID;

  for (const [id, credential] of [[idA, DEVICE_CREDENTIAL], [idB, OTHER_CREDENTIAL]]) {
    const registered = await Worker.fetch(new Request(origin + "/device/" + id + "/register", {
      method: "POST", headers: { authorization: "Bearer " + credential, "content-type": "application/json" }, body: "{}"
    }), env);
    assert.equal(registered.status, 200);
  }
  const relayA = relays.get(idA).relay;
  const relayB = relays.get(idB).relay;
  assert.notEqual(relayA, relayB);
  const socketA = (await connectDevice(relayA, DEVICE_CREDENTIAL, idA)).socket;
  const socketB = (await connectDevice(relayB, OTHER_CREDENTIAL, idB)).socket;
  assert.equal(socketA.readyState, 1);
  assert.equal(socketB.readyState, 1);

  // Register a client on each device and start authorizations on both.
  async function setup(relay, id) {
    const reg = await relay.registerClient(new Request("https://device/oauth/register", {
      method: "POST", headers: { "content-type": "application/json" },
      body: JSON.stringify({ client_name: "Client-" + id.slice(-4), token_endpoint_auth_method: "none", redirect_uris: [REDIRECT_URI] })
    }));
    const clientId = (await reg.json()).client_id;
    const { requestId } = await startAuthorization(relay, clientId, { deviceId: id, state: "state-" + id.slice(-4) });
    return { clientId, requestId };
  }
  const a = await setup(relayA, idA);
  const b = await setup(relayB, idB);
  // Each device receives only its own request.
  assert.deepEqual(socketA.packets().filter((p) => p.type === "auth_request").map((p) => p.request.id), [a.requestId]);
  assert.deepEqual(socketB.packets().filter((p) => p.type === "auth_request").map((p) => p.request.id), [b.requestId]);

  const codeA = await approveAndGetCode(relayA, a.requestId, { credential: DEVICE_CREDENTIAL, deviceId: idA });
  const codeB = await approveAndGetCode(relayB, b.requestId, { credential: OTHER_CREDENTIAL, deviceId: idB });
  const tokenA = await fullToken(relayA, { clientId: a.clientId, code: codeA });
  const tokenB = await fullToken(relayB, { clientId: b.clientId, code: codeB });

  // Token A is valid only for device A's MCP resource. Accepted calls are
  // forwarded to the matching device socket and answered by that device.
  async function callDevice(relay, socket, token, deviceId, marker) {
    const pending = mcpRequest(relay, token, { deviceId, body: JSON.stringify({ marker }) });
    await new Promise((resolve) => setTimeout(resolve, 10));
    const packet = socket.packets().filter((p) => p.type === "request").pop();
    assert.equal(JSON.parse(packet.body).marker, marker);
    relay.webSocketMessage(socket, JSON.stringify({ type: "response", id: packet.id, status: 200, body: marker }));
    const response = await pending;
    assert.equal(response.status, 200);
    assert.equal(await response.text(), marker);
  }
  await callDevice(relayA, socketA, tokenA.access_token, idA, "answered-by-A");
  await callDevice(relayB, socketB, tokenB.access_token, idB, "answered-by-B");
  const packetsBefore = socketA.packets().filter((p) => p.type === "request").length;
  assert.equal((await mcpRequest(relayB, tokenA.access_token, { deviceId: idB })).status, 401);
  assert.equal((await mcpRequest(relayA, tokenB.access_token, { deviceId: idA })).status, 401);
  assert.equal(socketA.packets().filter((p) => p.type === "request").length, packetsBefore);
  // Via the public Worker, token A works on A's URL and not on B's URL.
  const wrongDevice = await Worker.fetch(new Request(origin + "/mcp/" + idB, {
    method: "POST", headers: { authorization: "Bearer " + tokenA.access_token, "content-type": "application/json" }, body: "{}"
  }), env);
  assert.equal(wrongDevice.status, 401);

  // Revoking device A does not affect device B.
  await deviceRequest(relayA, "/revoke", { method: "POST", body: {} });
  assert.equal((await mcpRequest(relayA, tokenA.access_token)).status, 401);
  await callDevice(relayB, socketB, tokenB.access_token, idB, "still-connected");
});

test("a modified device ID cannot reach another device's session", async () => {
  const { env, relays } = createWorkerEnv();
  const origin = PUBLIC_ORIGIN;
  // Register device A with its credential.
  await Worker.fetch(new Request(origin + "/device/" + DEVICE_ID + "/register", {
    method: "POST", headers: { authorization: "Bearer " + DEVICE_CREDENTIAL, "content-type": "application/json" }, body: "{}"
  }), env);
  const relayA = relays.get(DEVICE_ID).relay;
  const { requestId } = await startAuthorization(relayA, await registerClient(relayA));

  // Device A's credential against device B's object is rejected.
  const crossStatus = await Worker.fetch(new Request(origin + "/device/" + OTHER_DEVICE_ID + "/status", {
    headers: { authorization: "Bearer " + DEVICE_CREDENTIAL }
  }), env);
  assert.equal(crossStatus.status, 401);
  const crossApprove = await Worker.fetch(new Request(origin + "/device/" + OTHER_DEVICE_ID + "/approve", {
    method: "POST", headers: { authorization: "Bearer " + DEVICE_CREDENTIAL, "content-type": "application/json" },
    body: JSON.stringify({ request_id: requestId, decision: "approve" })
  }), env);
  assert.equal(crossApprove.status, 401);
  assert.equal((await statusOf(relayA, requestId)).status, "pending");

  // The attacker registers device B with their own credential and tries to
  // approve device A's request through their own object.
  await Worker.fetch(new Request(origin + "/device/" + OTHER_DEVICE_ID + "/register", {
    method: "POST", headers: { authorization: "Bearer " + OTHER_CREDENTIAL, "content-type": "application/json" }, body: "{}"
  }), env);
  const relayB = relays.get(OTHER_DEVICE_ID).relay;
  const foreign = await decide(relayB, requestId, "approve", { credential: OTHER_CREDENTIAL, deviceId: OTHER_DEVICE_ID });
  assert.equal(foreign.status, 404);
  assert.equal((await statusOf(relayA, requestId)).status, "pending");

  // A device credential is not accepted as an OAuth access token.
  const asAccess = await Worker.fetch(new Request(origin + "/mcp/" + DEVICE_ID, {
    method: "POST", headers: { authorization: "Bearer " + DEVICE_CREDENTIAL, "content-type": "application/json" }, body: "{}"
  }), env);
  assert.equal(asAccess.status, 401);
});

// ---------------------------------------------------------------------------
// 14. Network interruption and reconnection
// ---------------------------------------------------------------------------

test("interrupted relay connection fails in-flight MCP calls and recovers after reconnect", async () => {
  const { relay, sockets } = createRelay();
  await deviceRequest(relay, "/register", { method: "POST", body: {} });
  const clientId = await registerClient(relay);
  const code = await approveAndGetCode(relay, (await startAuthorization(relay, clientId)).requestId);
  const token = await fullToken(relay, { clientId, code });

  // Device offline: MCP returns 503, authorization stays pending.
  assert.equal((await mcpRequest(relay, token.access_token)).status, 503);
  const pendingAuth = await startAuthorization(relay, clientId);
  assert.equal((await statusOf(relay, pendingAuth.requestId)).status, "pending");

  // Device comes online (reconnect) and immediately receives the pending request.
  const first = await connectDevice(relay);
  assert.equal(first.socket.packets().filter((p) => p.type === "auth_request").length, 1);

  // In-flight MCP request is answered by the device.
  const inFlight = mcpRequest(relay, token.access_token, { body: JSON.stringify({ jsonrpc: "2.0", id: 1, method: "ping" }) });
  await new Promise((resolve) => setTimeout(resolve, 10));
  const requestPacket = first.socket.packets().find((p) => p.type === "request");
  assert.ok(requestPacket);
  relay.webSocketMessage(first.socket, JSON.stringify({
    type: "response", id: requestPacket.id, status: 200,
    body: JSON.stringify({ jsonrpc: "2.0", id: 1, result: {} })
  }));
  const answered = await inFlight;
  assert.equal(answered.status, 200);
  assert.equal((await answered.json()).id, 1);

  // Connection drops while another request is in flight.
  const dropped = mcpRequest(relay, token.access_token);
  await new Promise((resolve) => setTimeout(resolve, 10));
  relay.webSocketClose(first.socket, 1006, "network lost");
  first.socket.readyState = 3;
  const failed = await dropped;
  assert.equal(failed.status, 503);
  assert.equal((await mcpRequest(relay, token.access_token)).status, 503);

  // Reconnect: token, client and pending request all still work.
  const second = await connectDevice(relay);
  assert.equal(second.socket.packets().filter((p) => p.type === "auth_request")[0].request.id, pendingAuth.requestId);
  const status = await (await deviceRequest(relay, "/status")).json();
  assert.equal(status.relay_connected, true);
  const pendingList = await (await deviceRequest(relay, "/pending")).json();
  assert.equal(pendingList.requests.length, 1);
  const retry = mcpRequest(relay, token.access_token);
  await new Promise((resolve) => setTimeout(resolve, 10));
  const retryPacket = second.socket.packets().find((p) => p.type === "request");
  relay.webSocketMessage(second.socket, JSON.stringify({ type: "response", id: retryPacket.id, status: 200, body: "{}" }));
  assert.equal((await retry).status, 200);
  assert.ok(sockets.length === 2);
});

// ---------------------------------------------------------------------------
// 15. Repeated authorization attempts
// ---------------------------------------------------------------------------

test("repeated authorization attempts are separate, single-use requests with a pending cap", async () => {
  const { relay } = createRelay();
  const connected = await connectDevice(relay);
  const clientId = await registerClient(relay);

  const first = await startAuthorization(relay, clientId, { state: "first" });
  const second = await startAuthorization(relay, clientId, { state: "second" });
  assert.notEqual(first.requestId, second.requestId);
  assert.equal(connected.socket.packets().filter((p) => p.type === "auth_request").length, 2);

  // Approving the first request must not decide the second one.
  const code1 = await approveAndGetCode(relay, first.requestId);
  assert.equal((await statusOf(relay, second.requestId)).status, "pending");
  // Replaying the approval for the first request is rejected.
  const replayApprove = await decide(relay, first.requestId, "approve");
  assert.equal(replayApprove.status, 409);
  assert.equal((await replayApprove.json()).status, "approved");
  const replayDeny = await decide(relay, first.requestId, "deny");
  assert.equal(replayDeny.status, 409);

  // The second request can still be approved with its own code.
  const code2 = await approveAndGetCode(relay, second.requestId);
  assert.notEqual(code1, code2);
  const token1 = await fullToken(relay, { clientId, code: code1 });
  const token2 = await fullToken(relay, { clientId, code: code2 });
  assert.notEqual(token1.access_token, token2.access_token);

  // The number of simultaneous pending requests per device is capped.
  for (let i = 0; i < 8; i++) await startAuthorization(relay, clientId, { state: "flood-" + i });
  // 8 pending + 2 approved (decided, still retained) are present; the next
  // request is rejected because 8 requests are pending.
  const params = new URLSearchParams({
    response_type: "code", client_id: clientId, redirect_uri: REDIRECT_URI,
    code_challenge: await challengeFor(VERIFIER), code_challenge_method: "S256",
    state: "overflow", resource: PUBLIC_ORIGIN + "/mcp/" + DEVICE_ID, scope: "mcp"
  });
  const overflow = await relay.fetch(new Request("https://device/oauth/authorize?" + params, {
    headers: { "x-omnicontrol-device-id": DEVICE_ID, "x-omnicontrol-origin": PUBLIC_ORIGIN }
  }));
  assert.equal(overflow.status, 429);
  assert.equal((await overflow.json()).reason, "too_many_pending_requests");
});

// ---------------------------------------------------------------------------
// ChatGPT CIMD, metadata, MCP, legacy endpoints
// ---------------------------------------------------------------------------

test("ChatGPT CIMD client can authorize without prior DCR registration", async () => {
  const { relay } = createRelay();
  const connected = await connectDevice(relay);
  const clientId = "https://chatgpt.com/oauth/client.json";
  const originalFetch = globalThis.fetch;
  globalThis.fetch = async (url) => {
    assert.equal(String(url), clientId);
    return new Response(JSON.stringify({
      client_id: clientId,
      client_name: "ChatGPT",
      redirect_uris: ["https://chatgpt.com/connector_platform_oauth_redirect"],
      token_endpoint_auth_methods_supported: ["none", "private_key_jwt"]
    }), { status: 200, headers: { "content-type": "application/json" } });
  };
  try {
    const params = new URLSearchParams({
      response_type: "code",
      client_id: clientId,
      redirect_uri: "https://chatgpt.com/connector_platform_oauth_redirect",
      code_challenge: await challengeFor(VERIFIER),
      code_challenge_method: "S256",
      state: "cimd-state",
      resource: PUBLIC_ORIGIN + "/mcp/" + DEVICE_ID,
      scope: "mcp offline_access"
    });
    const authorized = await relay.fetch(new Request("https://device/oauth/authorize?" + params, {
      headers: { "x-omnicontrol-device-id": DEVICE_ID, "x-omnicontrol-origin": PUBLIC_ORIGIN }
    }));
    assert.equal(authorized.status, 303);
    const requestId = new URL(authorized.headers.get("location")).searchParams.get("request_id");
    const pushed = connected.socket.packets().find((p) => p.type === "auth_request");
    assert.equal(pushed.request.client_name, "ChatGPT");
    assert.equal(pushed.request.id, requestId);

    const code = await approveAndGetCode(relay, requestId);
    const token = await fullToken(relay, { clientId, code, redirectUri: "https://chatgpt.com/connector_platform_oauth_redirect" });
    assert.ok(token.access_token);
    assert.ok(token.refresh_token);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test("protected resource and authorization server metadata use per-device standard paths", async () => {
  const metadataEnv = { DEVICE_RELAY: { idFromName: (id) => id, get: () => ({}) } };
  const resourceResponse = await Worker.fetch(new Request(PUBLIC_ORIGIN + "/.well-known/oauth-protected-resource/mcp/" + DEVICE_ID), metadataEnv);
  assert.equal(resourceResponse.status, 200);
  const resource = await resourceResponse.json();
  assert.equal(resource.resource, PUBLIC_ORIGIN + "/mcp/" + DEVICE_ID);
  assert.deepEqual(resource.authorization_servers, [PUBLIC_ORIGIN + "/oauth/" + DEVICE_ID]);
  assert.deepEqual(resource.scopes_supported, ["mcp"]);

  const authorizationResponse = await Worker.fetch(new Request(PUBLIC_ORIGIN + "/.well-known/oauth-authorization-server/oauth/" + DEVICE_ID), metadataEnv);
  assert.equal(authorizationResponse.status, 200);
  const authorization = await authorizationResponse.json();
  assert.equal(authorization.issuer, PUBLIC_ORIGIN + "/oauth/" + DEVICE_ID);
  assert.equal(authorization.authorization_response_iss_parameter_supported, true);
  assert.equal(authorization.client_id_metadata_document_supported, true);
  assert.equal(authorization.code_challenge_methods_supported.includes("S256"), true);
  assert.equal(authorization.grant_types_supported.includes("refresh_token"), true);
  assert.equal(authorization.scopes_supported.includes("offline_access"), true);
  assert.equal(authorization.token_endpoint, PUBLIC_ORIGIN + "/oauth/" + DEVICE_ID + "/token");
  assert.equal(authorization.authorization_endpoint, PUBLIC_ORIGIN + "/oauth/" + DEVICE_ID + "/authorize");

  const health = await Worker.fetch(new Request(PUBLIC_ORIGIN + "/health"), metadataEnv);
  assert.equal(health.status, 200);
  assert.equal((await health.json()).status, "ok");
});

test("missing or invalid MCP bearer token returns a protected-resource metadata challenge", async () => {
  const { relay } = createRelay();
  const env = { DEVICE_RELAY: { idFromName: (id) => id, get: () => ({ fetch: (request) => relay.fetch(request) }) } };
  const missing = await Worker.fetch(new Request(PUBLIC_ORIGIN + "/mcp/" + DEVICE_ID, {
    method: "POST", headers: { "content-type": "application/json" }, body: "{}"
  }), env);
  assert.equal(missing.status, 401);
  assert.match(missing.headers.get("www-authenticate"), new RegExp("/.well-known/oauth-protected-resource/mcp/" + DEVICE_ID));

  for (const token of ["not-a-real-token", "A".repeat(43)]) {
    const invalid = await mcpRequest(relay, token);
    assert.equal(invalid.status, 401);
    assert.match(invalid.headers.get("www-authenticate"), /resource_metadata=/);
  }
  const get = await relay.fetch(new Request("https://device/mcp", { method: "GET" }));
  assert.equal(get.status, 405);
});

test("MCP rejects tokens issued for a different resource audience and never logs secrets", async () => {
  const { relay, storage } = createRelay();
  const token = "wrong-audience-token";
  await storage.put("oauth-token:" + await hash(token), {
    clientId: "test-client", clientName: "Test", scope: "mcp", aud: "https://another-device.example/mcp/OC-other",
    createdAt: Date.now(), expiresAt: Date.now() + 60_000
  });
  const response = await mcpRequest(relay, token);
  assert.equal(response.status, 401);

  // Authorization rejections log categories only, never client IDs or state.
  const logged = [];
  const originalWarn = console.warn;
  console.warn = (...args) => logged.push(args.join(" "));
  try {
    const secretState = "super-secret-state-value";
    const params = new URLSearchParams({
      response_type: "token", client_id: "https://chatgpt.com/oauth/secret-client.json",
      redirect_uri: REDIRECT_URI, code_challenge: "x", code_challenge_method: "S256",
      state: secretState, resource: PUBLIC_ORIGIN + "/mcp/" + DEVICE_ID, scope: "mcp"
    });
    await relay.fetch(new Request("https://device/oauth/authorize?" + params, {
      headers: { "x-omnicontrol-device-id": DEVICE_ID, "x-omnicontrol-origin": PUBLIC_ORIGIN }
    }));
  } finally {
    console.warn = originalWarn;
  }
  assert.ok(logged.length >= 1);
  for (const line of logged) {
    assert.equal(line.includes("super-secret-state-value"), false);
    assert.equal(line.includes("secret-client.json"), false);
  }
});

test("legacy pairing-token and manual-token endpoints and public routes are removed", async () => {
  const { relay } = createRelay();
  await deviceRequest(relay, "/register", { method: "POST", body: {} });
  for (const [path, method] of [["/pairing-code", "POST"], ["/manual-token", "POST"], ["/oauth/consent", "POST"]]) {
    const response = await relay.fetch(new Request("https://device" + path, { method, body: "{}" }));
    assert.equal(response.status, 404, method + " " + path);
  }
  const env = { DEVICE_RELAY: { idFromName: (id) => id, get: () => ({ fetch: () => { throw new Error("should not reach DO"); } }) } };
  for (const [path, method] of [
    ["/device/" + DEVICE_ID + "/pairing-code", "POST"],
    ["/device/" + DEVICE_ID + "/manual-token", "POST"],
    ["/device/" + DEVICE_ID + "/revoke-tokens", "POST"]
  ]) {
    const response = await Worker.fetch(new Request(PUBLIC_ORIGIN + path, { method, body: "{}" }), env);
    assert.equal(response.status, 404, method + " " + path);
  }
});

test("public Worker routes pairing-free device calls and OAuth consent to the same device Durable Object", async () => {
  const { env, relays } = createWorkerEnv();
  const routedIds = [];
  const originalGet = env.DEVICE_RELAY.get;
  env.DEVICE_RELAY.get = (name) => { routedIds.push(name); return originalGet(name); };

  const registered = await Worker.fetch(new Request(PUBLIC_ORIGIN + "/device/" + DEVICE_ID + "/register", {
    method: "POST", headers: { authorization: "Bearer " + DEVICE_CREDENTIAL, "content-type": "application/json" }, body: "{}"
  }), env);
  assert.equal(registered.status, 200);
  const relay = relays.get(DEVICE_ID).relay;

  const registerResponse = await Worker.fetch(new Request(PUBLIC_ORIGIN + "/oauth/" + DEVICE_ID + "/register", {
    method: "POST", headers: { "content-type": "application/json" },
    body: JSON.stringify({ client_name: "Routed OAuth Test", token_endpoint_auth_method: "none", redirect_uris: [REDIRECT_URI] })
  }), env);
  assert.equal(registerResponse.status, 201);
  const clientId = (await registerResponse.json()).client_id;

  const params = new URLSearchParams({
    response_type: "code", client_id: clientId, redirect_uri: REDIRECT_URI,
    code_challenge: await challengeFor(VERIFIER), code_challenge_method: "S256",
    state: "routed-state", resource: PUBLIC_ORIGIN + "/mcp/" + DEVICE_ID, scope: "mcp"
  });
  const authorizeResponse = await Worker.fetch(new Request(PUBLIC_ORIGIN + "/oauth/" + DEVICE_ID + "/authorize?" + params), env);
  assert.equal(authorizeResponse.status, 303);
  const consentUrl = new URL(authorizeResponse.headers.get("location"));
  assert.equal(consentUrl.pathname, "/oauth/" + DEVICE_ID + "/consent");
  const requestId = consentUrl.searchParams.get("request_id");

  const consentPage = await Worker.fetch(new Request(consentUrl), env);
  assert.equal(consentPage.status, 200);
  const pageHtml = await consentPage.text();
  assert.match(pageHtml, /Waiting for approval/);
  const statusResponse = await Worker.fetch(new Request(consentUrl.origin + consentUrl.pathname + "/status?request_id=" + requestId), env);
  assert.equal((await statusResponse.json()).status, "pending");

  const approved = await Worker.fetch(new Request(PUBLIC_ORIGIN + "/device/" + DEVICE_ID + "/approve", {
    method: "POST", headers: { authorization: "Bearer " + DEVICE_CREDENTIAL, "content-type": "application/json" },
    body: JSON.stringify({ request_id: requestId, decision: "approve" })
  }), env);
  assert.equal(approved.status, 200);

  const callback = await Worker.fetch(new Request(consentUrl.origin + consentUrl.pathname + "/status?request_id=" + requestId), env);
  const finalStatus = await callback.json();
  assert.equal(finalStatus.status, "approved");
  assert.match(finalStatus.redirect_to, /^https:\/\/client\.example\/callback\?/);
  assert.ok(routedIds.length >= 5);
  assert.ok(routedIds.every((id) => id === DEVICE_ID));
  assert.equal(relay !== undefined, true);
});
