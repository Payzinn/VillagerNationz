package io.github.villagernations.forge.config;

import io.github.villagernations.core.application.policy.Settings;
import io.github.villagernations.core.domain.ReputationRules;
import io.github.villagernations.core.domain.DiplomacyRules;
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
    private final ForgeConfigSpec.BooleanValue expansion, factions;
    private final ForgeConfigSpec.BooleanValue guardEvents;
    private final ForgeConfigSpec.IntValue eventPause;
    private final ForgeConfigSpec.IntValue factionShare;
    private final ForgeConfigSpec.ConfigValue<String> tiers;
    private final ForgeConfigSpec.IntValue trades;
    private final ForgeConfigSpec.IntValue gifts;

    private final ForgeConfigSpec.IntValue radius, interval, share, proposal, acceptance, dissolution, mission, refusalCycles, treatyCycles;
    private volatile DiplomacyRules currentDiplomacy = DiplomacyRules.DEFAULT;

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
        guardEvents = world.translation("config.villagernations.guard_events").define("guardEventsEnabled", true);
        eventPause = world.translation("config.villagernations.event_pause")
            .defineInRange("eventPauseTicks", 200, 1, 2400000);
        factions = world.translation("config.villagernations.factions").define("factionsEnabled", true);
        factionShare = world.translation("config.villagernations.faction_share")
            .defineInRange("factionReputationPercent", 75, 0, 100);
        radius = world.translation("config.villagernations.diplomacy_radius")
            .defineInRange("diplomacyRadius", DiplomacyRules.DEFAULT.radius(), 1, 2048);
        interval = world.translation("config.villagernations.diplomacy_interval")
            .defineInRange("diplomacyIntervalTicks", DiplomacyRules.DEFAULT.interval(), 200, 2400000);
        share = world.translation("config.villagernations.diplomacy_share")
            .defineInRange("allianceReputationPercent", DiplomacyRules.DEFAULT.share(), 0, 100);
        proposal = world.translation("config.villagernations.diplomacy_proposal")
            .defineInRange("allianceProposalPercent", DiplomacyRules.DEFAULT.proposal(), 1, 99);
        acceptance = world.translation("config.villagernations.diplomacy_acceptance")
            .defineInRange("allianceAcceptancePercent", DiplomacyRules.DEFAULT.acceptance(), 1, 99);
        dissolution = world.translation("config.villagernations.diplomacy_dissolution")
            .defineInRange("allianceBreakPercent", DiplomacyRules.DEFAULT.dissolution(), 1, 99);
        mission = world.translation("config.villagernations.diplomacy_mission")
            .defineInRange("envoyPercent", DiplomacyRules.DEFAULT.mission(), 1, 99);
        refusalCycles = world.translation("config.villagernations.diplomacy_refusalcycles")
            .defineInRange("refusalCooldownCycles", DiplomacyRules.DEFAULT.refusalCycles(), 1, 100);
        treatyCycles = world.translation("config.villagernations.diplomacy_treatycycles")
            .defineInRange("treatyCooldownCycles", DiplomacyRules.DEFAULT.treatyCycles(), 1, 100);
        server = world.build();
        context.registerConfig(ModConfig.Type.SERVER, server);
    }

    public void onConfig(ModConfigEvent event) {
        if (event.getConfig().getSpec() == server) {
            currentDiplomacy = event instanceof ModConfigEvent.Unloading ? DiplomacyRules.DEFAULT
                : new DiplomacyRules(radius.get(), interval.get(), share.get(), proposal.get(), acceptance.get(),
                    dissolution.get(), mission.get(), refusalCycles.get(), treatyCycles.get());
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

    public boolean factionsEnabled() { return factions.get(); }
    public boolean guardEvents() { return guardEvents.get(); }
    public int eventPause() { return eventPause.get(); }
    public int factionShare() { return factionShare.get(); }
    public DiplomacyRules diplomacy() { return currentDiplomacy; }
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
