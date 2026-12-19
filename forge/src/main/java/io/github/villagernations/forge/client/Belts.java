package io.github.villagernations.forge.client;

import com.mojang.blaze3d.vertex.PoseStack;
import io.github.villagernations.forge.integration.guardvillagers.GuardAdapter;
import io.github.villagernations.forge.network.BeltSync;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.*;
import net.minecraft.client.model.geom.*;
import net.minecraft.client.model.geom.builders.*;
import net.minecraft.client.renderer.*;
import net.minecraft.client.renderer.entity.*;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.*;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;

@Mod.EventBusSubscriber(modid = "villagernations", value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class Belts {
    private static final Map<Entity, Integer> COLOURS = new WeakHashMap<>();
    private static final ResourceLocation WEAVE = ResourceLocation.fromNamespaceAndPath(
        "villagernations", "textures/entity/belt.png");

    private Belts() {}

    @SubscribeEvent public static void setup(FMLClientSetupEvent event) {
        BeltSync.onClient(packet -> {
            var level = Minecraft.getInstance().level;
            if (level != null && level.getEntity(packet.entity()) instanceof LivingEntity entity) {
                COLOURS.put(entity, packet.rgb());
            }
        });
    }

    @SubscribeEvent public static void layers(EntityRenderersEvent.AddLayers event) {
        add(event.getRenderer(EntityType.VILLAGER));
        add(event.getRenderer(GuardAdapter.type()));
    }

    private static <T extends LivingEntity, M extends EntityModel<T>> void add(LivingEntityRenderer<T, M> renderer) {
        if (renderer != null) renderer.addLayer(new Band<>(renderer));
    }

    private static ModelPart band(float depth, float margin) {
        var mesh = new MeshDefinition();
        mesh.getRoot().addOrReplaceChild("strap", CubeListBuilder.create().texOffs(0, 0)
            .addBox(-4, 9.5f, -depth / 2, 8, 2, depth, new CubeDeformation(margin, 0, margin)), PartPose.ZERO);
        return LayerDefinition.create(mesh, 32, 8).bakeRoot();
    }

    private static final class Band<T extends LivingEntity, M extends EntityModel<T>> extends RenderLayer<T, M> {
        private final ModelPart robe = band(6, 0.62f);
        private final ModelPart tunic = band(4, 0.32f);
        private final ModelPart armour = band(4, 1.12f);

        Band(RenderLayerParent<T, M> parent) { super(parent); }

        @Override public void render(PoseStack pose, MultiBufferSource buffers, int light, T entity,
                float swing, float amount, float partial, float age, float yaw, float pitch) {
            var colour = COLOURS.get(entity);
            if (colour == null || entity.isInvisible()) return;
            ModelPart torso;
            ModelPart strap;
            if (getParentModel() instanceof VillagerModel<?> villager && villager.root().hasChild("body")) {
                torso = villager.root().getChild("body");
                strap = robe;
            } else if (getParentModel() instanceof HumanoidModel<?> guard) {
                torso = guard.body;
                strap = entity.getItemBySlot(EquipmentSlot.CHEST).isEmpty()
                    && entity.getItemBySlot(EquipmentSlot.LEGS).isEmpty() ? tunic : armour;
            } else return;
            if (!torso.visible) return;
            pose.pushPose();
            torso.translateAndRotate(pose);
            strap.render(pose, buffers.getBuffer(RenderType.entityCutoutNoCull(WEAVE)), light, OverlayTexture.NO_OVERLAY,
                (colour >> 16 & 255) / 255f, (colour >> 8 & 255) / 255f, (colour & 255) / 255f, 1f);
            pose.popPose();
        }
    }
}
