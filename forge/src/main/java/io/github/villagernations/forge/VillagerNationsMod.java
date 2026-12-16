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
import io.github.villagernations.forge.discovery.TerritorySurvey;
import io.github.villagernations.forge.discovery.VillageDiscovery;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.event.entity.living.LivingConversionEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.monster.ZombieVillager;
import net.minecraft.world.entity.LivingEntity;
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
        // ServerStartingEvent fires after spawn preparation, too late to observe its chunks.
        bus.addListener((LevelEvent.Load event) -> {
            if (event.getLevel() instanceof ServerLevel level && level.dimension().equals(Level.OVERWORLD)) {
                sessions.start(level.getServer());
            }
        });
        bus.addListener(new VillageDiscovery(sessions)::loaded);
        bus.addListener(EventPriority.LOWEST, (EntityJoinLevelEvent event) -> {
            if (event.getLevel() instanceof ServerLevel level && event.getEntity() instanceof LivingEntity mob
                    && (mob instanceof Villager || mob instanceof ZombieVillager)) {
                sessions.residents(level.getServer()).ifPresent(r -> r.join(mob, event.loadedFromDisk(), settings.graceTicks()));
            }
        });
        bus.addListener((EntityLeaveLevelEvent event) -> {
            if (event.getLevel() instanceof ServerLevel level && event.getEntity() instanceof LivingEntity mob
                    && (mob instanceof Villager || mob instanceof ZombieVillager)) {
                sessions.residents(level.getServer()).ifPresent(r -> r.leave(mob));
            }
        });
        bus.addListener((LivingConversionEvent.Post event) -> {
            if (event.getEntity().level() instanceof ServerLevel level) {
                sessions.residents(level.getServer()).ifPresent(r -> r.convert(event.getEntity(), event.getOutcome()));
            }
        });
        bus.addListener((TickEvent.ServerTickEvent event) -> {
            if (event.phase == TickEvent.Phase.END) {
                var server = event.getServer();
                sessions.residents(server).ifPresent(r ->
                    r.tick(server.overworld(), settings.graceTicks(), settings.retryTicks()));
                sessions.find(server).ifPresent(r -> TerritorySurvey.tick(server.overworld(), r, settings));
            }
        });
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
