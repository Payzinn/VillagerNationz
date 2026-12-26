package io.github.villagernations.forge;

import io.github.villagernations.api.VillagerNationsApi;
import io.github.villagernations.api.model.PlayerId;
import net.minecraftforge.event.server.ServerStoppingEvent;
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
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.MobEffectEvent;
import net.minecraftforge.event.entity.player.PlayerContainerEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.entity.player.TradeWithVillagerEvent;
import net.minecraft.server.level.ServerPlayer;
import io.github.villagernations.forge.reputation.ReputationEvents;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.monster.ZombieVillager;
import net.minecraft.world.entity.LivingEntity;
import io.github.villagernations.forge.population.Residents;
import io.github.villagernations.forge.integration.guardvillagers.GuardAdapter;
import io.github.villagernations.forge.network.BeltSync;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Mod(VillagerNationsMod.MOD_ID)
public final class VillagerNationsMod {
    // Leave room inside the 1 ms target for the final non-preemptible page and event delivery.
    private static final long DIPLOMACY_START_CUTOFF_NS = 750_000L;
    public static final String MOD_ID = "villagernations";
    private static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    private final ServerSessions sessions = new ServerSessions();

    public VillagerNationsMod(FMLJavaModLoadingContext context) {
        var settings = new ModSettings(context);
        context.getModEventBus().addListener(settings::onConfig);
        var bus = MinecraftForge.EVENT_BUS;
        BeltSync.register();
        bus.addListener((PlayerEvent.StartTracking event) -> {
            if (event.getEntity() instanceof ServerPlayer player && event.getTarget() instanceof LivingEntity mob
                    && (mob instanceof Villager || GuardAdapter.guard(mob))) {
                sessions.residents(player.server).ifPresent(r -> r.belts().tracking(player, mob));
            }
        });
        bus.addListener(EventPriority.HIGHEST, (PlayerInteractEvent.EntityInteract event) -> {
            if (event.getEntity() instanceof ServerPlayer p && event.getTarget() instanceof Villager) {
                sessions.residents(p.server).ifPresent(r -> r.guards().begin(event));
            }
        });
        bus.addListener(EventPriority.LOWEST, true, (PlayerInteractEvent.EntityInteract event) -> {
            if (event.getEntity() instanceof ServerPlayer p && event.getTarget() instanceof Villager) {
                sessions.residents(p.server).ifPresent(r -> r.guards().finish(event.getTarget(), r::convert));
            }
        });
        bus.addListener(EventPriority.LOWEST, (LivingConversionEvent.Pre event) -> {
            if (event.getEntity().level() instanceof ServerLevel level && GuardAdapter.guard(event.getEntity())
                    && event.getOutcome() == net.minecraft.world.entity.EntityType.ZOMBIE_VILLAGER) {
                sessions.residents(level.getServer()).ifPresent(r -> r.guards().infection(event.getEntity()));
            }
        });
        // ServerStartingEvent fires after spawn preparation, too late to observe its chunks.
        bus.addListener((LevelEvent.Load event) -> {
            if (event.getLevel() instanceof ServerLevel level && level.dimension().equals(Level.OVERWORLD)) {
                sessions.start(level.getServer(), settings);
            }
        });
        bus.addListener(new VillageDiscovery(sessions)::loaded);
        bus.addListener(EventPriority.LOWEST, (EntityJoinLevelEvent event) -> {
            if (event.getLevel() instanceof ServerLevel level && event.getEntity() instanceof LivingEntity mob
                    && Residents.supported(mob)) {
                sessions.residents(level.getServer()).ifPresent(r -> r.join(mob, event.loadedFromDisk(), settings.graceTicks()));
            }
        });
        bus.addListener((EntityLeaveLevelEvent event) -> {
            if (event.getLevel() instanceof ServerLevel level && event.getEntity() instanceof LivingEntity mob
                    && Residents.supported(mob)) {
                sessions.residents(level.getServer()).ifPresent(r -> r.leave(mob));
            }
        });
        bus.addListener((LivingConversionEvent.Post event) -> {
            if (event.getEntity().level() instanceof ServerLevel level) {
                sessions.residents(level.getServer()).ifPresent(r -> r.convert(event.getEntity(), event.getOutcome()));
                if (event.getEntity() instanceof ZombieVillager z && event.getOutcome() instanceof Villager v) {
                    sessions.reputation(level.getServer()).ifPresent(r -> r.cure(z, v));
                }
            }
        });
        bus.addListener(EventPriority.LOWEST, (LivingDamageEvent event) -> {
            if (Residents.supported(event.getEntity()) && event.getEntity().level() instanceof ServerLevel level) {
                sessions.reputation(level.getServer()).ifPresent(r -> r.hurt(event));
            }
        });
        bus.addListener(EventPriority.LOWEST, (LivingDeathEvent event) -> {
            if (Residents.supported(event.getEntity()) && event.getEntity().level() instanceof ServerLevel level) {
                // Do not infer death in the census before Guard Villagers can convert the original.
                if (GuardAdapter.guard(event.getEntity())) sessions.find(level.getServer()).ifPresent(r ->
                    r.populationStore().entity(event.getEntity().getUUID()).ifPresent(row ->
                        r.guards().ifPresent(g -> g.absent(row.id()))));
                sessions.reputation(level.getServer()).ifPresent(r -> r.death(event));
            }
        });
        bus.addListener(EventPriority.LOWEST, (PlayerInteractEvent.EntityInteract event) -> {
            if (event.getEntity() instanceof ServerPlayer p && event.getTarget() instanceof Villager) {
                sessions.reputation(p.server).ifPresent(r -> r.interact(event));
            }
        });
        bus.addListener((PlayerContainerEvent.Open event) -> {
            if (event.getEntity() instanceof ServerPlayer p) sessions.reputation(p.server).ifPresent(r -> r.opened(event));
        });
        bus.addListener((TradeWithVillagerEvent event) -> {
            if (event.getEntity() instanceof ServerPlayer p) sessions.reputation(p.server).ifPresent(r -> r.trade(event));
        });
        bus.addListener((MobEffectEvent.Added event) -> {
            if (event.getEntity() instanceof ServerPlayer p) sessions.reputation(p.server).ifPresent(r -> r.victory(event, settings.graceTicks()));
        });
        bus.addListener((TickEvent.ServerTickEvent event) -> {
            if (event.phase == TickEvent.Phase.END) {
                var server = event.getServer();
                sessions.reputation(server).ifPresent(ReputationEvents::endTick);
                sessions.residents(server).ifPresent(r ->
                    r.tick(server.overworld(), settings.graceTicks(), settings.retryTicks()));
                sessions.find(server).ifPresent(r -> {
                    TerritorySurvey.tick(server.overworld(), r, settings);
                    long started = System.nanoTime();
                    r.updateDiplomacy(() -> System.nanoTime() - started < DIPLOMACY_START_CUTOFF_NS);
                });
            }
        });
        bus.addListener((PlayerEvent.PlayerLoggedOutEvent event) -> releaseTarget(event));
        bus.addListener((PlayerEvent.PlayerChangedDimensionEvent event) -> releaseTarget(event));
        bus.addListener((ServerStoppingEvent event) -> sessions.find(event.getServer())
            .flatMap(WorldRuntime::guards).ifPresent(g -> g.stopping()));
        bus.addListener((ServerStoppedEvent event) -> sessions.stop(event.getServer()));
        bus.addListener((RegisterCommandsEvent event) ->
            Diagnostics.register(event.getDispatcher(), sessions, settings));
        LOGGER.info("Villager Nations initialized");
    }

    private void releaseTarget(PlayerEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            sessions.find(player.server).flatMap(WorldRuntime::guards)
                .ifPresent(g -> g.disconnected(new PlayerId(player.getUUID())));
        }
    }

    /** Server-thread lookup for trusted integrations. Empty outside a healthy server session. */
    public static Optional<VillagerNationsApi> api(MinecraftServer server) {
        return runtime(server).map(WorldRuntime::queries);
    }

    static Optional<WorldRuntime> runtime(MinecraftServer server) {
        return ModList.get().<VillagerNationsMod>getModObjectById(MOD_ID)
            .flatMap(mod -> mod.sessions.find(server));
    }
}
