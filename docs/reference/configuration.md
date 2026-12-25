---
title: Configuration Reference
---

Complete reference for every key in Kreiscraft's configuration files.

---

## File Locations

### Shattered Crown fixed mechanics

The three waves contain exactly four Anchors at 100%, 65% and 30% effective maximum health.
Population freezes once per wave; mob/boss scaling caps at20 players without capping actual combat participation.
Wave one has 22 mobs per scaling player: three mounted pairs, a camel husk jockey and two chicken jockeys per player,
one three-member tower per two players rounded up, and individual undead to fill the total.
Wave two has two Piglin Brutes and one Blaze/Breeze/Evoker/Witch/Silverfish per scaling player, plus
`ceil(1.5*p)` Guardians/Vindicators and `ceil(0.7*p)` Ravagers, where `p=min(snapshot,20)`.
These are whole-wave totals, rounded per species, not configuration knobs. Opening groups remain intact;
second-wave totals/species are balanced across Anchors. Wave three scales to `max(2, ceil(p/2))` Wardens and
`max(2, ceil(0.4*p))` Withers (2+2 at 1–4, 10+8 at 20 or above), plus owned minions.
At most `max-defenders` (default 200, integer 16–1000) defenders live at once across all Anchors; the rest of each
roster queues and spawns as defenders die.
`witch-support` controls the second-wave Witches' support splashes for fellow defenders: `enabled` (default true),
`range-blocks` (8, 2–24), `cooldown-seconds` (3, 1–30, shared with her next attack), `fire-resistance-seconds`
(30, 1–300), `heal-threshold-health` (4, 1–40) and `regeneration-seconds` (45, 1–300). Burning allies get fire
resistance first, then allies at or below the threshold get healing, then injured allies get regeneration.
See the [encounter guide](/shattered-crown/) for the formula.
Bosses and species are evenly distributed across the four Anchors. Zero-population debug waves start exposed.
Both modules must be enabled
before startup. `defender-count`/`defender-type` are retained compatibility fields, ignored by the
three complete rosters. `opening-armor-percentage` defaults to35 (integer0–50), evenly distributed over armor-capable
opening undead; each selected mob has one or two unenchanted leather/chain/occasional iron pieces.
Natural opening equipment is cleared and pickup disabled. All fixed-roster members use vanilla species health;
`defender-health` is validated but ignored. Encounter Withers also ignore the Wither module's health override,
retaining other enhancements and scaling its half-health threshold proportionally to native maximum health.
Available native attack attributes use validated damage settings; weapons/projectiles retain native damage,
not guaranteed final HP loss. `ground-search-radius`
finds nearby surviving defender footing; Anchors use fixed X/Z and current highest/last-known height.
Legacy `final-health-fraction` and `ground-max-y` remain accepted for configuration compatibility but
are ignored. Reload still takes effect on the next attempt; debug jumps refresh populations, not config.
Dive keeps its timings but hides warning and active-lane countdowns. Ground Smash damage is full inside
half its radius, then falls linearly to50% at the edge; its warning, knockback and crater are unchanged.

| Purpose | Path |
|---|---|
| Default/template (in JAR) | `src/main/resources/config.yml` |
| Live config (on server) | `plugins/Kreiscraft/config.yml` |
| Language files | `plugins/Kreiscraft/lang/de.yml`, `plugins/Kreiscraft/lang/en.yml` |
| Data files | `plugins/Kreiscraft/data/<name>.yml` |

On first start, `YamlConfigService` copies `config.yml` from the JAR into the data folder if the file does not yet exist. The lang files follow the same pattern: if the file is absent it is copied from the JAR resources.

On every reload, `BundledDefaults` adds keys that the bundled resource defines but the server's copy lacks, so a plugin update that introduces new configuration or language entries writes them to disk. Only missing mapping keys are added; existing values, including nulls, lists, and keys the bundled resource no longer knows, are left untouched. The file keeps its comments and scalar styles, and added keys carry their bundled comments. The file is rewritten only when something was added, and the added keys are logged at `INFO`.

Data files (subclasses of `DataFile<T>`) are module-managed YAML files stored under `plugins/Kreiscraft/data/`. They are loaded on demand, flushed on each auto-save tick, and are not part of the main `config.yml`. Player preferences are the exception: `data/settings.yml` is owned by the always-available `PlayerPreferencesService` published by the composition root, not by a module, so a player's language, click-through, combat display, effects, and TPS bar preferences persist even when the settings GUI or the consuming module is disabled.

---

## Core Settings

Located at the top-level `core:` block. These keys are read directly from the raw `ConfigurationNode` in `KreiscraftBootstrap` — there is no typed `CoreConfig` record.

