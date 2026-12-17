package de.kreiscraft.modules.api.stats;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Set;
import org.bukkit.advancement.Advancement;
import org.bukkit.advancement.AdvancementProgress;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

class OnlineAdvancementWiperTest {

    @Test
    void revokesEveryAwardedCriterionOfEveryAdvancement() {
        Advancement first = mock(Advancement.class);
        Advancement second = mock(Advancement.class);
        AdvancementProgress firstProgress = mock(AdvancementProgress.class);
        AdvancementProgress secondProgress = mock(AdvancementProgress.class);
        when(firstProgress.getAwardedCriteria()).thenReturn(Set.of("a", "b"));
        when(secondProgress.getAwardedCriteria()).thenReturn(Set.of());
        Player player = mock(Player.class);
        when(player.getAdvancementProgress(first)).thenReturn(firstProgress);
        when(player.getAdvancementProgress(second)).thenReturn(secondProgress);

        new OnlineAdvancementWiper(() -> List.of(first, second).iterator()).wipe(player);

        verify(firstProgress).revokeCriteria("a");
        verify(firstProgress).revokeCriteria("b");
        verify(secondProgress, never()).revokeCriteria(org.mockito.ArgumentMatchers.anyString());
    }
}
