package de.kreiscraft.modules.api.stats;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.papermc.paper.advancement.AdvancementDisplay;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import org.bukkit.NamespacedKey;
import org.bukkit.advancement.Advancement;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerAdvancementDoneEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.junit.jupiter.api.Test;

class EventRecorderTest {

    private static final UUID ALICE = new UUID(0, 1);
    private static final UUID BOB = new UUID(0, 2);
    private static final Instant NOW = Instant.parse("2026-12-14T10:00:00Z");

    private final List<NewActivityEvent> recorded = new ArrayList<>();
    private final EventRecorder recorder = new EventRecorder(recorded::add, Clock.fixed(NOW, ZoneOffset.UTC));

    private static Player player(UUID uuid, String name) {
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(uuid);
        when(player.getName()).thenReturn(name);
        return player;
    }

    private static DamageSource damage(String type, Entity cause) {
        DamageType damageType = mock(DamageType.class);
        when(damageType.getKey()).thenReturn(NamespacedKey.minecraft(type));
        DamageSource source = mock(DamageSource.class);
        when(source.getDamageType()).thenReturn(damageType);
        when(source.getCausingEntity()).thenReturn(cause);
        return source;
    }

    private static PlayerDeathEvent death(Player victim, String message, DamageSource source) {
        PlayerDeathEvent event = mock(PlayerDeathEvent.class);
        when(event.getPlayer()).thenReturn(victim);
        when(event.deathMessage()).thenReturn(message == null ? null : Component.text(message));
        when(event.getDamageSource()).thenReturn(source);
        return event;
    }

    private static Player killerHolding(Player killer, ItemStack item) {
        PlayerInventory inventory = mock(PlayerInventory.class);
        when(inventory.getItemInMainHand()).thenReturn(item);
        when(killer.getInventory()).thenReturn(inventory);
        return killer;
    }

    @Test
    void listenersRunAtMonitorAndIgnoreCancelledEvents() throws Exception {
        for (String method : new String[] {"onDeath", "onAdvancement"}) {
            var handler = java.util.Arrays.stream(EventRecorder.class.getDeclaredMethods())
                    .filter(m -> m.getName().equals(method)).findFirst().orElseThrow()
                    .getAnnotation(EventHandler.class);
            assertThat(handler.priority()).as(method).isEqualTo(EventPriority.MONITOR);
            assertThat(handler.ignoreCancelled()).as(method).isTrue();
        }
    }

    @Test
    void deathStripsThePlayerNameAndRecordsCauseAndKiller() {
        Entity creeper = mock(Entity.class);
        when(creeper.getName()).thenReturn("Creeper");

        recorder.onDeath(death(player(ALICE, "Alice"), "Alice was blown up by Creeper",
                damage("explosion", creeper)));

        assertThat(recorded).containsExactly(new NewActivityEvent(ActivityEvent.DEATH, NOW.toEpochMilli(), ALICE, null,
                "was blown up by Creeper", new EventData("explosion", "Creeper", null, null)));
    }

    @Test
    void deathWithoutAKillingEntityHasNoKillerName() {
        recorder.onDeath(death(player(ALICE, "Alice"), "Alice fell from a high place", damage("fall", null)));

        assertThat(recorded).singleElement().satisfies(e -> {
            assertThat(e.text()).isEqualTo("fell from a high place");
            assertThat(e.data()).isEqualTo(new EventData("fall", null, null, null));
        });
    }

    @Test
    void deathStripsATeamDecoratedDisplayNameToo() {
        Player alice = player(ALICE, "Alice");
        when(alice.displayName()).thenReturn(Component.text("[Red] Alice"));

        recorder.onDeath(death(alice, "[Red] Alice drowned", damage("drown", null)));

        assertThat(recorded.getFirst().text()).isEqualTo("drowned");
    }

    @Test
    void deathWithoutAMessageStillRecordsAGenericSentence() {
        recorder.onDeath(death(player(ALICE, "Alice"), null, damage("generic", null)));

        assertThat(recorded.getFirst().text()).isEqualTo("died");
    }

