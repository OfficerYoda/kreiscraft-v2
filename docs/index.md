---
title: Kreiscraft Documentation
---

Documentation for the Kreiscraft Paper plugin — a single-JAR replacement for the previous standalone plugins, maintained by the two developer-admins of kreiscraft.de.

Organised according to the [Diátaxis](https://diataxis.fr/) framework. Pick the section that matches what you need to do.

---

## Tutorials — learning by doing

Start here if you are setting up the project for the first time or building something new.

| Document | What you will do |
|----------|-----------------|
| [Getting Started](/tutorials/getting-started/) | Clone → build → run a local Paper server and verify configured modules load |
| [Your First Module](/tutorials/your-first-module/) | Build a minimal end-to-end module with config, listener, and lang keys |
| [Writing a Command](/tutorials/writing-a-command/) | Build a Brigadier command using `CommandRegistrar`, step by step |

---

## How-to Guides — solving specific problems

Terse recipes. You know what you want to do; these tell you how.

| Document | Problem it solves |
|----------|-------------------|
| [Add a New Module](/how-to/add-a-new-module/) | Checklist: class → config → lang → register → permissions |
| [Enable or Disable a Module](/how-to/enable-or-disable-a-module/) | Flip `modules.<id>.enabled` in config; understand when a restart is required |
| [Persist Module State](/how-to/persist-module-state/) | Use `DataFile<T>` for dirty-tracked, auto-saved YAML state |
| [Add and Use Messages](/how-to/add-and-use-messages/) | Add lang keys, send MiniMessage text, use placeholders |
| [Reload Configuration](/how-to/reload-configuration/) | Use `/kreiscraft reload`; propagate config to consumers with a `Supplier` |
| [Configure the HTTP API](/how-to/configure-the-http-api/) | Enable the `api` module, set port/CORS, understand the linking flow |
| [Write Tests](/how-to/write-tests/) | Unit tests, MockBukkit listener tests, Javalin route tests, lang parity |

---

## Reference — look things up

Precise, complete descriptions of the system's components.

| Document | What it covers |
|----------|---------------|
| [Module Catalog](/reference/module-catalog/) | All 26 modules: purpose, dependencies, services, and events |
| [The Shattered Crown](/shattered-crown/) | Opt-in main-End encounter: setup, fixed mixed-gear profile, mechanics, and validation limits |
| [Shattered Crown Hunt](/shattered-crown-hunt/) | Attack geometry, warnings, temporary hazards, and supported-Paper melee windows |
| [Shattered Crown Lifecycle](/shattered-crown-lifecycle/) | Configuration snapshots, abort/retry, and stale-artifact recovery |
| [Shattered Crown Live Validation](/shattered-crown-validation/) | Exact supported-Paper combat, lifecycle, reward, and representative multiplayer acceptance steps |
| [Commands and Permissions](/reference/commands-and-permissions/) | Every command, alias, permission node, and default |
| [Configuration](/reference/configuration/) | Every `config.yml` key — core and per-module — with types and defaults |
| [HTTP and WebSocket API](/reference/http-api/) | All 17 HTTP endpoints, the `/chat` and `/events` WebSocket protocols, the account-linking flow |
| [OpenAPI specification](/reference/openapi.yaml) | Machine-readable contract for the HTTP API |
| [SDK Reference](/reference/sdk/) | `Module`, `ModuleContext`, `ServiceRegistry`, `EventBus`, `CommandRegistrar`, `Scheduler`, `MessageService`, `DataFile`, and more |
| [Module Template](/reference/module-template/) | Copy-paste scaffold: module class, config, data file, listener, command, snippets for config/plugin.yml/lang |

---

## Explanation — understanding why

Background reading. Useful when something feels surprising or when you need to make a design-level decision.

| Document | What it explains |
|----------|-----------------|
| [Architecture Overview](/explanation/architecture/) | Core concepts, codebase areas, module lifecycle, dependencies, services, events, and hot reload |
| [Design Decisions](/explanation/design-decisions/) | Eight ADRs covering: single Gradle project, no DI framework, Brigadier commands, embedded Javalin, `DataFile` vs config, live config propagation, Java 25 + `-Werror`, `ChatBridge` decoupling |

---

## Quick links

- Main README: [Forgejo repository](https://forgejo.officeryoda.dev/OfficerYoda/kreiscraft-java)
- Source entry point: `src/main/java/de/kreiscraft/Kreiscraft.java`
- Composition root: `src/main/java/de/kreiscraft/KreiscraftBootstrap.java`
- Default config: `src/main/resources/config.yml`
- Default lang: `src/main/resources/lang/en.yml`
