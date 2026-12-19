package io.github.villagernations.forge.population;

import io.github.villagernations.api.model.*;
import io.github.villagernations.core.application.WorldRuntime;
import java.util.*;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.player.Player;

/** Last choice for idle defenders. Higher-priority vanilla defence and retaliation always win. */
public final class DefendResidents extends Goal {
    // Same priority as the upstream angry-player goal. A lower priority lets that goal
    // take over our target, start a persistent anger timer and outlive reconciliation.
    private static final int PRIORITY = 3;
    private static final String MARKER = "villagernations_reputation_target";
    private static final int RANGE = 16;
    private static final int INTERVAL = 20;
    private final Mob mob;
    private final WorldRuntime runtime;
    private final SettlementId home;
    private Player candidate;
    private long nextCheck;
    private boolean ownsAnger;

    private DefendResidents(Mob mob, WorldRuntime runtime, SettlementId home) {
        this.mob = mob;
        this.runtime = runtime;
        this.home = home;
        nextCheck = runtime.tick() + Math.floorMod(mob.getId(), INTERVAL);
        setFlags(EnumSet.of(Flag.TARGET));
    }

    public static void attach(Mob mob, WorldRuntime runtime, SettlementId home) {
        if (mob.targetSelector.getAvailableGoals().stream().noneMatch(g -> g.getGoal() instanceof DefendResidents)) {
            var data = mob.getPersistentData();
            if (data.hasUUID(MARKER) && mob instanceof NeutralMob n && n.getRemainingPersistentAngerTime() == 0
                    && data.getUUID(MARKER).equals(n.getPersistentAngerTarget())) {
                n.setPersistentAngerTarget(null);
            }
            data.remove(MARKER);
            mob.targetSelector.addGoal(PRIORITY, new DefendResidents(mob, runtime, home));
        }
    }

    public boolean eligible(Player player) {
        return !player.isCreative() && !player.isSpectator() && player.isAlive() && mob.level() == player.level()
            && mob.distanceToSqr(player) <= RANGE * RANGE && mob.canAttack(player)
            && runtime.queries().reputation(new PlayerId(player.getUUID()), home)
                .map(view -> view.status().hostile()).orElse(false);
    }

    @Override public boolean canUse() {
        if (mob.getTarget() != null || runtime.tick() < nextCheck) return false;
        nextCheck = runtime.tick() + INTERVAL;
        if (mob instanceof NeutralMob n && n.getRemainingPersistentAngerTime() > 0) return false;
        candidate = mob.level().getEntitiesOfClass(Player.class, mob.getBoundingBox().inflate(RANGE),
            p -> eligible(p) && mob.hasLineOfSight(p)).stream()
            .min(Comparator.comparingDouble(p -> mob.distanceToSqr(p))).orElse(null);
        return candidate != null;
    }

    @Override public void start() {
        ownsAnger = mob instanceof NeutralMob n && n.getPersistentAngerTarget() == null;
        mob.setTarget(candidate);
        // Keep NeutralMob.updatePersistentAnger from starting a second, independent anger timer.
        if (ownsAnger && mob.getTarget() == candidate && mob instanceof NeutralMob n) {
            n.setPersistentAngerTarget(candidate.getUUID());
            mob.getPersistentData().putUUID(MARKER, candidate.getUUID());
        }
    }

    @Override public boolean canContinueToUse() {
        return candidate != null && mob.getTarget() == candidate && eligible(candidate) && mob.hasLineOfSight(candidate);
    }

    @Override public void stop() {
        if (candidate != null && mob.getLastHurtByMob() != candidate) {
            if (mob.getTarget() == candidate) mob.setTarget(null);
            // Another goal may already have cleared or replaced the target. Release only our UUID.
            if (ownsAnger && mob instanceof NeutralMob n && n.getRemainingPersistentAngerTime() == 0
                    && candidate.getUUID().equals(n.getPersistentAngerTarget())) {
                n.setPersistentAngerTarget(null);
            }
        }
        mob.getPersistentData().remove(MARKER);
        candidate = null;
    }
}
