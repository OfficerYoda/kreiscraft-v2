---
title: Dragon Egg Guide
---

# Dragon Egg

## Gameplay and configuration

Craft a tracking compass with one compass and one dragon head (shapeless). It glows and points to
the last sampled egg location. Right-click shows `<distance> blocks away, <seconds> seconds till
next ping` in the action bar above the hotbar, without a chat prefix. Across dimensions it shows
the target dimension and countdown instead of distance. The countdown rounds remaining time up
to whole seconds and stays at zero while a due sample awaits the next polling check.
When no target is available, the needle spins. Ordinary compasses are untouched.

The first observed single egg item or placed egg becomes the gameplay egg. A creative-inventory egg
is eligible too; killing the dragon is not required. Later eggs never replace it, even after destruction.
Direct inventory possession grants Strength I and Haste II without downgrading stronger effects.
Cursor possession and eggs nested in shulkers/bundles are tracked but grant no buffs.
Tracking follows possession, drops, teleportation, falling eggs, container placement/breaking,
hopper transfers and the occupied half of double chests. Unloaded chunks/offline holders retain their
last known location without forced chunk loading. Unknown custody or destruction reports unavailable.

Every egg, tracked or not, is blocked from ender-chest insertion, including recursively nested eggs,
native clicks/shift-clicks/drags/hotbar/offhand swaps and online/offline administrative editing.
Rejection preserves source/destination and informs the actor; existing forbidden contents can be
removed. Disabling the module removes the policy from native and administrative ender chests alike.

```yaml
modules:
  dragon-egg:
    enabled: true
    ping-interval: 1m
    offline-drop-delay: 24h
```

Both durations accept **1 second through 365 days** and are exposed under Dragon Egg in Server
Configuration. Apply timing changes with `/kreiscraft reload`; activation still requires restart.
Ping changes affect subsequent samples. Drop-delay changes apply to newly created deadlines
(logout, offline transfer, or recovered online observation); already persisted deadlines stay unchanged.
For a quick disposable-world test, use `ping-interval: 5s` and `offline-drop-delay: 10s` before logout.

Tracking, compass updates, offline-return checks and direct-inventory buff scans run every
**5 seconds**, not every tick. A due ping or offline drop may therefore be processed up to
5 seconds late. Gameplay event handling is unchanged. Strength I and Haste II last **10 seconds**
(200 game ticks) and are renewed on the five-second scan. Buffs can take up to five seconds to
appear and linger up to ten seconds after dropping/nesting the egg or disabling the module.
Stronger effects and infinite/longer equal effects are preserved; shorter equal effects may be
extended while carrying the egg to keep the buff continuous.

After the configured elapsed real time, including downtime, the offline carrier's egg is returned in
barrel slot 13 at their logout block. Nested contents are removed without deleting their containers
or unrelated player data. Occupied blocks are never replaced: the nearest air block inside the world
border within 16 blocks is used. If none is available, ownership is retained and placement retries.
Returning before removal cancels the deadline. Administrative offline transfers cancel the old
deadline and give a new offline holder the configured delay from the transfer at their saved location.
Missing eggs invalidate stale custody/deadlines without claiming another egg; unreadable/ambiguous
data fails closed. Return failures do not prevent independent sampling/compass updates.
The barrel follows the normal ping schedule, not an immediate ping. Successful returns broadcast
server-wide, log UTC time/dimension/world UUID/actual coordinates to console, and leave a deferred
red login message with the actual barrel coordinates for the previous carrier.

## Persistence and recovery

Identity, custody, location, samples, offline deadlines and notifications live in
`plugins/Kreiscraft/data/dragon-egg.yml` (Activity Data), auto-saved and flushed at shutdown.
`DESTROYED` permanently retires that egg, so new eggs receive neither tracking nor carrier buffs.
An intentional manual reset is supported: **stop the server, remove `data/dragon-egg.yml`, then
restart**. The first eligible egg observed afterward becomes the new gameplay egg; there is no
reset command or automatic replacement. Do not reset while an offline-return journal is pending:
deleting it would discard recoverable ownership and could lose or duplicate the egg.

