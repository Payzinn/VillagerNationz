package io.github.villagernations.forge.reputation;

import io.github.villagernations.api.model.*;
import io.github.villagernations.core.application.WorldRuntime;
import io.github.villagernations.core.domain.Reputation.*;
import io.github.villagernations.forge.population.LocalSites;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Function;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.effect.MobEffects;
import io.github.villagernations.forge.integration.guardvillagers.GuardAdapter;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.IronGolem;
import net.minecraft.world.entity.monster.ZombieVillager;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.raid.Raid;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.world.item.Items;
import net.minecraftforge.event.entity.living.*;
import net.minecraftforge.event.entity.player.*;

/** One server session. Only synchronous, server-confirmed actions can reach the ledger. */
public final class ReputationEvents {
    private final WorldRuntime runtime;
    private final Function<UUID, ServerPlayer> players;
    private final Map<UUID, Villager> opening = new HashMap<>();
    private final Map<MerchantMenu, SettlementId> trading = new WeakHashMap<>();

    public ReputationEvents(WorldRuntime runtime, Function<UUID, ServerPlayer> players) {
        this.runtime = runtime;
        this.players = players;
        runtime.onAlignment(id -> {
            var player = players.apply(id.value());
            if (player != null) checkTrade(player, id);
        });
    }

    private Optional<SettlementId> home(LivingEntity v) {
        return runtime.queries().representation(v.getUUID()).flatMap(NpcView::settlement);
    }

    private boolean online(ServerPlayer player) {
        return !player.isSpectator() && players.apply(player.getUUID()) == player;
    }

    private Optional<Changed> record(ServerPlayer player, SettlementId id, Cause cause, String source) {
        if (!online(player)) return Optional.empty();
        long tick = runtime.tick();
        var key = new Pair(new PlayerId(player.getUUID()), id);
        var token = player.getUUID() + "/" + tick + "/" + cause + "/" + source;
        var change = runtime.record(new Action(UUID.nameUUIDFromBytes(token.getBytes(StandardCharsets.UTF_8)),
            tick, key, cause));
        if (change.isPresent()) checkTrade(player, key.player());
        return change;
    }

    private void checkTrade(ServerPlayer player, PlayerId id) {
        if (!(player.containerMenu instanceof MerchantMenu menu)) return;
        var settlement = trading.get(menu);
        if (settlement != null && !runtime.queries().reputation(id, settlement).orElseThrow().status().tradingAllowed()) {
            player.closeContainer();
        }
    }

    public void hurt(LivingDamageEvent event) {
        // A lethal blow is accounted for only by the confirmed death callback.
        var v = event.getEntity();
        if ((v instanceof Villager || GuardAdapter.guard(v)) && event.getSource().getEntity() instanceof ServerPlayer p
                && event.getAmount() > 0 && event.getAmount() < v.getHealth()) {
            home(v).ifPresent(id -> record(p, id, GuardAdapter.guard(v) ? Cause.GUARD_HURT : Cause.VILLAGER_HURT, v.getStringUUID()));
        }
    }

    public void death(LivingDeathEvent event) {
        var v = event.getEntity();
        if (event.getSource().getEntity() instanceof ServerPlayer p) {
            Cause cause;
            if (GuardAdapter.guard(v)) cause = Cause.GUARD_KILLED;
            else if (v instanceof IronGolem golem && !golem.isPlayerCreated()) cause = Cause.GOLEM_KILLED;
            else if (v instanceof Villager) cause = Cause.VILLAGER_KILLED;
            else return;
            home(v).ifPresent(id -> record(p, id, cause, v.getStringUUID()));
        }
    }

    public void cure(ZombieVillager zombie, Villager restored) {
        home(restored).ifPresent(id -> {
            // ConversionPlayer is the UUID recorded by vanilla when the cure began.
            var tag = new CompoundTag();
            zombie.addAdditionalSaveData(tag);
            if (!tag.hasUUID("ConversionPlayer")) return;
            var player = players.apply(tag.getUUID("ConversionPlayer"));
            if (player != null) record(player, id, Cause.CURE, zombie.getStringUUID());
        });
    }

