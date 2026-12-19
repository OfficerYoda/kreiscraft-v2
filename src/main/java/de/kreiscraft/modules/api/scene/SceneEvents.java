package de.kreiscraft.modules.api.scene;

import de.kreiscraft.core.scheduler.Scheduler;
import de.kreiscraft.modules.api.dto.PlayerState;
import de.kreiscraft.modules.api.stats.ActivityEvent;
import de.kreiscraft.modules.api.stats.StatsService;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.entity.Creeper;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.entity.minecart.ExplosiveMinecart;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityResurrectEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerLevelChangeEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/** Main-thread scene state and qualified presentation events, not a raw event bus. */
public final class SceneEvents implements Listener {
    public record Message(int version, String type, String occurredAt, Object data) {
    }

    private final Server server;
    private final Scheduler scheduler;
    private final Map<UUID, PlayerState> states = new HashMap<>();
    private volatile Predicate<UUID> eligible = id -> true;
    private volatile Consumer<Message> sink;
    private volatile BooleanSupplier subscribers = () -> false;
    private boolean statesSynced;
    private Scheduler.Task stateTask;
    private Scheduler.Task snapshotTask;
    private int generation;

    public SceneEvents(Server server, Scheduler scheduler) {
        this.server = server;
        this.scheduler = scheduler;
    }

    public void start(Consumer<Message> consumer) {
        start(consumer, () -> true);
    }

    public void start(Consumer<Message> consumer, BooleanSupplier hasSubscribers) {
        stop();
        sink = consumer;
        subscribers = hasSubscribers;
        if (hasSubscribers.getAsBoolean()) {
            syncStates();
        }
        // ponytail: O(online players) each tick catches plugin-driven state changes too;
        // skipped completely while no subscribers are connected.
        stateTask = scheduler.runRepeating(Duration.ofMillis(50), Duration.ofMillis(50), this::refresh);
        snapshotTask = scheduler.runRepeating(Duration.ofSeconds(30), Duration.ofSeconds(30), () -> {
            if (isActive()) {
                sink.accept(snapshot());
            }
        });
    }

    public void stop() {
        generation++;
        sink = null;
        subscribers = () -> false;
        statesSynced = false;
        if (stateTask != null) {
            stateTask.cancel();
        }
        if (snapshotTask != null) {
            snapshotTask.cancel();
        }
        states.clear();
    }

    private boolean isActive() {
        return sink != null && subscribers.getAsBoolean();
    }

    private void syncStates() {
        states.clear();
        for (Player p : server.getOnlinePlayers()) {
            states.put(p.getUniqueId(), PlayerState.snapshot(p));
        }
        statesSynced = true;
    }

    /**
     * Streams every stored activity event as an {@code activity} message. The listener is called on
     * the stats writer thread; delivery hops onto the main thread like the other scene messages.
     */
    public void followActivity(StatsService stats, Scheduler mainThread) {
        eligible = stats::isEligible;
        stats.addEventListener(event -> {
            if (isActive()) {
                mainThread.runOnMain(() -> activity(event));
            }
        });
    }

    /**
     * Main thread only. Sends a stored event, unless one of its players is currently vanished or no
     * longer eligible for stats (hidden, excluded or banned), which can change after the insert.
     */
    void activity(ActivityEvent event) {
        if (!isActive() || !eligible.test(UUID.fromString(event.playerId())) || vanished(event.playerId())
                || event.victim() != null && (!eligible.test(UUID.fromString(event.victim().playerId()))
                        || vanished(event.victim().playerId()))) {
            return;
        }
        sink.accept(new Message(1, "activity", event.at(), event));
    }

    private boolean vanished(String playerId) {
        Player player = server.getPlayer(UUID.fromString(playerId));
        return player != null && PlayerState.snapshot(player).isInvisible();
    }

    public Message snapshot() {
        long time = server.getWorlds().stream().filter(w -> w.getEnvironment() == World.Environment.NORMAL)
                .findFirst().map(World::getTime).orElse(0L);
        Collection<? extends Player> online = server.getOnlinePlayers();
        List<PlayerState> players = new ArrayList<>(online.size());
        boolean resync = sink != null && !statesSynced;
        if (resync) {
            states.clear();
        }
        for (Player p : online) {
            PlayerState state = PlayerState.snapshot(p);
            players.add(state);
            if (resync) {
                states.put(p.getUniqueId(), state);
            }
        }
        if (resync) {
            statesSynced = true;
        }
        return message("scene_snapshot", Map.of("overworldTimeTicks", time, "players", List.copyOf(players)));
    }

    private void refresh() {
        if (!isActive()) {
            if (statesSynced) {
                states.clear();
                statesSynced = false;
            }
            return;
        }
        if (!statesSynced) {
            syncStates();
            return;
        }
        for (Player player : server.getOnlinePlayers()) {
            update(player);
        }
    }

