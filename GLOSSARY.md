# Kreiscraft

Kreiscraft provides server-wide gameplay features and player-specific preferences for the
Kreiscraft Minecraft server.

## Language

**Player Settings**:
Preferences owned by an individual player, opened through `/settings` and applied to all output
addressed to that player.
_Avoid_: Server settings, module config

**Server Configuration**:
Operator-owned settings that control the plugin and its modules. Administrators reach these from
the Player Settings GUI or its dedicated command route.
_Avoid_: Player settings

**Pending Bedrock Authorization**:
A name-based authorization for a Bedrock player who has not joined before; it becomes bound to the
player's observed UUID on first matching login.
_Avoid_: Guessed UUID, known player

**Command Message Style**:
The consistent visual roles used across command output, including ordinary text, player names,
reasons, success, warnings, and errors.
_Avoid_: Per-command colors

**Spawn Radius**:
The single configured distance from the server spawn used to bound both spawn access and glide
eligibility; its default is 50 blocks.
_Avoid_: Teleport range, glide radius

**Spawn Point**:
The exact location set by `/setspawn`. First-time joiners and bedless respawns appear precisely there, and
the spawn world's own spawn is kept in sync with it.
_Avoid_: World spawn (vanilla scatters players around it)

**Spawn Access Zone**:
The vertical cylinder centered on server spawn whose horizontal radius is the Spawn Radius. A
player must be inside this zone to use `/spawn`.
_Avoid_: Teleport range

**Glide Zone**:
The vertical cylinder centered on server spawn whose horizontal radius is the Spawn Radius, the same
shape as the Spawn Access Zone. A player
must be inside this zone to initiate spawn gliding. Players inside it take no damage (except `/kill`).
_Avoid_: Spawn access zone

**Activity Data**:
Persistent player or gameplay records produced while the server runs, such as jail entries,
positions, Bedrock identities, and anti-cheat logs.
_Avoid_: Server configuration

**Start Sequence**:
The one-time ceremony that shows a full countdown, then expands the world border slowly to a first
distance and instantly jumps it to the final size.
_Avoid_: Border phases (as plugin-owned state; Minecraft owns the slow expansion)

**Dimension Access**:
Whether portal travel into or out of the Nether or End is currently allowed. It is operator-owned
Server Configuration, editable through `/dimension` and the Server Configuration GUI, and it blocks
only portal travel.
_Avoid_: World access, world enabled

**Encounter**:
One attempt at The Shattered Crown dragon fight, ending in victory or reset.
_Avoid_: Raid instance, fight session

**Anchor**:
A destructible crystal objective whose survival shields the dragon and whose defenders must be
defeated before it can be destroyed.
_Avoid_: Shield generator, pylon

**Anchor Wave**:
A set of four independent Anchors that temporarily shields the dragon until every crystal
is destroyed. Completing a wave permanently unlocks additional attacks.
_Avoid_: Final pair, defender wave

**Roster Unit**:
A population-based allocation of a wave's defenders distributed across the Anchors.
Species proportions and Defender Group composition vary by wave.
_Avoid_: Defender count, group count

**Defender Group**:
A mounted pair or passenger tower within a Roster Unit. Every surviving member remains a defender
of the same Anchor even when the group separates.
_Avoid_: Roster Unit, extra life

**Attack Warning**:
A visible cue identifying an impending Encounter attack before it deals damage.
_Avoid_: Telegraph, attack notification

**Combat Population**:
Living Survival and Adventure players participating inside the Encounter's combat area, excluding
protected arrivals.
_Avoid_: Online population, wave population

**Scaling Population**:
Everyone connected in the managed End, including observers and players away from combat. A wave's
population is frozen when that wave starts; the opening wave instead uses everyone online server-wide
when the first player arrives in the End.
_Avoid_: Combat population, eligible targets

**Opening Grace**:
The preparation period at the start of a fresh Encounter when defenders are active but the dragon
circles without attacking.
_Avoid_: Arrival protection, attack cooldown

**Hidden Player**:
A player an operator removed from the public stats with `/stats hide`. They stay in the stats
database but appear nowhere in the stats API or the Activity Event feed until `/stats unhide`.
_Avoid_: Banned player, blocked player

**Excluded Player**:
A player listed in `modules.api.stats.exclude`. Like a Hidden Player they are stored but never
served; the difference is that the operator sets it in configuration, not with a command.
_Avoid_: Hidden player, ignored player

**Sweep**:
A pass that re-reads the vanilla statistics of every known player, online or not, in batches across
server ticks. The first sweep after startup (and the fresh one after a stats reset) must finish
before the `/records/*` endpoints stop answering `503`.
_Avoid_: Refresh, scan

**Activity Event**:
A stored, public record that a player died, killed another player, or earned an advancement,
served newest-first by `GET /records/feed` and pushed live to the web client. Events are append-only
and never trimmed.
_Avoid_: Game event, log entry

**Stats Store**:
The SQLite database `stats.db` behind the stats feature, holding players, their statistics, and
Activity Events. It lives outside `data/` and is written from a single thread.
_Avoid_: Stats file, data file
