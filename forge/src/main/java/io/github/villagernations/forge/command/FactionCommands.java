package io.github.villagernations.forge.command;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import io.github.villagernations.api.model.*;
import io.github.villagernations.core.application.WorldRuntime;
import io.github.villagernations.forge.bootstrap.ServerSessions;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.network.chat.Component;

/** Bounded, private operator responses. The parent vn node owns the permission check. */
final class FactionCommands {
    private FactionCommands() {}

    static LiteralArgumentBuilder<CommandSourceStack> tree(ServerSessions sessions) {
        return Commands.literal("faction")
            .then(Commands.literal("debug").executes(c -> SettlementCommands.run(c.getSource(), sessions, r -> {
                var s = r.factionStats();
                c.getSource().sendSuccess(() -> Component.translatable("message.villagernations.faction_debug",
                    s.states(), s.members(), s.relations(), s.overdue(), s.pending(), s.skipped()), false);
                return 1;
            })))
            .then(Commands.literal("list").executes(c -> SettlementCommands.run(c.getSource(), sessions, r -> {
                var ids = r.firstFactions();
                c.getSource().sendSuccess(() -> Component.translatable("message.villagernations.faction_list",
                    ids.size(), r.factionStats().states()), false);
                for (var id : ids) describe(c.getSource(), r, id);
                return 1;
            })))
            .then(Commands.literal("info").then(Commands.argument("id", UuidArgument.uuid())
                .executes(c -> SettlementCommands.run(c.getSource(), sessions,
                    r -> describe(c.getSource(), r, new FactionId(UuidArgument.getUuid(c, "id")))))));
    }

    private static int describe(CommandSourceStack source, WorldRuntime r, FactionId id) {
        var state = r.queries().faction(id).orElse(null);
        if (state == null) {
            source.sendFailure(Component.translatable("message.villagernations.faction_missing"));
            return 0;
        }
        var members = state.membership();
        var capital = r.queries().settlement(members.capital()).orElseThrow();
        source.sendSuccess(() -> Component.translatable("message.villagernations.faction_info",
            state.name(), id.value(), capital.name(), members.members().size(), state.population(), state.chunks(),
            state.foundedAtTick()), false);
        return 1;
    }
}
