package io.github.villagernations.forge.reputation;

import io.github.villagernations.api.model.Standing.Status;
import io.github.villagernations.core.domain.ReputationRules;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraftforge.fml.util.thread.EffectiveSide;

/** Forge opens the menu after vanilla gossip and Hero discounts, before sending the offers. */
public final class TradePrices {
    private TradePrices() {}

    public static void apply(Villager seller, Player buyer, Status status) {
        if (seller.getTradingPlayer() != buyer || !status.tradingAllowed()) {
            throw new IllegalStateException("Not the current customer");
        }
        if (ReputationRules.pricePercent(status) == 0) return;
        var offers = seller.getOffers();
        for (int i = 0; i < offers.size(); i++) {
            var offer = offers.get(i);
            // Do not flatten another mod's custom MerchantOffer subclass into vanilla NBT.
            if (offer.getClass() != MerchantOffer.class && !(offer instanceof SessionOffer)) continue;
            if (offer instanceof SessionOffer session && session.active) continue;
            var cost = offer.getCostA();
            if (cost.isEmpty()) continue;
            int price = ReputationRules.price(status, cost.getCount(), cost.getMaxStackSize());
            if (price != cost.getCount()) offers.set(i, new SessionOffer(offer, price));
        }
    }

    /** Vanilla updates stock, XP and demand on this copy. Never serialize a customer's price. */
    private static final class SessionOffer extends MerchantOffer {
        private boolean active = true;

        SessionOffer(MerchantOffer original, int target) {
            super(original.createTag());
            int base = getBaseCostA().getCount();
            // Special prices are added before the item stack clamp in MerchantOffer.getCostA().
            int demand = Math.max(0, Mth.floor((float) (base * getDemand()) * getPriceMultiplier()));
            setSpecialPriceDiff(target - base - demand);
        }

        @Override public CompoundTag createTag() {
            var saved = super.createTag();
            // The integrated client copies the live packet via NBT on its own thread.
            // Only the logical server is saving a villager, so keep the quote in the client copy.
            if (active && EffectiveSide.get().isServer()) saved.putInt("specialPrice", 0);
            return saved;
        }

        @Override public void resetSpecialPriceDiff() {
            super.resetSpecialPriceDiff();
            active = false;
        }
    }
}