`DragonEggTracker` is the published identity/location seam. Reuse `isTrackedEgg`,
`containsTrackedEgg`, `claimContained`, `holdsTrackedEgg`, `observeInventory`, custody transitions
and `ping`. Shared `ItemContents.any`/`editFirst` traverse native containers and write copied
metadata back through all ancestors. Discovery uses loaded-chunk lifecycle and inventory events,
not periodic whole-world scans or forced loads.

`DragonEggOfflineReturn` uses `OfflinePlayerDataEditor.openForEdit` and journals
PREPARED → REMOVED → normal container custody. The journal holds the exact serialized egg,
chosen block, player-file digests and transaction token. Configuration/login reservations exclude
live inventory loads from offline commits. Atomic, fsynced Activity Data precedes removal;
a fsynced player replacement precedes placement. Paper chunk flushing, fsync and actual region-NBT
read-back precede releasing journal custody. Pending barrels cannot be opened, broken, burned,
exploded or drained by hoppers.

An ambiguously changed player file or altered journal barrel preserves the journal and blocks
carrier login until an administrator reconciles the evidence. **Stop the server before reconciliation;
do not delete the journal or blindly restore a backup.** Staged writes and original backups remain
available for diagnosis. Disk/controller failures violating fsync, external world/player restoration,
other plugins overriding cancellations and edits while this module is disabled are outside the guarantee.

Broadcasts are **at-most-once**: a crash after the durable completion claim but before chat delivery
can omit the broadcast, never replay it. Login notifications remain pending until send succeeds;
a crash before acknowledgement may repeat them. A hard crash while the holder is online uses the
last durably saved online observation/location, not an invented crash timestamp. Explicit logout
and graceful shutdown record their real deadline.

## Acceptance checks

Runnable checks: `./gradlew test --tests '*DragonEgg*Test' --tests '*InvseeGuiTest'`.
Native inventory/region checks: `./gradlew testNms --tests '*NmsPlayerDataCodecTest'`.
**Live Paper gameplay/fault-injection acceptance has not been completed.** MockBukkit tests cover
event and destination-update boundaries, not real client needle rendering or vanilla physics ordering.
Use a disposable Paper world, never live data:

- Acquire one creative egg after startup; verify direct buffs and compass tracking. Craft and
  right-click in both hands/dimensions. Verify prefix-free action-bar distance/countdown (no chat),
  glint, unavailable spinning, configured ping delay, five-second scans and ten-second buff leases,
  and unchanged ordinary compasses. Teleport the egg; let it fall onto a torch; pick up/drop/die.
- Unload/reload its chunk and restart with an offline holder. Destroy the tracked egg and verify
  another egg is not selected. Repeat transitions with nested shulkers/bundles, hoppers and double
  chests spanning a chunk boundary. Try every native and administrative ender-chest input method;
  verify cursor/source and unrelated contents after rejection.
- Log out carrying the egg directly, in a bundle and in shulker→bundle nesting. Preserve containers,
  siblings, armor/offhand, EnderItems and unrelated player tags. Use a short configured deadline;
  restart overdue without the carrier online. Verify exactly one egg in slot 13, one normal broadcast,
  UTC/location console record, red next-login message and no early ping. A crash between completion
  and broadcast may omit chat as documented above.
- Occupy the logout block; verify nearest safe fallback, unchanged occupied blocks and actual
  fallback coordinates. Fill the search radius; verify no removal/announcement until placement is safe.
- Connect during configuration/removal; concurrently save an administrative offline inventory edit.
  Verify untouched carrier inventory or completed return, never both. Break an open egg-bearing
  shulker and close its detached view; the dropped shulker remains the tracked carrier/target.
- Transfer with `/invsee` to online and different offline holders; verify cancellation/reset of deadlines
  and preserved unrelated player data. Repeat native/admin ender-chest insertion with the module disabled.
- Interrupt after journal preparation, player replacement, barrel save and completion claim; restart
  and count identity copies. Simulate player/YAML/region write failures and changed digests; verify
  retries or explicit fail-closed recovery and protected pending barrels. Verify filesystem atomic
  rename/directory fsync support and Paper region read-back on the actual server filesystem.
