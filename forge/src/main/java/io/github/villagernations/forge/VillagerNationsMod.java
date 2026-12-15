package io.github.villagernations.forge;

import net.minecraftforge.fml.common.Mod;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Mod(VillagerNationsMod.MOD_ID)
public final class VillagerNationsMod {
    public static final String MOD_ID = "villagernations";
    private static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    public VillagerNationsMod() {
        LOGGER.info("Villager Nations initialized");
    }
}
