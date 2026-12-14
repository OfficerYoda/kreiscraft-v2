package de.kreiscraft.modules.api.stats;

import static org.assertj.core.api.Assertions.assertThat;

import org.bukkit.Material;
import org.bukkit.Statistic;
import org.bukkit.entity.EntityType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

class OnlineStatWiperTest {

    private ServerMock server;
    private PlayerMock alice;
    private PlayerMock bob;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        alice = server.addPlayer("Alice");
        bob = server.addPlayer("Bob");
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    void zeroesUntypedBlockItemAndEntityStatistics() {
        alice.setStatistic(Statistic.DEATHS, 3);
        alice.setStatistic(Statistic.WALK_ONE_CM, 5_000);
        alice.setStatistic(Statistic.MINE_BLOCK, Material.STONE, 40);
        alice.setStatistic(Statistic.USE_ITEM, Material.BREAD, 5);
        alice.setStatistic(Statistic.CRAFT_ITEM, Material.STICK, 8);
        alice.setStatistic(Statistic.PICKUP, Material.DIRT, 12);
        alice.setStatistic(Statistic.KILL_ENTITY, EntityType.ZOMBIE, 7);
        alice.setStatistic(Statistic.ENTITY_KILLED_BY, EntityType.CREEPER, 2);

        new OnlineStatWiper().wipe(alice);

        assertThat(alice.getStatistic(Statistic.DEATHS)).isZero();
        assertThat(alice.getStatistic(Statistic.WALK_ONE_CM)).isZero();
        assertThat(alice.getStatistic(Statistic.MINE_BLOCK, Material.STONE)).isZero();
        assertThat(alice.getStatistic(Statistic.USE_ITEM, Material.BREAD)).isZero();
        assertThat(alice.getStatistic(Statistic.CRAFT_ITEM, Material.STICK)).isZero();
        assertThat(alice.getStatistic(Statistic.PICKUP, Material.DIRT)).isZero();
        assertThat(alice.getStatistic(Statistic.KILL_ENTITY, EntityType.ZOMBIE)).isZero();
        assertThat(alice.getStatistic(Statistic.ENTITY_KILLED_BY, EntityType.CREEPER)).isZero();
    }

    @Test
    void onlyTheGivenPlayerIsWiped() {
        alice.setStatistic(Statistic.DEATHS, 3);
        bob.setStatistic(Statistic.DEATHS, 4);

        new OnlineStatWiper().wipe(alice);

        assertThat(alice.getStatistic(Statistic.DEATHS)).isZero();
        assertThat(bob.getStatistic(Statistic.DEATHS)).isEqualTo(4);
    }

    @Test
    void wipingAnAlreadyEmptyPlayerAndWipingTwiceIsFine() {
        OnlineStatWiper wiper = new OnlineStatWiper();
        alice.setStatistic(Statistic.JUMP, 9);

        wiper.wipe(alice);
        wiper.wipe(alice);
        wiper.wipe(bob);

        assertThat(alice.getStatistic(Statistic.JUMP)).isZero();
    }
}
