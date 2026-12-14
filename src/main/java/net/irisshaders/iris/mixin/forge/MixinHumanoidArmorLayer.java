package net.irisshaders.iris.mixin.forge;

import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import net.irisshaders.iris.helpers.EntityState;
import net.irisshaders.iris.shaderpack.materialmap.NamespacedId;
import net.irisshaders.iris.shaderpack.materialmap.WorldRenderingSettings;
import net.irisshaders.iris.uniforms.CapturedRenderingState;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ArmorMaterial;
import net.minecraft.world.item.armortrim.ArmorTrim;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(HumanoidArmorLayer.class)
public abstract class MixinHumanoidArmorLayer {

	@Inject(
			method = "renderTrim(Lnet/minecraft/core/Holder;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;ILnet/minecraft/world/item/armortrim/ArmorTrim;Lnet/minecraft/client/model/HumanoidModel;Z)V",
			at = @At("HEAD"),
			remap = true
	)
	private void changeTrimTempForge(
			Holder<ArmorMaterial> holder,
			PoseStack poseStack,
			MultiBufferSource multiBufferSource,
			int packedLight,
			ArmorTrim armorTrim,
			HumanoidModel<?> model,
			boolean usesInnerModel,
			CallbackInfo ci
	) {
		if (WorldRenderingSettings.INSTANCE.getItemIds() == null) {
			return;
		}

		EntityState.interposeItemId(
				WorldRenderingSettings.INSTANCE.getItemIds().applyAsInt(
						new NamespacedId(
								"minecraft",
								"trim_" + armorTrim.material().value().assetName()
						)
				)
		);
	}

	@Inject(
			method = "renderArmorPiece(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/entity/EquipmentSlot;ILnet/minecraft/client/model/HumanoidModel;)V",
			at = @At(
					value = "INVOKE",
					target = "Lnet/minecraft/client/model/HumanoidModel;copyPropertiesTo(Lnet/minecraft/client/model/HumanoidModel;)V"
			),
			require = 0
	)
	private void changeIdF(
			PoseStack poseStack,
			MultiBufferSource bufferSource,
			LivingEntity livingEntity,
			EquipmentSlot slot,
			int packedLight,
			HumanoidModel<?> model,
			CallbackInfo ci,
			@Local ArmorItem armorItem
	) {
		if (WorldRenderingSettings.INSTANCE.getItemIds() == null) {
			return;
		}

		ResourceLocation location = BuiltInRegistries.ITEM.getKey(armorItem);

		CapturedRenderingState.INSTANCE.setCurrentRenderedItem(
				WorldRenderingSettings.INSTANCE.getItemIds().applyAsInt(
						new NamespacedId(
								location.getNamespace(),
								location.getPath()
						)
				)
		);
	}

	@Inject(
			method = "renderTrim(Lnet/minecraft/core/Holder;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;ILnet/minecraft/world/item/armortrim/ArmorTrim;Lnet/minecraft/client/model/HumanoidModel;Z)V",
			at = @At("HEAD"),
			remap = true
	)
	private void changeTrimTemp2Forge(
			Holder<ArmorMaterial> holder,
			PoseStack poseStack,
			MultiBufferSource multiBufferSource,
			int packedLight,
			ArmorTrim armorTrim,
			HumanoidModel<?> model,
			boolean usesInnerModel,
			CallbackInfo ci
	) {
		EntityState.restoreItemId();
	}
}