    @Test
    void pvpDeathRecordsBothADeathAndAPvpKill() {
        Player alice = player(ALICE, "Alice");
        Player bob = killerHolding(player(BOB, "Bob"), swordNamed("Diamond Sword"));
        when(alice.getKiller()).thenReturn(bob);

        recorder.onDeath(death(alice, "Alice was slain by Bob", damage("player_attack", bob)));

        assertThat(recorded).hasSize(2);
        NewActivityEvent death = recorded.get(0);
        assertThat(death.type()).isEqualTo(ActivityEvent.DEATH);
        assertThat(death.subject()).isEqualTo(ALICE);
        assertThat(death.data().killerName()).isEqualTo("Bob");
        NewActivityEvent kill = recorded.get(1);
        assertThat(kill).isEqualTo(new NewActivityEvent(ActivityEvent.PVP_KILL, NOW.toEpochMilli(), BOB, ALICE,
                "slew Alice with Diamond Sword", new EventData(null, null, "Diamond Sword", null)));
    }

    @Test
    void pvpKillWithEmptyHandsUsesTheBareHandsWeapon() {
        Player alice = player(ALICE, "Alice");
        ItemStack air = mock(ItemStack.class);
        when(air.isEmpty()).thenReturn(true);
        Player bob = killerHolding(player(BOB, "Bob"), air);
        when(alice.getKiller()).thenReturn(bob);

        recorder.onDeath(death(alice, "Alice was slain by Bob", damage("player_attack", bob)));

        assertThat(recorded.get(1).text()).isEqualTo("slew Alice with their bare hands");
        assertThat(recorded.get(1).data().weapon()).isEqualTo("their bare hands");
    }

    @Test
    void aSelfKillIsNotAPvpKill() {
        Player alice = player(ALICE, "Alice");
        when(alice.getKiller()).thenReturn(alice);

        recorder.onDeath(death(alice, "Alice died", damage("generic", null)));

        assertThat(recorded).extracting(NewActivityEvent::type).containsExactly(ActivityEvent.DEATH);
    }

    @Test
    void announcedAdvancementsAreRecordedByFrame() {
        assertAdvancement(AdvancementDisplay.Frame.TASK, "has made the advancement Diamonds!", "task");
        assertAdvancement(AdvancementDisplay.Frame.GOAL, "has reached the goal Diamonds!", "goal");
        assertAdvancement(AdvancementDisplay.Frame.CHALLENGE, "has completed the challenge Diamonds!", "challenge");
    }

    @Test
    void advancementsThatDoNotAnnounceThemselvesAreSkipped() {
        PlayerAdvancementDoneEvent event = advancementEvent(AdvancementDisplay.Frame.TASK, false);

        recorder.onAdvancement(event);

        assertThat(recorded).isEmpty();
    }

    @Test
    void advancementsWithoutADisplayAreSkipped() {
        PlayerAdvancementDoneEvent event = advancementEvent(AdvancementDisplay.Frame.TASK, true);
        when(event.getAdvancement().getDisplay()).thenReturn(null);

        recorder.onAdvancement(event);

        assertThat(recorded).isEmpty();
    }

    private void assertAdvancement(AdvancementDisplay.Frame frame, String text, String frameName) {
        recorded.clear();

        recorder.onAdvancement(advancementEvent(frame, true));

        assertThat(recorded).containsExactly(new NewActivityEvent(ActivityEvent.ADVANCEMENT, NOW.toEpochMilli(), ALICE,
                null, text, new EventData(null, null, null,
                        new ActivityEvent.Advancement("story/mine_diamond", "Diamonds!", frameName))));
    }

    private static PlayerAdvancementDoneEvent advancementEvent(AdvancementDisplay.Frame frame, boolean announced) {
        AdvancementDisplay display = mock(AdvancementDisplay.class);
        when(display.title()).thenReturn(Component.text("Diamonds!"));
        when(display.frame()).thenReturn(frame);
        Advancement advancement = mock(Advancement.class);
        when(advancement.getKey()).thenReturn(NamespacedKey.minecraft("story/mine_diamond"));
        when(advancement.getDisplay()).thenReturn(display);
        Player alice = player(ALICE, "Alice");
        PlayerAdvancementDoneEvent event = mock(PlayerAdvancementDoneEvent.class);
        when(event.getPlayer()).thenReturn(alice);
        when(event.getAdvancement()).thenReturn(advancement);
        Component message = announced ? Component.text("Alice has made the advancement") : null;
        when(event.message()).thenReturn(message);
        return event;
    }

    private static ItemStack swordNamed(String name) {
        ItemStack item = mock(ItemStack.class);
        when(item.isEmpty()).thenReturn(false);
        when(item.effectiveName()).thenReturn(Component.text(name));
        return item;
    }
}
