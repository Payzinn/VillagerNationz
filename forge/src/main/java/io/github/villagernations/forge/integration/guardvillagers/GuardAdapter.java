package io.github.villagernations.forge.integration.guardvillagers;

import java.util.function.BiConsumer;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.monster.ZombieVillager;
import net.minecraft.world.entity.npc.Villager;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import tallestegg.guardvillagers.GuardEntityType;
import tallestegg.guardvillagers.GuardTags;
import tallestegg.guardvillagers.entities.Guard;

/** Guard Villagers 1.6.20 adds the replacement synchronously before discarding the source. */
public final class GuardAdapter {
    private LivingEntity source;
    private LivingEntity replacement;
    private boolean ambiguous;

    public static boolean guard(Entity entity) { return entity instanceof Guard; }
    public static EntityType<? extends Mob> type() { return GuardEntityType.GUARD.get(); }

    public void begin(PlayerInteractEvent.EntityInteract event) {
        clear();
        if (event.getTarget() instanceof Villager v && !v.isBaby() && event.getEntity().isCrouching()
                && event.getEntity().getMainHandItem().is(GuardTags.GUARD_CONVERT)) source = v;
    }

    public void infection(LivingEntity guard) {
        clear();
        source = guard;
    }

    public void arrival(LivingEntity mob) {
        if (source == null || source.level() != mob.level() || !source.position().equals(mob.position())) return;
        if (source instanceof Villager ? !guard(mob) : !(mob instanceof ZombieVillager)) return;
        if (replacement != null && replacement != mob) ambiguous = true;
        replacement = mob;
    }

    public void finish(Entity original, BiConsumer<LivingEntity, LivingEntity> transfer) {
        if (source != original) return;
        if (!ambiguous && replacement != null && replacement.isAddedToWorld() && !replacement.isRemoved()
                && original.getRemovalReason() == Entity.RemovalReason.DISCARDED) {
            transfer.accept(source, replacement);
        }
        clear();
    }

    public void clear() {
        source = null;
        replacement = null;
        ambiguous = false;
    }
}
