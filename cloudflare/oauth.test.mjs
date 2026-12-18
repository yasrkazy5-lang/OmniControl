import test from "node:test";
import assert from "node:assert/strict";
import { webcrypto } from "node:crypto";
import Worker, { DeviceRelay } from "./worker.js";

if (!globalThis.crypto) globalThis.crypto = webcrypto;

const DEVICE_ID = "OC-0123456789ABCDEF0123456789ABCDEF";
const PUBLIC_ORIGIN = "https://omnicontrol-relay-staging.yasrkazy5.workers.dev";
const DEVICE_CREDENTIAL = "device-credential-test-value-0123456789";

async function hash(value) {
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(value));
  return [...new Uint8Array(digest)].map((b) => b.toString(16).padStart(2, "0")).join("");
}
function challengeFor(verifier) {
  return crypto.subtle.digest("SHA-256", new TextEncoder().encode(verifier)).then((digest) =>
    Buffer.from(digest).toString("base64url")
  );
}
function createRelay() {
  const values = new Map();
  const storage = {
    get: async (key) => values.get(key),
    put: async (key, value) => { values.set(key, structuredClone(value)); },
    delete: async (key) => values.delete(key),
    list: async ({ prefix = "" } = {}) => new Map([...values.entries()].filter(([key]) => key.startsWith(prefix)))
  };
  const state = { storage, getWebSockets: () => [] };
  return { relay: new DeviceRelay(state, {}), storage };
}
async function createPairingCode(relay) {
  const response = await relay.createPairingCode(new Request("https://device/pairing-code", {
    method: "POST",
    headers: { authorization: "Bearer " + DEVICE_CREDENTIAL },
    body: "{}"
  }));
  assert.equal(response.status, 200);
  return (await response.json()).pairing_token;
}
async function registerClient(relay) {
  const response = await relay.registerClient(new Request("https://device/oauth/register", {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({
      client_name: "OmniControl OAuth Test",
      token_endpoint_auth_method: "none",
      redirect_uris: ["https://client.example/callback"]
    })
  }));
  assert.equal(response.status, 201);
  return (await response.json()).client_id;
}
async function startAuthorization(relay, clientId, verifier) {
  const challenge = await challengeFor(verifier);
  const params = new URLSearchParams({
    response_type: "code",
    client_id: clientId,
    redirect_uri: "https://client.example/callback",
    code_challenge: challenge,
    code_challenge_method: "S256",
    state: "test-state",
    resource: PUBLIC_ORIGIN + "/mcp/" + DEVICE_ID,
    scope: "mcp offline_access"
  });
  const response = await relay.authorize(new Request("https://device/oauth/authorize?" + params, {
    headers: { "x-omnicontrol-device-id": DEVICE_ID, "x-omnicontrol-origin": PUBLIC_ORIGIN }
  }));
  assert.equal(response.status, 303);
  const consentUrl = new URL(response.headers.get("location"));
  return consentUrl.searchParams.get("request_id");
}
async function approve(relay, requestId, pairingToken) {
  const form = new URLSearchParams({ request_id: requestId, pairing_token: pairingToken, decision: "approve" });
  return relay.approve(new Request("https://device/oauth/consent", {
    method: "POST",
    headers: { "content-type": "application/x-www-form-urlencoded", "x-omnicontrol-device-id": DEVICE_ID, "x-omnicontrol-origin": PUBLIC_ORIGIN },
    body: form
  }));
}

test("pairing token can be generated before the relay WebSocket connects and expires after five minutes", async () => {
  const { relay, storage } = createRelay();
  const response = await relay.createPairingCode(new Request("https://device/pairing-code", {
    method: "POST",
    headers: { authorization: "Bearer " + DEVICE_CREDENTIAL },
    body: "{}"
  }));
  assert.equal(response.status, 200);
  const payload = await response.json();
  assert.match(payload.pairing_token, /^[A-Za-z0-9_-]{43}$/);
  assert.equal(payload.expires_in, 300);
  const stored = await storage.get("pairing:" + await hash(payload.pairing_token));
  assert.ok(stored.expiresAt > Date.now());
  assert.ok(stored.expiresAt <= Date.now() + 5 * 60 * 1000);
  assert.equal(await storage.get("deviceCredentialHash"), await hash(DEVICE_CREDENTIAL));
});

