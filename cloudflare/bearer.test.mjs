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

function deviceRequest(relay, path, { method = "GET", credential = DEVICE_CREDENTIAL, deviceId = DEVICE_ID, body } = {}) {
  const headers = { "x-omnicontrol-device-id": deviceId, "x-omnicontrol-origin": PUBLIC_ORIGIN };
  if (credential) headers.authorization = "Bearer " + credential;
  if (body !== undefined) headers["content-type"] = "application/json";
  return relay.fetch(new Request("https://device" + path, {
    method,
    headers,
    body: body === undefined ? undefined : JSON.stringify(body)
  }));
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

async function connectDevice(relay, credential = DEVICE_CREDENTIAL, deviceId = DEVICE_ID) {
  const serverSocket = new FakeSocket();
  const OriginalResponse = globalThis.Response;
  globalThis.WebSocketPair = class { constructor() { return [new FakeSocket(), serverSocket]; } };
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
    assert.equal(response.status, 200);
    return serverSocket;
  } finally {
    globalThis.Response = OriginalResponse;
  }
}

async function register(relay, { credential = DEVICE_CREDENTIAL, deviceId = DEVICE_ID } = {}) {
  const response = await deviceRequest(relay, "/register", { method: "POST", credential, deviceId, body: {} });
  assert.equal(response.status, 200);
}

async function issueToken(relay, options = {}) {
  const response = await deviceRequest(relay, "/bearer-token", { method: "POST", body: {}, ...options });
  return response;
}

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

// ---------------------------------------------------------------------------
// 1. Legacy OAuth keeps working after the new method is added.
// ---------------------------------------------------------------------------

test("legacy OAuth access token still works when a bearer token also exists", async () => {
  const { relay, storage } = createRelay();
  await register(relay);
  const socket = await connectDevice(relay);
  const bearer = await (await issueToken(relay)).json();

  const oauthToken = "legacy-oauth-access-token-value-0123456789";
  await storage.put("oauth-token:" + await hash(oauthToken), {
    clientId: "legacy-client",
    clientName: "Legacy client",
    scope: "mcp",
    aud: PUBLIC_ORIGIN + "/mcp/" + DEVICE_ID,
    createdAt: Date.now(),
    expiresAt: Date.now() + 60_000
  });

  await callDevice(relay, socket, oauthToken, DEVICE_ID, "answered-by-oauth");
  await callDevice(relay, socket, bearer.token, DEVICE_ID, "answered-by-bearer");
});

// ---------------------------------------------------------------------------
// 2-5. Issue, status, authenticate, reject.
// ---------------------------------------------------------------------------

test("a device issues a bearer token and the server stores only its hash", async () => {
  const { relay, storage } = createRelay();
  await register(relay);
  const response = await issueToken(relay);
  assert.equal(response.status, 201);
  const issued = await response.json();
  assert.match(issued.token, /^[A-Za-z0-9_-]{43,}$/);
  assert.equal(issued.token_type, "Bearer");
  assert.equal(issued.scope, "mcp");
  assert.equal(issued.preview, issued.token.slice(-4));
  assert.ok(issued.expires_at > issued.created_at);

  const record = await storage.get("bearerToken");
  assert.equal(record.tokenHash, await hash(issued.token));
  assert.equal(record.preview, issued.token.slice(-4));
  assert.equal(record.deviceId, DEVICE_ID);
  assert.equal(record.scope, "mcp");
  assert.equal(JSON.stringify(record).includes(issued.token), false, "raw token must not be stored");

  const status = await deviceRequest(relay, "/bearer-token");
  assert.equal(status.status, 200);
  const info = await status.json();
  assert.equal(info.has_token, true);
  assert.equal(info.preview, issued.preview);
  assert.equal("token" in info, false, "status must never return the token");
});

test("a bearer token authenticates an MCP request through the Authorization header", async () => {
  const { relay } = createRelay();
  await register(relay);
  const socket = await connectDevice(relay);
  const issued = await (await issueToken(relay)).json();
  await callDevice(relay, socket, issued.token, DEVICE_ID, "answered-by-bearer");
});

test("an invalid bearer token is rejected with a metadata challenge", async () => {
  const { relay } = createRelay();
  await register(relay);
  await issueToken(relay);
  const socket = await connectDevice(relay);
  const response = await mcpRequest(relay, "not-a-real-bearer-token-0123456789");
  assert.equal(response.status, 401);
  assert.match(response.headers.get("www-authenticate"), /resource_metadata=/);
  assert.equal(socket.packets().filter((p) => p.type === "request").length, 0);
});

test("a revoked bearer token is rejected", async () => {
  const { relay, storage } = createRelay();
  await register(relay);
  const issued = await (await issueToken(relay)).json();
  const revoked = await deviceRequest(relay, "/bearer-token/revoke", { method: "POST", body: {} });
  assert.equal(revoked.status, 200);
  assert.equal((await revoked.json()).revoked, true);
  assert.equal(await storage.get("bearerToken"), undefined);
  assert.equal((await mcpRequest(relay, issued.token)).status, 401);
});

