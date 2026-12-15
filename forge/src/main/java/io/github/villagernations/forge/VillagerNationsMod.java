package io.github.villagernations.forge;

import io.github.villagernations.api.VillagerNationsApi;
import io.github.villagernations.core.application.WorldRuntime;
import io.github.villagernations.forge.bootstrap.ServerSessions;
import io.github.villagernations.forge.command.Diagnostics;
import io.github.villagernations.forge.config.ModSettings;
import java.util.Optional;
import net.minecraft.server.MinecraftServer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.server.ServerStartingEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Mod(VillagerNationsMod.MOD_ID)
public final class VillagerNationsMod {
    public static final String MOD_ID = "villagernations";
    private static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    private final ServerSessions sessions = new ServerSessions();

    public VillagerNationsMod(FMLJavaModLoadingContext context) {
        var settings = new ModSettings(context);
        context.getModEventBus().addListener(settings::onConfig);
        var bus = MinecraftForge.EVENT_BUS;
        bus.addListener((ServerStartingEvent event) -> sessions.start(event.getServer()));
        bus.addListener((ServerStoppedEvent event) -> sessions.stop(event.getServer()));
        bus.addListener((RegisterCommandsEvent event) ->
            Diagnostics.register(event.getDispatcher(), sessions, settings));
        LOGGER.info("Villager Nations initialized");
    }

    /** Server-thread lookup for trusted integrations. Empty outside a healthy server session. */
    public static Optional<VillagerNationsApi> api(MinecraftServer server) {
        return ModList.get().<VillagerNationsMod>getModObjectById(MOD_ID)
            .flatMap(mod -> mod.sessions.find(server)).map(WorldRuntime::queries);
    }
}
