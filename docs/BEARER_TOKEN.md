# OmniControl Bearer Token authentication

This page explains the optional bearer-token method. It is an **addition**. The
MCP URL, Copy MCP, OAuth approval, device identity, device credential and every
existing connection keep working unchanged. Old users do not need to do
anything.

## Two methods, side by side

| Method | How the client authenticates | Who creates it |
| --- | --- | --- |
| Legacy (OAuth 2.1) | Owner approves each client in the app. The client receives a short-lived OAuth access token. | Automatic |
| Bearer token | Client sends `Authorization: Bearer <token>`. | Owner taps **Copy Bearer Token** |

The relay checks the OAuth access token first. If none matches, it checks the
device bearer token. A request that uses the old method behaves exactly as
before. A request that uses the bearer token is verified against the device's
stored hash, its device ID, its audience and the `mcp` scope.

## Setup for Claude (or any MCP client that sends headers)

1. Open OmniControl and go to **Connection**.
2. Copy the **MCP server URL**. It looks like:

   ```
   https://omnicontrol-relay-staging.yasrkazy5.workers.dev/mcp/OC-XXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXX
   ```

3. Tap **Copy Bearer Token**. OmniControl creates a token, copies **only the
   token value** to the clipboard, and shows `Bearer Token copied`. The full
   token is never shown on the screen and is never written to a log.
4. In the MCP client, add an HTTP MCP server:

   - **URL:** the MCP server URL from step 2.
   - **Authorization header:**

     ```
     Authorization: Bearer YOUR_TOKEN
     ```

   Paste the clipboard value after `Bearer `. Do not add quotes or spaces.

5. Send a request. The relay forwards it to the phone. The Android approval
   system and the sensitive-action gate are unchanged: a bearer token cannot
   skip them.

### Client notes

- **Claude Desktop / Claude web connectors:** add the server as an HTTP MCP
  server and set the custom `Authorization: Bearer …` header if the client
  offers a headers field. Some hosted Claude connectors only support OAuth; for
  those, keep the legacy method (the MCP URL plus in-app approval).
- **Clients without a headers field:** use the legacy OAuth method. The bearer
  token is optional, not a replacement.
- **Local clients:** point them at the same HTTPS relay URL. They can also use
  the legacy method.

## Managing the token

The **Bearer token** card on the Connection screen shows the token status, the
last four characters, and the expiry.

- **Copy Bearer Token** — copies the current token. If no valid token exists,
  it issues one first (Secure Random, 256 bits).
- **New token** — issues a new token and invalidates the old one at once.
- **Revoke token** — deletes the token on the relay and on the phone.

The token is stored encrypted on the phone with an Android Keystore key. The
relay stores only its SHA-256 hash and a four-character preview. A token is
bound to one device ID, one audience (`/mcp/<device ID>`) and the `mcp` scope.
A token from another device is rejected.

## Security properties

- 256 bits from Secure Random, base64url encoded.
- Constant-time comparison on the relay.
- Only the hash is stored on the server.
- The `Authorization` header is never logged, and errors never include the
  token.
- HTTPS only.
- The token cannot be used as the device credential.
- The token cannot bypass approvals or sensitive-action checks.
- Re-issuing replaces the previous token; revoking removes it immediately.