test("generating a newer token does not invalidate a copied token within its five-minute window", async () => {
  const { relay, storage } = createRelay();
  const first = await createPairingCode(relay);
  const second = await createPairingCode(relay);
  assert.notEqual(first, second);
  const clientId = await registerClient(relay);
  const verifier = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-._~";
  const requestId = await startAuthorization(relay, clientId, verifier);
  const approved = await approve(relay, requestId, first);
  assert.equal(approved.status, 303);
  assert.equal(await storage.get("pairing:" + await hash(first)), undefined);
  assert.ok(await storage.get("pairing:" + await hash(second)));
});

test("OAuth 2.1 PKCE authorization, pairing approval and token exchange", async () => {
  const { relay, storage } = createRelay();
  await storage.put("deviceCredentialHash", await hash(DEVICE_CREDENTIAL));
  const pairingToken = await createPairingCode(relay);
  const clientId = await registerClient(relay);
  const verifier = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-._~";
  const requestId = await startAuthorization(relay, clientId, verifier);

  const consent = await relay.consentPage(new Request("https://device/oauth/consent?request_id=" + requestId));
  const consentHtml = await consent.text();
  assert.match(consentHtml, /OmniControl OAuth Test/);
  assert.match(consentHtml, new RegExp(DEVICE_ID));

  const approved = await approve(relay, requestId, pairingToken);
  assert.equal(approved.status, 303);
  const callback = new URL(approved.headers.get("location"));
  assert.equal(callback.origin, "https://client.example");
  assert.equal(callback.searchParams.get("state"), "test-state");
  const code = callback.searchParams.get("code");
  assert.ok(code);

  const form = new URLSearchParams({
    grant_type: "authorization_code",
    code,
    client_id: clientId,
    redirect_uri: "https://client.example/callback",
    code_verifier: verifier
  });
  const tokenResponse = await relay.exchangeToken(new Request("https://device/oauth/token", {
    method: "POST",
    headers: { "content-type": "application/x-www-form-urlencoded" },
    body: form
  }));
  assert.equal(tokenResponse.status, 200);
  const token = await tokenResponse.json();
  assert.equal(token.token_type, "Bearer");
  assert.equal(token.expires_in, 3600);
  assert.equal(token.scope, "mcp offline_access");
  assert.ok(token.access_token);
  assert.ok(token.refresh_token);

  const tokenHash = await hash(token.access_token);
  const stored = await storage.get("oauth-token:" + tokenHash);
  assert.equal(stored.aud, PUBLIC_ORIGIN + "/mcp/" + DEVICE_ID);
  assert.equal(stored.clientId, clientId);
  const refreshRequest = new URLSearchParams({ grant_type: "refresh_token", client_id: clientId, refresh_token: token.refresh_token, resource: PUBLIC_ORIGIN + "/mcp/" + DEVICE_ID });
  const refreshed = await relay.exchangeToken(new Request("https://device/oauth/token", { method: "POST", headers: { "content-type": "application/x-www-form-urlencoded" }, body: refreshRequest }));
  assert.equal(refreshed.status, 200);
  const rotated = await refreshed.json();
  assert.ok(rotated.access_token);
  assert.ok(rotated.refresh_token);
  assert.notEqual(rotated.refresh_token, token.refresh_token);
  const refreshReplay = await relay.exchangeToken(new Request("https://device/oauth/token", { method: "POST", headers: { "content-type": "application/x-www-form-urlencoded" }, body: refreshRequest }));
  assert.equal(refreshReplay.status, 400);

  const replay = await relay.exchangeToken(new Request("https://device/oauth/token", {
    method: "POST",
    headers: { "content-type": "application/x-www-form-urlencoded" },
    body: form
  }));
  assert.equal(replay.status, 400);
});

