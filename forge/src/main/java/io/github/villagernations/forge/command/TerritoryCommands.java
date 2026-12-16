package io.github.villagernations.forge.command;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import io.github.villagernations.api.model.ChunkKey;
import io.github.villagernations.core.domain.Territories;
import io.github.villagernations.forge.bootstrap.ServerSessions;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

/** Mounted under the operator-only root. All responses are private to the command source. */
final class TerritoryCommands {
    private TerritoryCommands() {}

    static LiteralArgumentBuilder<CommandSourceStack> tree(ServerSessions sessions) {
        return Commands.literal("territory")
            .then(Commands.literal("info").executes(c -> inspect(c.getSource(), sessions, false)))
            .then(Commands.literal("debug").executes(c -> inspect(c.getSource(), sessions, true)))
            .then(Commands.literal("validate").executes(c -> {
                var source = c.getSource();
                return SettlementCommands.run(source, sessions, r -> {
                    if (!r.validTerritories()) {
                        source.sendFailure(Component.translatable("message.villagernations.land_invalid"));
                        return 0;
                    }
                    source.sendSuccess(() -> Component.translatable("message.villagernations.land_valid"), false);
                    return 1;
                });
            }));
    }

    private static int inspect(CommandSourceStack source, ServerSessions sessions, boolean debug) {
        return SettlementCommands.run(source, sessions, r -> {
            var pos = BlockPos.containing(source.getPosition());
            var key = new ChunkKey(source.getLevel().dimension().location().toString(), pos.getX() >> 4, pos.getZ() >> 4);
            var api = r.queries();
            var owner = api.owner(key);
            var label = owner.map(row -> Component.translatable("message.villagernations.land_owner",
                api.settlement(row.owner()).orElseThrow().name(), row.owner().value().toString(),
                api.territory(row.owner()).size())).orElseGet(() -> Component.translatable("message.villagernations.land_free"));
            source.sendSuccess(() -> Component.translatable("message.villagernations.land_info",
                key.dimensionId(), key.chunkX(), key.chunkZ(), label), false);
            if (debug) {
                for (var neighbor : Territories.neighbors(key)) {
                    var adjacent = api.owner(neighbor);
                    boolean border = !owner.map(v -> v.owner()).equals(adjacent.map(v -> v.owner()));
                    source.sendSuccess(() -> Component.translatable(border ? "message.villagernations.land_border"
                        : "message.villagernations.land_same", neighbor.chunkX(), neighbor.chunkZ()), false);
                }
            }
            return 1;
        });
    }
}
