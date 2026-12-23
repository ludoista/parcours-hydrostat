package dev.ludoista.hydrostat.client.mixin;

import dev.ludoista.hydrostat.client.config.HydrostatConfig;
import dev.ludoista.hydrostat.client.state.HydrostatEntityState;
import dev.ludoista.hydrostat.client.state.HydrostatRenderStateAccess;
import dev.ludoista.hydrostat.client.state.HydrostatStateManager;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.HumanoidRenderState;
import net.minecraft.util.Mth;
import net.minecraft.world.item.SwingAnimationType;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Suppresses Vanilla's abrupt 6-tick whip swing ({@code SwingAnimationType.WHACK}) and
 * out-of-water breaststroke crawling limbs on world-rendered player avatars when Hydrostat
 * is active, allowing Hydrostat's procedural choreographers to drive full-duration swings
 * and prone crawling cleanly.
 */
@Mixin(HumanoidModel.class)
public abstract class HumanoidModelMixin {
	@Unique
	private static final float CRAWL_HEAD_PITCH_RAD = -Mth.PI / 4.0f;

	@Shadow
	@Final
	public ModelPart head;

	@Unique
	private static AvatarRenderState asActiveWorldAvatar(HumanoidRenderState renderState) {
		if (!(renderState instanceof AvatarRenderState avatarState)
			|| !((HydrostatRenderStateAccess) avatarState).hydrostat$isWorldRender()) {
			return null;
		}
		HydrostatConfig config = HydrostatConfig.get();
		if (!config.enabled || config.globalIntensity <= 1.0e-4f) {
			return null;
		}
		return avatarState;
	}

	@Inject(
		method = "setupAttackAnimation(Lnet/minecraft/client/renderer/entity/state/HumanoidRenderState;)V",
		at = @At("HEAD"),
		cancellable = true
	)
	private void hydrostat$replaceVanillaWhipSwing(HumanoidRenderState renderState, CallbackInfo ci) {
		AvatarRenderState avatarState = asActiveWorldAvatar(renderState);
		if (avatarState == null) {
			return;
		}
		if (avatarState.currentSwing != null
			&& avatarState.currentSwing.animation() != null
			&& avatarState.currentSwing.animation().type() != SwingAnimationType.STAB) {
			ci.cancel();
		}
	}

	@Inject(
		method = "setupSwimAnimation(Lnet/minecraft/client/renderer/entity/state/HumanoidRenderState;FF)V",
		at = @At("HEAD"),
		cancellable = true
	)
	private void hydrostat$replaceVanillaCrawlSwim(
		HumanoidRenderState renderState,
		float walkAnimationPos,
		float swimAmount,
		CallbackInfo ci
	) {
		AvatarRenderState avatarState = asActiveWorldAvatar(renderState);
		if (avatarState == null) {
			return;
		}
		HydrostatEntityState state = HydrostatStateManager.getState(avatarState.id);
		boolean crawlingOutOfWater = !avatarState.isInWater
			&& (avatarState.isVisuallySwimming || (state != null && state.activeCrawlBlend > 0.02f));
		if (!crawlingOutOfWater) {
			return;
		}
		// Keep Vanilla's forward-looking head pitch while prone, but skip breaststroke arms/legs
		// so Hydrostat's procedural crawling drives the limbs cleanly.
		if (!renderState.isFallFlying) {
			this.head.xRot = Mth.rotLerpRad(swimAmount, this.head.xRot, CRAWL_HEAD_PITCH_RAD);
		}
		ci.cancel();
	}
}
