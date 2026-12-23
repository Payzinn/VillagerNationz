package io.github.villagernations.forge.gametest;

import static io.github.villagernations.forge.persistence.RegistryGameTests.legacy;

import com.mojang.authlib.GameProfile;
import io.github.villagernations.api.model.*;
import io.github.villagernations.core.application.WorldRuntime;
import io.github.villagernations.core.domain.*;
import io.github.villagernations.core.domain.Reputation.*;
import io.github.villagernations.forge.VillagerNationsMod;
import io.github.villagernations.forge.persistence.RegistryData;
import io.github.villagernations.forge.reputation.*;
import io.github.villagernations.forge.population.DefendResidents;
import io.netty.buffer.Unpooled;
import java.util.*;
import java.util.concurrent.*;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.*;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundMerchantOffersPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.*;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.gossip.GossipType;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.raid.Raid;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.world.item.*;
import net.minecraft.world.item.trading.*;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.structure.BuiltinStructures;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.event.entity.living.*;
import net.minecraftforge.event.entity.player.*;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.util.thread.SidedThreadGroups;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(VillagerNationsMod.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ReputationGameTests {
    private ReputationGameTests() {}

    private static final String ROOM = "populationgametests.room";
    private static final ChunkKey CENTER = new ChunkKey("minecraft:overworld", 0, 0);

    private static SettlementId village(WorldRuntime runtime) {
        return runtime.observe(new VillageSite(CENTER, "minecraft:village_plains", 8, 64, 8)).orElseThrow().id();
    }

    private static int score(WorldRuntime runtime, Pair key) {
        return runtime.queries().reputation(key.player(), key.settlement()).orElseThrow()
            .reputation().points().intValueExact();
    }

    @GameTest(template = ROOM)
    public static void reputationMigration(GameTestHelper h) {
        var data = new RegistryData();
        SettlementId id;
        try (var runtime = new WorldRuntime(data, () -> 20, UUID::randomUUID)) {
            id = village(runtime);
            runtime.updateTerritories(0, 200, false, k -> Optional.empty(), () -> true);
        }
        var previous = legacy(data);
        previous.putInt("schemaVersion", 5);
        previous.remove("diplomacy");
        previous.remove("reputations");
        previous.remove("reputationSequence");
        var migrated = RegistryData.decode(previous);
        var key = new Pair(new PlayerId(new UUID(40, 4)), id);
        var event = new Action(new UUID(4, 1), 20, key, Cause.EMERALD_BLOCK);
        var history = new ArrayList<Changed>();
        try (var runtime = new WorldRuntime(migrated, () -> 20, UUID::randomUUID, ignored -> {},
                () -> ReputationRules.DEFAULT, history::add)) {
            h.assertTrue(migrated.isDirty() && score(runtime, key) == 0
                && runtime.queries().owner(CENTER).orElseThrow().owner().equals(id), "Lost v5 territory");
            migrated.setDirty(false);
            runtime.record(event).orElseThrow();
            h.assertTrue(runtime.record(event).isEmpty() && history.size() == 1 && history.get(0).after() == 5
                && migrated.isDirty(), "Repeated history or missing write");
        }
        var tag = migrated.save(new CompoundTag());
        var reload = RegistryData.decode(tag);
        try (var session = new WorldRuntime(reload, () -> 20, UUID::randomUUID)) {
            h.assertTrue(score(session, key) == 5 && session.record(event).isEmpty()
                && session.record(new Action(new UUID(4, 2), 20, key, Cause.EMERALD)).isEmpty()
                && !reload.isDirty(), "Score, duplicate guard or gift limit lost");
        }
        tag = legacy(migrated);
        var rows = tag.getList("reputations", Tag.TAG_COMPOUND);
        rows.add(rows.getCompound(0).copy());
        try {
            RegistryData.decode(tag);
            h.fail("Duplicate reputation accepted");
        } catch (IllegalArgumentException expected) {
            h.assertTrue(rows.size() == 2, "Corrupt input changed");
        }
        h.succeed();
    }

    private static MerchantOffer offer(int base) {
        return new MerchantOffer(new ItemStack(Items.EMERALD, base), new ItemStack(Items.APPLE), 20, 1, 0.1f);
    }

    @GameTest(template = ROOM)
    public static void actualPriceEdges(GameTestHelper h) {
        var v = h.spawn(EntityType.VILLAGER, 2, 2, 2);
        var buyer = h.makeMockPlayer();
        int[] scores = {-40, -11, -10, 10, 11, 50, 51, 80, 81, 100};
        int[] prices = {25, 25, 20, 20, 18, 18, 16, 16, 14, 14};
        for (int i = 0; i < scores.length; i++) {
            var offers = new MerchantOffers();
            offers.add(offer(20));
            offers.add(offer(1));
            offers.add(offer(64));
            v.setOffers(offers);
            v.setTradingPlayer(buyer);
            var status = ReputationRules.DEFAULT.status(scores[i]);
            TradePrices.apply(v, buyer, status);
            TradePrices.apply(v, buyer, status);
            var current = v.getOffers().get(0);
            h.assertTrue(current.getCostA().getCount() == prices[i]
                && !current.take(new ItemStack(Items.EMERALD, prices[i] - 1), ItemStack.EMPTY)
                && current.take(new ItemStack(Items.EMERALD, prices[i]), ItemStack.EMPTY), "Wrong payment");
            h.assertTrue(!offers.get(1).take(ItemStack.EMPTY, ItemStack.EMPTY)
                && offers.get(1).getCostA().getCount() == 1 && offers.get(2).getCostA().getCount() <= 64,
                "Invalid stack size");
            var buffer = new FriendlyByteBuf(Unpooled.buffer());
            try {
                offers.writeToStream(buffer);
                h.assertTrue(MerchantOffers.createFromStream(buffer).get(0).getCostA().getCount() == prices[i],
                    "Client quote differs from server");
            } finally {
                buffer.release();
            }
            h.assertTrue(new MerchantOffer(current.createTag()).getCostA().getCount() == 20,
                "Session adjustment persisted");
            v.setTradingPlayer(null);
            h.assertTrue(current.getCostA().getCount() == 20, "Price leaked after close");
        }
        v.discard();
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void integratedPriceCopy(GameTestHelper h) {
        var seller = h.spawn(EntityType.VILLAGER, 2, 2, 2);
        var buyer = h.makeMockPlayer();
        var offers = new MerchantOffers();
        offers.add(offer(20));
        seller.setOffers(offers);
        seller.setTradingPlayer(buyer);
        TradePrices.apply(seller, buyer, Standing.Status.FRIENDLY);
        // Local connections pass the packet object directly. The client listener copies its offers via NBT.
        var packet = new ClientboundMerchantOffersPacket(1, offers, 1, 0, true, true);
        var quote = new FutureTask<>(() ->
            new MerchantOffers(packet.getOffers().createTag()).get(0).getCostA().getCount());
        new Thread(SidedThreadGroups.CLIENT, quote, "Local offer copy").start();
        try {
            h.assertTrue(quote.get(5, TimeUnit.SECONDS) == 18, "Local client lost the server discount");
            h.assertTrue(new MerchantOffers(offers.createTag()).get(0).getCostA().getCount() == 20,
                "Local client quote leaked into the save");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        } catch (ExecutionException | TimeoutException failure) {
            throw new IllegalStateException(failure);
        } finally {
            seller.setTradingPlayer(null);
            seller.discard();
        }
        h.succeed();
    }

    /** Route real vanilla menu and payment callbacks to an isolated registry for the duration of one test. */
    public record Bridge(ReputationEvents events) {
        @SubscribeEvent public void opened(PlayerContainerEvent.Open e) { events.opened(e); }
        @SubscribeEvent public void traded(TradeWithVillagerEvent e) { events.trade(e); }
        @SubscribeEvent public void clicked(PlayerInteractEvent.EntityInteract e) { events.interact(e); }
        @SubscribeEvent public void hurt(LivingDamageEvent e) { events.hurt(e); }
        @SubscribeEvent public void death(LivingDeathEvent e) { events.death(e); }
    }

    private static ServerPlayer player(GameTestHelper h, int index) {
        return new FakePlayer(h.getLevel(), new GameProfile(new UUID(923, index), "Tester" + index));
    }

    private static Villager member(GameTestHelper h, WorldRuntime r, SettlementId id, int x) {
        var v = h.spawn(EntityType.VILLAGER, x, 2, 3);
        v.setNoAi(true);
        r.populationStore().join(v.getUUID(), Optional.empty(), Optional.of(id)).orElseThrow();
        return v;
    }

    @GameTest(template = ROOM)
    public static void sameTickDistinctVillagers(GameTestHelper h) {
        var p = player(h, 6);
        var data = new RegistryData();
        var history = new ArrayList<Changed>();
        var players = Map.of(p.getUUID(), p);
        var source = p.damageSources().playerAttack(p);
        Pair key;
        Villager first, second;
        try (var runtime = new WorldRuntime(data, () -> 20, UUID::randomUUID, ignored -> {},
                () -> ReputationRules.DEFAULT, history::add)) {
            var id = village(runtime);
            key = new Pair(new PlayerId(p.getUUID()), id);
            first = member(h, runtime, id, 1);
            second = member(h, runtime, id, 2);
            var events = new ReputationEvents(runtime, players::get);
            var bridge = new Bridge(events);
            MinecraftForge.EVENT_BUS.register(bridge);
            try {
                first.hurt(source, 1);
                second.hurt(source, 1);
                h.assertTrue(score(runtime, key) == -10 && history.size() == 2
                    && !history.get(0).action().id().equals(history.get(1).action().id()),
                    "Distinct villagers collapsed in the same tick");
                events.hurt(new LivingDamageEvent(first, source, 1));
                events.hurt(new LivingDamageEvent(second, source, 1));
                h.assertTrue(score(runtime, key) == -10 && history.size() == 2, "Damage replay counted");
            } finally {
                MinecraftForge.EVENT_BUS.unregister(bridge);
            }
        }
        var restored = RegistryData.decode(data.save(new CompoundTag()));
        try (var runtime = new WorldRuntime(restored, () -> 20, UUID::randomUUID, ignored -> {},
                () -> ReputationRules.DEFAULT, history::add)) {
            var events = new ReputationEvents(runtime, players::get);
            events.hurt(new LivingDamageEvent(second, source, 1));
            events.hurt(new LivingDamageEvent(first, source, 1));
            h.assertTrue(score(runtime, key) == -10 && history.size() == 2 && !restored.isDirty(),
                "Damage replay after load counted");
            var third = member(h, runtime, key.settlement(), 3);
            events.hurt(new LivingDamageEvent(third, source, 1));
            h.assertTrue(score(runtime, key) == -15 && history.size() == 3 && history.get(2).sequence() == 3,
                "Fresh event after load lost");
            third.discard();
        } finally {
            first.discard();
            second.discard();
        }
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void wholeDonationsOnly(GameTestHelper h) {
        var p = player(h, 7);
        p.setShiftKeyDown(true);
        var data = new RegistryData();
        long[] clock = {1};
        var history = new ArrayList<Changed>();
        try (var runtime = new WorldRuntime(data, () -> clock[0], UUID::randomUUID, ignored -> {},
                () -> ReputationRules.DEFAULT, history::add)) {
            var id = village(runtime);
            var key = new Pair(new PlayerId(p.getUUID()), id);
            var v = member(h, runtime, id, 2);
            var players = Map.of(p.getUUID(), p);
            var bridge = new Bridge(new ReputationEvents(runtime, players::get));
            MinecraftForge.EVENT_BUS.register(bridge);
            try {
                var hand = InteractionHand.MAIN_HAND;
                var gems = new ItemStack(Items.EMERALD, 7);
                var blocks = new ItemStack(Items.EMERALD_BLOCK, 20);
                p.setItemInHand(hand, gems);
                for (int i = 0; i < 4; i++) {
                    p.interactOn(v, hand);
                    clock[0]++;
                }
                data.setDirty(false);
                p.setItemInHand(hand, blocks);
                p.interactOn(v, hand);
                h.assertTrue(blocks.getCount() == 20 && score(runtime, key) == 4 && !data.isDirty()
                    && history.size() == 4, "Partial block at daily limit");
                p.setItemInHand(hand, gems);
                p.interactOn(v, hand);
                clock[0]++;
                p.interactOn(v, hand);
                h.assertTrue(gems.getCount() == 2 && score(runtime, key) == 5, "Last daily point unavailable");
                p.setItemInHand(hand, blocks);
                for (int i = 1; i <= 18; i++) {
                    clock[0] = i * Reputation.DAY;
                    p.interactOn(v, hand);
                }
                h.assertTrue(blocks.getCount() == 2 && score(runtime, key) == 95, "Whole block payment mismatch");
                clock[0] += Reputation.DAY;
                for (int i = 0; i < 4; i++) {
                    runtime.record(new Action(UUID.randomUUID(), clock[0], key, Cause.TRADE)).orElseThrow();
                }
                data.setDirty(false);
                p.interactOn(v, hand);
                h.assertTrue(blocks.getCount() == 2 && score(runtime, key) == 99 && !data.isDirty()
                    && history.size() == 27, "Partial block near maximum");
                p.setItemInHand(hand, gems);
                p.interactOn(v, hand);
                clock[0]++;
                p.interactOn(v, hand);
                h.assertTrue(gems.getCount() == 1 && score(runtime, key) == 100 && history.size() == 28,
                    "Last reputation point or item cost incorrect");
            } finally {
                MinecraftForge.EVENT_BUS.unregister(bridge);
                v.discard();
            }
        }
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void twoCustomers(GameTestHelper h) {
        var a = player(h, 1);
        var b = player(h, 2);
        var players = Map.of(a.getUUID(), a, b.getUUID(), b);
        try (var runtime = new WorldRuntime(new RegistryData(), () -> 10, UUID::randomUUID)) {
            var id = village(runtime);
            var v = member(h, runtime, id, 2);
            var offers = new MerchantOffers();
            offers.add(offer(20));
            v.setOffers(offers);
            var key = new Pair(new PlayerId(a.getUUID()), id);
            runtime.record(new Action(UUID.randomUUID(), 10, key, Cause.CURE)).orElseThrow();
            var events = new ReputationEvents(runtime, players::get);
            var bridge = new Bridge(events);
            MinecraftForge.EVENT_BUS.register(bridge);
            try {
                v.getGossips().add(a.getUUID(), GossipType.MINOR_POSITIVE, 10);
                a.addEffect(new MobEffectInstance(MobEffects.HERO_OF_THE_VILLAGE, 100, 0));
                a.interactOn(v, InteractionHand.MAIN_HAND);
                var menu = (MerchantMenu) a.containerMenu;
                // 20 - 1 from gossip - 6 from Hero, then 10 percent off 13.
                h.assertTrue(menu.getOffers().get(0).getCostA().getCount() == 12, "Gossip or hero price lost");
                menu.getSlot(0).set(new ItemStack(Items.EMERALD, 12));
                var output = menu.getSlot(2);
                h.assertTrue(output.hasItem(), "No trade result");
                output.onTake(a, output.remove(1));
                events.trade(new TradeWithVillagerEvent(a, offers.get(0), v));
                h.assertTrue(score(runtime, key) == 21 && offers.get(0).getUses() == 1
                    && menu.getSlot(0).getItem().isEmpty(), "Trade not charged exactly once");
                a.closeContainer();
                b.interactOn(v, InteractionHand.MAIN_HAND);
                h.assertTrue(((MerchantMenu) b.containerMenu).getOffers().get(0).getCostA().getCount() == 20
                    && score(runtime, new Pair(new PlayerId(b.getUUID()), id)) == 0, "Second customer inherited discount");
                b.closeContainer();
            } finally {
                MinecraftForge.EVENT_BUS.unregister(bridge);
                v.discard();
            }
        }
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void raidOutsideClaim(GameTestHelper h) {
        var level = h.getLevel();
        var pos = h.absolutePos(new net.minecraft.core.BlockPos(2, 2, 2));
        var chunk = level.getChunkAt(pos);
        var previous = new HashMap<>(chunk.getAllReferences());
        var type = level.registryAccess().registryOrThrow(Registries.STRUCTURE)
            .getOrThrow(BuiltinStructures.VILLAGE_PLAINS);
        var player = player(h, 8);
        var start = new ChunkPos(chunk.getPos().x + 1, chunk.getPos().z);
        var other = new ChunkPos(start.x + 1, start.z);
        try (var runtime = new WorldRuntime(new RegistryData(), () -> 1, UUID::randomUUID)) {
            var events = new ReputationEvents(runtime, id -> player.getUUID().equals(id) ? player : null);
            var village = runtime.observe(site(start)).orElseThrow().id();
            var pair = new Pair(new PlayerId(player.getUUID()), village);
            var raid = new Raid(6, level, pos);
            raid.addHeroOfTheVillage(player);
            var tag = raid.save(new CompoundTag());
            tag.putString("Status", "victory");
            var victory = new Raid(level, tag);
            chunk.setAllReferences(Map.of());
            events.rewardHero(player, victory, 200);
            h.assertTrue(score(runtime, pair) == 0, "Raid credited by proximity alone");
            chunk.addReferenceForStructure(type, start.toLong());
            chunk.addReferenceForStructure(type, other.toLong());
            events.rewardHero(player, victory, 200);
            h.assertTrue(score(runtime, pair) == 0, "Unknown village reference ignored");
            var second = runtime.observe(site(other)).orElseThrow().id();
            events.rewardHero(player, victory, 200);
            h.assertTrue(score(runtime, pair) == 0 && score(runtime, new Pair(pair.player(), second)) == 0,
                "Ambiguous raid credited");
            chunk.getReferencesForStructure(type).remove(other.toLong());
            events.rewardHero(player, victory, 200);
            events.rewardHero(player, victory, 200);
            h.assertTrue(score(runtime, pair) == 25, "Winning hero missed outside the claimed center chunk");
        } finally {
            chunk.setAllReferences(previous);
        }
        h.succeed();
    }

    private static VillageSite site(ChunkPos pos) {
        return new VillageSite(new ChunkKey("minecraft:overworld", pos.x, pos.z),
            "minecraft:village_plains", pos.getMiddleBlockX(), 64, pos.getMiddleBlockZ());
    }

    @GameTest(template = ROOM)
    public static void firstTreatyClosesHostileTrade(GameTestHelper h) {
        checkFirstTreaty(h, false);
        checkFirstTreaty(h, true);
        h.succeed();
    }

    private static void checkFirstTreaty(GameTestHelper h, boolean beforeAction) {
        var p = player(h, beforeAction ? 13 : 12);
        long[] time = {0};
        try (var r = new WorldRuntime(new RegistryData(), () -> time[0], () -> new UUID(58, 1))) {
            var rules = new DiplomacyRules(1024, 200, 50, 99, 99, 1, 1, 2, 4);
            r.configureDiplomacy(() -> rules, () -> 100, event -> {});
            var home = village(r);
            var other = r.observe(site(new ChunkPos(5, 0))).orElseThrow().id();
            var key = new Pair(new PlayerId(p.getUUID()), home);
            var remote = new Pair(key.player(), other);
            for (int i = 0; i < 7; i++) {
                r.record(new Action(new UUID(62, i), 0, i < 2 ? key : remote, Cause.GUARD_KILLED)).orElseThrow();
            }
            var events = new ReputationEvents(r, uuid -> p.getUUID().equals(uuid) ? p : null);
            var bridge = new Bridge(events);
            var seller = member(h, r, home, 1);
            var offers = new MerchantOffers();
            offers.add(offer(20));
            seller.setOffers(offers);
            MinecraftForge.EVENT_BUS.register(bridge);
            try {
                p.interactOn(seller, InteractionHand.MAIN_HAND);
                h.assertTrue(p.containerMenu instanceof MerchantMenu && score(r, key) == -40, "No active trade");
                for (int i = 0; i < 50 && r.queries().allies(home).isEmpty(); i++) {
                    time[0] = (long) i * rules.interval();
                    events.endTick();
                    for (int step = 0; step < 8 && r.updateDiplomacy(() -> false) > 0; step++) {
                        if (beforeAction && r.diplomacyStats().aligning()) break;
                    }
                }
                if (beforeAction) {
                    h.assertTrue(r.diplomacyStats().aligning(), "Expected an interrupted adjustment");
                    var trade = new Action(new UUID(62, 8), time[0], key, Cause.TRADE);
                    h.assertTrue(r.record(trade).isEmpty(), "Newly hostile trade was credited");
                }
                h.assertTrue(r.queries().allies(home).equals(List.of(other)) && score(r, key) == -46,
                    "Expected the first treaty to lower standing from -40 to -46");
                h.assertTrue(!(p.containerMenu instanceof MerchantMenu) && !seller.isTrading(),
                    "Initial alliance adjustment left a hostile trade open");
            } finally {
                MinecraftForge.EVENT_BUS.unregister(bridge);
                seller.discard();
            }
        }
    }

    @GameTest(template = ROOM)
    public static void factionPenaltyClosesTradeAndAlertsDefenders(GameTestHelper h) {
        var p = player(h, 14);
        var data = new RegistryData();
        long[] tick = {0};
        try (var r = new WorldRuntime(data, () -> tick[0], () -> new UUID(58, 1))) {
            var home = village(r);
            var other = r.observe(site(new ChunkPos(5, 0))).orElseThrow().id();
            DiplomacyGameTests.elect(h, r, data, tick, List.of(home, other), new ArrayList<>());
            var key = new Pair(new PlayerId(p.getUUID()), home);
            for (int i = 0; i < 2; i++)
                r.record(new Action(new UUID(61, i), tick[0], key, Cause.GUARD_KILLED)).orElseThrow();
            var events = new ReputationEvents(r, uuid -> p.getUUID().equals(uuid) ? p : null);
            var bridge = new Bridge(events);
            var seller = member(h, r, home, 1);
            var victim = member(h, r, other, 3);
            var defender = h.spawn(EntityType.IRON_GOLEM, 2, 2, 2);
            p.setPos(defender.position());
            DefendResidents.attach(defender, r, home);
            var goal = defender.targetSelector.getAvailableGoals().stream().map(g -> g.getGoal())
                .filter(DefendResidents.class::isInstance).map(DefendResidents.class::cast).findFirst().orElseThrow();
            var offers = new MerchantOffers();
            offers.add(offer(20));
            seller.setOffers(offers);
            MinecraftForge.EVENT_BUS.register(bridge);
            try {
                p.interactOn(seller, InteractionHand.MAIN_HAND);
                h.assertTrue(p.containerMenu instanceof MerchantMenu && !goal.eligible(p), "No neutral trade");
                events.hurt(new LivingDamageEvent(victim, p.damageSources().playerAttack(p), 1));
                h.assertTrue(score(r, key) == -43 && !(p.containerMenu instanceof MerchantMenu)
                    && !seller.isTrading() && goal.eligible(p), "Faction penalty not applied to trade and defence");
            } finally {
                MinecraftForge.EVENT_BUS.unregister(bridge);
                seller.discard();
                victim.discard();
                defender.discard();
            }
        }
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void allyPenaltyClosesTrade(GameTestHelper h) {
        var p = player(h, 11);
        var data = new RegistryData();
        try (var r = new WorldRuntime(data, () -> 1, UUID::randomUUID)) {
            var a = village(r);
            var b = r.observe(site(new ChunkPos(5, 0))).orElseThrow().id();
            var key = new Pair(new PlayerId(p.getUUID()), a);
            for (int i = 0; i < 2; i++) r.record(new Action(new UUID(6, i), 1, key, Cause.GUARD_KILLED)).orElseThrow();
            boolean ordered = a.value().compareTo(b.value()) < 0;
            data.registry().orElseThrow().diplomacy().restoreLink(ordered ? a : b, ordered ? b : a,
                new Diplomacy.Link(40, true, true, 0, 0));
            var events = new ReputationEvents(r, uuid -> p.getUUID().equals(uuid) ? p : null);
            var bridge = new Bridge(events);
            var seller = member(h, r, a, 1);
            var victim = member(h, r, b, 3);
            var offers = new MerchantOffers();
            offers.add(offer(20));
            seller.setOffers(offers);
            MinecraftForge.EVENT_BUS.register(bridge);
            try {
                p.interactOn(seller, InteractionHand.MAIN_HAND);
                h.assertTrue(p.containerMenu instanceof MerchantMenu && score(r, key) == -40, "No active trade");
                events.hurt(new LivingDamageEvent(victim, p.damageSources().playerAttack(p), 1));
                h.assertTrue(score(r, key) == -42 && !(p.containerMenu instanceof MerchantMenu)
                    && !seller.isTrading(), "Allied penalty left hostile trade open");
            } finally {
                MinecraftForge.EVENT_BUS.unregister(bridge);
                seller.discard();
                victim.discard();
            }
        }
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void attributionAndDonation(GameTestHelper h) {
        var p = player(h, 3);
        long[] clock = {1};
        try (var runtime = new WorldRuntime(new RegistryData(), () -> clock[0], UUID::randomUUID)) {
            var id = village(runtime);
            var key = new Pair(new PlayerId(p.getUUID()), id);
            var events = new ReputationEvents(runtime, uuid -> p.getUUID().equals(uuid) ? p : null);
            var bridge = new Bridge(events);
            MinecraftForge.EVENT_BUS.register(bridge);
            var seller = member(h, runtime, id, 1);
            var offers = new MerchantOffers();
            offers.add(offer(20));
            seller.setOffers(offers);
            try {
                var source = p.damageSources().playerAttack(p);
                var hit = new LivingDamageEvent(seller, source, 1);
                events.hurt(hit);
                events.hurt(hit);
                events.hurt(new LivingDamageEvent(seller, p.damageSources().playerAttack(player(h, 5)), 1));
                events.death(new LivingDeathEvent(seller, p.damageSources().fall()));
                h.assertTrue(score(runtime, key) == -5, "Invalid damage attribution");
                for (int i = 0; i < 2; i++) {
                    var victim = member(h, runtime, id, i + 3);
                    victim.hurt(source, 100);
                    events.death(new LivingDeathEvent(victim, source));
                    victim.discard();
                }
                h.assertTrue(score(runtime, key) == -55, "Lethal hit counted twice");
                p.interactOn(seller, InteractionHand.MAIN_HAND);
                h.assertTrue(!(p.containerMenu instanceof MerchantMenu) && !seller.isTrading(), "Hostile trade allowed");
                p.setShiftKeyDown(true);
                p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.EMERALD_BLOCK, 4));
                for (int i = 0; i < 3; i++) {
                    p.interactOn(seller, InteractionHand.MAIN_HAND);
                    clock[0]++;
                    p.interactOn(seller, InteractionHand.MAIN_HAND);
                    clock[0] += Reputation.DAY;
                }
                h.assertTrue(score(runtime, key) == -40 && p.getMainHandItem().getCount() == 1,
                    "Gift cost or quota mismatch");
                p.setShiftKeyDown(false);
                p.interactOn(seller, InteractionHand.MAIN_HAND);
                h.assertTrue(p.containerMenu instanceof MerchantMenu && offers.get(0).getCostA().getCount() == 25,
                    "Trade not restored");
                p.closeContainer();
                var raid = new Raid(5, h.getLevel(), new net.minecraft.core.BlockPos(8, 64, 8));
                raid.addHeroOfTheVillage(p);
                events.rewardHero(p, raid, 200);
                h.assertTrue(score(runtime, key) == -40, "Unfinished raid rewarded");
                var nbt = raid.save(new CompoundTag());
                nbt.putString("Status", "victory");
                events.rewardHero(p, new Raid(h.getLevel(), nbt), 200);
                h.assertTrue(score(runtime, key) == -15, "Winning defender missed");
                var zombie = h.spawn(EntityType.ZOMBIE_VILLAGER, 4, 2, 4);
                var cure = new CompoundTag();
                zombie.addAdditionalSaveData(cure);
                cure.putUUID("ConversionPlayer", p.getUUID());
                cure.putInt("ConversionTime", 10);
                zombie.readAdditionalSaveData(cure);
                events.cure(zombie, seller);
                events.cure(zombie, seller);
                h.assertTrue(score(runtime, key) == 5, "Cure attribution failed");
                zombie.discard();
            } finally {
                MinecraftForge.EVENT_BUS.unregister(bridge);
                seller.discard();
            }
        }
        h.succeed();
    }
}
