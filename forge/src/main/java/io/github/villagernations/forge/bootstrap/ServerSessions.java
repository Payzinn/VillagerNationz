package io.github.villagernations.forge.bootstrap;

import io.github.villagernations.core.application.WorldRuntime;
import io.github.villagernations.forge.persistence.RegistryData;
import io.github.villagernations.forge.population.Residents;
import io.github.villagernations.forge.population.GuardPresence;
import io.github.villagernations.forge.config.ModSettings;
import io.github.villagernations.forge.reputation.ReputationEvents;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import net.minecraft.server.MinecraftServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Owned by the mod instance. Sessions are created and released on their server threads. */
public final class ServerSessions {
    private static final Logger LOGGER = LoggerFactory.getLogger(ServerSessions.class);
    private final Map<MinecraftServer, WorldRuntime> sessions = new IdentityHashMap<>();

    private final Map<MinecraftServer, Residents> trackers = new IdentityHashMap<>();
    private final Map<MinecraftServer, ReputationEvents> reputations = new IdentityHashMap<>();

    public synchronized Optional<ReputationEvents> reputation(MinecraftServer server) {
        requireServerThread(server);
        return Optional.ofNullable(reputations.get(server));
    }

    public synchronized Optional<Residents> residents(MinecraftServer server) {
        requireServerThread(server);
        return Optional.ofNullable(trackers.get(server));
    }

    public synchronized void start(MinecraftServer server, ModSettings settings) {
        requireServerThread(server);
        if (sessions.containsKey(server)) return;
        try {
            var runtime = new WorldRuntime(RegistryData.open(server), server.overworld()::getGameTime,
                WorldRuntime.randomIds(new Random()), event -> LOGGER.debug("Settlement registered: {}", event.id()),
                settings::reputation, change -> LOGGER.debug("Reputation change committed #{}", change.sequence()));
            runtime.configureDiplomacy(settings::diplomacy, settings::graceTicks,
                event -> LOGGER.trace("Diplomacy transition #{} {}", event.sequence(), event.kind().typeId()));
            runtime.configureFactions(settings::factionsEnabled, settings::factionShare,
                event -> LOGGER.trace("Faction transition #{} {}", event.sequence(), event.kind().typeId()));
            var presence = new GuardPresence(server, runtime.worldId());
            runtime.configureGuards(settings::guardEvents, settings::eventPause, presence,
                event -> LOGGER.trace("Guard event transition #{} {}", event.sequence(), event.reason()));
            var tracker = new Residents(runtime);
            tracker.observeGuards(presence);
            sessions.put(server, runtime);
            trackers.put(server, tracker);
            reputations.put(server, new ReputationEvents(runtime, id -> server.getPlayerList().getPlayer(id)));
            LOGGER.info("Villager Nations started in overworld, schema {}", RegistryData.SCHEMA_VERSION);
        } catch (IllegalStateException | IllegalArgumentException failure) {
            LOGGER.error("Villager Nations unavailable; overworld registry left untouched", failure);
        }
    }

    public synchronized Optional<WorldRuntime> find(MinecraftServer server) {
        requireServerThread(server);
        return Optional.ofNullable(sessions.get(server));
    }

    public synchronized void stop(MinecraftServer server) {
        requireServerThread(server);
        trackers.remove(server);
        reputations.remove(server);
        WorldRuntime runtime = sessions.remove(server);
        if (runtime != null) {
            runtime.close();
            LOGGER.info("Villager Nations stopped");
        }
    }

    private static void requireServerThread(MinecraftServer server) {
        if (!server.isSameThread()) throw new IllegalStateException("Wrong server thread");
    }
}