test("ChatGPT CIMD client can authorize without prior DCR registration", async () => {
  const { relay, storage } = createRelay();
  await storage.put("deviceCredentialHash", await hash(DEVICE_CREDENTIAL));
  const pairingCode = await createPairingCode(relay);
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
    const verifier = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-._~";
    const challenge = await challengeFor(verifier);
    const params = new URLSearchParams({
      response_type: "code",
      client_id: clientId,
      redirect_uri: "https://chatgpt.com/connector_platform_oauth_redirect",
      code_challenge: challenge,
      code_challenge_method: "S256",
      state: "cimd-state",
      resource: PUBLIC_ORIGIN + "/mcp/" + DEVICE_ID,
      scope: "mcp offline_access"
    });
    const authorized = await relay.authorize(new Request("https://device/oauth/authorize?" + params, {
      headers: { "x-omnicontrol-device-id": DEVICE_ID, "x-omnicontrol-origin": PUBLIC_ORIGIN }
    }));
    assert.equal(authorized.status, 303);
    const requestId = new URL(authorized.headers.get("location")).searchParams.get("request_id");
    const approved = await approve(relay, requestId, pairingCode);
    assert.equal(approved.status, 303);
    const callback = new URL(approved.headers.get("location"));
    assert.equal(callback.searchParams.get("state"), "cimd-state");
    assert.equal(callback.searchParams.get("iss"), PUBLIC_ORIGIN + "/oauth/" + DEVICE_ID);
    assert.ok(callback.searchParams.get("code"));
    assert.ok(await storage.get("client:" + clientId));
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test("wrong authorization token cannot authorize a client", async () => {
  const { relay, storage } = createRelay();
  await storage.put("deviceCredentialHash", await hash(DEVICE_CREDENTIAL));
  await createPairingCode(relay);
  const clientId = await registerClient(relay);
  const verifier = "0123456789012345678901234567890123456789012";
  const requestId = await startAuthorization(relay, clientId, verifier);
  const denied = await approve(relay, requestId, "invalid-token-value-that-is-long-enough-to-fail-check");
  assert.equal(denied.status, 200);
  assert.match(await denied.text(), /TOKEN_NOT_FOUND_FOR_THIS_DEVICE/);
  assert.equal((await storage.list({ prefix: "pairing:" })).size, 1);
});

test("manual bearer token is device-bound and owner revocation invalidates it", async () => {
  const { relay, storage } = createRelay();
  await storage.put("deviceCredentialHash", await hash(DEVICE_CREDENTIAL));
  const issued = await relay.createManualToken(new Request("https://device/manual-token", {
    method: "POST",
    headers: {
      authorization: "Bearer " + DEVICE_CREDENTIAL,
      "x-omnicontrol-device-id": DEVICE_ID,
      "x-omnicontrol-origin": PUBLIC_ORIGIN
    },
    body: "{}"
  }));
  assert.equal(issued.status, 200);
  const token = (await issued.json()).access_token;
  const hashValue = await hash(token);
  assert.equal((await storage.get("oauth-token:" + hashValue)).aud, PUBLIC_ORIGIN + "/mcp/" + DEVICE_ID);

  const request = () => new Request("https://device/mcp", {
    method: "POST",
    headers: {
      authorization: "Bearer " + token,
      "x-omnicontrol-device-id": DEVICE_ID,
      "x-omnicontrol-origin": PUBLIC_ORIGIN
    },
    body: "{}"
  });
  assert.equal((await relay.handleMcp(request())).status, 503); // Valid token; device socket is intentionally absent.
  const revoked = await relay.revokeTokens(new Request("https://device/revoke-tokens", {
    method: "POST", headers: { authorization: "Bearer " + DEVICE_CREDENTIAL }
  }));
  assert.equal(revoked.status, 200);
  assert.equal((await relay.handleMcp(request())).status, 401);
});

test("MCP rejects tokens issued for a different resource audience", async () => {
  const { relay, storage } = createRelay();
  const token = "wrong-audience-token";
  await storage.put("oauth-token:" + await hash(token), {
    clientId: "test-client", scope: "mcp", aud: "https://another-device.example/mcp/OC-other",
    createdAt: Date.now(), expiresAt: Date.now() + 60_000
  });
  const response = await relay.handleMcp(new Request("https://device/mcp", {
    method: "POST",
    headers: {
      authorization: "Bearer " + token,
      "x-omnicontrol-device-id": DEVICE_ID,
      "x-omnicontrol-origin": PUBLIC_ORIGIN
    },
    body: "{}"
  }));
  assert.equal(response.status, 401);
});

test("protected resource and authorization server metadata use per-device standard paths", async () => {
  const metadataEnv = { DEVICE_RELAY: { idFromName: (id) => id, get: () => ({}) } };
  const resourceResponse = await Worker.fetch(new Request(PUBLIC_ORIGIN + "/.well-known/oauth-protected-resource/mcp/" + DEVICE_ID), metadataEnv);
  assert.equal(resourceResponse.status, 200);
  const resource = await resourceResponse.json();
  assert.equal(resource.resource, PUBLIC_ORIGIN + "/mcp/" + DEVICE_ID);
  assert.deepEqual(resource.authorization_servers, [PUBLIC_ORIGIN + "/oauth/" + DEVICE_ID]);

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
});

test("missing MCP bearer token returns a protected-resource metadata challenge", async () => {
  const { relay } = createRelay();
  const env = { DEVICE_RELAY: { idFromName: (id) => id, get: () => ({ fetch: (request) => relay.fetch(request) }) } };
  const response = await Worker.fetch(new Request(PUBLIC_ORIGIN + "/mcp/" + DEVICE_ID, {
    method: "POST", headers: { "content-type": "application/json" }, body: "{}"
  }), env);
  assert.equal(response.status, 401);
  assert.match(response.headers.get("www-authenticate"), new RegExp("/.well-known/oauth-protected-resource/mcp/" + DEVICE_ID));
});


test("public Worker routes keep pairing creation and OAuth consent in the same device Durable Object", async () => {
  const { relay, storage } = createRelay();
  const routedIds = [];
  const env = { DEVICE_RELAY: {
    idFromName: (id) => { routedIds.push(id); return id; },
    get: () => ({ fetch: (request) => relay.fetch(request) })
  } };

  const pairingResponse = await Worker.fetch(new Request(
    PUBLIC_ORIGIN + "/device/" + DEVICE_ID + "/pairing-code",
    { method: "POST", headers: { authorization: "Bearer " + DEVICE_CREDENTIAL, "content-type": "application/json" }, body: "{}" }
  ), env);
  assert.equal(pairingResponse.status, 200);
  const pairingToken = (await pairingResponse.json()).pairing_token;

  const registerResponse = await Worker.fetch(new Request(
    PUBLIC_ORIGIN + "/oauth/" + DEVICE_ID + "/register",
    { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({
      client_name: "Routed OAuth Test", token_endpoint_auth_method: "none",
      redirect_uris: ["https://client.example/callback"]
    }) }
  ), env);
  assert.equal(registerResponse.status, 201);
  const clientId = (await registerResponse.json()).client_id;

  const verifier = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-._~";
  const params = new URLSearchParams({
    response_type: "code", client_id: clientId,
    redirect_uri: "https://client.example/callback",
    code_challenge: await challengeFor(verifier), code_challenge_method: "S256",
    state: "routed-state", resource: PUBLIC_ORIGIN + "/mcp/" + DEVICE_ID, scope: "mcp"
  });
  const authorizeResponse = await Worker.fetch(new Request(
    PUBLIC_ORIGIN + "/oauth/" + DEVICE_ID + "/authorize?" + params
  ), env);
  assert.equal(authorizeResponse.status, 303);
  const consentUrl = new URL(authorizeResponse.headers.get("location"));
  assert.equal(consentUrl.pathname, "/oauth/" + DEVICE_ID + "/consent");
  const requestId = consentUrl.searchParams.get("request_id");

  const consentPage = await Worker.fetch(new Request(consentUrl), env);
  assert.equal(consentPage.status, 200);
  assert.match(await consentPage.text(), new RegExp('action="/oauth/' + DEVICE_ID + '/consent"'));

  const form = new URLSearchParams({ request_id: requestId, pairing_token: pairingToken, decision: "approve" });
  const approved = await Worker.fetch(new Request(consentUrl, {
    method: "POST",
    headers: { "content-type": "application/x-www-form-urlencoded" },
    body: form
  }), env);
  assert.equal(approved.status, 303);
  assert.match(approved.headers.get("location"), /^https:\/\/client\.example\/callback\?/);
  assert.equal(await storage.get("pairing:" + await hash(pairingToken)), undefined);
  assert.ok(routedIds.length >= 4);
  assert.ok(routedIds.every((id) => id === DEVICE_ID));
});
