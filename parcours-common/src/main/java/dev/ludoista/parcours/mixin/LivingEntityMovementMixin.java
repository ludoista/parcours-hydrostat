package dev.ludoista.parcours.mixin;

import dev.ludoista.parcours.physics.bar.PoleAction;
import dev.ludoista.parcours.physics.ledge.CatAction;
import dev.ludoista.parcours.physics.FlowMotor;
import dev.ludoista.parcours.physics.ground.RollAction;
import dev.ludoista.parcours.physics.wall.WallRunAction;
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
import org.spongepowered.asm.mixin.injection.ModifyVariable;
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
		if (!((Object) this instanceof Player player) || (player.level().isClientSide() && !player.isLocalPlayer())) {
			return;
		}
		ParkourState state = ((ParkourActor) player).parcours$getState();
		if (state.vault.stepHeightTicks > 0
			&& state.vault.tempStepHeight > cir.getReturnValueF()
			&& player.getY() < state.vault.obstacleTopY - 0.05) {
			cir.setReturnValue(state.vault.tempStepHeight);
		}
	}

	@Inject(method = "jumpFromGround()V", at = @At("HEAD"), cancellable = true)
	private void parcours$suppressVanillaJumpDuringVault(CallbackInfo ci) {
		if ((Object) this instanceof Player player && (!player.level().isClientSide() || player.isLocalPlayer())) {
			ParkourState state = ((ParkourActor) player).parcours$getState();
			if (state.vault.suppressJumpTicks > 0) {
				ci.cancel();
			}
		}
	}

	@ModifyVariable(method = "travelInAir(Lnet/minecraft/world/phys/Vec3;)V", at = @At("HEAD"), argsOnly = true)
	private Vec3 parcours$isolateSlideTravelInput(Vec3 travelInput) {
		if ((Object) this instanceof Player player && (!player.level().isClientSide() || player.isLocalPlayer())) {
			ParkourState state = ((ParkourActor) player).parcours$getState();
			if (((state.slide.active || state.rollUnder.rollActive) && player.onGround())
				|| state.bar.isAnyActive()
				|| state.wallRun.active) {
				// Prevent LivingEntity#moveRelative from adding raw WASD sprint/sneak acceleration over slide/roll/pole/ceiling velocity
				return Vec3.ZERO;
			}
		}
		return travelInput;
	}

	/**
	 * Surgical fall-damage mitigation hook on {@code LivingEntity#calculateFallDamage(DF)I} (verified via javap 26.3).
	 * Runs during {@code Entity#move} right before {@code afterTravelInAir} triggers the Roll transition.
	 */
	@ModifyVariable(method = "calculateFallDamage(DF)I", at = @At("HEAD"), argsOnly = true, ordinal = 0)
	private double parcours$mitigateFallDamageOnParkourRoll(double fallDistance) {
		if (!((Object) this instanceof Player player) || (player.level().isClientSide() && !player.isLocalPlayer())) {
			return fallDistance;
		}
		ParkourState state = ((ParkourActor) player).parcours$getState();
		if (fallDistance > state.rollUnder.peakAirFallDistance) {
			state.rollUnder.peakAirFallDistance = fallDistance;
		}
		boolean armed = state.rollUnder.rollArmedTicks > 0 || player.isShiftKeyDown();
		boolean holdingFwd = player.zza > 0.1f || state.rollUnder.rollArmHoldingForward;
		boolean fromDive = state.dive.diveCommitted;
		double effectiveDrop = fromDive
			? Math.max(fallDistance, state.dive.diveSillTopY - player.getY())
			: fallDistance;
		boolean eligible = state.rollUnder.rollActive || RollAction.canTriggerRoll(
			armed,
			FlowMotor.isBypassed(player),
			state.cat.state != CatState.NONE,
			state.slide.active,
			false,
			effectiveDrop,
			state.preLandingHorizSpeed,
			holdingFwd,
			fromDive
		);
		if (eligible) {
			if (!player.level().isClientSide() && !state.rollUnder.rollActive) {
				RollAction.tryTriggerOnLanding(player, state, fallDistance, state.rollUnder.peakDownwardVy, holdingFwd);
			}
			return RollAction.computeMitigatedFallDistance(fallDistance);
		}
		return fallDistance;
	}

	@Inject(method = "travelInAir(Lnet/minecraft/world/phys/Vec3;)V", at = @At("HEAD"))
	private void parcours$beforeTravelInAir(Vec3 travelInput, CallbackInfo ci) {
		if ((Object) this instanceof Player player && (!player.level().isClientSide() || player.isLocalPlayer())) {
			FlowMotor.beforeTravelInAir(player, ((ParkourActor) player).parcours$getState());
		}
	}

	@Inject(method = "travelInAir(Lnet/minecraft/world/phys/Vec3;)V", at = @At("TAIL"))
	private void parcours$afterTravelInAir(Vec3 travelInput, CallbackInfo ci) {
		if ((Object) this instanceof Player player && (!player.level().isClientSide() || player.isLocalPlayer())) {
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
		if (state.bar.poleSpinActive || state.bar.poleHoldActive) {
			float targetYaw = state.bar.poleSpinActive
				? PoleAction.computeSpinTangentYaw(state.bar.orbitTheta, state.bar.orbitOmega)
				: PoleAction.computePoleFacingYaw(player.getX(), player.getZ(), state.bar.poleX, state.bar.poleZ);
			float diff = Mth.wrapDegrees(targetYaw - player.yBodyRot);
			float maxStep = state.bar.poleSpinActive ? 32.0f : 18.0f;
			float factor = state.bar.poleSpinActive ? 0.45f : 0.28f;
			player.yBodyRot = Math.abs(diff) <= 0.5f ? targetYaw : (player.yBodyRot + Mth.clamp(diff * factor, -maxStep, maxStep));
			ci.cancel();
			return;
		}
		if (state.wallRun.active) {
			float targetYaw = WallRunAction.computeTangentBodyYaw(state.wallRun.wallTangentX, state.wallRun.wallTangentZ);
			float diff = Mth.wrapDegrees(targetYaw - player.yBodyRot);
			player.yBodyRot = Math.abs(diff) <= 0.5f ? targetYaw : (player.yBodyRot + diff * 0.60f);
			ci.cancel();
			return;
		}
		if (state.dive.active) {
			float dirLenSq = state.dive.dirX * state.dive.dirX + state.dive.dirZ * state.dive.dirZ;
			if (dirLenSq > 1.0e-4f) {
				float targetYaw = (float) (Math.atan2(-state.dive.dirX, state.dive.dirZ) * Mth.RAD_TO_DEG);
				float diff = Mth.wrapDegrees(targetYaw - player.yBodyRot);
				player.yBodyRot = Math.abs(diff) <= 0.5f ? targetYaw : (player.yBodyRot + diff * 0.65f);
				ci.cancel();
				return;
			}
		}
		if (state.rollUnder.underActive) {
			float dirLenSq = state.rollUnder.underDirX * state.rollUnder.underDirX
				+ state.rollUnder.underDirZ * state.rollUnder.underDirZ;
			if (dirLenSq > 1.0e-4f) {
				float targetYaw = (float) (Math.atan2(-state.rollUnder.underDirX, state.rollUnder.underDirZ) * Mth.RAD_TO_DEG);
				float diff = Mth.wrapDegrees(targetYaw - player.yBodyRot);
				player.yBodyRot = Math.abs(diff) <= 0.5f ? targetYaw : (player.yBodyRot + diff * 0.55f);
				ci.cancel();
				return;
			}
		}
		if (state.cat.state != CatState.HANGING) {
			return;
		}
		float fnLenSq = state.cat.wallNormalX * state.cat.wallNormalX + state.cat.wallNormalZ * state.cat.wallNormalZ;
		if (fnLenSq < 1.0e-4f) {
			return;
		}
		float wallFacingYaw = CatAction.computeWallFacingYaw(state.cat.wallNormalX, state.cat.wallNormalZ);
		float diff = Mth.wrapDegrees(wallFacingYaw - player.yBodyRot);
		if (Math.abs(diff) <= 0.5f) {
			player.yBodyRot = wallFacingYaw;
		} else {
			player.yBodyRot = player.yBodyRot + diff * 0.65f;
		}
		ci.cancel();
	}
}
