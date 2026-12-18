const JSON_HEADERS = { "content-type": "application/json; charset=utf-8" };
const MAX_BODY_BYTES = 1024 * 1024;
const REQUEST_TIMEOUT_MS = 30000;

function json(body, status = 200) {
  return new Response(JSON.stringify(body), { status, headers: JSON_HEADERS });
}

function bearer(request) {
  const value = request.headers.get("authorization") || "";
  return value.startsWith("Bearer ") ? value.slice(7) : "";
}

async function sha256(value) {
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(value));
  return [...new Uint8Array(digest)].map((byte) => byte.toString(16).padStart(2, "0")).join("");
}

export class DeviceRelay {
  constructor(state, env) {
    this.state = state;
    this.env = env;
    this.socket = null;
    this.pending = new Map();
  }

  async fetch(request) {
    const url = new URL(request.url);

    if (url.pathname.endsWith("/connect")) {
      if ((request.headers.get("Upgrade") || "").toLowerCase() !== "websocket") {
        return json({ error: "WebSocket upgrade required" }, 426);
      }
      const token = bearer(request);
      const linkKey = request.headers.get("x-omnicontrol-link-key") || "";
      if (token.length < 32 || !/^[a-f0-9]{64}$/i.test(linkKey)) return json({ error: "Unauthorized" }, 401);

      const tokenHash = await sha256(token);
      const storedHash = await this.state.storage.get("tokenHash");
      if (storedHash && storedHash !== tokenHash) {
        return json({ error: "Device credential mismatch" }, 403);
      }
      if (!storedHash) await this.state.storage.put("tokenHash", tokenHash);

      // The Android app proves device ownership with its independent bearer token.
      // Accept its current link-key hash so a locally rotated URL immediately revokes
      // the previous URL without allowing unauthenticated clients to replace it.
      const linkKeyHash = await sha256(linkKey);
      await this.state.storage.put("linkKeyHash", linkKeyHash);

      const pair = new WebSocketPair();
      const client = pair[0];
      const server = pair[1];
      for (const existing of this.state.getWebSockets()) {
        try { existing.close(4001, "Replaced by a new device session"); } catch {}
      }
      this.state.acceptWebSocket(server);
      this.socket = server;
      return new Response(null, { status: 101, webSocket: client });
    }

    if (url.pathname.startsWith("/mcp/") && request.method === "POST") {
      const linkKey = url.pathname.split("/")[3] || "";
      if (!/^[a-f0-9]{64}$/i.test(linkKey)) return json({ error: "Unauthorized" }, 401);
      const linkKeyHash = await sha256(linkKey);
      const storedLinkKeyHash = await this.state.storage.get("linkKeyHash");
      if (!storedLinkKeyHash || storedLinkKeyHash !== linkKeyHash) return json({ error: "Unauthorized" }, 401);

      const activeSocket = this.state.getWebSockets().find((socket) => socket.readyState === WebSocket.OPEN);
      if (!activeSocket) return json({ error: "Android device is offline" }, 503);
      this.socket = activeSocket;

      const body = await request.text();
      if (new TextEncoder().encode(body).byteLength > MAX_BODY_BYTES) {
        return json({ error: "Request body too large" }, 413);
      }

      const requestId = crypto.randomUUID();
      return await new Promise((resolve) => {
        const timeout = setTimeout(() => {
          this.pending.delete(requestId);
          resolve(json({ error: "Android device request timed out" }, 504));
        }, REQUEST_TIMEOUT_MS);

        this.pending.set(requestId, { resolve, timeout });
        try {
          this.socket.send(JSON.stringify({ type: "request", id: requestId, body }));
        } catch {
          clearTimeout(timeout);
          this.pending.delete(requestId);
          resolve(json({ error: "Device relay connection failed" }, 503));
        }
      });
    }

    return json({ error: "Not found" }, 404);
  }

  webSocketMessage(_socket, message) {
    let packet;
    try {
      packet = JSON.parse(typeof message === "string" ? message : new TextDecoder().decode(message));
    } catch {
      return;
    }
    if (packet?.type !== "response" || typeof packet.id !== "string") return;
    const pending = this.pending.get(packet.id);
    if (!pending) return;
    clearTimeout(pending.timeout);
    this.pending.delete(packet.id);
    const status = Number.isInteger(packet.status) ? packet.status : 200;
    pending.resolve(new Response(packet.body || "", {
      status,
      headers: JSON_HEADERS
    }));
  }

  webSocketClose(socket, code, reason) {
    if (this.socket === socket) {
      this.socket = null;
      this.rejectPending(503, reason || ("Device WebSocket closed (" + code + ")"));
    }
  }

  webSocketError(socket) {
    if (this.socket === socket) {
      this.socket = null;
      this.rejectPending(503, "Device WebSocket error");
    }
  }

  rejectPending(status, message) {
    for (const [id, item] of this.pending.entries()) {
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
      return json({ status: "ok", service: "OmniControl Relay" });
    }

    const connectMatch = url.pathname.match(/^\/device\/(OC-[A-F0-9]{32})\/connect$/i);
    const mcpMatch = url.pathname.match(/^\/mcp\/(OC-[A-F0-9]{32})\/([A-F0-9]{64})$/i);
    const deviceId = connectMatch?.[1] || mcpMatch?.[1];
    if (!deviceId) return json({ error: "Invalid device route" }, 404);

    if (connectMatch && request.method !== "GET") return json({ error: "Method not allowed" }, 405);
    if (mcpMatch && request.method !== "POST") return json({ error: "Method not allowed" }, 405);

    const id = env.DEVICE_RELAY.idFromName(deviceId.toUpperCase());
    return env.DEVICE_RELAY.get(id).fetch(request);
  }
};