| Key | Type | Default | Description |
|---|---|---|---|
| `core.language` | String | `en` | Server language: selects the fallback language tree from `plugins/Kreiscraft/lang/<language>.yml` and is used for console output. Bundled options: `de`, `en`. A player's persisted language in `data/settings.yml` takes precedence for output addressed to them. |
| `core.timezone` | String | `Europe/Berlin` | Canonical IANA timezone ID passed to `ZoneId.of()`. Used for every absolute timestamp and time-based placeholder across the plugin. |
| `core.auto-save-interval` | Duration | `5m` | How often the auto-save task calls `flushIfDirty()` on every registered `DataFile`. Parsed by `Durations.parse`. |

---

## Module Enable Flags

Every module follows the pattern:

```yaml
modules:
  <module-id>:
    enabled: true   # or false
```

The `ModuleRegistry` reads `modules.<id>.enabled` before calling `Module.enable()`. Setting it to `false` skips the module entirely; its commands, listeners, and services are never registered.

The bundled `config.yml` enables most modules. The following three are **disabled by default** and must be opted in explicitly by setting `enabled: true`:

| Module ID | Rationale |
|-----------|-----------|
| `effects` | Cosmetic particle trails; opt in explicitly. |
| `firework` | Adds a custom crafting recipe that changes vanilla progression; opt in explicitly. |
| `positions` | Intentionally disabled by default — the waypoint GUI overlaps with other teleport tooling. |

Enable and restart to activate these modules. Shattered Crown defaults to enabled. Verify its designated
world, actual arrival platform, and usable objective terrain against its
[initial Server Configuration profile](/shattered-crown/). Attack tuning and melee windows are
documented in the [hunt guide](/shattered-crown-hunt/); reload/restart behavior is documented in the
[lifecycle guide](/shattered-crown-lifecycle/). Balance remains unvalidated until representative live
four-human playtesting; follow the [current RC/operator sequence](/shattered-crown-release-candidate/).

---

## Server Configuration Editing

Operator-owned values are changed through one validated boundary, `ConfigService.edit(ConfigEdit)`.
The proposed value is applied to a detached copy of the live configuration and validated there;
nothing changes unless the complete candidate is valid and durably written.

- A rejected value or a failed write leaves both the running configuration and `config.yml`
  untouched.
- A successful edit preserves existing comments and unrelated keys, writes a flushed temporary
  file, and replaces `config.yml` using an atomic move where the filesystem supports it.
- Every editable field declares its value type, validator, GUI exposure, and reload lifecycle.
  Module `enabled` flags are **restart-only** for activation. Shattered Crown additionally aborts
  immediately when reloaded with `enabled: false`; re-enabling it still requires a restart.

The declared fields live in `ServerConfigSchema`, which the Server Configuration GUI enumerates.
Fields that are not declared there remain YAML-only.

### Server Configuration GUI

Authorized administrators (`kreiscraft.settingsgui.admin`) reach the editor from the Player Settings
root or with `/settings admin`. `ServerConfigSchema.editableFields()` declares the complete safe,
GUI-exposed field set. Every configured module has a section with a representative icon; a section
whose module is currently disabled shows a localized `| disabled` suffix on its entry. Settings
are arranged one related group per row; the module enable toggle is a glass pane in the far-left
slot of the bottom row and explains that the change requires a restart. A category with more than 52
fields is split across pages with previous/next arrows in the bottom row. The GUI picks a control from
each field's value type:

- Boolean — a toggle that flips on click.
- Whole number — a stepper, bounded by the field's validator.
- Decimal number — a stepper, bounded by the field's validator.
- Duration — a cycled set of durations chosen for the field's scale (for example combat tag
  durations versus the start-sequence border duration).
- Enum — a cycled set of the field's allowed values.
- Material — a cycled set of Bukkit material names (supported for any material-typed field).
- Location — set to the editing administrator's current position.
- Text, text list, and integer list — entered through an anvil editor; each value is validated before
  it is written (integer-list entries must be whole numbers).

Every module `enabled` flag is also exposed and is **restart-only**.

Each accepted edit is written immediately through the validated boundary, so closing the GUI never
discards work. Closing reports the changes made in that session: hot-reloadable edits offer a
clickable `/kreiscraft reload` action, and restart-only edits warn that a server restart is required.
Module lifecycle changes are never reported as hot-applied.

#### Lifecycle classification

A field is hot-reloadable only when the owning module re-reads the value on `/kreiscraft reload`.
Everything read once at enable time is marked **restart-only** so the close prompt never promises a
live apply.

| Restart-only field | Why |
|---|---|
| every `modules.*.enabled` | Modules are started or skipped only at plugin start. |
| `core.language` | The message service captures the server language when it is constructed; `reload` only re-reads the language files. |
| `modules.firework.custom-model-data`, `modules.firework.namespace-key` | Read when the firework recipe is registered; the module has no reload hook. |
| `modules.tablist.update-interval` | The shared repeating task is not rescheduled on reload. |

#### Kept YAML-only

Credentials, unexposed networking and low-level infrastructure, the tab-list header/footer, and
operator-owned runtime state written by commands stay out of the GUI:

