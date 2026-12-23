package dev.ludoista.hydrostat.client.mixin;

import dev.ludoista.hydrostat.client.state.HydrostatEntityState;
import dev.ludoista.hydrostat.client.state.HydrostatRenderStateAccess;
import dev.ludoista.hydrostat.client.state.HydrostatStateManager;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Post-pose animation resolver running after vanilla and resource pack (EMF/CEM) pose evaluation
 * and prior to equipment/held-item render layers.
 * Reads cached O(1) deltas per entity ID without advancing physics and skips GUI/inventory renders.
 */
@Mixin(value = PlayerModel.class, priority = 2000)
public abstract class PlayerModelMixin extends HumanoidModel<AvatarRenderState> {
	protected PlayerModelMixin(ModelPart root) {
		super(root);
	}

	@Inject(
		method = "setupAnim(Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;)V",
		at = @At("TAIL")
	)
	private void hydrostat$afterSetupAnim(AvatarRenderState renderState, CallbackInfo ci) {
		if (!((HydrostatRenderStateAccess) renderState).hydrostat$isWorldRender()) {
			return;
		}

		HydrostatEntityState state = HydrostatStateManager.getState(renderState.id);
		if (state == null || !state.hasActiveDeltas) {
			return;
		}

		// Capture instantaneous Vanilla ArmPose snaps (spyglass, spear, shield, bow, item switch) once per world frame
		state.captureVanillaArmTransition(
			renderState.rightArmPose, this.rightArm.xRot, this.rightArm.yRot, this.rightArm.zRot,
			renderState.leftArmPose, this.leftArm.xRot, this.leftArm.yRot, this.leftArm.zRot
		);

		this.body.xRot += state.bodyXRot;
		this.body.yRot += state.bodyYRot;
		this.body.zRot += state.bodyZRot;
		this.body.x += state.bodyXOffset;
		this.body.y += state.bodyYOffset;
		this.body.z += state.bodyZOffset;

		this.head.xRot += state.headXRot;
		this.head.yRot += state.headYRot;
		this.head.zRot += state.headZRot;
		this.head.x += state.headXOffset;
		this.head.y += state.headYOffset;
		this.head.z += state.headZOffset;

		this.rightArm.xRot += state.rightArmXRot + state.rightArmPoseTransX;
		this.rightArm.yRot += state.rightArmYRot + state.rightArmPoseTransY;
		this.rightArm.zRot += state.rightArmZRot + state.rightArmPoseTransZ;
		this.rightArm.x += state.rightArmXOffset;
		this.rightArm.y += state.rightArmYOffset;
		this.rightArm.z += state.rightArmZOffset;

		this.leftArm.xRot += state.leftArmXRot + state.leftArmPoseTransX;
		this.leftArm.yRot += state.leftArmYRot + state.leftArmPoseTransY;
		this.leftArm.zRot += state.leftArmZRot + state.leftArmPoseTransZ;
		this.leftArm.x += state.leftArmXOffset;
		this.leftArm.y += state.leftArmYOffset;
		this.leftArm.z += state.leftArmZOffset;

		this.rightLeg.x += state.rightLegXOffset;
		this.rightLeg.y += state.rightLegYOffset;
		this.rightLeg.z += state.rightLegZOffset;
		this.rightLeg.xRot += state.rightLegXRot;
		this.rightLeg.yRot += state.rightLegYRot;
		this.rightLeg.zRot += state.rightLegZRot;

		this.leftLeg.x += state.leftLegXOffset;
		this.leftLeg.y += state.leftLegYOffset;
		this.leftLeg.z += state.leftLegZOffset;
		this.leftLeg.xRot += state.leftLegXRot;
		this.leftLeg.yRot += state.leftLegYRot;
		this.leftLeg.zRot += state.leftLegZRot;
	}
}