    private PlayerState update(Player player) {
        PlayerState current = PlayerState.snapshot(player);
        PlayerState previous = states.put(player.getUniqueId(), current);
        if (!current.equals(previous)) {
            emit("player_state_changed", Map.of("player", current));
            if (!current.isInvisible() && previous != null) {
                if (current.isPumpkinWorn() && !previous.isPumpkinWorn()) {
                    emit("pumpkin_equipped", Map.of("player", current));
                }
                if (!current.fireState().equals(previous.fireState())
                        || (previous.isInvisible() && !current.fireState().equals("none"))) {
                    emit("fire_state_changed", Map.of("player", current, "state", current.fireState()));
                }
            }
        }
        return current;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        if (!isActive()) {
            return;
        }
        PlayerState player = PlayerState.snapshot(event.getPlayer());
        states.put(event.getPlayer().getUniqueId(), player);
        if (!player.isInvisible()) {
            emit("player_joined", Map.of("player", player));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        if (!isActive()) {
            return;
        }
        PlayerState player = states.remove(event.getPlayer().getUniqueId());
        if (player != null && !PlayerState.snapshot(event.getPlayer()).isInvisible()) {
            emit("player_left", ref(player));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent event) {
        if (event.isCancelled() || !(event.getEntity() instanceof Player victim)) {
            return;
        }
        afterOutcome(() -> {
            if (event.isCancelled() || !victim.isOnline()) {
                return;
            }
            PlayerState player = update(victim);
            if (player.isInvisible()) {
                return;
            }
            double damage = event.getFinalDamage();
            var damager = event.getDamager();
            Player attacker = damager instanceof Player p ? p
                    : damager instanceof Projectile projectile && projectile.getShooter() instanceof Player p ? p
                            : null;
            if (attacker != null && damage >= 4) {
                PlayerState attacking = PlayerState.snapshot(attacker);
                if (!attacking.isInvisible()) {
                    emit("damage", Map.of("attacker", ref(attacking), "victim", ref(player), "finalDamage", damage));
                }
            } else if (damage >= 1 && damager instanceof Creeper) {
                emit("creeper_damage", Map.of("player", player, "finalDamage", damage));
            } else if (damage >= 1 && (damager instanceof TNTPrimed || damager instanceof ExplosiveMinecart)) {
                emit("tnt_damage", Map.of("player", player, "finalDamage", damage));
            }
        });
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDeath(PlayerDeathEvent event) {
        if (!event.isCancelled()) {
            afterOutcome(() -> {
                if (!event.isCancelled()) {
                    present("death", event.getPlayer());
                }
            });
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onResurrect(EntityResurrectEvent event) {
        if (!event.isCancelled() && event.getEntity() instanceof Player player && event.getHand() != null) {
            afterOutcome(() -> {
                if (!event.isCancelled() && !player.isDead()) {
                    present("totem_used", player);
                }
            });
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onConsume(PlayerItemConsumeEvent event) {
        if (event.isCancelled()) {
            return;
        }
        afterOutcome(() -> {
            if (event.isCancelled() || !event.getPlayer().isOnline()) {
                return;
            }
            PlayerState player = update(event.getPlayer());
            if (player.isInvisible()) {
                return;
            }
            Material item = event.getItem().getType();
            if (item == Material.POTION) {
                emit("potion_drank", Map.of("player", player));
            } else if (item.isEdible()) {
                String kind = item == Material.GOLDEN_APPLE || item == Material.ENCHANTED_GOLDEN_APPLE
                        ? "golden_apple"
                        : "food";
                emit("food_eaten", Map.of("player", player, "kind", kind));
            }
        });
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onLevel(PlayerLevelChangeEvent event) {
        afterOutcome(() -> {
            Player player = event.getPlayer();
            if (!player.isOnline()) {
                return;
            }
            PlayerState current = update(player);
            if (!current.isInvisible()) {
                int end = Math.min(event.getNewLevel(), current.level());
                for (int level = (event.getOldLevel() / 10 + 1) * 10; level <= end; level += 10) {
                    emit("level_milestone_reached", Map.of("player", current, "level", level));
                }
            }
        });
    }

    private void present(String type, Player player) {
        if (player.isOnline()) {
            PlayerState state = update(player);
            if (!state.isInvisible()) {
                emit(type, Map.of("player", state));
            }
        }
    }

    private void afterOutcome(Runnable action) {
        if (isActive()) {
            int scheduledGeneration = generation;
            scheduler.runLater(Duration.ofMillis(50), () -> {
                if (isActive() && generation == scheduledGeneration) {
                    action.run();
                }
            });
        }
    }

    private void emit(String type, Object data) {
        if (isActive()) {
            sink.accept(message(type, data));
        }
    }

    private static Message message(String type, Object data) {
        return new Message(1, type, Instant.now().toString(), data);
    }

    private static Map<String, String> ref(PlayerState player) {
        return Map.of("playerId", player.playerId(), "playerName", player.playerName());
    }
}
