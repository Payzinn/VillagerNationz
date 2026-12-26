package io.github.villagernations.forge.command;

import com.mojang.brigadier.CommandDispatcher;
import io.github.villagernations.core.application.WorldRuntime;
import io.github.villagernations.core.domain.GuardEvents;
import io.github.villagernations.forge.bootstrap.ServerSessions;
import io.github.villagernations.forge.config.ModSettings;
import io.github.villagernations.forge.persistence.RegistryData;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.UuidArgument;
import io.github.villagernations.api.model.PlayerId;
import io.github.villagernations.api.model.SettlementId;
import io.github.villagernations.api.model.Standing;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class Diagnostics {
    private static final Logger LOGGER = LoggerFactory.getLogger(Diagnostics.class);

    private Diagnostics() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher,
                                ServerSessions sessions, ModSettings settings) {
        dispatcher.register(Commands.literal("vn")
            .requires(source -> settings.serverSettings().allowsDiagnostics(source::hasPermission))
            .then(SettlementCommands.tree(sessions, settings))
            .then(TerritoryCommands.tree(sessions))
            .then(DiplomacyCommands.tree(sessions))
            .then(FactionCommands.tree(sessions))
            .then(Commands.literal("events").executes(c -> SettlementCommands.run(c.getSource(), sessions, r -> {
                var s = r.guards().orElseThrow().stats();
                c.getSource().sendSuccess(() -> Component.translatable("message.villagernations.events",
                    s.reserved(), s.active(), s.live(), s.available(), s.assigned(), s.waiting(),
                    s.conflicts(), s.expired(), s.maxDelay(), refusal(s.lastRefusal()),
                    GuardEvents.RECHECK_TICKS, s.maxReviewDelay()), false);
                return 1;
            })))
            .then(Commands.literal("reputation").then(Commands.argument("player", UuidArgument.uuid())
                .then(Commands.argument("settlement", UuidArgument.uuid()).executes(c ->
                    SettlementCommands.run(c.getSource(), sessions, r -> {
                        var player = new PlayerId(UuidArgument.getUuid(c, "player"));
                        var id = new SettlementId(UuidArgument.getUuid(c, "settlement"));
                        var view = r.queries().reputation(player, id);
                        if (view.isEmpty()) {
                            c.getSource().sendFailure(Component.translatable("message.villagernations.unknown"));
                            return 0;
                        }
                        var standing = view.get();
                        c.getSource().sendSuccess(() -> Component.translatable("message.villagernations.reputation",
                            r.queries().settlement(id).orElseThrow().name(), standing.reputation().points().toPlainString(),
                            status(standing.status())), false);
                        return 1;
                    })))))
            .then(Commands.literal("debug").executes(context -> execute(context.getSource(), sessions, true)))
            .then(Commands.literal("validate").executes(context -> execute(context.getSource(), sessions, false))));
    }

    private static Component refusal(GuardEvents.Result reason) {
        if (reason == null) return Component.translatable("message.villagernations.event.none");
        return Component.translatable(switch (reason) {
            case DISABLED -> "message.villagernations.event.disabled";
            case ABSENT -> "message.villagernations.event.absent";
            case CONFLICT -> "message.villagernations.event.conflict";
            case TARGET_LEFT -> "message.villagernations.event.target_left";
            case WRONG_WORLD -> "message.villagernations.event.wrong_world";
            case STALE -> "message.villagernations.event.stale";
            case CHANGED -> "message.villagernations.event.changed";
            case INVALID_GROUP -> "message.villagernations.event.invalid_group";
            case INVALID_TIME -> "message.villagernations.event.invalid_time";
            case CAPACITY -> "message.villagernations.event.capacity";
            case UNAVAILABLE -> "message.villagernations.event.unavailable";
            case BUSY -> "message.villagernations.event.busy";
            case NO_ALLIANCE -> "message.villagernations.event.no_alliance";
            case WRONG_DIMENSION -> "message.villagernations.event.wrong_dimension";
            case DESTROYED -> "message.villagernations.event.destroyed";
            case PAUSED -> "message.villagernations.event.paused";
            case WRONG_PHASE -> "message.villagernations.event.wrong_phase";
            default -> "message.villagernations.event.none";
        });
    }

    private static Component status(Standing.Status status) {
        return Component.translatable(switch (status) {
            case SWORN_ENEMY -> "message.villagernations.sworn_enemy";
            case HOSTILE -> "message.villagernations.hostile";
            case DISTRUST -> "message.villagernations.distrust";
            case NEUTRAL -> "message.villagernations.neutral";
            case FRIENDLY -> "message.villagernations.friendly";
            case TRUSTED -> "message.villagernations.trusted";
            case RESPECTED -> "message.villagernations.respected";
        });
    }

    private static int execute(CommandSourceStack source, ServerSessions sessions, boolean toggle) {
        WorldRuntime runtime = sessions.find(source.getServer()).orElse(null);
        if (runtime == null) {
            source.sendFailure(Component.translatable("message.villagernations.unavailable"));
            return 0;
        }
        if (toggle) {
            boolean enabled = runtime.toggleDebug();
            source.sendSuccess(() -> enabled
                ? Component.translatable("message.villagernations.debug.enabled")
                : Component.translatable("message.villagernations.debug.disabled"), false);
            return 1;
        }
        var error = runtime.validate();
        if (runtime.debugEnabled()) {
            LOGGER.debug("Overworld registry validation: schema={}, result={}",
                RegistryData.SCHEMA_VERSION, error.map(Enum::name).orElse("OK"));
        }
        if (error.isPresent()) {
            source.sendFailure(Component.translatable("message.villagernations.validate.duplicate"));
            return 0;
        }
        source.sendSuccess(() -> Component.translatable("message.villagernations.validate.valid",
            RegistryData.SCHEMA_VERSION), false);
        return 1;
    }
}