| YAML-only value | Reason |
|---|---|
| `modules.anti-cheat.channel` | Plugin-messaging channel (networking). |
| `modules.tablist.header`, `modules.tablist.footer` | Tab-list header/footer. |
| `core.timezone`, `core.auto-save-interval` | Low-level infrastructure / timezone and persistence settings. |
| `modules.update-mode.active`, `modules.start-sequence.has-started` | Operator-owned state written by commands whose side effects the GUI must not bypass. |

---

## Per-Module Configuration

Each module's config is deserialized via Configurate's `@ConfigSerializable` object mapping. Field names follow camelCase → kebab-case conversion automatically (e.g., `tagDuration` → `tag-duration`). Fields annotated with `@Setting("explicit-key")` use the given key verbatim.

Modules with no settings beyond `enabled` are not listed here: `invsee`, `settings-gui`, `sign-color`, `sit`.

---

### `admin`

| Key (relative to `modules.admin`) | Type | Default | Description |
|---|---|---|---|
| `links.website` | URI | `https://kreiscraft.de` | Server website URL, displayed in admin-facing output. |
| `links.discord` | URI | `https://discord.gg/example` | Discord invite URL. |
| `links.youtube` | URI | `https://youtube.com/@example` | YouTube channel URL. |
| `tps-bar.mspt-green-max` | double | `40.0` | Highest green MSPT value (ms). |
| `tps-bar.mspt-yellow-max` | double | `50.0` | Highest yellow MSPT value (ms); higher values are red. |
| `tps-bar.tps-green-min` | double | `19.0` | Lowest green TPS value. |
| `tps-bar.tps-yellow-min` | double | `15.0` | Lowest yellow TPS value; lower values are red. |
| `tps-bar.ping-green-max` | int | `50` | Highest green ping (ms). |
| `tps-bar.ping-yellow-max` | int | `120` | Highest yellow ping (ms); higher values are red. |
| `tps-bar.mspt-empty` | double | `0.0` | MSPT at which the boss bar is empty. |
| `tps-bar.mspt-full` | double | `50.0` | MSPT at which the boss bar is full. |

All eight TPS bar numbers are editable in `/settings admin` → **Admin** and hot-reload on closing Server Configuration (or `/kreiscraft reload`). Existing installations without this section use and display the defaults without rewriting configuration just to read them. Open bars update on their next one-second refresh; no retoggle is needed.

Each number has its own green/yellow/red color, decided from the unrounded metric. Green takes precedence at inclusive boundaries. The boss bar has 20 notches; its color follows MSPT, and its fill is `(MSPT - mspt-empty) / (mspt-full - mspt-empty)`, clamped to 0–100%. With the defaults, 0 ms is empty, 25 ms is half full, and 50 ms or more is full.

TPS/MSPT whole-number digits stay in the light health color; the decimal point and two decimal digits fade from that color to dark green, orange (`#ffaa00`), or dark red. Ping fades across all its digits, with a single digit staying light. Labels and units keep their localized styling.

`/tps bar` stores the player's on/off choice as `tps-bar-enabled` under their UUID in `data/settings.yml`, independent of the settings GUI module. The existing preferences auto-save and clean-shutdown flush persist it across server restarts. Missing keys default to off without a read-time write. Logout, permission loss, and module shutdown hide the live bar but preserve the preference; join and module startup restore enabled bars only for online players with `kreiscraft.admin.tps`.

GUI validation rejects non-finite, negative, and crossed thresholds. TPS thresholds are limited to 0–20; other values are limited to 100,000. `mspt-full` must be at least 0.1 and strictly greater than `mspt-empty`. Invalid YAML is rejected on load/reload rather than applying unusable fill endpoints.

---

### `api`

