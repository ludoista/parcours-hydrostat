package dev.ludoista.parcours.mixin;

import dev.ludoista.parcours.physics.CatAction;
import dev.ludoista.parcours.physics.FlowMotor;
import dev.ludoista.parcours.state.CatState;
import dev.ludoista.parcours.state.ParkourActor;
import dev.ludoista.parcours.state.ParkourState;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Surgical movement hooks on {@link LivingEntity} (never cancels {@code travel}):
 * <ul>
 *   <li>Elevates {@code maxUpStep()} during a Vault and shuts it down immediately by event once {@code getY() >= obstacleTopY - 0.05}</li>
 *   <li>Suppresses vanilla {@code jumpFromGround()} on the vault trigger tick so +0.42 never stacks on top of {@code stepUp}</li>
 *   <li>Captures pre-move Y for step-up detection and preserves horizontal landing momentum (respecting precision stick input)</li>
 * </ul>
 */
@Mixin(LivingEntity.class)
public abstract class LivingEntityMovementMixin {
	@Inject(method = "maxUpStep()F", at = @At("RETURN"), cancellable = true)
	private void parcours$modifyMaxUpStep(CallbackInfoReturnable<Float> cir) {
		if (!((Object) this instanceof Player player)) {
			return;
		}
		ParkourState state = ((ParkourActor) player).parcours$getState();
		if (state.stepHeightTicks > 0 && state.tempStepHeight > cir.getReturnValueF()) {
			// Event-driven shutdown: once feet reach obstacleTopY, restore vanilla 0.6 immediately
			if (player.getY() >= state.obstacleTopY - 0.05) {
				state.stepHeightTicks = 0;
				state.tempStepHeight = 0.0f;
				return;
			}
			cir.setReturnValue(state.tempStepHeight);
		}
	}

	@Inject(method = "jumpFromGround()V", at = @At("HEAD"), cancellable = true)
	private void parcours$suppressVanillaJumpDuringVault(CallbackInfo ci) {
		if ((Object) this instanceof Player player) {
			ParkourState state = ((ParkourActor) player).parcours$getState();
			if (state.suppressJumpTicks > 0) {
				ci.cancel();
			}
		}
	}

	@Inject(method = "travelInAir(Lnet/minecraft/world/phys/Vec3;)V", at = @At("HEAD"))
	private void parcours$beforeTravelInAir(Vec3 travelInput, CallbackInfo ci) {
		if ((Object) this instanceof Player player) {
			FlowMotor.beforeTravelInAir(player, ((ParkourActor) player).parcours$getState());
		}
	}

	@Inject(method = "travelInAir(Lnet/minecraft/world/phys/Vec3;)V", at = @At("TAIL"))
	private void parcours$afterTravelInAir(Vec3 travelInput, CallbackInfo ci) {
		if ((Object) this instanceof Player player) {
			FlowMotor.afterTravelInAir(player, ((ParkourActor) player).parcours$getState(), travelInput);
		}
	}

	/**
	 * Locks {@code yBodyRot} facing into the grabbed wall ({@code -faceNormal}) during {@link CatState#HANGING},
	 * keeping {@code yHeadRot} and the camera 100% free to look sideways or behind for Cat-to-Cat spotting
	 * without vanilla {@code tickHeadTurn} spinning the torso away from the wall.
	 */
	@Inject(method = "tickHeadTurn(F)V", at = @At("HEAD"), cancellable = true)
	private void parcours$lockBodyYawDuringCatHang(float yBodyRotTarget, CallbackInfo ci) {
		if (!((Object) this instanceof Player player)) {
			return;
		}
		ParkourState state = ((ParkourActor) player).parcours$getState();
		if (state.catState != CatState.HANGING) {
			return;
		}
		float fnLenSq = state.catWallNormalX * state.catWallNormalX + state.catWallNormalZ * state.catWallNormalZ;
		if (fnLenSq < 1.0e-4f) {
			return;
		}
		float wallFacingYaw = CatAction.computeWallFacingYaw(state.catWallNormalX, state.catWallNormalZ);
		float diff = Mth.wrapDegrees(wallFacingYaw - player.yBodyRot);
		if (Math.abs(diff) <= 0.5f) {
			player.yBodyRot = wallFacingYaw;
		} else {
			player.yBodyRot = player.yBodyRot + diff * 0.65f;
		}
		ci.cancel();
	}
}
