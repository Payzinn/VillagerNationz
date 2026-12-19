package io.github.villagernations.forge.command;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import io.github.villagernations.api.model.PopulationView;
import io.github.villagernations.api.model.SettlementId;
import io.github.villagernations.api.model.SettlementView;
import io.github.villagernations.core.application.WorldRuntime;
import io.github.villagernations.forge.bootstrap.ServerSessions;
import io.github.villagernations.forge.discovery.VillageDiscovery;
import java.util.function.ToIntFunction;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.ChunkPos;

/** Attached under the permission-gated vn root. Results go only to the caller. */
final class SettlementCommands {
    private static final int PAGE_SIZE = 8;

    private SettlementCommands() {}

    static LiteralArgumentBuilder<CommandSourceStack> tree(ServerSessions sessions, io.github.villagernations.forge.config.ModSettings settings) {
        return Commands.literal("settlement")
            .then(Commands.literal("list")
                .executes(c -> run(c.getSource(), sessions, r -> list(c.getSource(), r, 1)))
                .then(Commands.argument("page", IntegerArgumentType.integer(1))
                    .executes(c -> run(c.getSource(), sessions, r ->
                        list(c.getSource(), r, IntegerArgumentType.getInteger(c, "page"))))))
            .then(Commands.literal("info").then(Commands.argument("id", UuidArgument.uuid())
                .executes(c -> {
                    var id = new SettlementId(UuidArgument.getUuid(c, "id"));
                    return run(c.getSource(), sessions, r -> r.queries().settlement(id)
                        .map(view -> info(c.getSource(), view, r, settings.graceTicks()))
                        .orElseGet(() -> fail(c.getSource(), "message.villagernations.unknown")));
                })))
            .then(Commands.literal("create").executes(c ->
                run(c.getSource(), sessions, r -> create(c.getSource(), r))));
    }

    static int run(CommandSourceStack source, ServerSessions sessions, ToIntFunction<WorldRuntime> action) {
        return sessions.find(source.getServer()).map(action::applyAsInt)
            .orElseGet(() -> fail(source, "message.villagernations.unavailable"));
    }

    private static int list(CommandSourceStack source, WorldRuntime runtime, int page) {
        int count = runtime.settlementCount();
        int pages = Math.max(1, (count + PAGE_SIZE - 1) / PAGE_SIZE);
        if (page > pages) return fail(source, "message.villagernations.page_missing");
        source.sendSuccess(() -> Component.translatable("message.villagernations.list",
            count, page, pages), false);
        int start = (page - 1) * PAGE_SIZE;
        for (var view : runtime.settlements(start, Math.min(start + PAGE_SIZE, count))) {
            source.sendSuccess(() -> Component.translatable("message.villagernations.row",
                view.name(), view.id().value().toString()), false);
        }
        return 1;
    }

    private static int info(CommandSourceStack source, SettlementView view, WorldRuntime runtime, long grace) {
        source.sendSuccess(() -> view.details().map(d -> Component.translatable("message.villagernations.info",
            view.name(), view.id().value().toString(), d.start().dimensionId(), d.x(), d.y(), d.z(),
            "#%06X".formatted(d.rgb()), d.foundedAtTick())).orElseGet(() ->
                Component.translatable("message.villagernations.legacy", view.name(), view.id().value().toString())), false);
        var census = runtime.queries().population(view.id()).orElseThrow();
        var state = census.status(runtime.tick(), grace);
        var status = switch (state) {
            case INCOMPLETE -> Component.translatable("message.villagernations.incomplete");
            case ACTIVE -> census.trackedFromFounding() ? Component.translatable("message.villagernations.active")
                : Component.translatable("message.villagernations.partial");
            case ABANDONED -> Component.translatable("message.villagernations.abandoned");
            case DESTROYED -> Component.translatable("message.villagernations.destroyed");
        };
        source.sendSuccess(() -> Component.translatable("message.villagernations.census", status, census.total(),
            census.loaded(), census.unloaded(), census.unknown(), census.converted()), false);
        source.sendSuccess(() -> Component.translatable("message.villagernations.defenders",
            census.guards(), census.loadedGuards(), census.golems()), false);
        if (view.details().isPresent() && state != PopulationView.Status.DESTROYED) {
            var territory = runtime.territoryState(view.id());
            if (territory.land().isEmpty()) {
                source.sendSuccess(() -> Component.translatable(territory.initialized()
                    ? "message.villagernations.land_waiting" : "message.villagernations.land_pending",
                    territory.due()), false);
            } else {
                var start = territory.land().get(0);
                source.sendSuccess(() -> Component.translatable("message.villagernations.land_start",
                    start.chunkX(), start.chunkZ()), false);
            }
        }
        return 1;
    }

    private static int create(CommandSourceStack source, WorldRuntime runtime) {
        var pos = new ChunkPos(BlockPos.containing(source.getPosition()));
        var chunk = source.getLevel().getChunkSource().getChunkNow(pos.x, pos.z);
        if (chunk == null) return fail(source, "message.villagernations.no_start");
        var sites = VillageDiscovery.sites(chunk);
        if (sites.isEmpty()) return fail(source, "message.villagernations.no_start");
        int count = 0;
        for (var site : sites) {
            if (runtime.observe(site).isPresent()) count++;
        }
        if (count == 0) return fail(source, "message.villagernations.already_registered");
        int added = count;
        source.sendSuccess(() -> Component.translatable("message.villagernations.created", added), false);
        return added;
    }

    private static int fail(CommandSourceStack source, String key) {
        source.sendFailure(Component.translatable(key));
        return 0;
    }
}
