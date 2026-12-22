// End-to-end test for the OmniControl relay. It uses real HTTP and WebSocket
// connections against a running Worker (local `wrangler dev` or a deployed
// staging Worker) and simulates three parties:
//   - the Android device (device credential, relay WebSocket, local MCP echo)
//   - the MCP client (ChatGPT-like OAuth 2.1 + PKCE public client)
//   - the browser that waits on the consent page
//
// Usage: BASE_URL=http://127.0.0.1:8787 node cloudflare/e2e.mjs
//        BASE_URL=https://omnicontrol-relay-staging.yasrkazy5.workers.dev node cloudflare/e2e.mjs

import assert from "node:assert/strict";

const BASE_URL = (process.env.BASE_URL || "http://127.0.0.1:8787").replace(/\/$/, "");
const WS_BASE = BASE_URL.replace(/^http/, "ws");
const REDIRECT_URI = "https://client.example/callback";
const VERIFIER = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-._~";
const REDIRECT_URI_B = "https://other-client.example/cb";

let passed = 0;
const failures = [];
async function step(name, fn) {
  try {
    await fn();
    passed += 1;
    console.log("PASS  " + name);
  } catch (error) {
    failures.push({ name, error });
    console.log("FAIL  " + name + " :: " + (error?.message || error));
  }
}

function randomHex(bytes) {
  return [...crypto.getRandomValues(new Uint8Array(bytes))].map((b) => b.toString(16).padStart(2, "0")).join("");
}
function newDeviceId() {
  return "OC-" + randomHex(16).toUpperCase();
}
function newCredential() {
  return "device-" + randomHex(32);
}
async function sha256Base64Url(value) {
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(value));
  return Buffer.from(digest).toString("base64url");
}
const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
async function waitFor(predicate, { timeoutMs = 5000, label = "condition" } = {}) {
  const started = Date.now();
  while (Date.now() - started < timeoutMs) {
    const value = await predicate();
    if (value) return value;
    await sleep(40);
  }
  throw new Error("Timed out waiting for " + label);
}

async function http(method, path, { token, body, headers = {}, redirect = "manual" } = {}) {
  const finalHeaders = { ...headers };
  if (token) finalHeaders.authorization = "Bearer " + token;
  let payload;
  if (body !== undefined) {
    if (typeof body === "string" || body instanceof URLSearchParams) payload = body;
    else {
      finalHeaders["content-type"] = finalHeaders["content-type"] || "application/json";
      payload = JSON.stringify(body);
    }
  }
  const response = await fetch(BASE_URL + path, { method, headers: finalHeaders, body: payload, redirect });
  const text = await response.text();
  let json = null;
  try { json = JSON.parse(text); } catch {}
  return { status: response.status, headers: response.headers, text, json };
}

