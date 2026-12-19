package io.github.villagernations.forge.network;

import io.github.villagernations.api.model.*;
import io.github.villagernations.core.application.WorldRuntime;
import java.util.*;
import java.util.function.Consumer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.network.*;
import net.minecraftforge.network.simple.SimpleChannel;

/** One transient entity ID and three colour bytes, only to clients already tracking that entity. */
public final class BeltSync {
    private static final String VERSION = "1";
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
        ResourceLocation.fromNamespaceAndPath("villagernations", "belts"), () -> VERSION, VERSION::equals, VERSION::equals);
    private static Consumer<Colour> receiver = ignored -> {};
    private final Map<UUID, Integer> visible = new HashMap<>();

    public record Colour(int entity, int rgb) {}

    public static void register() {
        CHANNEL.messageBuilder(Colour.class, 0, NetworkDirection.PLAY_TO_CLIENT)
            .encoder((msg, out) -> out.writeVarInt(msg.entity()).writeMedium(msg.rgb()))
            .decoder(in -> new Colour(in.readVarInt(), in.readUnsignedMedium()))
            .consumerMainThread((msg, context) -> receiver.accept(msg)).add();
    }

    public static void onClient(Consumer<Colour> client) { receiver = client; }

    public void assign(LivingEntity entity, WorldRuntime runtime, NpcView row) {
        row.settlement().flatMap(runtime.queries()::settlement).flatMap(SettlementView::details).ifPresent(details -> {
            int rgb = details.rgb();
            if (!Objects.equals(visible.put(entity.getUUID(), rgb), rgb)) {
                CHANNEL.send(PacketDistributor.TRACKING_ENTITY.with(() -> entity), new Colour(entity.getId(), rgb));
            }
        });
    }

    public void tracking(ServerPlayer player, LivingEntity entity) {
        Integer rgb = visible.get(entity.getUUID());
        if (rgb != null) CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new Colour(entity.getId(), rgb));
    }

    public void leave(UUID id) { visible.remove(id); }
}
