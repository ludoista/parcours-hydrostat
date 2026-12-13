package dev.ludoista.hydrostat.client.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.ludoista.hydrostat.client.config.HydrostatConfig;
import dev.ludoista.hydrostat.client.state.HydrostatEntityState;
import dev.ludoista.hydrostat.client.state.HydrostatRenderStateAccess;
import dev.ludoista.hydrostat.client.state.HydrostatStateManager;
import net.minecraft.client.entity.ClientAvatarEntity;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Avatar;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Extracts real-world avatar kinematics into {@link HydrostatStateManager}, marks
 * {@link AvatarRenderState} with its world vs. GUI origin, and replaces Vanilla's
 * feet-pivoted swimming transition with a smooth hip-centered hydrodynamic pivot.
 */
@Mixin(AvatarRenderer.class)
public abstract class AvatarRendererMixin<AvatarlikeEntity extends Avatar & ClientAvatarEntity>
	extends LivingEntityRenderer<AvatarlikeEntity, AvatarRenderState, PlayerModel> {
	protected AvatarRendererMixin(EntityRendererProvider.Context context, PlayerModel model, float shadowRadius) {
		super(context, model, shadowRadius);
	}

	@Inject(
		method = "extractRenderState(Lnet/minecraft/world/entity/Avatar;Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;F)V",
		at = @At("TAIL")
	)
	private void hydrostat$afterExtractRenderState(Avatar avatar, AvatarRenderState renderState, float partialTick, CallbackInfo ci) {
		HydrostatRenderStateAccess access = (HydrostatRenderStateAccess) renderState;
		if (HydrostatStateManager.isInWorldExtraction()) {
			access.hydrostat$setWorldRender(true);
			HydrostatStateManager.onExtractWorldAvatar(avatar, renderState, partialTick);
		} else {
			access.hydrostat$setWorldRender(false);
		}
	}

	@Inject(
		method = "setupRotations(Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;FF)V",
		at = @At("HEAD"),
		cancellable = true
	)
	private void hydrostat$smoothSwimSetupRotations(
		AvatarRenderState renderState,
		PoseStack poseStack,
		float bodyRot,
		float scale,
		CallbackInfo ci
	) {
		if (!((HydrostatRenderStateAccess) renderState).hydrostat$isWorldRender()) {
			return;
		}
		if (renderState.isAutoSpinAttack || !HydrostatConfig.get().enabled) {
			return;
		}
		HydrostatEntityState state = HydrostatStateManager.getState(renderState.id);
		if (state == null) {
			return;
		}
		float s = state.smoothSwimBlend;
		float e = state.smoothElytraBlend;
		boolean hasSwim = renderState.swimAmount > 0.0f || s > 1.0e-4f;
		boolean hasElytra = (renderState.isFallFlying || e > 1.0e-4f) && !(state.activeCrawlBlend > 0.20f && !renderState.isFallFlying);
		boolean hasClimbYaw = Math.abs(state.climbBodyYawDeltaDeg) > 0.05f;
		if (!hasSwim && !hasElytra && !hasClimbYaw) {
			return;
		}

		float worldShiftX = Mth.clamp(state.elytraWallSplatPushX + state.elytraAvoidShiftX, -0.24f, 0.24f);
		float worldShiftY = Mth.clamp(state.elytraAvoidShiftY, -0.20f, 0.20f);
		float worldShiftZ = Mth.clamp(state.elytraWallSplatPushZ + state.elytraAvoidShiftZ, -0.24f, 0.24f);
		if (Math.abs(worldShiftX) > 0.002f || Math.abs(worldShiftY) > 0.002f || Math.abs(worldShiftZ) > 0.002f) {
			// Push rendered model flush out of walls or subtly dodge cone obstacles (strictly <= 0.24 blocks)
			poseStack.translate(worldShiftX, worldShiftY, worldShiftZ);
		}

		super.setupRotations(renderState, poseStack, bodyRot, scale);

		if (hasClimbYaw) {
			// Keep body/limbs facing the climbable wall while head turns freely in PlayerModelMixin
			poseStack.rotateDegrees(Axis.YP, -state.climbBodyYawDeltaDeg);
		} else if (Math.abs(state.elytraWallSplatYawDeltaDeg) > 0.05f) {
			// Align chest/face squarely against the wall normal even when bodyRot lagged behind flight direction
			poseStack.rotateDegrees(Axis.YP, -state.elytraWallSplatYawDeltaDeg);
		}

		if (hasElytra) {
			// Center-of-mass (waist/chest) pivot instead of feet pivot:
			// Vertical drop to hitbox center (0.32) is strictly tied to how horizontal the body actually is
			// (sin(|pitch|)), so an upright/walking/post-splat avatar NEVER sinks into the floor!
			float splat = state.elytraWallSplatBlend;
			float comY = 0.90f;
			float horizontalness = Mth.clamp(Mth.sin(Mth.clamp(Math.abs(state.smoothElytraPitchDeg), 0.0f, 90.0f) * Mth.DEG_TO_RAD), 0.0f, 1.0f);
			float worldCenterY = Mth.lerp(horizontalness * e, comY, 0.32f);
			poseStack.translate(0.0f, worldCenterY, 0.0f);
			poseStack.rotateDegrees(Axis.XP, state.smoothElytraPitchDeg);
			if (renderState.shouldApplyFlyingYRot) {
				poseStack.rotate(Axis.YP, renderState.flyingYRot * e * (1.0f - splat));
			}
			if (Math.abs(state.elytraBankRollDeg) > 0.01f) {
				// Local Y runs along the spine (feet -> head) after XP pitch rotation: banks smoothly into turns
				poseStack.rotateDegrees(Axis.YP, state.elytraBankRollDeg * (1.0f - splat));
			}
			poseStack.translate(0.0f, -comY, 0.0f);
		} else if (hasSwim) {
			// Smooth hip/waist-centered pivot (eliminates Vanilla's feet-pivot swing and instant 1-block translate snap).
			// When facing a solid wall underwater, swimWallUpright smoothly restores an upright ready-to-swim stance.
			float swimOrient = s * (1.0f - 0.78f * state.swimWallUpright);
			float pivotY = 0.85f;
			float worldCenterY = Mth.lerp(swimOrient, pivotY, 0.30f) - state.swimCeilingDropBlocks;
			poseStack.translate(0.0f, worldCenterY, 0.0f);
			poseStack.rotateDegrees(Axis.XP, state.smoothSwimPitchDeg);
			if (Math.abs(state.swimBankRollDeg) > 0.01f) {
				// Local Y runs along the spine (feet -> head) after XP pitch rotation: banks smoothly into turns
				poseStack.rotateDegrees(Axis.YP, state.swimBankRollDeg);
			}
			poseStack.translate(0.0f, -Mth.lerp(swimOrient, pivotY, 1.00f), 0.0f);
		}
		ci.cancel();
	}
}
