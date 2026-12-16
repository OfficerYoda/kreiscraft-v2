---
title: How to configure the HTTP/WebSocket API
---

## 1. Enable the module

In `config.yml`:

```yaml
modules:
  api:
    enabled: true
```

The server must be (re)started for `enabled` to take effect. The module cannot be hot-enabled via `/kreiscraft reload`.

---

## 2. Configure the server

Set the bind address, port, resource pack URL, allowed browser origins, and an admin key if whitelist administration is needed:

```yaml
modules:
  api:
    host: "127.0.0.1"
    port: 8080
    resource-pack-url: "https://api.kreiscraft.de/resource-pack.zip"
    cors-origins:
      - "https://kreiscraft.de"
    admin-api-key: ""
```

See [Configuration](/reference/configuration/#api) for every key, default, and duration syntax.

The `/records/*` endpoints are enabled by default. To turn them off, set `modules.api.stats.enabled: false`; `stats.db` is then never opened and every `/records/*` endpoint answers `503`. The other `modules.api.stats` keys (`refresh-seconds`, `batch-size`, `sweep-hours`, `exclude`, `passive-animals`) are described in [API statistics](/reference/configuration/#api-statistics). With statistics enabled, the endpoints also answer `503` until the first sweep after startup has finished.

---

## 3. Check the routes

Use [HTTP and WebSocket API Reference](/reference/http-api/) for routes, payloads, status codes, and the WebSocket protocol.

---

## 4. Starting and stopping

**Start:** the API server starts automatically when the module enables (`ApiServer.start()` is called from `ApiModule.enable()`). Look for Javalin's startup log line — it prints the bound address and port.

**Stop:** `ApiModule.disable()` calls `ApiServer.stop()`, which shuts down the WebSocket heartbeat, closes all WebSocket sessions, stops Javalin, and stops the metrics collector. This runs on normal server shutdown.

**No manual start/stop command exists.**

---

## 5. Hot-reload behaviour

`/kreiscraft reload` calls `ApiModule.onConfigReload`. The outcome depends on which fields changed:

| Changed fields | Behaviour |
|----------------|-----------|
| `host`, `port`, `cors-origins`, `session-cookie`, `heartbeat-interval`, `async-timeout` | Javalin is stopped and restarted with the new values. Open WebSocket connections are dropped; browser-player links are retained. |
| `resource-pack-url` | Applied to the next player join; the running server is not restarted. |
| Any other field, including every `stats` key | Config object is updated in memory but the running server is **not** restarted. Changes take effect only on the next full server start. |

Only metrics and verification tuning (`metrics-refresh-interval`, `verification-timeout`) remains
baked into longer-lived services. All API settings except `admin-api-key`, `stats.exclude` and `stats.passive-animals` are editable under
`/settings admin` → **HTTP API**; these two timers, the `stats` settings and module enablement show restart-required lore.
Closing the editor applies hot-reloadable edits automatically, restarting only Javalin when needed.

---

## 6. Player account linking (browser ↔ in-game)

The linking flow ties a browser session to an online Minecraft player so the website can identify who is logged in.

1. The browser sends `POST /link-player` with the player's name.
2. The server creates a pending verification entry in `VerificationService` and opens a 3×9 chest GUI for the target player in-game (`LinkGuiPrompt`). The GUI shows a green-wool Accept button and a red-wool Decline button.
3. The player clicks **Accept** — the browser session is linked to the player's account; or clicks **Decline** — the request is cancelled.
4. The browser polls `GET /linked-player` to discover the result.
5. Pending requests expire after `verification-timeout` (default 2 minutes).

The player must be online for a link request to be initiated. There is no command the player types — the GUI appears automatically.

---

## 7. Security notes

The API has no built-in TLS and only admin endpoints use `admin-api-key`. Do not expose it publicly without a TLS reverse proxy, and review the [API security constraints](/reference/http-api/#security) before deployment.
