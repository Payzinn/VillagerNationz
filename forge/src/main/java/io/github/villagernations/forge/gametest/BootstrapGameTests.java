package io.github.villagernations.forge.gametest;

import io.github.villagernations.forge.VillagerNationsMod;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraftforge.gametest.GameTestHolder;

@GameTestHolder(VillagerNationsMod.MOD_ID)
public final class BootstrapGameTests {
    private BootstrapGameTests() {
    }

    @GameTest(template = "empty")
    public static void bootstrapStarts(GameTestHelper helper) {
        helper.succeed();
    }
}
