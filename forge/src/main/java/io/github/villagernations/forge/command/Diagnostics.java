package io.github.villagernations.forge.command;

import com.mojang.brigadier.CommandDispatcher;
import io.github.villagernations.core.application.WorldRuntime;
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
