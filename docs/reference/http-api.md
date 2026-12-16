---
title: HTTP and WebSocket API Reference
---

Complete reference for the embedded Javalin HTTP/WebSocket server provided by
the `api` module.

The REST contract and WebSocket message payload schemas are also available as
[OpenAPI YAML](/reference/openapi.yaml).

---

## Overview

The `api` module starts an embedded [Javalin 6](https://javalin.io/) HTTP server
that serves as a bridge between the Kreiscraft web frontend and the Paper
server. It exposes:

- JSON REST endpoints for server status, player data, session management,
  browser↔player linking, whitelist administration, whitelist requests, and
  all-time player statistics (`/records/*`).
- The bundled resource pack at `GET /resource-pack.zip`.
- A bidirectional WebSocket endpoint (`/chat`) for in-game and browser chat.
- A read-only WebSocket endpoint (`/events`) that publishes Chibi scene state
  and normalized presentation events.

The server starts inside `ApiModule.enable()` and binds to the address and port
configured in `modules.api`. There is no reverse proxy layer in the default
setup — the Javalin instance listens directly on the configured TCP port.

**Technology:** Javalin 6, embedded Jetty, Jackson for JSON serialisation
(`ObjectMapper` configured with `FAIL_ON_UNKNOWN_PROPERTIES = false`).

**Base URL pattern:** `http://<host>:<port>` — e.g. `http://0.0.0.0:8080`.

---

## Configuration

See [Configuration](/reference/configuration/#api) for all `modules.api` keys,
defaults, and reload behaviour.

---

## Authentication and Account Linking

### Browser session identity

The API uses an HTTP cookie to identify a browser session. The cookie name is
configured via `session-cookie.name` (default: `website_user_uuid`). Its value
is a random UUID assigned by `GET /initialize`.

All endpoints that act on behalf of a specific user (link, unlink, poll) read
this cookie and parse it as a UUID. If the cookie is absent or malformed, the
endpoint returns `401 {"error": "missing_session"}`.

### Player linking flow

Linking ties a browser session UUID to an in-game player UUID so the frontend
can display player-specific data.

1. The browser calls `GET /initialize` to obtain or reuse a session UUID (stored
   in the cookie).
2. The browser calls `POST /link-player` with a JSON body containing the target
   player's username.
3. The server dispatches to the Bukkit main thread, looks up the player by exact
   name, and — if the player is online — opens a 3×9 chest GUI for them via
   `LinkGuiPrompt`.
   - The GUI title and item labels come from the MessageService
     (`api.link-prompt-title`, etc.).
   - Slot 4 (row 0, centre): paper item showing the browser session identifier
     (`browser <first-8-chars-of-uuid>`).
   - Row 1, column 2 (slot 11): green wool — **Accept**.
   - Row 1, column 6 (slot 15): red wool — **Decline**.
4. The browser polls `GET /linked-player` until the status changes from
   `pending`.
5. If the player clicks **Accept**, `VerificationService.confirmVerification()`
   maps the browser UUID → player UUID. Status becomes `accepted`.
6. If the player clicks **Decline**, or the verification times out (configurable
   `verification-timeout`, default `2m`), the status becomes `declined`. Expired
   requests are scrubbed by a background task running every `timeout / 4`.
7. To remove an accepted link the browser calls `POST /unlink-player`.

### Admin endpoints

`GET /whitelist` and `POST /whitelist` require the header:

```
X-Kreiscraft-Api-Key: <value matching modules.api.admin-api-key>
```

If `admin-api-key` is blank, both endpoints return
`503 {"error": "admin_api_disabled"}`.

The per-name request endpoints (`GET` and `POST /whitelist/{playerName}`) are
public and require no headers.

---

## HTTP Endpoints

### `GET /ping`

**Description:** Responds immediately on the HTTP handler thread, without
dispatching work to Minecraft's tick thread. The browser times the request's
round trip; this is browser-to-API latency, **not Minecraft gameplay ping**.

**Auth required:** No. The configured `cors-origins` allowlist still applies.

**Response:** `200 OK`, plain-text body `pong`, with
`Cache-Control: no-store`. Reverse proxies must not cache this route. The
frontend also disables caching, times out after five seconds, and displays `N/A`
on failure.

The plugin implements this route directly on the HTTP handler thread.

---

### `GET /status`

**Description:** Returns a current snapshot of server metrics. Updated on the
main thread at the configured `metrics-refresh-interval`.

**Auth required:** No.

**Response:**

- `200 OK` — JSON object:

```json
{
  "status": "Online",
  "tps": 20.0,
  "onlinePlayerCount": 5,
  "memoryUsedMB": 1024,
  "memoryMaxMB": 4096,
  "cpuUsage": 12.5
}
```

| Field               | Type   | Description                                                                                                      |
| ------------------- | ------ | ---------------------------------------------------------------------------------------------------------------- |
| `status`            | String | Always `"Online"` (placeholder value from `ServerMetricsCollector`).                                             |
| `tps`               | double | 1-minute TPS average from `Server.getTPS()[0]`.                                                                  |
| `onlinePlayerCount` | int    | Number of currently online players.                                                                              |
| `memoryUsedMB`      | long   | Heap memory used (MiB).                                                                                          |
| `memoryMaxMB`       | long   | Heap memory max (MiB).                                                                                           |
| `cpuUsage`          | double | Process CPU usage 0–100. Returns `-1.0` on JVMs where `com.sun.management.OperatingSystemMXBean` is unavailable. |

---

### `GET /players`

**Description:** Returns the current list of online players with per-player
statistics. Updated on the same refresh cycle as `/status`.

**Auth required:** No.

**Response:**

- `200 OK` — JSON array of player objects:

```json
[
  {
    "name": "PlayerName",
    "uuid": "xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx",
    "health": 17,
    "maxHealth": 20,
    "absorption": 4.0,
    "effects": ["poison"],
    "deaths": 3,
    "playerKills": 1,
    "playtimeSeconds": 86400
  }
]
```

| Field             | Type   | Description                                                    |
| ----------------- | ------ | -------------------------------------------------------------- |
| `name`            | String | Player's display name.                                         |
| `uuid`            | String | Player UUID as a dashed string.                                |
| `health`          | int    | Current health, rounded to nearest integer.                    |
| `maxHealth`       | int    | Maximum health, normally `20`.                                 |
| `absorption`      | double | Current absorption health, `0` when the player has none.       |
| `effects`         | Array  | Zero or more of `freezing`, `wither`, `poison`, and `burning`. |
| `deaths`          | int    | Lifetime death count (`Statistic.DEATHS`).                     |
| `playerKills`     | int    | Lifetime player kill count (`Statistic.PLAYER_KILLS`).         |
| `playtimeSeconds` | long   | Total playtime in seconds (`Statistic.PLAY_ONE_MINUTE / 20`).  |

`health`, `maxHealth`, `absorption`, and `effects` mirror the same fields of the
[shared player state](#shared-player-state) sent over `/events`, so the Players
panel and the scene describe a player identically.

---

### `GET /records/overview`

**Description:** Returns the server-wide totals and the leaderboards of the
twelve headline statistics. Served from the same in-memory snapshot as
`GET /records/players` and `GET /records/players/{player}`, so a player's rank on a
leaderboard is always the rank on their profile. The handler never calls the
Bukkit API: `onlinePlayerCount` is read from the server metrics collector, which
the main thread refreshes (`metrics-refresh-interval`). Hidden players (see
[`/stats hide`](/reference/commands-and-permissions/)), banned players and players in
`modules.api.stats.exclude` are left out of every number; `onlinePlayerCount`
is the live server count and does not apply this rule. Ranks close up: the
remaining players are ranked as if the others did not exist. The schema
is `StatsOverview` in the [OpenAPI document](/reference/openapi.yaml).

**Auth required:** No. The configured `cors-origins` allowlist applies.

**Response:**

- `200 OK` — with `Cache-Control: public, max-age=30`:

```json
{
  "playerCount": 42,
  "onlinePlayerCount": 3,
  "totals": {
    "playtimeSeconds": 3628800,
    "deaths": 310,
    "blocksMined": 912345,
    "blocksPlaced": 654321,
    "distanceBlocks": 1234567.5,
    "damageDealt": 45678.5,
    "damageTaken": 40123,
    "mobKills": 8765
  },
  "leaderboards": {
    "playtimeSeconds": [
      { "rank": 1, "playerId": "xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx", "playerName": "PlayerName", "value": 86400 }
    ],
    "deaths": [],
    "...": []
  }
}
```

| Field               | Type    | Description                                                                                                                 |
| ------------------- | ------- | --------------------------------------------------------------------------------------------------------------------------- |
| `playerCount`       | integer | Number of ranked players (the length of `GET /records/players`).                                                              |
| `onlinePlayerCount` | integer | Players online now.                                                                                                         |
| `totals`            | object  | Sums over ranked players of `playtimeSeconds`, `deaths`, `blocksMined`, `blocksPlaced`, `distanceBlocks`, `damageDealt`, `damageTaken` and `mobKills`, in the units of `StatValues`. |
| `leaderboards`      | object  | One array per headline statistic: `playtimeSeconds`, `deaths`, `blocksMined`, `mobKills`, `distanceBlocks`, `totemsUsed`, `damageDealt`, `mealsEaten`, `playerKills`, `blocksPlaced`, `treesChopped`, `sneakSeconds`. |

Each leaderboard holds at most the first ten players, best first. Players with
equal values share a rank (1, 2, 2, 4) and are listed alphabetically by name
(case-insensitive). Zero values are ranked too, so a board with fewer than ten
non-zero values is padded with zero-value players, up to the number of ranked
players. Each entry is `{ "rank", "playerId", "playerName", "value" }`.

- `503 Service Unavailable` — `{"error":"stats_unavailable"}`, as for
  [`GET /records/players`](#get-recordsplayers).

---

### `GET /records/players`

**Description:** Returns one summary per player who has ever joined, online or
not, ordered by name (case-insensitive). Served from an in-memory snapshot that
is rebuilt from the SQLite stats database (`stats.db`) after a player joins
or quits and after every refresh batch (online players every
`modules.api.stats.refresh-seconds`, every known player in a sweep at startup
and every `sweep-hours`); the handler never calls the Bukkit API. The first
snapshot is published when the startup sweep has finished, so every `/records/*`
endpoint answers `503` until then, including for players who have not joined
since the plugin was installed. Hidden players, banned players and players in
`modules.api.stats.exclude` are left out. A ban or unban is picked up within
`modules.api.stats.refresh-seconds`; `/stats hide` and `/stats unhide` apply to the
snapshot with its next rebuild. Writes are coalesced: the snapshot is rebuilt once,
about 2 seconds after the first write of a burst, so the snapshot-backed endpoints
(`/records/players`, `/records/offline`, `/records/players/{player}`, `/records/overview`) can lag a write by
about 2 seconds, within their `Cache-Control` window. `/records/feed` reads the
database directly and is not delayed. The schema is `PlayerSummary` in the
[OpenAPI document](/reference/openapi.yaml).

**Auth required:** No. The configured `cors-origins` allowlist applies.

**Response:**

- `200 OK` — JSON array, with `Cache-Control: public, max-age=30`:

```json
[
  {
    "uuid": "xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx",
    "name": "PlayerName",
    "online": false,
    "lastSeenAt": "2026-12-14T10:00:00Z",
    "playtimeSeconds": 86400,
    "deaths": 3
  }
]
```

| Field             | Type    | Description                                                                                                  |
| ----------------- | ------- | ------------------------------------------------------------------------------------------------------------ |
| `uuid`            | String  | Player UUID as a dashed string.                                                                              |
| `name`            | String  | Latest known name.                                                                                           |
| `online`          | boolean | `true` between join and quit.                                                                                |
| `lastSeenAt`      | String  | ISO-8601 UTC timestamp of the end of the last session; `null` while the player is online.                    |
| `playtimeSeconds` | long    | Playtime in seconds (`Statistic.PLAY_ONE_MINUTE / 20`), read on every refresh.                       |
| `deaths`          | int     | Lifetime death count (`Statistic.DEATHS`), read on every refresh.                                    |

- `503 Service Unavailable` — `{"error":"stats_unavailable"}` until the first
  sweep after startup has finished (see `batch-size`), when `modules.api.stats.enabled` is `false`, or when the
  database was written by a newer plugin version or failed to migrate. The rest
  of the API keeps working.

Statistics are stored in `plugins/Kreiscraft/stats.db` (in WAL mode, so `stats.db-wal` and
`stats.db-shm` appear next to it while the plugin runs). See
[API statistics](/reference/configuration/#api-statistics) for the settings and
the migration and backup behaviour.

---

### `GET /records/offline`

**Description:** Returns the players of [`GET /records/players`](#get-recordsplayers)
that are not online, in the same shape and order (every player who has ever
joined, minus the online ones), for the offline section of the Players page. It
is served from the same in-memory snapshot, so it shares the readiness, the
eligibility rules (hidden players, banned players and players in
`modules.api.stats.exclude` are left out) and the lag of `GET /records/players`.
Every entry has `online: false` and a non-null `lastSeenAt`. The schema is
`PlayerSummary` in the [OpenAPI document](/reference/openapi.yaml).

**Auth required:** No. The configured `cors-origins` allowlist applies.

**Response:**

- `200 OK` — JSON array of `PlayerSummary` objects (see
  [`GET /records/players`](#get-recordsplayers)), with
  `Cache-Control: public, max-age=30`. The array is empty when everyone is online.
- `503 Service Unavailable` — `{"error":"stats_unavailable"}`, under the same
  conditions as `GET /records/players`.

---

### `GET /records/players/{player}`

**Description:** Returns one player's full statistics document: every stat, its
rank among all ranked players, distance by mode and favourites. Served from the
same in-memory snapshot as `GET /records/players`, so ranks always agree with the
player list; the handler never calls the Bukkit API. The schema is `PlayerStats`
in the [OpenAPI document](/reference/openapi.yaml).

**Auth required:** No. The configured `cors-origins` allowlist applies.

**Path parameter:**

| Parameter | Description                                                                                                           |
| --------- | --------------------------------------------------------------------------------------------------------------------- |
| `player`  | A player UUID (dashed) or an exact Minecraft username (1–16 letters, digits or `_`), case-insensitive. A UUID can never be a valid username. |

**Response:**

- `200 OK` — JSON object, with `Cache-Control: public, max-age=30`:

```json
{
  "uuid": "xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx",
  "name": "PlayerName",
  "online": false,
  "lastSeenAt": "2026-12-14T10:00:00Z",
  "playtimeSeconds": 86400,
  "deaths": 3,
  "firstJoinedAt": "2026-01-02T18:30:00Z",
  "stats": { "playtimeSeconds": 86400, "deaths": 3, "blocksMined": 5120, "...": 0 },
  "ranks": { "playtimeSeconds": 2, "deaths": 7, "blocksMined": 1, "...": 1 },
  "playerCount": 24,
  "distanceByMode": { "walk": 12034.5, "sprint": 801.25, "...": 0 },
  "favorites": {
    "mined": [{ "id": "minecraft:deepslate", "name": "Deepslate", "count": 2210 }],
    "placed": [],
    "killed": [],
    "bred": []
  }
}
```

`stats` and `ranks` contain all 31 keys of the `StatValues` and `StatRanks`
schemas, `distanceByMode` all 17 modes.

| Field            | Description                                                                                                                                                  |
| ---------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| `uuid` … `deaths` | The same summary fields as [`GET /records/players`](#get-recordsplayers).                                                                                       |
| `firstJoinedAt`  | ISO-8601 UTC timestamp of the first join.                                                                                                                    |
| `stats`          | Every statistic in API units: seconds (ticks / 20), blocks (cm / 100) and health points (stored damage / 10; 2 points = 1 heart).                            |
| `ranks`          | 1-based rank per stat key, higher value first. Ties share a rank (1, 2, 2, 4) and are listed alphabetically by name. Zero values are ranked too.            |
| `playerCount`    | Number of ranked players (denominator for "rank 3 of 24").                                                                                                   |
| `distanceByMode` | Blocks per way of moving: `walk`, `sprint`, `crouch`, `swim`, `walkOnWater`, `walkUnderWater`, `climb`, `fall`, `fly`, `elytra`, `boat`, `minecart`, `horse`, `pig`, `strider`, `happyGhast`, `nautilus`. `stats.distanceBlocks` is their sum. |
| `favorites`      | Top five (most first) per list: `mined` (blocks mined), `placed` (blocks placed), `killed` (hostile mobs killed) and `bred` (animals bred per species). `id` is a Minecraft id, `name` its title-cased key. `bred` is counted by the plugin from the moment stats were installed, so it starts at zero. |

How each stat is derived (for example `mobKills` counts only hostile types, not
vanilla `mob_kills`, and `blocksPlaced` sums item use over block items) is
described in the descriptions of the `StatValues` schema. The hostile list is read
from the criteria of the `adventure/kill_a_mob` advancement at runtime, with the
42 "Monster Hunter" monsters of 26.x as fallback; the animals counted as
`animalKills` come from `modules.api.stats.passive-animals`.

- `400 Bad Request` — `{"error":"invalid_name"}` when `player` is neither a UUID
  nor a valid username.
- `404 Not Found` — `{"error":"unknown_player"}` when the server has never seen
  the player, or the player is hidden, banned or in `modules.api.stats.exclude`.
- `503 Service Unavailable` — `{"error":"stats_unavailable"}`, as for
  `GET /records/players`.

---

### `GET /records/feed`

**Description:** Pages through the stored activity feed, newest first (by
`(at, seq)`): player deaths, PvP kills and advancements. Join/leave, mob and boss
kills, totems, raids and milestones are not recorded. Events are written by
Bukkit listeners at `MONITOR` priority (cancelled events are ignored) and
inserted into `stats.db` off the main thread; they are append-only and never
trimmed. The handler reads SQLite with a keyset query, never `OFFSET`, and
never calls the Bukkit API. Events of hidden players, banned players and
players in `modules.api.stats.exclude` are never returned, as subject or as
victim and including rows stored before the player was hidden or banned (they
return when the player is unhidden or unbanned). Such players also produce no
new events while they are ineligible. The schema
is `ActivityEventPage` in the [OpenAPI document](/reference/openapi.yaml).

**Auth required:** No. The configured `cors-origins` allowlist applies.

**Query parameters:**

| Parameter  | Default | Description                                                                                          |
| ---------- | ------- | ---------------------------------------------------------------------------------------------------- |
| `limit`    | `30`    | Events per page, `1` to `100`.                                                                       |
| `before`   | none    | Opaque cursor: the `nextCursor` of the previous page.                                                |
| `playerId` | none    | Dashed UUID. Matches events where the player is the subject **or** the victim of a `pvp_kill`.       |
| `type`     | none    | One of `death`, `pvp_kill`, `advancement`.                                                           |

**Response:**

- `200 OK` — with `Cache-Control: public, max-age=5`:

```json
{
  "events": [
    {
      "id": "1042",
      "type": "pvp_kill",
      "playerId": "xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx",
      "playerName": "Bob",
      "at": "2026-12-14T10:00:00Z",
      "text": "slew Alice with Diamond Sword",
      "victim": { "playerId": "yyyyyyyy-yyyy-yyyy-yyyy-yyyyyyyyyyyy", "playerName": "Alice" },
      "weapon": "Diamond Sword"
    }
  ],
  "nextCursor": "MTc2NTcwNDAwMDAwMDoxMDQy"
}
```

| Field         | Type   | Present on    | Description                                                                                                |
| ------------- | ------ | ------------- | ---------------------------------------------------------------------------------------------------------- |
| `id`          | String | all           | The database sequence number as a string.                                                                  |
| `type`        | String | all           | `death`, `pvp_kill` or `advancement`.                                                                      |
| `playerId`    | String | all           | Subject: the player who died, the killer, or the player who earned the advancement.                        |
| `playerName`  | String | all           | Subject's latest known name.                                                                               |
| `at`          | String | all           | ISO-8601 UTC time the event fired on the server.                                                           |
| `text`        | String | all           | Plain-text sentence without the subject's name, e.g. `was blown up by Creeper`.                            |
| `cause`       | String | `death`       | Damage type key, e.g. `fall`, `lava`.                                                                      |
| `killerName`  | String | `death`       | Name of the killing entity, when there was one.                                                            |
| `victim`      | Object | `pvp_kill`    | `{ playerId, playerName }` of the killed player.                                                           |
| `weapon`      | String | `pvp_kill`    | Item display name of the killer's main hand, or `their bare hands`.                                        |
| `advancement` | Object | `advancement` | `{ key, title, frame }`; `frame` is `task`, `goal` or `challenge`.                                         |

Recording rules:

- `death` — `text` is the death message with the player's name removed. Every
  death is recorded.
- `pvp_kill` — recorded in addition to the `death` when the victim has a player
  killer (`getKiller`). The subject is the killer; `text` is
  `slew <victim> with <weapon>`. Filtering by the victim's `playerId` finds it.
- `advancement` — only advancements that announce themselves in chat (root
  advancements and recipe unlocks produce no event). `text` is
  `has made the advancement <title>`, `has reached the goal <title>` or
  `has completed the challenge <title>`.

`nextCursor` is an opaque string (base64url of the last row's `at:seq`); pass it
as `before` to get the next page. It is `null` when nothing older matches. Pages
never repeat or skip events while new ones are being written, because each page
continues strictly after the cursor's `(at, seq)`.

- `400 Bad Request` — `{"error":"invalid_query"}` for a `limit` outside `1`–`100`
  or not an integer, a `before` that is not a cursor this server issued, a
  `playerId` that is not a UUID, or an unknown `type`.
- `503 Service Unavailable` — `{"error":"stats_unavailable"}` until the first
  sweep after startup has finished and during the fresh sweep of a
  `/stats reset` (the same readiness as the other `/records/*` endpoints), when
  `modules.api.stats.enabled` is `false`, or when the database was written by a
  newer plugin version or failed to migrate.

---

### `GET /initialize`

**Description:** Initialises or resumes a browser session. Checks for an
existing valid UUID cookie; if absent or malformed, generates a new UUID and
sets the cookie.

**Auth required:** No.

**Cookie set:**

| Attribute | Value                                                             |
| --------- | ----------------------------------------------------------------- |
| Name      | `modules.api.session-cookie.name` (default `website_user_uuid`)   |
| Value     | Random UUID v4 string                                             |
| Path      | `/`                                                               |
| HttpOnly  | `true`                                                            |
| Secure    | `false` (set to `true` if serving over HTTPS)                     |
| SameSite  | `Strict`                                                          |
| Max-Age   | `modules.api.session-cookie.max-age` in seconds (default 30 days) |

**Response:**

- `200 OK`:

```json
{ "status": "new", "userId": "xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx" }
```

or

```json
{ "status": "existing", "userId": "xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx" }
```

`status` is `"new"` when a new cookie was issued, `"existing"` when the request
already carried a valid UUID cookie.

---

### `POST /link-player`

**Description:** Initiates a browser→player link request. Looks up the named
player on the Bukkit main thread and opens the in-game confirmation GUI.

**Auth required:** Session cookie (browser UUID).

**Request body:** `application/json`

```json
{ "username": "ExactPlayerName" }
```

**Response:**

| Status                      | Body                              | Condition                                                           |
| --------------------------- | --------------------------------- | ------------------------------------------------------------------- |
| `202 Accepted`              | `{"status": "verification_sent"}` | GUI opened on the target player.                                    |
| `401 Unauthorized`          | `{"error": "missing_session"}`    | Cookie absent or not a valid UUID.                                  |
| `400 Bad Request`           | `{"error": "invalid_body"}`       | Body is not valid JSON or `LinkRequest` cannot be parsed.           |
| `400 Bad Request`           | `{"error": "missing_username"}`   | `username` field is null or blank.                                  |
| `409 Conflict`              | `{"status": "already_pending"}`   | A verification request for this browser session is already pending. |
| `422 Unprocessable Entity`  | `{"error": "player_offline"}`     | No online player found with that exact name.                        |
| `500 Internal Server Error` | `{"error": "unexpected_result"}`  | Unexpected enum value from `VerificationService`.                   |

---

### `GET /linked-player`

**Description:** Polls the current link status for the browser session
identified by the session cookie.

**Auth required:** Session cookie (browser UUID).

**Response:**

- `200 OK` — always returns `200`. Body varies by status:

```json
{ "status": "not_linked" }
```

```json
{ "status": "pending" }
```

```json
{ "status": "declined" }
```

```json
{
  "status": "accepted",
  "playerData": {
    "name": "PlayerName",
    "uuid": "xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx",
    "health": 20,
    "maxHealth": 20,
    "absorption": 0.0,
    "effects": [],
    "deaths": 3,
    "playerKills": 1,
    "playtimeSeconds": 86400
  }
}
```

When `status` is `"accepted"` but the linked player is currently offline,
`playerData` is omitted (`null` is excluded by `@JsonInclude(NON_NULL)`).

- `401 Unauthorized` — `{"error": "missing_session"}` — Cookie absent or
  invalid.

---

### `POST /unlink-player`

**Description:** Removes an accepted browser→player link. Notifies the player
in-game if they are online.

**Auth required:** Session cookie (browser UUID).

**Request body:** None.

**Response:**

| Status             | Body                           | Condition                         |
| ------------------ | ------------------------------ | --------------------------------- |
| `200 OK`           | `{"status": "unlinked"}`       | Link removed.                     |
| `400 Bad Request`  | `{"error": "not_linked"}`      | The session had no accepted link. |
| `401 Unauthorized` | `{"error": "missing_session"}` | Cookie absent or invalid.         |

After unlinking, the module sends the message key `api.unlinked` to the player
on the main thread (fire-and-forget; no response is delayed).

---

### `GET /whitelist`

**Description:** Returns the server whitelist as a sorted list of player names.

**Auth required:** `X-Kreiscraft-Api-Key` header matching
`modules.api.admin-api-key`. Disabled when `admin-api-key` is blank.

**Response:**

| Status                    | Body                              | Condition                                |
| ------------------------- | --------------------------------- | ---------------------------------------- |
| `200 OK`                  | `["Alice", "Bob", ...]`           | Success — sorted, null entries filtered. |
| `401 Unauthorized`        | _(empty body)_                    | Missing or wrong API key.                |
| `503 Service Unavailable` | `{"error": "admin_api_disabled"}` | `admin-api-key` is blank.                |

---

### `POST /whitelist`

**Description:** Adds a Java player to the server whitelist.

**Auth required:** `X-Kreiscraft-Api-Key` header.

**Request body:** `application/json`

```json
{ "playerName": "ExactPlayerName" }
```

`playerName` must match `^[a-zA-Z0-9_]{1,16}$` (standard Minecraft Java username
rules).

**Response:**

| Status                    | Body                              | Condition                                        |
| ------------------------- | --------------------------------- | ------------------------------------------------ |
| `202 Accepted`            | `{"status": "whitelisted"}`       | Player added to whitelist.                       |
| `400 Bad Request`         | `{"error": "invalid_body"}`       | Body not valid JSON.                             |
| `400 Bad Request`         | `{"error": "invalid_name"}`       | `playerName` is null, blank, or fails the regex. |
| `401 Unauthorized`        | _(empty body)_                    | Missing or wrong API key.                        |
| `503 Service Unavailable` | `{"error": "admin_api_disabled"}` | `admin-api-key` is blank.                        |

The whitelist mutation is dispatched to the Bukkit main thread via
`Scheduler.runOnMain`.

---

### `GET /whitelist/{playerName}`

**Description:** Returns the whitelist request state for one Java player name.
Unknown names report `not_requested` rather than an error.

**Auth required:** No.

**Path parameter:** `playerName` must match `^[a-zA-Z0-9_]{1,16}$`. Lookup is
case-insensitive and the response echoes the name as it was first requested.

**Response:**

| Status            | Body                        | Condition                             |
| ----------------- | --------------------------- | ------------------------------------- |
| `200 OK`          | `WhitelistRequestStatus`    | Any state, including `not_requested`. |
| `400 Bad Request` | `{"error": "invalid_name"}` | `playerName` fails the regex.         |

```json
{
  "playerName": "Notch",
  "status": "pending",
  "requestedAt": "2026-10-30T12:00:00Z"
}
```

---

### `POST /whitelist/{playerName}`

**Description:** Records a whitelist request for one Java player name. Approval
and decline happen in-game; the website only submits and polls.

**Auth required:** No.

**Request body:** None.

**Response:**

| Status            | Body                                 | Condition                                                      |
| ----------------- | ------------------------------------ | -------------------------------------------------------------- |
| `202 Accepted`    | `WhitelistRequestStatus` (`pending`) | Request newly recorded.                                        |
| `200 OK`          | `WhitelistRequestStatus`             | A request already existed; the body reports its current state. |
| `400 Bad Request` | `{"error": "invalid_name"}`          | `playerName` fails the regex.                                  |

Re-requesting a `declined` name with `?reopen=true` reopens it as `pending` with
a fresh `requestedAt` and no `resolvedAt`. Without that explicit flag it remains
declined. Re-requesting a `pending` or `whitelisted` name keeps its
`requestedAt`.

`WhitelistRequestStatus` fields:

| Field         | Type               | Meaning                                                                        |
| ------------- | ------------------ | ------------------------------------------------------------------------------ |
| `playerName`  | String             | Name as first requested.                                                       |
| `status`      | String (enum)      | `not_requested`, `pending`, `whitelisted`, or `declined`.                      |
| `requestedAt` | RFC 3339 timestamp | When the request was made. Absent for `not_requested`.                         |
| `resolvedAt`  | RFC 3339 timestamp | When an in-game admin approved or declined. Only for `whitelisted`/`declined`. |

`whitelisted` is derived from the server's actual whitelist, so names added by
hand in-game report it too. Request records also persist in-game decisions and their `resolvedAt`.

**Current plugin scope:** Submissions persist across restarts in the plugin's
`whitelist-requests/` directory and include a `submissionId` (renewed when reopened).
Players with `kreiscraft.api.whitelist-review` receive clickable approve/deny chat
notifications and a pending count on joining. `/whitelist-requests` opens a paginated
player-head menu: left-click approves, right-click denies. The approved and denied
submenus allow changing previous decisions. Stale chat actions and menu snapshots
cannot overwrite a newer decision. Review storage I/O runs asynchronously; a failed
save restores the previous live whitelist membership and reports an error. The existing admin
`POST /whitelist` can still add players, and public status reflects the actual
whitelist. New or reopened submissions are limited to 60 requests per minute globally;
an exhausted quota returns `429 {"error": "rate_limited"}`. Storage failures
return `503 {"error": "storage_unavailable"}` without accepting the request.

The website backend's optional delivery/verification fields and `unavailable`
fallback describe upstream delivery, not additional plugin decision states.

---

### `GET /resource-pack.zip`

**Description:** Serves the resource pack bundled into the plugin JAR by the `resourcePackZip`
Gradle task. The route is registered whenever the `api` module is enabled, independent of
`modules.api.resource-pack-url`.

**Auth required:** No. The configured `cors-origins` allowlist applies.

**Response:**

- `200 OK` — the resource pack ZIP, with `Content-Type: application/zip` and
  `Cache-Control: public, max-age=3600`.

---

## WebSocket Endpoint: `GET /chat`

**Description:** Bidirectional WebSocket bridge between the web frontend and
in-game chat.

### Connection

Connect with a standard WebSocket upgrade to `ws://<host>:<port>/chat`. No
authentication is required to connect. CORS rules (configured via
`cors-origins`) apply to WebSocket upgrade requests in the same way as HTTP
requests.

On successful connection the server immediately sends a handshake message:

```json
{ "type": "VERIFICATION", "content": "Connection successful." }
```

### Message Format

Client-to-server messages remain JSON objects with `type` and `content`:

```json
{ "type": "<TYPE>", "content": "<string>" }
```

| Field     | Type          | Description                                                 |
| --------- | ------------- | ----------------------------------------------------------- |
| `type`    | String (enum) | One of `CHAT`, `PING`, `PONG`, `VERIFICATION`, `EXCEPTION`. |
| `content` | String        | Message content. Meaning depends on `type`.                 |

Server-to-browser `CHAT` messages use the following breaking v0.1 format:

```json
{
  "type": "CHAT",
  "content": "hello",
  "source": "player",
  "playerName": "PlayerName",
  "playerColor": "#aaaaaa"
}
```

| Field        | Type                          | Description                                                                      |
| ------------ | ----------------------------- | -------------------------------------------------------------------------------- |
| `type`       | String                        | Always `CHAT`.                                                                   |
| `content`    | String                        | Plain message body, without in-game prefixes, sender names, or colour codes.      |
| `source`     | `player` \| `web` \| `system` | Origin of the chat message.                                                      |
| `playerName` | String, optional              | Exact Minecraft username. Required when `source` is `player`; omitted otherwise. |
| `playerColor` | String, optional             | Player-name colour as `#rrggbb`, matching the player's in-game status colour at send time. Required for `player`; omitted otherwise. |

### Message Types

| Type           | Direction       | Description                                                                                                                                                                                                      |
| -------------- | --------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `CHAT`         | Server → Client | Chat forwarded to the browser. Player messages include `source: "player"`, `playerName`, and `playerColor`; `content` contains only the plain message body. |
| `CHAT`         | Client → Server | A chat message sent from the browser. Content is broadcast to in-game chat via `MessageService.broadcast("api.chat-format-from-web", "content", <content>)` and echoed to all other connected WebSocket clients. |
| `PING`         | Server → Client | Heartbeat ping sent every `heartbeat-interval`. Content: `"heartbeat ping"`.                                                                                                                                     |
| `PONG`         | Client → Server | Expected reply to `PING`. Server ignores this message.                                                                                                                                                           |
| `PONG`         | Server → Client | Reply to a `PING` sent by the client. Content: `"heartbeat pong"`.                                                                                                                                               |
| `VERIFICATION` | Server → Client | Handshake on connection, or future auth messages. Content: `"Connection successful."`. Clients must not send this type.                                                                                          |
| `EXCEPTION`    | Server → Client | Sent when the server cannot parse an incoming message. Content: `"bad message"`. Clients must not send this type.                                                                                                |

### Message Content

Browser messages use the pre-computed plain message body from `ChatBridge`, not
the rendered in-game chat line. For example, OfficerYoda sending `hi` produces
`content: "hi"`, `playerName: "OfficerYoda"`, and the player's status colour in
`playerColor` (for example, `"#aaaaaa"`). In-game formatting is unchanged.

### Heartbeat

The server sends a `PING` to all connected clients on a fixed schedule
(`heartbeat-interval`, default 20 s). Before each ping cycle, sessions with a
closed underlying Jetty session are pruned from the connected set. There is no
strict client-side pong requirement — the server does not disconnect clients
that do not reply to pings.

### Threading

All Bukkit API calls triggered by incoming WebSocket messages (e.g.
`MessageService.broadcast`) are dispatched to the Bukkit main thread via
`Scheduler.runOnMain`. WebSocket event handlers run on a Jetty worker thread and
must not call Bukkit API directly.

---

## WebSocket Endpoint: `GET /events`

**Description:** Read-only, unauthenticated stream for the website's Chibi
scene. It publishes current scene state and normalized, final-outcome
presentation events. It is not a raw Bukkit/Paper event stream and clients must
not send messages.

### Connection and delivery

- Connect using a standard WebSocket upgrade to `ws://<host>:<port>/events`.
  CORS rules apply to the upgrade request.
- The server sends a `scene_snapshot` immediately after connection and every 30
  seconds thereafter.
- Presence, state-change, and presentation-event messages are sent immediately
  when they occur.
- Messages are intentionally ephemeral: the server does not retain, replay,
  deduplicate, or sequence them. WebSocket ordering applies within a live
  connection; a reconnect starts with a fresh snapshot.
- Every message carries an authoritative UTC timestamp. The browser may reject
  stale state and use it to interpolate the Minecraft clock, but must not
  attempt event replay.
- This endpoint is public read-only data. Deploy behind TLS and configure a
  non-wildcard CORS allowlist.

### Envelope

Every message is a JSON object with this envelope:

```json
{
  "version": 1,
  "type": "scene_snapshot",
  "occurredAt": "2026-10-20T14:03:00Z",
  "data": {}
}
```

| Field        | Type                 | Description                                                            |
| ------------ | -------------------- | ---------------------------------------------------------------------- |
| `version`    | Integer              | Protocol version. Initial value: `1`.                                  |
| `type`       | String               | Message type listed below.                                             |
| `occurredAt` | String (`date-time`) | Server UTC time at which the snapshot was assembled or event occurred. |
| `data`       | Object               | Type-specific payload.                                                 |

### Shared player state

Players use `playerId` (UUID) as their stable identity and `playerName` as their
display name. Invisible players are included with `isInvisible: true` so the
website can retain state, but must not render or involve them in interactions.

```json
{
  "playerId": "xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx",
  "playerName": "PlayerName",
  "isInvisible": false,
  "isPumpkinWorn": false,
  "health": 18.0,
  "maxHealth": 20.0,
  "absorption": 4.0,
  "effects": ["poison"],
  "level": 31
}
```

| Field                  | Type            | Description                                                                |
| ---------------------- | --------------- | -------------------------------------------------------------------------- |
| `playerId`             | String (`uuid`) | Stable player identity.                                                    |
| `playerName`           | String          | Exact Minecraft username for labels and chat matching.                     |
| `isInvisible`          | Boolean         | Whether the player must be hidden from the scene.                          |
| `isPumpkinWorn`        | Boolean         | Whether the player wears a carved pumpkin.                                 |
| `health` / `maxHealth` | Number          | Final current health values, including fractional values where applicable. |
| `absorption`           | Number          | Current absorption health.                                                 |
| `effects`              | Array           | Zero or more of `freezing`, `wither`, `poison`, and `burning`.             |
| `level`                | Integer         | Current experience level.                                                  |

### Message types

| Type                      | `data`                              | Meaning                                                                                                                                                      |
| ------------------------- | ----------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| `scene_snapshot`          | `{ overworldTimeTicks, players }`   | Complete scene state. `overworldTimeTicks` is the current Overworld day-time tick; `players` contains every online player, including hidden ones.            |
| `player_joined`           | `{ player }`                        | A visible player joined. The website stages a join entrance. Invisible joiners are represented only in the next/current state with `isInvisible: true`.      |
| `player_left`             | `{ playerId, playerName }`          | A visible player left. The website plays the disconnect exit then removes the Chibi.                                                                         |
| `player_state_changed`    | `{ player }`                        | The complete current state for one player after a persistent-state change. This includes visibility and pumpkin changes.                                     |
| `damage`                  | `{ attacker, victim, finalDamage }` | An uncancelled PvP hit whose final damage is at least `4`. `attacker` and `victim` each contain `playerId` and `playerName`.                                 |
| `death`                   | `{ player }`                        | A completed player death.                                                                                                                                    |
| `totem_used`              | `{ player }`                        | A completed totem activation.                                                                                                                                |
| `fire_state_changed`      | `{ player, state }`                 | A burning player's state changed to `onfire`, `firepanic`, or `none`, using final health. `onfire` applies above 6 health; `firepanic` at 6 health or below. |
| `creeper_damage`          | `{ player, finalDamage }`           | An uncancelled creeper hit with final damage at least `1`.                                                                                                   |
| `tnt_damage`              | `{ player, finalDamage }`           | An uncancelled TNT hit with final damage at least `1`.                                                                                                       |
| `pumpkin_equipped`        | `{ player }`                        | A transition from no carved pumpkin to a carved pumpkin.                                                                                                     |
| `food_eaten`              | `{ player, kind }`                  | Completed consumption. `kind` is `food` for non-golden food or `golden_apple` for normal or enchanted golden apples.                                         |
| `potion_drank`            | `{ player }`                        | Completed potion drinking.                                                                                                                                   |
| `level_milestone_reached` | `{ player, level }`                 | The player crossed upward over a positive multiple of 10.                                                                                                    |
| `activity`                | `ActivityEvent`                     | A stored activity-feed event (see below), sent right after it was stored. Not sent for invisible players.                                                    |

### `activity` messages

Every event the activity feed stores (`death`, `pvp_kill` and announced
`advancement`, see `GET /records/feed`) is also pushed as an `activity`
message, so the website can prepend it to the feed without polling:

```json
{
  "version": 1,
  "type": "activity",
  "occurredAt": "2026-12-14T10:00:00Z",
  "data": {
    "id": "412",
    "type": "advancement",
    "playerId": "xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx",
    "playerName": "PlayerName",
    "at": "2026-12-14T10:00:00Z",
    "text": "has made the advancement Diamonds!",
    "advancement": { "key": "story/mine_diamond", "title": "Diamonds!", "frame": "task" }
  }
}
```

- `data` is exactly the `ActivityEvent` that `GET /records/feed` returns for the
  same event, including `id`. Use `id` to drop duplicates against a page that
  was loaded around the same time. `occurredAt` equals `data.at`.
- The message is sent after the event row was stored, so the event is already
  visible on `GET /records/feed`.
- No `activity` message is sent when the subject or, for `pvp_kill`, the victim
  is an invisible (vanished) player, or is hidden, banned or in
  `modules.api.stats.exclude`.
- The `death` message above is unchanged and still drives the death animation;
  a death produces both messages.
- Unlike the other messages, `activity` events are not ephemeral: they are
  persisted, so a client that reconnects can catch up with `GET /records/feed`.

All gameplay events are emitted only after the final, uncancelled Minecraft
outcome is known. The plugin owns semantic qualification; the website owns
visual pacing, local ambient behavior, and animation arbitration.

---

## Security

- `admin-api-key` is required for `/whitelist`; an empty value disables those
  endpoints. The `/whitelist/{playerName}` request endpoints are public.
- `cors-origins` is the only origin-based protection for other endpoints. Do not
  allow wildcard origins.
- The server provides no TLS and no authentication beyond player linking and the
  admin key. Put a TLS reverse proxy in front of any public deployment and add
  authentication there if required.
- Player linking authenticates a browser as a player, not as an administrator.

---

## Error Response Format

There is no single standardised error envelope across all endpoints. Errors are
returned as plain JSON objects with an `"error"` key, or as an empty body. The
`content-type` is `application/json` for all JSON error bodies.

Common error bodies:

| Body                              | Meaning                                                  |
| --------------------------------- | -------------------------------------------------------- |
| `{"error": "missing_session"}`    | Session cookie absent or not a valid UUID.               |
| `{"error": "invalid_body"}`       | Request body could not be parsed as the expected record. |
| `{"error": "admin_api_disabled"}` | `admin-api-key` is blank in config.                      |
| `{"error": "not_linked"}`         | No accepted link exists for this session.                |
| `{"error": "player_offline"}`     | Target player is not online.                             |
| `{"error": "invalid_name"}`       | Whitelist player name fails the Java username regex.     |