class FakeDevice {
  constructor(id, credential) {
    this.id = id;
    this.credential = credential;
    this.packets = [];
    this.socket = null;
    this.imageBase64 = "";
  }
  device(path, options = {}) {
    return http(options.method || "GET", "/device/" + this.id + path, { ...options, token: this.credential });
  }
  async register() {
    const response = await this.device("/register", { method: "POST", body: {} });
    assert.equal(response.status, 200, "device register status " + response.status + " " + response.text);
    return response.json;
  }
  async connect() {
    this.socket = new WebSocket(WS_BASE + "/device/" + this.id + "/connect", {
      headers: { authorization: "Bearer " + this.credential }
    });
    this.socket.addEventListener("message", (event) => {
      let packet;
      try { packet = JSON.parse(event.data); } catch { return; }
      this.packets.push(packet);
      if (packet.type === "request") {
        // Simulates the local Android MCP server (127.0.0.1:8765/mcp).
        let id = null;
        let method = null;
        let toolName = null;
        try {
          const rpc = JSON.parse(packet.body);
          id = rpc.id;
          method = rpc.method;
          toolName = rpc.params?.name ?? null;
        } catch {}
        this.lastMcpHeaders = packet.headers || {};
        let result = { echoDeviceId: this.id, method, protocolVersion: "2024-11-05" };
        // Answer modern discovery exactly like the fixed Android server does
        // when the client sends MCP 2026-07-28 headers.
        if (method === "server/discover" && this.lastMcpHeaders["mcp-method"] === "server/discover") {
          result = {
            resultType: "complete",
            supportedVersions: ["2026-07-28"],
            capabilities: { tools: { listChanged: false } },
            _meta: { "io.modelcontextprotocol/serverInfo": { name: "OmniControl", version: "0.2.0" } },
            ttlMs: 0,
            cacheScope: "private"
          };
        } else if (method === "tools/call" && toolName === "omnicontrol_get_screenshot") {
          // Same result shape the Android server builds for a real frame.
          result = {
            resultType: "complete",
            content: [
              { type: "text", text: JSON.stringify({ tool: "omnicontrol_get_screenshot", mimeType: "image/jpeg", imageWidth: 720, imageHeight: 1600 }) },
              { type: "image", mimeType: "image/jpeg", data: this.imageBase64 || "" }
            ],
            isError: false
          };
        } else if (method === "tools/list" && this.lastMcpHeaders["mcp-method"] === "tools/list") {
          result = {
            resultType: "complete",
            tools: [
              { name: "omnicontrol_device_status", description: "Device status", inputSchema: { type: "object", additionalProperties: false } },
              { name: "omnicontrol_read_screen", description: "Read screen", inputSchema: { type: "object", additionalProperties: false } }
            ],
            ttlMs: 0,
            cacheScope: "private"
          };
        }
        const body = JSON.stringify({ jsonrpc: "2.0", id, result });
        this.socket.send(JSON.stringify({ type: "response", id: packet.id, status: 200, body }));
      }
    });
    await new Promise((resolve, reject) => {
      const timer = setTimeout(() => reject(new Error("WebSocket open timeout")), 5000);
      this.socket.addEventListener("open", () => { clearTimeout(timer); resolve(); });
      this.socket.addEventListener("error", () => { clearTimeout(timer); reject(new Error("WebSocket error")); });
    });
  }
  authRequests() {
    return this.packets.filter((p) => p.type === "auth_request").map((p) => p.request);
  }
  resolved() {
    return this.packets.filter((p) => p.type === "auth_resolved");
  }
  close() {
    if (this.socket) this.socket.close();
  }
}

async function registerClient(name = "OmniControl E2E Client", redirectUris = [REDIRECT_URI]) {
  const response = await http("POST", "/oauth/" + currentDeviceId + "/register", {
    body: { client_name: name, token_endpoint_auth_method: "none", redirect_uris: redirectUris }
  });
  assert.equal(response.status, 201, "client registration " + response.status + " " + response.text);
  return response.json.client_id;
}
let currentDeviceId = "";

async function startAuthorize(deviceId, clientId, { state = "e2e-state", redirectUri = REDIRECT_URI, verifier = VERIFIER, scope = "mcp offline_access" } = {}) {
  const params = new URLSearchParams({
    response_type: "code",
    client_id: clientId,
    redirect_uri: redirectUri,
    code_challenge: await sha256Base64Url(verifier),
    code_challenge_method: "S256",
    state,
    resource: BASE_URL + "/mcp/" + deviceId,
    scope
  });
  const response = await http("GET", "/oauth/" + deviceId + "/authorize?" + params.toString());
  assert.equal(response.status, 303, "authorize status " + response.status + " " + response.text);
  const consentUrl = new URL(response.headers.get("location"));
  return { consentUrl, requestId: consentUrl.searchParams.get("request_id"), params };
}
function consentStatus(consentUrl, requestId) {
  return http("GET", consentUrl.pathname + "/status?request_id=" + encodeURIComponent(requestId));
}
async function pollUntilDecided(consentUrl, requestId) {
  return waitFor(async () => {
    const status = await consentStatus(consentUrl, requestId);
    return status.json && status.json.status !== "pending" ? status.json : null;
  }, { label: "authorization decision" });
}
async function exchangeCode(deviceId, form) {
  return http("POST", "/oauth/" + deviceId + "/token", {
    body: new URLSearchParams(form), headers: { "content-type": "application/x-www-form-urlencoded" }
  });
}
async function mcpCall(deviceId, accessToken, rpc = { jsonrpc: "2.0", id: 1, method: "initialize", params: { protocolVersion: "2024-11-05" } }, headers = {}) {
  return http("POST", "/mcp/" + deviceId, { token: accessToken, body: rpc, headers });
}
function modernRpc(id, method, params = {}) {
  return {
    jsonrpc: "2.0",
    id,
    method,
    params: {
      ...params,
      _meta: {
        "io.modelcontextprotocol/protocolVersion": "2026-07-28",
        "io.modelcontextprotocol/clientInfo": { name: "ChatGPT-E2E", version: "1.0.0" },
        "io.modelcontextprotocol/clientCapabilities": {}
      }
    }
  };
}