test("re-issuing a bearer token invalidates the previous one", async () => {
  const { relay } = createRelay();
  await register(relay);
  const socket = await connectDevice(relay);
  const first = await (await issueToken(relay)).json();
  const second = await (await issueToken(relay)).json();
  assert.notEqual(first.token, second.token);
  assert.equal((await mcpRequest(relay, first.token)).status, 401);
  await callDevice(relay, socket, second.token, DEVICE_ID, "new-token-works");
});

// ---------------------------------------------------------------------------
// 6. Cross-device isolation.
// ---------------------------------------------------------------------------

test("a bearer token from one device does not work on another device", async () => {
  const { env, relays } = createWorkerEnv();
  const origin = PUBLIC_ORIGIN;
  for (const [id, credential] of [[DEVICE_ID, DEVICE_CREDENTIAL], [OTHER_DEVICE_ID, OTHER_CREDENTIAL]]) {
    const registered = await Worker.fetch(new Request(origin + "/device/" + id + "/register", {
      method: "POST",
      headers: { authorization: "Bearer " + credential, "content-type": "application/json" },
      body: "{}"
    }), env);
    assert.equal(registered.status, 200);
  }
  const relayA = relays.get(DEVICE_ID).relay;
  const relayB = relays.get(OTHER_DEVICE_ID).relay;
  const issued = await (await issueToken(relayA, { deviceId: DEVICE_ID })).json();

  // The same token against device B's object fails.
  assert.equal((await mcpRequest(relayB, issued.token, { deviceId: OTHER_DEVICE_ID })).status, 401);
  // And through the public Worker it fails on B's URL.
  const wrong = await Worker.fetch(new Request(origin + "/mcp/" + OTHER_DEVICE_ID, {
    method: "POST",
    headers: { authorization: "Bearer " + issued.token, "content-type": "application/json" },
    body: "{}"
  }), env);
  assert.equal(wrong.status, 401);
});

// ---------------------------------------------------------------------------
// 7-8. Credential separation and secret logging.
// ---------------------------------------------------------------------------

test("the device credential is required to issue, read or revoke a bearer token", async () => {
  const { relay } = createRelay();
  await register(relay);
  for (const [path, method] of [["/bearer-token", "POST"], ["/bearer-token", "GET"], ["/bearer-token/revoke", "POST"]]) {
    for (const credential of ["", OTHER_CREDENTIAL]) {
      const response = await deviceRequest(relay, path, { method, credential, body: method === "POST" ? {} : undefined });
      assert.equal(response.status, 401, `${method} ${path} with credential length ${credential.length}`);
    }
  }
});

test("a bearer token cannot be used as a device credential", async () => {
  const { relay } = createRelay();
  await register(relay);
  const issued = await (await issueToken(relay)).json();
  const response = await deviceRequest(relay, "/status", { credential: issued.token });
  assert.equal(response.status, 401);
});

test("issuance, status and use never log the token value", async () => {
  const { relay } = createRelay();
  await register(relay);
  const logged = [];
  const originals = { log: console.log, warn: console.warn };
  console.log = (...args) => logged.push(args.join(" "));
  console.warn = (...args) => logged.push(args.join(" "));
  try {
    const issued = await (await issueToken(relay)).json();
    await new Promise((resolve) => setTimeout(resolve, 5));
    await deviceRequest(relay, "/bearer-token");
    await mcpRequest(relay, issued.token);
    for (const line of logged) {
      assert.equal(line.includes(issued.token), false, "token leaked into a log line");
      assert.equal(line.includes("Bearer"), false, "authorization header leaked into a log line");
    }
  } finally {
    console.log = originals.log;
    console.warn = originals.warn;
  }
});

// ---------------------------------------------------------------------------
// 9. Public Worker routing.
// ---------------------------------------------------------------------------

test("public Worker routes bearer endpoints to the device object", async () => {
  const { env, relays } = createWorkerEnv();
  const origin = PUBLIC_ORIGIN;
  const registered = await Worker.fetch(new Request(origin + "/device/" + DEVICE_ID + "/register", {
    method: "POST",
    headers: { authorization: "Bearer " + DEVICE_CREDENTIAL, "content-type": "application/json" },
    body: "{}"
  }), env);
  assert.equal(registered.status, 200);

  const issuedResponse = await Worker.fetch(new Request(origin + "/device/" + DEVICE_ID + "/bearer-token", {
    method: "POST",
    headers: { authorization: "Bearer " + DEVICE_CREDENTIAL, "content-type": "application/json" },
    body: "{}"
  }), env);
  assert.equal(issuedResponse.status, 201);
  const issued = await issuedResponse.json();

  const statusResponse = await Worker.fetch(new Request(origin + "/device/" + DEVICE_ID + "/bearer-token", {
    headers: { authorization: "Bearer " + DEVICE_CREDENTIAL }
  }), env);
  assert.equal(statusResponse.status, 200);
  assert.equal((await statusResponse.json()).has_token, true);

  // No Android socket is connected, so an accepted token returns 503.
  const accepted = await Worker.fetch(new Request(origin + "/mcp/" + DEVICE_ID, {
    method: "POST",
    headers: { authorization: "Bearer " + issued.token, "content-type": "application/json" },
    body: "{}"
  }), env);
  assert.equal(accepted.status, 503);
  assert.equal(relays.size, 1);
});
