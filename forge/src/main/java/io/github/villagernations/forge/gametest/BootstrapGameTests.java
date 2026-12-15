package io.github.villagernations.forge.gametest;

import io.github.villagernations.api.ApiModule;
import io.github.villagernations.core.CoreModule;
import io.github.villagernations.forge.VillagerNationsMod;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.gametest.GameTestHolder;

@GameTestHolder(VillagerNationsMod.MOD_ID)
public final class BootstrapGameTests {
    private BootstrapGameTests() {
    }

    @GameTest(template = "empty")
    public static void bootstrapStarts(GameTestHelper helper) {
        ModList mods = ModList.get();
        helper.assertTrue(mods.isLoaded(VillagerNationsMod.MOD_ID), "Villager Nations missing");
        helper.assertTrue(mods.isLoaded("guardvillagers"), "Guard Villagers missing");
        helper.assertTrue(ApiModule.packageName().equals("io.github.villagernations.api"), "API missing");
        helper.assertTrue(CoreModule.packageName().equals("io.github.villagernations.core"), "Core missing");
        helper.succeed();
    }
}
