package io.github.villagernations.forge.command;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import io.github.villagernations.api.model.*;
import io.github.villagernations.core.application.WorldRuntime;
import io.github.villagernations.forge.bootstrap.ServerSessions;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.network.chat.Component;

/** Private responses under the existing operator-only vn root. */
final class DiplomacyCommands {
    private DiplomacyCommands() {}

    static LiteralArgumentBuilder<CommandSourceStack> tree(ServerSessions sessions) {
        return Commands.literal("diplomacy")
            .then(Commands.literal("debug").executes(c -> SettlementCommands.run(c.getSource(), sessions, r -> {
                var stats = r.diplomacyStats();
                var t = stats.totals();
                c.getSource().sendSuccess(() -> Component.translatable("message.villagernations.dip_queue",
                    stats.queued(), stats.queued() == 0 ? Component.translatable("message.villagernations.dip_empty") : stats.next(),
                    t.contacts(), t.decisions(), t.formed(), t.refused(), t.broken(), t.formed() - t.broken(),
                    stats.alignments()), false);
                c.getSource().sendSuccess(() -> Component.translatable("message.villagernations.dip_lag",
                    stats.centers(), stats.centers() - stats.retired(), stats.retired(), stats.overdue(),
                    stats.lateness(), stats.skipped(), stats.remaining()), false);
                return 1;
            })))
            .then(Commands.literal("info").then(Commands.argument("first", UuidArgument.uuid())
                .executes(c -> {
                    var first = new SettlementId(UuidArgument.getUuid(c, "first"));
                    return SettlementCommands.run(c.getSource(), sessions, r -> describe(c.getSource(), r, first));
                })
                .then(Commands.argument("second", UuidArgument.uuid()).executes(c -> {
                    var first = new SettlementId(UuidArgument.getUuid(c, "first"));
                    var second = new SettlementId(UuidArgument.getUuid(c, "second"));
                    return SettlementCommands.run(c.getSource(), sessions, r -> pair(c.getSource(), r, first, second));
                }))));
    }

    private static int unknown(CommandSourceStack source) {
        source.sendFailure(Component.translatable("message.villagernations.unknown"));
        return 0;
    }

    private static int describe(CommandSourceStack source, WorldRuntime r, SettlementId id) {
        var api = r.queries();
        var p = api.personality(id).orElse(null);
        if (p == null) return unknown(source);
        var name = api.settlement(id).orElseThrow().name();
        var allies = api.allies(id);
        source.sendSuccess(() -> Component.translatable("message.villagernations.dip_traits", name,
            p.aggression(), p.diplomacy(), p.vindictiveness(), p.openness(), p.expansionism(), p.loyalty(),
            p.independence(), p.caution()), false);
        long due = r.nextDiplomacy(id);
        source.sendSuccess(() -> Component.translatable("message.villagernations.dip_allies",
            name, due == Long.MAX_VALUE ? Component.translatable("message.villagernations.dip_empty") : due,
            allies.size()), false);
        for (var ally : allies) {
            var v = api.settlement(ally).orElseThrow();
            source.sendSuccess(() -> Component.literal(v.name() + " (" + ally.value() + ")"), false);
        }
        return 1;
    }

    private static int pair(CommandSourceStack source, WorldRuntime r, SettlementId a, SettlementId b) {
        if (a.equals(b)) {
            source.sendFailure(Component.translatable("message.villagernations.dip_same"));
            return 0;
        }
        var api = r.queries();
        var link = api.relation(a, b).orElse(null);
        if (link == null) return unknown(source);
        var status = Component.translatable(switch (link.status()) {
            case UNKNOWN -> "message.villagernations.dip_unknown";
            case NEUTRAL -> "message.villagernations.dip_neutral";
            case FRIENDLY -> "message.villagernations.dip_friendly";
            case ALLIED -> "message.villagernations.dip_allied";
            case RIVAL -> "message.villagernations.dip_rival";
            case HOSTILE -> "message.villagernations.dip_hostile";
            case AT_WAR -> "message.villagernations.dip_war";
        });
        source.sendSuccess(() -> Component.translatable("message.villagernations.dip_pair",
            api.settlement(a).orElseThrow().name(), api.settlement(b).orElseThrow().name(), status, link.score()), false);
        return 1;
    }
}