    public void victory(MobEffectEvent.Added event, long grace) {
        if (event.getEntity() instanceof ServerPlayer p && event.getEffectInstance().getEffect() == MobEffects.HERO_OF_THE_VILLAGE) {
            rewardHero(p, p.serverLevel().getRaidAt(p.blockPosition()), grace);
        }
    }

    public void rewardHero(ServerPlayer p, Raid raid, long grace) {
        if (raid == null || !raid.isVictory()) return;
        var heroes = raid.save(new CompoundTag()).getList("HeroesOfTheVillage", Tag.TAG_INT_ARRAY);
        if (!heroes.contains(NbtUtils.createUUID(p.getUUID()))) return;
        var pos = raid.getCenter();
        var key = new ChunkKey(p.level().dimension().location().toString(), pos.getX() >> 4, pos.getZ() >> 4);
        var api = runtime.queries();
        var centers = api.centeredIn(key);
        if (centers.size() > 1) return;
        var village = centers.isEmpty()
            ? api.owner(key).map(TerritoryView::owner).or(() -> LocalSites.raidVillage(runtime, p.serverLevel(), pos, grace))
            : Optional.of(centers.get(0).id());
        village.ifPresent(id -> record(p, id, Cause.RAID, Integer.toString(raid.getId())));
    }

    public void interact(PlayerInteractEvent.EntityInteract event) {
        if (!(event.getEntity() instanceof ServerPlayer p) || !online(p)
                || !(event.getTarget() instanceof Villager v) || !v.isAlive() || v.isBaby()) return;
        var village = home(v);
        if (village.isEmpty()) return;
        var id = village.get();
        var item = p.getMainHandItem();
        if (p.isSecondaryUseActive() && event.getHand() == InteractionHand.MAIN_HAND
                && (item.is(Items.EMERALD) || item.is(Items.EMERALD_BLOCK))) {
            var cause = item.is(Items.EMERALD) ? Cause.EMERALD : Cause.EMERALD_BLOCK;
            var change = record(p, id, cause, v.getStringUUID());
            if (change.isPresent()) {
                item.shrink(1);
                var result = change.get();
                p.displayClientMessage(Component.translatable("message.villagernations.donated",
                    result.after() - result.before(), result.after()), true);
            } else {
                var message = cause == Cause.EMERALD_BLOCK
                    ? "message.villagernations.donation_block_declined"
                    : "message.villagernations.donation_limit";
                p.displayClientMessage(Component.translatable(message), true);
            }
            event.setCancellationResult(InteractionResult.SUCCESS);
            event.setCanceled(true);
            return;
        }
        if (p.isSecondaryUseActive() || v.isSleeping() || v.isTrading() || event.getItemStack().is(Items.VILLAGER_SPAWN_EGG)) return;
        var status = runtime.queries().reputation(new PlayerId(p.getUUID()), id).orElseThrow().status();
        if (!status.tradingAllowed()) {
            p.displayClientMessage(Component.translatable("message.villagernations.trade_denied"), true);
            event.setCancellationResult(InteractionResult.FAIL);
            event.setCanceled(true);
        } else {
            opening.put(p.getUUID(), v);
        }
    }

    public void opened(PlayerContainerEvent.Open event) {
        if (!(event.getEntity() instanceof ServerPlayer p) || !(event.getContainer() instanceof MerchantMenu menu)) return;
        var v = opening.remove(p.getUUID());
        if (v == null || v.getTradingPlayer() != p || menu.getOffers() != v.getOffers()) return;
        home(v).ifPresent(id -> {
            trading.put(menu, id);
            runtime.queries().reputation(new PlayerId(p.getUUID()), id)
                .ifPresent(view -> TradePrices.apply(v, p, view.status()));
        });
    }

    public void trade(TradeWithVillagerEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer p) || !(event.getAbstractVillager() instanceof Villager v)
                || v.getTradingPlayer() != p || !(p.containerMenu instanceof MerchantMenu menu)
                || menu.getOffers() != v.getOffers()) return;
        var offer = event.getMerchantOffer();
        int slot = menu.getOffers().indexOf(offer);
        if (slot < 0 || offer.getUses() <= 0) return;
        home(v).ifPresent(id -> record(p, id, Cause.TRADE, v.getStringUUID() + "/" + slot + "/" + offer.getUses()));
    }

    public void endTick() {
        opening.clear();
    }
}
