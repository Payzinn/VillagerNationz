package io.github.villagernations.forge.command;

import com.mojang.brigadier.CommandDispatcher;
import io.github.villagernations.core.application.WorldRuntime;
import io.github.villagernations.forge.bootstrap.ServerSessions;
import io.github.villagernations.forge.config.ModSettings;
import io.github.villagernations.forge.persistence.RegistryData;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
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
            .then(Commands.literal("debug").executes(context -> execute(context.getSource(), sessions, true)))
            .then(Commands.literal("validate").executes(context -> execute(context.getSource(), sessions, false))));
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