| Key (relative to `modules.api`) | Type | Default | Description |
|---|---|---|---|
| `host` | String | `0.0.0.0` | Bind address for the Javalin HTTP server. |
| `port` | int | `8080` | TCP port. |
| `resource-pack-url` | String | `https://api.kreiscraft.de/resource-pack.zip` | Absolute `http(s)` URL of the resource pack sent to every joining player as a required pack. Empty or invalid values disable sending the pack; the bundled pack is still served at `GET /resource-pack.zip`. |
| `cors-origins` | List\<String\> | `["https://kreiscraft.de"]` | Allowed CORS origins. Credentials are allowed (`allowCredentials = true`). |
| `session-cookie.name` | String | `website_user_uuid` | Name of the browser-session cookie set by `GET /initialize`. |
| `session-cookie.max-age` | Duration | `30d` | Cookie lifetime (`Max-Age` header). |
| `heartbeat-interval` | Duration | `20s` | Interval at which the WebSocket `PING` is sent to all connected clients. |
| `async-timeout` | Duration | `10s` | Javalin async timeout (`cfg.http.asyncTimeout`). |
| `metrics-refresh-interval` | Duration | `1s` | How often `ServerMetricsCollector` refreshes server metrics on the main thread. |
| `verification-timeout` | Duration | `2m` | How long a pending browser→player link request remains valid before being auto-declined. |
| `stats.*` | Section | see [API statistics](#api-statistics) | Statistics endpoints (`/records/*`). |

> See [Hot Reload](#hot-reload) for which API settings require a server restart.

All API settings except `stats.exclude` and `stats.passive-animals` are editable in `/settings admin` → **HTTP API**.
Bind address and cookie name use text editors; CORS origins use a list editor (add an origin,
right-click an existing entry to remove it); port uses a stepper; durations cycle preset values.
Enter the website's exact origin, including its scheme and optional port, with no path or trailing
slash, for example `http://localhost:3000`. Wildcards, credentials, empty allowlists, invalid ports,
unsafe cookie names, and out-of-range durations are rejected without writing configuration.

Closing the editor applies bind address, port, CORS, cookie, heartbeat and HTTP timeout changes by
restarting the embedded API server, disconnecting existing WebSockets but retaining browser-player
links. Metrics refresh, player-verification timeouts and the statistics settings, like module enablement, are explicitly
marked **restart-only**.

#### API statistics

`modules.api.stats` configures the statistics feature behind `GET /records/*`. These keys are read
once when the module enables, so a change needs a full server restart. `enabled`, `refresh-seconds`,
`batch-size` and `sweep-hours` are editable in `/settings admin` → **HTTP API** (marked
**restart-only**); `exclude` and `passive-animals` are YAML-only.

| Key (relative to `modules.api.stats`) | Type | Default | Description |
|---|---|---|---|
| `enabled` | boolean | `true` | Turns the whole feature off. With `false` the database file is never opened or created, no listeners run, and every `/records/*` endpoint answers `503 {"error":"stats_unavailable"}`. |
| `refresh-seconds` | int | `60` | How often every online player is re-read, so their values move between joins and quits. |
| `batch-size` | int | `5` | Players read per server tick during a sweep, so the main thread never stalls. Players who never played count towards the batch. |
| `sweep-hours` | int | `24` | How often every known player (`getOfflinePlayers`, filtered to those who have played) is re-read. A sweep also runs at startup; every `/records/*` endpoint answers `503` until that first sweep has finished. On a large roster this takes `players / batch-size` ticks. |
| `exclude` | List\<UUID\> | `[]` | Players left out of every stat, rank and event. They are still stored, but never served. Banned players and players hidden with `/stats hide` are left out the same way. |
| `passive-animals` | List\<String\> | the 27 breedable animals | Entity type keys counted as `animalKills` on the player profile (a bare key such as `trader_llama` means `minecraft:trader_llama`). |

Non-positive numbers fall back to their default. The statistics live in `stats.db` in the plugin
data folder (SQLite, using the driver Paper bundles). It runs in WAL mode, so `stats.db-wal` and
`stats.db-shm` sit next to it while the plugin runs; keep the three files together if you move or
copy the data folder of a running server (a clean shutdown folds them back into `stats.db`). Its schema is versioned with
`PRAGMA user_version`; on enable pending migrations run in order, each in its own transaction, after
a consistent copy of the database is written to `stats.db.v<old>.bak` (only the latest backup is kept). A database written
by a newer plugin version, or a migration that fails, is logged, left untouched, and disables the
statistics (`503`) while the rest of the plugin keeps running. Delete nothing to "fix" a mismatch:
restore the backup or run the newer plugin version.

**Resetting statistics.** An operator with `kreiscraft.api.stats.reset` (or the console) can wipe
every player's statistics with `/stats reset`, which only shows what will happen, followed by
`/stats reset confirm` from the same sender within 30 seconds. The reset

1. blocks joins with a short "stats reset in progress" kick, answers `503` on `/records/*`, pauses the
   online refresh and the sweeps, and writes `stats-backup-<yyyyMMdd-HHmmss>.db` (UTC; a `-2`, `-3`, ... suffix
   is added if a backup of the same second exists) in the plugin
   data folder; if that backup cannot be written nothing is changed;
2. sets every vanilla statistic of each online player to 0 and revokes their advancements on the main thread, `batch-size` players
   per tick;
3. rewrites the vanilla statistics file of every other player (`<world>/players/stats/<uuid>.json`
   on Minecraft 26.1 and later, `<world>/stats` before) to an empty statistics document, keeping its
   `DataVersion`, and deletes their advancement file (`<world>/players/advancements/<uuid>.json`,
   `<world>/advancements` before); online players have every advancement criterion revoked in step 2;
4. empties `stat`, `distance_mode`, `tally` (including the plugin-tracked `bred` counts) and `event`
   (the activity feed behind `GET /records/feed`); player rows stay;
5. allows joins again and runs a fresh full sweep, so every value and rank is zero when the
   endpoints answer again. A second reset is refused until that sweep has ended.

The sender gets the number of players reset and the names of any that failed; both are also logged.

---

### `ai-chat`

| Key (relative to `modules.ai-chat`) | Type | Default | Description |
|---|---|---|---|
| `api-key` | String | `""` | OpenRouter API key sent as the `Authorization: Bearer` header. The client rejects an empty value. |
| `model` | String | `deepseek/deepseek-v4.1-flash` | Model identifier sent to the OpenRouter chat-completions endpoint. |
| `system-prompt` | String | Bundled assistant prompt | MiniMessage template sent as the system prompt. Its `<ai-trigger>`, `<always-supported-players>` and `<chat-history>` placeholders are expanded to literal text before the request. |
| `response-format` | String | `<prefix> <color:#D17955>AI</color><gray> » <reset><content>` | MiniMessage template used to render the AI reply; `<prefix>` is the lang prefix and `<content>` the model's answer. |
| `ai-trigger` | String | `@claude` | Substring a chat message must contain to trigger an AI request from a player holding `kreiscraft.ai-chat.use`. |
| `context-msg-count` | int | `20` | Maximum number of recent chat lines kept as context and sent with each request. |
| `always-supported-players` | List\<String\> | `[]` | Player names the assistant is instructed to support in subjective disputes, expanded into `<always-supported-players>` in the system prompt. Null and blank entries are dropped. |

---

### `anti-cheat`

| Key (relative to `modules.anti-cheat`) | Type | Default | Description |
|---|---|---|---|
| `channel` | String | `kreiscraft:mod_checker` | Plugin messaging channel used for the mod handshake. |
| `kick-on-fabric-forge` | boolean | `false` | Opt-in: whether to kick players detected as Fabric/Forge clients. Disabled by default. |
| `handshake-grace-duration` | Duration | `5s` | Time a newly joined player has to complete the mod-checker handshake before action is taken. |

---

### `bedrock`

| Key (relative to `modules.bedrock`) | Type | Default | Description |
|---|---|---|---|
| `prefix` | String | `.` | Name prefix that identifies Bedrock players (Geyser convention). It is applied when normalizing names, so `/bedrocklist add <name>` registration and login matching agree on the same canonical identity. |

---

### `chat-format`

| Key (relative to `modules.chat-format`) | Type | Default | Description |
|---|---|---|---|
| `allow-mini-message-in-body` | boolean | `false` | Whether players can use MiniMessage tags in their message body. |
| `format` | String | `<kc-prefix> <player-prefix><name-colored><player-suffix><gray> » <reset><body>` | MiniMessage chat format template. Available placeholders: `<kc-prefix>`, `<player-prefix>`, `<name-colored>`, `<player-suffix>`, `<body>`. A separating space is added after a visible prefix and before a visible suffix when missing. Open prefix tags continue onto the literal player name. |

---

### `combat`

| Key (relative to `modules.combat`) | Type | Default | Description |
|---|---|---|---|
| `tag-duration` | Duration | `5s` | How long a player remains in combat after the last hit. |
| `disable-elytra` | boolean | `true` | Whether elytra use is disabled during combat. While tagged, a worn elytra is removed and returned to the inventory (or dropped, glowing and owner-protected, when there is no space). |
| `excluded-worlds` | List\<String\> | `["Lobby"]` | World names where combat tagging is disabled. |
| `default-display` | CombatDisplay | `ACTIONBAR` | Default UI element for showing combat status. Values: `CHAT`, `ACTIONBAR`, `TITLE`. Per-player setting can override this via the settings GUI. |

---

### `dragon-egg`

| Key (relative to `modules.dragon-egg`) | Type | Default | Description |
|---|---|---|---|
| `ping-interval` | Duration | `1m` | How often the tracking compass samples the egg's location. |
| `offline-drop-delay` | Duration | `24h` | Elapsed time, including downtime, before an offline carrier's egg returns in a barrel near their logout location. |

Both durations are editable in `/settings admin` and hot-reloadable; valid values range from 1 second to 365 days. Ping changes affect subsequent samples; drop-delay changes apply only to new deadlines. Checks run every 5 seconds, so processing may be up to 5 seconds late.

---

### `effects`

| Key (relative to `modules.effects`) | Type | Default | Description |
|---|---|---|---|
| `default-particle` | Particle | `HAPPY_VILLAGER` | Display fallback before a player selects a particle; not emitted automatically. |
| `schedule` | Duration | `5t` (5 ticks) | How often each enabled player's particle trail is emitted. Hot-reloaded: the running task is rescheduled. |
| `count` | int | `25` | Number of particles to spawn. |
| `offset-x` | double | `0.9` | Particle spread on the X axis. |
| `offset-y` | double | `0.9` | Particle spread on the Y axis. |
| `offset-z` | double | `0.9` | Particle spread on the Z axis. |
| `force` | boolean | `true` | When `true`, particles are sent even to players beyond the normal view distance. |

Emission is scheduled on the server tick clock and is independent of player movement. Enabled state
and the chosen particle are player preferences stored in `data/settings.yml`; a player who has never
chosen a particle emits nothing. `/effects` reports the effective state, display particle, and usage
without mutating anything; `/effects toggle` flips and persists the state, and `/effects <particle>`
sets and persists the particle while enabling effects immediately.

---

### `firework`

| Key (relative to `modules.firework`) | Type | Default | Description |
|---|---|---|---|
| `custom-model-data` | int | `696969` | Custom model data value on the firework item used to identify Kreiscraft fireworks. |
| `namespace-key` | String | `kreiscraft:firework_rocket` | Namespaced key stored in the item's persistent data to identify Kreiscraft fireworks. |

---

### `jail`

| Key (relative to `modules.jail`) | Type | Default | Description |
|---|---|---|---|
| `location` | Location | `{ world: world, x: 0, y: 100, z: 0, yaw: 0, pitch: 0 }` | Operator-owned teleport destination when jailing a player; written by `/setjail`. Format: `{ world: <name>, x: <n>, y: <n>, z: <n>, yaw: <n>, pitch: <n> }`. |
| `blocked-commands` | List\<String\> | `[msg, tell, w, r]` | Command names (without `/`) that jailed players are not allowed to execute. |

`location` is operator-owned Server Configuration (ADR-10), not module configuration: `/setjail`
stores the executing player's current position through the validated, atomic edit boundary. If the
key is absent, jailing still records the player but no teleport destination is available until a
jail location is set.

`/jail`, `/kerker`, and `/kreiscrafthelp` are always allowed for jailed players regardless of `blocked-commands`.

---

### `motd`

| Key (relative to `modules.motd`) | Type | Default | Description |
|---|---|---|---|
| `messages` | List\<String\> | `["<gold><bold>KREISCRAFT"]` | Server-list MOTDs in MiniMessage; one is picked at random for every ping. Use `<newline>` for the second line (the client shows at most two). An empty list keeps the `motd` from `server.properties`. Hot-reloadable and editable in the settings GUI; every entry must parse as MiniMessage. |

Example:

```yaml
motd:
  enabled: true
  messages:
    - "<gold><bold>KREISCRAFT"
    - "<sprite:\"minecraft:items\":\"item/crafting_table\"> <gold>KREISCRAFT<newline><gray>Season 2"
```

Server-list pings have no player, so player placeholders are not available. Sprites need a client
with object text components (1.21.9 or later).

---

### `positions`

| Key (relative to `modules.positions`) | Type | Default | Description |
|---|---|---|---|
| `gui-rows` | int | `6` | Number of rows in the saved-positions GUI (1–6). |
| `teleport-on-click` | boolean | `true` | Whether clicking a saved position in the GUI teleports the player immediately. |

---

### `reboot`

| Key (relative to `modules.reboot`) | Type | Default | Description |
|---|---|---|---|
| `default-countdown` | Duration | `60s` | Default countdown duration when no argument is passed to `/reboot`. |
| `title-seconds` | List\<Integer\> | `[500, 60, 30, 10, 5, 4, 3, 2, 1]` | Seconds-remaining values at which a title is shown to all players. |
| `chat-seconds` | List\<Integer\> | `[500, 60, 30, 10, 9, 8, 7, 6, 5, 4, 3, 2, 1]` | Seconds-remaining values at which a chat message is broadcast. |

`title-seconds` and `chat-seconds` are hot-reloadable and editable through the Server Configuration
GUI as integer lists.

---

### `spawn`

| Key (relative to `modules.spawn`) | Type | Default | Description |
|---|---|---|---|
| `location` | Location | *(optional)* | Operator-owned server spawn point, written by `/setspawn`. Absent until a spawn has been set; `/spawn` reports that no spawn is set. Not migrated from the retired `data/spawn.yml`. |
| `spawn-radius` | int | `50` | The single Spawn Radius (blocks) that bounds both spawn access and glide eligibility. `/spawn` and glide initiation both measure horizontal (XZ) distance (the Spawn Access Zone and the Glide Zone); height is ignored. |
| `glide.enabled` | boolean | `true` | Whether elytra glide is active around spawn. |
| `glide.multiply-value` | double | `2` | Multiplier applied to the player's facing unit vector when a glide starts, launching them at that many blocks per tick along their look direction. The launch is added to the player's current velocity and the resulting speed is capped at this value (a player already faster is not slowed). `0` disables the launch boost; the glide still starts. |
| `glide-boost.enabled` | boolean | `true` | Whether glides started inside the Glide Zone receive one sneak-triggered boost opportunity. |
| `glide-boost.boost-strength` | double | `2.0` | Multiplier applied to the player's facing unit vector when that opportunity is consumed, inside or outside the Glide Zone. |

Players inside the Glide Zone are immune to all damage except `/kill`.

---

### `start-sequence`

| Key (relative to `modules.start-sequence`) | Type | Default | Description |
|---|---|---|---|
| `has-started` | boolean | `false` | Operator-owned completion flag. `true` once the sequence has run; cleared by `/start reset`. Not migrated from the retired `data/start-sequence.yml`. |
| `countdown` | Duration | `10s` | Countdown value. The ceremony renders `countdown` down through `1`, one number per second, then the start title one second later. |
| `initial-border-size` | double | `50.0` | World border diameter at game start (blocks). |
| `target-border-size` | double | `30000000.0` | World border diameter the border jumps to once phase 1 finishes (blocks). |
| `phase1-distance` | double | `5000.0` | World border diameter reached by the slow first phase (blocks). |
| `phase1-speed` | double | `20.0` | Expansion speed of the first phase, in blocks per second of border diameter. |

Durations accept the suffixes `ms` (milliseconds), `t` (ticks, 20 ticks = 1 second), `s`, `m`, `h`, and `d`. The border expands in two phases. Phase 1 is one `WorldBorder.changeSize(phase1-distance, ticks)` from the current size at `phase1-speed` blocks/s (the Duration is converted to ticks only at the Bukkit boundary). When Paper reports that move finished (`WorldBorderBoundsChangeFinishEvent` at `phase1-distance`) while the season is started, the plugin sets the size to `target-border-size` instantly on the next tick (setting it inside the event itself would be overwritten by Paper). If `phase1-distance` is not between the current size and the target, phase 1 is skipped and the border jumps straight to the target. The plugin keeps no phase or timestamp state; Paper persists the in-progress phase 1 move across a graceful restart and resumes it, and the finish event then triggers the jump. Presentation: the countdown title stays for 2 seconds and plays an experience-orb pickup sound, and the start title carries a subtitle and plays a goat-horn sound for 4 seconds.

---

### `status`

| Key (relative to `modules.status`) | Type | Default | Description |
|---|---|---|---|
| `join-format` | String | `<gray>[<green>+<gray>]<reset> <player-prefix><name-colored><player-suffix>` | MiniMessage join announcement. Hot-reloaded. |
| `leave-format` | String | `<gray>[<red>-<gray>]<reset> <player-prefix><name-colored><player-suffix>` | MiniMessage leave announcement. Hot-reloaded. |

Both formats support the server prefix, player prefix, literal player name, and player suffix placeholders shown above. Visible player affixes receive separating spaces when missing; open prefix formatting continues onto the name. Announcements suppressed by another plugin remain suppressed.

---

### `tablist`

| Key (relative to `modules.tablist`) | Type | Default | Description |
|---|---|---|---|
| `update-interval` | Duration | `20t` (1 s) | How often the tab-list header/footer is refreshed. Changing this value requires a server restart. |
| `header` | String | Legacy Kreiscraft banner + `Playtime: %playtime%` | MiniMessage string rendered as the tab-list header. Supports placeholders. Hot-reloaded. |
| `footer` | String | Legacy Kreiscraft banner with `Uhrzeit: %system_time%`, `Ping: %ping%` and `Tps: %tps%` | Template rendered as the tab-list footer. Supports `%tps%`, `%ping%`, `%system_time%` and other `PlaceholderResolver` tokens. Hot-reloaded. |

The shipped `header` and `footer` defaults reproduce the classic Kreiscraft tab-list presentation: a
struck-through Kreiscraft banner with the player's playtime in the header, and the current time,
ping, TPS and a second banner in the footer. The templates are re-read on `/kreiscraft reload`;
only `update-interval` needs a restart because the shared repeating task is not rescheduled.

---

### `update-mode`

| Key (relative to `modules.update-mode`) | Type | Default | Description |
|---|---|---|---|
| `active` | boolean | `false` | Operator-owned maintenance state. Written by `/updatemode on`/`off`; read live on login and status checks. Not migrated from the retired `data/update-mode.yml`. |
| `bypass-permission` | String | `kreiscraft.updatemode.bypass` | Permission node that allows a player to stay online when update mode is activated and to join while it is active. |
| `bypass-names` | List\<String\> | `[]` | Exact player names that bypass update mode regardless of permission. |

> Players are also treated as bypassed when they are server operators. The activation and login kick messages are localisable strings in the lang files (`update-mode.kick-message`), so they support full MiniMessage formatting, including multi-line layouts.

---

### `wither`

| Key (relative to `modules.wither`) | Type | Default | Description |
|---|---|---|---|
| `max-health` | double | `600.0` | Maximum health of the custom Wither boss. |
| `attack-damage` | double | `40.0` | Attack damage dealt per hit. |
| `armor` | double | `8.0` | Armor attribute value. |
| `half-health-threshold` | double | `300.0` | Health value at which the half-health phase triggers. |
| `minion-count` | int | `4` | Number of minions spawned at the half-health phase. |
| `spawn-explosion-power` | double | `20.0` | Explosion power replacing the Wither's vanilla post-charge spawn blast. |
| `spawn-explosion-fire` | boolean | `true` | Whether the spawn explosion sets fire to nearby blocks. |
| `spawn-explosion-block-damage` | boolean | `true` | Whether the spawn explosion breaks blocks. |
| `half-health-explosion-power` | double | `4.0` | Explosion power at the half-health trigger. |
| `half-health-explosion-fire` | boolean | `true` | Whether the half-health explosion sets fire to nearby blocks. |
| `half-health-explosion-block-damage` | boolean | `true` | Whether the half-health explosion breaks blocks. |
| `death-explosion-power` | double | `20.0` | Explosion power at death. |
| `death-explosion-fire` | boolean | `true` | Whether the death explosion sets fire to nearby blocks. |
| `death-explosion-block-damage` | boolean | `true` | Whether the death explosion breaks blocks. |
| `death-boss-bar-radius` | int | `50` | Block radius within which players see the death boss bar. |

---

### `world-mgmt`

| Key (relative to `modules.world-mgmt`) | Type | Default | Description |
|---|---|---|---|
| `allow-nether` | boolean | `true` | Whether portal travel into or out of the Nether is allowed. |
| `allow-end` | boolean | `true` | Whether portal travel into or out of the End is allowed. |

Both flags are editable under **World Management** in the Server Configuration GUI and hot-reload
immediately: they are read from the live configuration root, so `/dimension` toggles also take
effect without a reload. Disabling a dimension cancels portal travel into or out of it and leaves players
already inside untouched. Command and plugin teleports (including `/world`) are not intercepted.
Existing installations that do not yet contain these keys behave as if both are `true`, and the GUI
displays that default without rewriting `config.yml`.

---

## Custom Value Types

These types are registered via `KreiscraftSerializers` (`KreiscraftSerializers.java`) and are used wherever a matching field type appears in a `@ConfigSerializable` record.

### `Duration`

Parsed by `DurationSerializer` → `Durations.parse()`. A single integer followed by a unit suffix (case-insensitive). **Compound expressions like `"1h30m"` are not supported — use a single unit.**

| Suffix | Unit |
|---|---|
| `ms` | milliseconds |
| `t` | ticks (1 tick = 50 ms) |
| `s` | seconds |
| `m` | minutes |
| `h` | hours |
| `d` | days |

Examples: `"5m"`, `"10s"`, `"1h"`, `"30d"`, `"500ms"`, `"20t"`

### `Location`

A YAML map with keys `world`, `x`, `y`, `z`, `yaw`, `pitch`. Parsed by `LocationSerializer` via `Locations.fromMap()`.

```yaml
location: { world: world, x: 0, y: 100, z: 0, yaw: 0, pitch: 0 }
```

### `Vector`

A YAML map with keys `x`, `y`, `z`. Parsed by `VectorSerializer`.

```yaml
velocity: { x: 0.0, y: 5.0, z: 0.0 }
```

### `Component`

A MiniMessage string. Parsed by `ComponentSerializer` using `MiniMessage.miniMessage().deserialize()`.

```yaml
header: "<gradient:#5555ff:#55ffff>Kreiscraft</gradient>"
```

### `Material`

A Bukkit material name string (case-insensitive, matched via `Material.matchMaterial()`).

```yaml
default-particle: HAPPY_VILLAGER
```

---

## Hot Reload

Run `/kreiscraft reload` (requires `kreiscraft.admin` permission) to hot-reload without a server restart.

**What reload does:**

1. Calls `ConfigService.reload()` — reparses `plugins/Kreiscraft/config.yml` from disk.
2. Calls `MessageService.reload()` — reloads the active lang file.
3. Calls `ModuleRegistry.reloadConfigs()` — calls `Module.onConfigReload()` on every enabled module.

**What is reloaded without restart:**

- Most core settings and most per-module keys
- Every field the Server Configuration GUI marks hot-reloadable
- `modules.effects.schedule` — the particle-emission task is cancelled and rescheduled with the new period.

**What requires a server restart:**

- `core.language` — the message service captures the server language when it is constructed; `reload` only re-reads the language trees, so a new server language needs a restart. A player's persisted language still takes precedence for output addressed to them.
- `modules.api.metrics-refresh-interval`, `verification-timeout` — these are baked into `ServerMetricsCollector` and `VerificationService` at enable time. Bind address, port, CORS origins, session cookies, heartbeat interval and HTTP async timeout changes automatically restart only the embedded Javalin server on reload; metrics and verification tuning still require a full plugin restart.
- `modules.api.stats.*` — read once when the `api` module enables; see [API statistics](#api-statistics).
- Adding or removing modules — the `enabled` flag is only evaluated at plugin startup.
- `modules.firework.custom-model-data`, `modules.firework.namespace-key` — read when the firework recipe is registered.
- `modules.tablist.update-interval` — the shared repeating task is not rescheduled on reload; header/footer templates still hot-reload.
