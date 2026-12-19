package io.github.villagernations.forge.config;

import io.github.villagernations.core.application.policy.Settings;
import io.github.villagernations.core.domain.ReputationRules;
import net.minecraftforge.common.ForgeConfigSpec;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.config.ModConfig;
import net.minecraftforge.fml.event.config.ModConfigEvent;
import org.slf4j.LoggerFactory;

public final class ModSettings {
    private final ForgeConfigSpec client;
    private final ForgeConfigSpec server;
    private final ForgeConfigSpec.BooleanValue logDiagnostics;
    private final ForgeConfigSpec.IntValue permission;
    private final ForgeConfigSpec.IntValue grace;
    private final ForgeConfigSpec.IntValue retry;

    private final ForgeConfigSpec.IntValue territoryTicks;
    private final ForgeConfigSpec.BooleanValue expansion;
    private final ForgeConfigSpec.ConfigValue<String> tiers;
    private final ForgeConfigSpec.IntValue trades;
    private final ForgeConfigSpec.IntValue gifts;

    public ModSettings(ModLoadingContext context) {
        var local = new ForgeConfigSpec.Builder();
        logDiagnostics = local.translation("config.villagernations.log_diagnostics")
            .define("logDiagnostics", Settings.Client.DEFAULT.logDiagnostics());
        client = local.build();
        context.registerConfig(ModConfig.Type.CLIENT, client);

        var world = new ForgeConfigSpec.Builder();
        permission = world.translation("config.villagernations.diagnostic_permission")
            .defineInRange("diagnosticPermissionLevel", Settings.Server.DEFAULT.diagnosticPermissionLevel(),
                Settings.Server.MIN_LEVEL, Settings.Server.MAX_LEVEL);
        grace = world.translation("config.villagernations.grace_ticks")
            .defineInRange("abandonmentGraceTicks", 24000, 0, 2400000);
        retry = world.translation("config.villagernations.retry_ticks")
            .defineInRange("membershipRetryTicks", 40, 1, 1200);
        territoryTicks = world.translation("config.villagernations.territory_ticks")
            .defineInRange("territoryIntervalTicks", 24000, 200, 2400000);
        expansion = world.translation("config.villagernations.expansion").define("territoryExpansion", true);
        tiers = world.translation("config.villagernations.reputation_tiers")
            .define("reputationThresholds", ReputationRules.DEFAULT_TIERS, value -> {
                if (!(value instanceof String text)) return false;
                try {
                    ReputationRules.parse(text, 5, 5);
                    return true;
                } catch (IllegalArgumentException invalid) {
                    return false;
                }
            });
        trades = world.translation("config.villagernations.reputation_trades")
            .defineInRange("reputationTradesPerDay", ReputationRules.DEFAULT.tradesPerDay(), 1, 100);
        gifts = world.translation("config.villagernations.reputation_gifts")
            .defineInRange("reputationGiftPointsPerDay", ReputationRules.DEFAULT.giftPointsPerDay(), 1, 100);
        server = world.build();
        context.registerConfig(ModConfig.Type.SERVER, server);
    }

    public void onConfig(ModConfigEvent event) {
        if (event.getConfig().getSpec() == server) {
            currentRules = event instanceof ModConfigEvent.Unloading ? ReputationRules.DEFAULT
                : ReputationRules.parse(tiers.get(), trades.get(), gifts.get());
        }
        if (event.getConfig().getSpec() == client && !(event instanceof ModConfigEvent.Unloading)
                && clientSettings().logDiagnostics()) {
            LoggerFactory.getLogger(ModSettings.class).info("Villager Nations client configuration loaded");
        }
    }

    public int territoryTicks() { return territoryTicks.get(); }
    public boolean expansion() { return expansion.get(); }
    private volatile ReputationRules currentRules = ReputationRules.DEFAULT;

    public ReputationRules reputation() { return currentRules; }
    public int graceTicks() { return grace.get(); }
    public int retryTicks() { return retry.get(); }

    public Settings.Client clientSettings() {
        return new Settings.Client(logDiagnostics.get());
    }

    public Settings.Server serverSettings() {
        return new Settings.Server(permission.get());
    }
}