async function run() {
  const health = await http("GET", "/health");
  assert.equal(health.status, 200);
  assert.equal(health.json.status, "ok");
  console.log("target", BASE_URL, "version", health.json.version);

  const deviceId = newDeviceId();
  currentDeviceId = deviceId;
  const credential = newCredential();
  const device = new FakeDevice(deviceId, credential);
  const otherDeviceId = newDeviceId();
  const otherCredential = newCredential();
  const otherDevice = new FakeDevice(otherDeviceId, otherCredential);
  let clientId = "";
  let pendingRequestId = "";
  let pendingConsentUrl = null;
  let accessToken = "";
  let refreshToken = "";
  let otherDevicePackage = null;

  await step("1. new device registration with a unique credential", async () => {
    const info = await device.register();
    assert.equal(info.device_id, deviceId);
    assert.equal(info.registered, true);
    const wrong = await http("POST", "/device/" + deviceId + "/register", { token: newCredential(), body: {} });
    assert.equal(wrong.status, 401);
    const noCredential = await http("GET", "/device/" + deviceId + "/pending");
    assert.equal(noCredential.status, 401);
  });

  await step("2. persistent device identity on the server (status, pending, clients after reconnect)", async () => {
    const status = await device.device("/status");
    assert.equal(status.status, 200);
    assert.equal(status.json.device_id, deviceId);
    assert.equal(status.json.registered, true);
    assert.ok(status.json.registered_at > 0);
  });

  await step("3. device credential authentication and relay WebSocket connect", async () => {
    await device.connect();
    await sleep(150);
    const status = await device.device("/status");
    assert.equal(status.json.relay_connected, true);
  });

  await step("4. automatic authorization request delivery over the device WebSocket", async () => {
    clientId = await registerClient();
    const { requestId, consentUrl } = await startAuthorize(deviceId, clientId, { state: "auto-1" });
    const pushed = await waitFor(() => device.authRequests().find((r) => r.id === requestId), { label: "auth_request push" });
    assert.equal(pushed.client_name, "OmniControl E2E Client");
    assert.equal(pushed.scope, "mcp offline_access");
    assert.match(pushed.verification_code, /^[A-Z2-9]{4}-[A-Z2-9]{4}$/);
    const pending = await device.device("/pending");
    assert.equal(pending.json.requests.length, 1);
    assert.equal(pending.json.requests[0].id, requestId);
    assert.equal(pending.json.requests[0].verification_code, pushed.verification_code);
    const page = await http("GET", consentUrl.pathname + consentUrl.search);
    assert.equal(page.status, 200);
    assert.match(page.text, /Waiting for approval/);
    assert.match(page.text, new RegExp(pushed.verification_code));
    assert.equal(/<form/i.test(page.text), false);
    assert.equal(/<input/i.test(page.text), false);
    assert.equal((await consentStatus(consentUrl, requestId)).json.status, "pending");
  });

  let approvedRequest = null;
  await step("5. device-owner approval resolves the pending browser request", async () => {
    approvedRequest = (await device.device("/pending")).json.requests[0];
    const pending = await startAuthorize(deviceId, clientId, { state: "auto-1" });
    // approve the earlier request (the one already delivered)
    const requestId = approvedRequest.id;
    const decided = await device.device("/approve", { method: "POST", body: { request_id: requestId, decision: "approve" } });
    assert.equal(decided.status, 200, decided.text);
    assert.deepEqual(decided.json, { status: "approved", request_id: requestId });
    await waitFor(() => device.resolved().find((r) => r.request_id === requestId), { label: "auth_resolved push" });
    const final = await pollUntilDecided(new URL(consentUrlFor(approvedRequest, deviceId)), requestId);
    assert.equal(final.status, "approved");
    const callback = new URL(final.redirect_to);
    assert.equal(callback.origin + callback.pathname, REDIRECT_URI);
    assert.equal(callback.searchParams.get("state"), "auto-1");
    assert.equal(callback.searchParams.get("iss"), BASE_URL + "/oauth/" + deviceId);
    approvedRequest.code = callback.searchParams.get("code");
    assert.ok(approvedRequest.code);
    // The later request (pending) is unaffected.
    assert.equal((await consentStatus(pending.consentUrl, pending.requestId)).json.status, "pending");
    pendingRequestId = pending.requestId;
    pendingConsentUrl = pending.consentUrl;
  });

  await step("6. OAuth authorization code exchange with PKCE, then refresh rotation", async () => {
    const code = approvedRequest.code;
    // Wrong verifier is rejected and does not consume the code.
    const wrong = await exchangeCode(deviceId, {
      grant_type: "authorization_code", code, client_id: clientId, redirect_uri: REDIRECT_URI,
      code_verifier: "wrong-verifier-wrong-verifier-wrong-verifier-wrong-0000"
    });
    assert.equal(wrong.status, 400);
    const ok = await exchangeCode(deviceId, {
      grant_type: "authorization_code", code, client_id: clientId, redirect_uri: REDIRECT_URI, code_verifier: VERIFIER
    });
    assert.equal(ok.status, 200, ok.text);
    assert.equal(ok.json.token_type, "Bearer");
    assert.equal(ok.json.expires_in, 3600);
    assert.ok(ok.json.access_token);
    assert.ok(ok.json.refresh_token);
    const replay = await exchangeCode(deviceId, {
      grant_type: "authorization_code", code, client_id: clientId, redirect_uri: REDIRECT_URI, code_verifier: VERIFIER
    });
    assert.equal(replay.status, 400);
    const refreshed = await exchangeCode(deviceId, {
      grant_type: "refresh_token", client_id: clientId, refresh_token: ok.json.refresh_token, resource: BASE_URL + "/mcp/" + deviceId
    });
    assert.equal(refreshed.status, 200, refreshed.text);
    assert.notEqual(refreshed.json.refresh_token, ok.json.refresh_token);
    const refreshReplay = await exchangeCode(deviceId, {
      grant_type: "refresh_token", client_id: clientId, refresh_token: ok.json.refresh_token
    });
    assert.equal(refreshReplay.status, 400);
    accessToken = refreshed.json.access_token;
    refreshToken = refreshed.json.refresh_token;
  });

  await step("7. MCP request with the issued token is relayed to the device and answered", async () => {
    const response = await mcpCall(deviceId, accessToken, { jsonrpc: "2.0", id: 7, method: "tools/list" });
    assert.equal(response.status, 200, response.text);
    assert.equal(response.json.result.echoDeviceId, deviceId);
    assert.equal(response.json.id, 7);
    const unauthorized = await mcpCall(deviceId, "not-a-valid-token");
    assert.equal(unauthorized.status, 401);
    assert.match(unauthorized.headers.get("www-authenticate"), /oauth-protected-resource\/mcp\//);
  });

  await step("8. device-owner denial rejects the waiting request without issuing a code", async () => {
    const denied = await device.device("/approve", { method: "POST", body: { request_id: pendingRequestId, decision: "deny" } });
    assert.equal(denied.status, 200, denied.text);
    assert.equal(denied.json.status, "denied");
    const final = await pollUntilDecided(pendingConsentUrl, pendingRequestId);
    assert.equal(final.status, "denied");
    assert.equal(final.redirect_to, undefined);
    const late = await device.device("/approve", { method: "POST", body: { request_id: pendingRequestId, decision: "approve" } });
    assert.equal(late.status, 409);
  });

  await step("9. browser page cannot approve a request by itself", async () => {
    const { requestId, consentUrl } = await startAuthorize(deviceId, clientId, { state: "browser-forgery" });
    const forged = await http("POST", "/oauth/" + deviceId + "/consent", {
      body: new URLSearchParams({ request_id: requestId, decision: "approve" }),
      headers: { "content-type": "application/x-www-form-urlencoded" }
    });
    assert.equal(forged.status, 404);
    assert.equal((await consentStatus(consentUrl, requestId)).json.status, "pending");
    // The old manual pairing endpoint no longer exists.
    const legacy = await device.device("/pairing-code", { method: "POST", body: {} });
    assert.equal(legacy.status, 404);
    // Deny it to keep the device queue clean.
    await device.device("/approve", { method: "POST", body: { request_id: requestId, decision: "deny" } });
  });

  await step("10. network interruption: offline MCP fails, authorization waits, reconnect recovers", async () => {
    device.close();
    await sleep(300);
    const offline = await mcpCall(deviceId, accessToken);
    assert.equal(offline.status, 503);
    const { requestId, consentUrl } = await startAuthorize(deviceId, clientId, { state: "offline-auth" });
    const pending = await device.device("/pending");
    assert.ok(pending.json.requests.some((r) => r.id === requestId));
    assert.equal((await consentStatus(consentUrl, requestId)).json.status, "pending");

    await device.connect();
    const pushed = await waitFor(() => device.authRequests().find((r) => r.id === requestId), { label: "pending request after reconnect" });
    assert.equal(pushed.id, requestId);
    const decided = await device.device("/approve", { method: "POST", body: { request_id: requestId, decision: "approve" } });
    assert.equal(decided.status, 200);
    const final = await pollUntilDecided(consentUrl, requestId);
    assert.equal(final.status, "approved");
    const code = new URL(final.redirect_to).searchParams.get("code");
    const token = await exchangeCode(deviceId, {
      grant_type: "authorization_code", code, client_id: clientId, redirect_uri: REDIRECT_URI, code_verifier: VERIFIER
    });
    assert.equal(token.status, 200, token.text);
    // The token issued before the interruption still works after reconnect.
    const retried = await mcpCall(deviceId, accessToken);
    assert.equal(retried.status, 200, retried.text);
  });

  await step("11. two devices connect at the same time with strict isolation", async () => {
    await otherDevice.register();
    await otherDevice.connect();
    const clientB = await registerClientFor(otherDeviceId, "Device B Client", [REDIRECT_URI_B]);
    const a = await startAuthorize(deviceId, clientId, { state: "iso-a" });
    const b = await startAuthorize(otherDeviceId, clientB, { state: "iso-b", redirectUri: REDIRECT_URI_B });
    await waitFor(() => device.authRequests().find((r) => r.id === a.requestId), { label: "A request" });
    await waitFor(() => otherDevice.authRequests().find((r) => r.id === b.requestId), { label: "B request" });
    assert.equal(device.authRequests().some((r) => r.id === b.requestId), false);
    assert.equal(otherDevice.authRequests().some((r) => r.id === a.requestId), false);

    // Device B cannot approve device A's request.
    const cross = await otherDevice.device("/approve", { method: "POST", body: { request_id: a.requestId, decision: "approve" } });
    assert.equal(cross.status, 404);
    assert.equal((await consentStatus(a.consentUrl, a.requestId)).json.status, "pending");

    assert.equal((await device.device("/approve", { method: "POST", body: { request_id: a.requestId, decision: "approve" } })).status, 200);
    assert.equal((await otherDevice.device("/approve", { method: "POST", body: { request_id: b.requestId, decision: "approve" } })).status, 200);
    const codeA = new URL((await pollUntilDecided(a.consentUrl, a.requestId)).redirect_to).searchParams.get("code");
    const codeB = new URL((await pollUntilDecided(b.consentUrl, b.requestId)).redirect_to).searchParams.get("code");
    const tokenA = (await exchangeCode(deviceId, { grant_type: "authorization_code", code: codeA, client_id: clientId, redirect_uri: REDIRECT_URI, code_verifier: VERIFIER })).json;
    const tokenB = (await exchangeCode(otherDeviceId, { grant_type: "authorization_code", code: codeB, client_id: clientB, redirect_uri: REDIRECT_URI_B, code_verifier: VERIFIER })).json;
    const callA = await mcpCall(deviceId, tokenA.access_token, { jsonrpc: "2.0", id: 11, method: "ping" });
    const callB = await mcpCall(otherDeviceId, tokenB.access_token, { jsonrpc: "2.0", id: 12, method: "ping" });
    assert.equal(callA.json.result.echoDeviceId, deviceId);
    assert.equal(callB.json.result.echoDeviceId, otherDeviceId);
    // Token A cannot be used on device B's URL and vice versa.
    assert.equal((await mcpCall(otherDeviceId, tokenA.access_token)).status, 401);
    assert.equal((await mcpCall(deviceId, tokenB.access_token)).status, 401);
    otherDevicePackage = { id: otherDeviceId, clientId: clientB, token: tokenB.access_token, refresh: tokenB.refresh_token };
  });

  await step("12. unauthorized device access: modified device ID and wrong credentials", async () => {
    const modified = await http("GET", "/device/" + otherDeviceId + "/status", { token: credential });
    assert.equal(modified.status, 401);
    const modifiedApprove = await http("POST", "/device/" + otherDeviceId + "/approve", { token: credential, body: { request_id: "A".repeat(32), decision: "approve" } });
    assert.equal(modifiedApprove.status, 401);
    const badCredential = await http("GET", "/device/" + deviceId + "/clients", { token: newCredential() });
    assert.equal(badCredential.status, 401);
    const deviceCredentialAsToken = await mcpCall(deviceId, credential);
    assert.equal(deviceCredentialAsToken.status, 401);
  });

  await step("13. repeated authorization attempts are independent and single-use", async () => {
    const first = await startAuthorize(deviceId, clientId, { state: "repeat-1" });
    const second = await startAuthorize(deviceId, clientId, { state: "repeat-2" });
    assert.notEqual(first.requestId, second.requestId);
    await device.device("/approve", { method: "POST", body: { request_id: first.requestId, decision: "approve" } });
    const firstFinal = await pollUntilDecided(first.consentUrl, first.requestId);
    assert.equal(firstFinal.status, "approved");
    assert.equal((await consentStatus(second.consentUrl, second.requestId)).json.status, "pending");
    const replay = await device.device("/approve", { method: "POST", body: { request_id: first.requestId, decision: "approve" } });
    assert.equal(replay.status, 409);
    const count = (await device.authRequests()).filter((r) => r.id === first.requestId || r.id === second.requestId).length;
    assert.equal(count, 2);
    await device.device("/approve", { method: "POST", body: { request_id: second.requestId, decision: "deny" } });
  });

  await step("14. connected clients list and revocation", async () => {
    const clients = await device.device("/clients");
    assert.equal(clients.status, 200);
    const entry = clients.json.clients.find((c) => c.client_id === clientId);
    assert.ok(entry, "client listed");
    assert.equal(entry.name, "OmniControl E2E Client");
    const status = await device.device("/status");
    assert.ok(status.json.active_clients >= 1);

    const revoked = await device.device("/revoke", { method: "POST", body: {} });
    assert.equal(revoked.status, 200);
    assert.ok(revoked.json.revoked >= 2);
    assert.equal((await mcpCall(deviceId, accessToken)).status, 401);
    const refresh = await exchangeCode(deviceId, { grant_type: "refresh_token", client_id: clientId, refresh_token: refreshToken });
    assert.equal(refresh.status, 400);
    // Device B is unaffected by device A's revocation.
    if (otherDevicePackage) {
      const callB = await mcpCall(otherDeviceId, otherDevicePackage.token, { jsonrpc: "2.0", id: 14, method: "ping" });
      assert.equal(callB.status, 200);
    }
  });

  await step("15. health and OAuth metadata endpoints", async () => {
    const protectedMeta = await http("GET", "/.well-known/oauth-protected-resource/mcp/" + deviceId);
    assert.equal(protectedMeta.status, 200);
    assert.equal(protectedMeta.json.resource, BASE_URL + "/mcp/" + deviceId);
    const authMeta = await http("GET", "/.well-known/oauth-authorization-server/oauth/" + deviceId);
    assert.equal(authMeta.status, 200);
    assert.equal(authMeta.json.issuer, BASE_URL + "/oauth/" + deviceId);
    assert.equal(authMeta.json.code_challenge_methods_supported.includes("S256"), true);
  });

  // New OAuth grant for the modern-protocol checks, because step 14 revoked
  // every token previously issued to device A.
  let modernToken = "";
  await step("16. modern MCP discovery is relayed with MCP headers intact", async () => {
    const flow = await startAuthorize(deviceId, clientId, { state: "modern-discovery" });
    await waitFor(() => device.authRequests().find((r) => r.id === flow.requestId), { label: "modern auth request" });
    const decided = await device.device("/approve", { method: "POST", body: { request_id: flow.requestId, decision: "approve" } });
    assert.equal(decided.status, 200, decided.text);
    const final = await pollUntilDecided(flow.consentUrl, flow.requestId);
    const code = new URL(final.redirect_to).searchParams.get("code");
    const token = await exchangeCode(deviceId, { grant_type: "authorization_code", code, client_id: clientId, redirect_uri: REDIRECT_URI, code_verifier: VERIFIER });
    assert.equal(token.status, 200, token.text);
    modernToken = token.json.access_token;

    const headers = {
      "MCP-Protocol-Version": "2026-07-28",
      "Mcp-Method": "server/discover",
      "Accept": "application/json, text/event-stream"
    };
    const response = await mcpCall(deviceId, modernToken, modernRpc(16, "server/discover"), headers);
    assert.equal(response.status, 200, response.text);
    assert.equal(response.json.result.resultType, "complete");
    assert.ok(response.json.result.supportedVersions.includes("2026-07-28"));
    assert.equal(response.json.result.tools, undefined);
    assert.equal(response.json.result.capabilities.tools.listChanged, false);
    assert.equal(response.json.result._meta["io.modelcontextprotocol/serverInfo"].name, "OmniControl");
    assert.equal(device.lastMcpHeaders["mcp-method"], "server/discover");
    assert.equal(device.lastMcpHeaders["mcp-protocol-version"], "2026-07-28");
    assert.match(device.lastMcpHeaders["accept"], /text\/event-stream/);
  });

  await step("17. modern tools/list returns tool schemas after discovery", async () => {
    const headers = { "MCP-Protocol-Version": "2026-07-28", "Mcp-Method": "tools/list", "Accept": "application/json, text/event-stream" };
    const response = await mcpCall(deviceId, modernToken, modernRpc(17, "tools/list"), headers);
    assert.equal(response.status, 200, response.text);
    assert.equal(response.json.result.resultType, "complete");
    assert.ok(Array.isArray(response.json.result.tools));
    assert.equal(response.json.result.tools.length, 2);
    assert.equal(response.json.result.tools[0].name, "omnicontrol_device_status");
    assert.ok(response.json.result.tools.every((tool) => tool.inputSchema && tool.inputSchema.type === "object"));
    assert.equal(response.json.result.ttlMs, 0);
    assert.equal(response.json.result.cacheScope, "private");
    assert.equal(device.lastMcpHeaders["mcp-method"], "tools/list");
  });

  await step("18. a large image content block passes the relay unchanged", async () => {
    // 620 KB of bytes becomes about 827 KB of base64: close to the 1 MiB
    // WebSocket ceiling, which is where a dropped image would show up.
    const raw = Buffer.alloc(620000);
    for (let i = 0; i < raw.length; i++) raw[i] = i % 251;
    device.imageBase64 = raw.toString("base64");
    const headers = { "MCP-Protocol-Version": "2026-07-28", "Mcp-Method": "tools/call", "Mcp-Name": "omnicontrol_get_screenshot" };
    const response = await mcpCall(
      deviceId,
      modernToken,
      modernRpc(18, "tools/call", { name: "omnicontrol_get_screenshot", arguments: {} }),
      headers
    );
    assert.equal(response.status, 200, response.text.slice(0, 300));
    const content = response.json.result.content;
    assert.equal(content.length, 2);
    assert.equal(content[0].type, "text");
    assert.equal(content[1].type, "image");
    assert.equal(content[1].mimeType, "image/jpeg");
    assert.equal(content[1].data.length, device.imageBase64.length);
    assert.equal(content[1].data, device.imageBase64);
    const meta = JSON.parse(content[0].text);
    assert.equal(meta.imageWidth, 720);
    assert.equal(meta.imageHeight, 1600);
    console.log("      image bytes through relay:", content[1].data.length);
  });

  device.close();
  otherDevice.close();
}

async function registerClientFor(deviceId, name, redirectUris) {
  const response = await http("POST", "/oauth/" + deviceId + "/register", {
    body: { client_name: name, token_endpoint_auth_method: "none", redirect_uris: redirectUris }
  });
  assert.equal(response.status, 201, "client registration " + response.status + " " + response.text);
  return response.json.client_id;
}

// Rebuild the consent URL for the request approved in step 5.
function consentUrlFor(request, deviceId) {
  return BASE_URL + "/oauth/" + deviceId + "/consent?request_id=" + encodeURIComponent(request.id);
}

try {
  await run();
} catch (error) {
  failures.push({ name: "unexpected harness failure", error });
  console.log("FAIL  unexpected harness failure :: " + (error?.stack || error));
}
console.log(`\nRESULT ${passed} passed, ${failures.length} failed`);
if (failures.length) process.exit(1);
