package de.kreiscraft.modules.customrecipes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import org.bukkit.Material;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.ShapelessRecipe;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

class CustomRecipesTest {

    private ServerMock server;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        MockBukkit.createMockPlugin();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    void registerAll_addsQuartzBlockRecipeYieldingFourQuartz() {
        CustomRecipes.registerAll(server);

        Recipe recipe = server.getRecipe(CustomRecipes.QUARTZ_BLOCK_TO_QUARTZ);
        assertThat(recipe).isInstanceOf(ShapelessRecipe.class);
        assertThat(recipe.getResult().getType()).isEqualTo(Material.QUARTZ);
        assertThat(recipe.getResult().getAmount()).isEqualTo(4);
        assertThat(((ShapelessRecipe) recipe).getIngredientList())
                .extracting(item -> item.getType())
                .containsExactly(Material.QUARTZ_BLOCK);
    }

    @Test
    void registerAll_calledTwice_doesNotThrow() {
        assertThatCode(() -> {
            CustomRecipes.registerAll(server);
            CustomRecipes.registerAll(server);
        }).doesNotThrowAnyException();
    }

    @Test
    void unregisterAll_removesRecipe() {
        CustomRecipes.registerAll(server);
        CustomRecipes.unregisterAll(server);
        assertThat(server.getRecipe(CustomRecipes.QUARTZ_BLOCK_TO_QUARTZ)).isNull();
    }
}
