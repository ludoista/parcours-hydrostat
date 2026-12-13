package dev.ludoista.hydrostat.client.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.ludoista.hydrostat.client.state.HydrostatEntityState;
import dev.ludoista.hydrostat.client.state.HydrostatRenderStateAccess;
import dev.ludoista.hydrostat.client.state.HydrostatStateManager;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.layers.WingsLayer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.HumanoidRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Synchronizes Elytra transforms in {@link WingsLayer} with the player's procedural torso deltas.
 * Note: {@code CapeLayer} uses {@code PlayerCapeModel} (a subclass of {@code PlayerModel} whose
 * {@code cape} part is a child of {@code body}), so capes automatically inherit torso deltas via
 * {@link PlayerModelMixin} without double-transforming.
 */
@Mixin(WingsLayer.class)
public abstract class WingsLayerMixin {
	private static final float INV_MODEL_SCALE = 1.0f / 16.0f;
	private static final float ROTATION_EPSILON = 1.0e-5f;

	@Inject(
		method = "submit(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;ILnet/minecraft/client/renderer/entity/state/HumanoidRenderState;FF)V",
		at = @At(
			value = "INVOKE",
			target = "Lcom/mojang/blaze3d/vertex/PoseStack;translate(FFF)V"
		)
	)
	private void hydrostat$syncElytraToTorso(
		PoseStack poseStack,
		SubmitNodeCollector submitNodeCollector,
		int packedLight,
		HumanoidRenderState renderState,
		float yRot,
		float xRot,
		CallbackInfo ci
	) {
		if (!(renderState instanceof AvatarRenderState avatarState)) {
			return;
		}
		if (!((HydrostatRenderStateAccess) avatarState).hydrostat$isWorldRender()) {
			return;
		}

		HydrostatEntityState state = HydrostatStateManager.getState(avatarState.id);
		if (state == null || !state.hasActiveDeltas) {
			return;
		}

		poseStack.translate(
			state.bodyXOffset * INV_MODEL_SCALE,
			state.bodyYOffset * INV_MODEL_SCALE,
			state.bodyZOffset * INV_MODEL_SCALE
		);
		if (Math.abs(state.bodyXRot) > ROTATION_EPSILON
			|| Math.abs(state.bodyYRot) > ROTATION_EPSILON
			|| Math.abs(state.bodyZRot) > ROTATION_EPSILON) {
			poseStack.rotate(state.bodyPoseQuat);
		}
	}
}
