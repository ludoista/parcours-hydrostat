package dev.ludoista.parcours.client.mixin;

import dev.ludoista.parcours.client.bridge.HydrostatParkourBridge;
import dev.ludoista.parcours.network.ParkourActionPayload;
import dev.ludoista.parcours.network.VaultTriggerPayload;
import dev.ludoista.parcours.physics.CatAction;
import dev.ludoista.parcours.physics.FlowMotor;
import dev.ludoista.parcours.physics.LedgeProbe;
import dev.ludoista.parcours.physics.VaultAction;
import dev.ludoista.parcours.physics.WallKickAction;
import dev.ludoista.parcours.state.CatState;
import dev.ludoista.parcours.state.ParkourActor;
import dev.ludoista.parcours.state.ParkourState;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Client-side input & sprint-protection hooks on {@link LocalPlayer} (zero extra keys):
 * <ul>
 *   <li>Intercepts Space press while moving forward to trigger classified Vaults (STEP, SPEED, LAZY, KONG)</li>
 *   <li>Tracks Space hold duration (>= 3 ticks) for deterministic Long Kong effort push-off</li>
 *   <li>Engages Cat Hang / Cat Leap while airborne with Space held, Climb-Up on fresh Space edge, Release on Shift/S</li>
 *   <li>Protects sprinting and Flow from shallow corner/wall grazes and vault contact</li>
 * </ul>
 */
@Mixin(LocalPlayer.class)
public abstract class LocalPlayerSprintMixin {
	@Shadow
	public ClientInput input;

	@Shadow
	protected abstract boolean isSprintingPossible(boolean isFlying);

	@Unique
	private boolean parcours$wasJumpDown;

	@Inject(
		method = "aiStep()V",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/player/AbstractClientPlayer;aiStep()V")
	)
	private void parcours$onBeforeSuperAiStep(CallbackInfo ci) {
		LocalPlayer self = (LocalPlayer) (Object) this;
		ParkourState state = ((ParkourActor) self).parcours$getState();

		boolean jumpNow = this.input.keyPresses.jump();
		boolean jumpEdge = jumpNow && !this.parcours$wasJumpDown;
		this.parcours$wasJumpDown = jumpNow;

		boolean shiftDown = this.input.keyPresses.shift();
		Vec2 moveVec = this.input.getMoveVector();
		boolean holdingForward = moveVec.y > 0.1f;
		boolean holdingBackward = moveVec.y < -0.1f;

		if (FlowMotor.isBypassed(self)) {
			return;
		}

		// 1. Active Cat Hang / Climb-Up controls (zero extra keys)
		if (state.catState == CatState.HANGING) {
			if (!jumpNow) {
				state.catRequireSpaceRelease = false;
			}
			self.setJumping(false);

			if (shiftDown || holdingBackward) {
				CatAction.releaseCat(self, state, true);
				ClientPlayNetworking.send(new ParkourActionPayload(ParkourActionPayload.ACTION_CAT_RELEASE, 0.0f, 0.0f, false));
				return;
			}
			if (jumpEdge && !state.catRequireSpaceRelease) {
				float spotYawRad = self.getYRot() * Mth.DEG_TO_RAD;
				double lookX = -Mth.sin(spotYawRad);
				double lookZ = Mth.cos(spotYawRad);
				if (CatAction.shouldClimbUp(lookX, lookZ, state.catWallNormalX, state.catWallNormalZ)) {
					if (CatAction.startClimbUp(self, state, holdingForward)) {
						ClientPlayNetworking.send(new ParkourActionPayload(ParkourActionPayload.ACTION_CAT_CLIMB, 0.0f, 0.0f, holdingForward));
						HydrostatParkourBridge.onLocalCatClimb(self, state);
					}
				} else {
					if (CatAction.performCatToCat(self, state, lookX, lookZ)) {
						ClientPlayNetworking.send(new ParkourActionPayload(
							ParkourActionPayload.ACTION_CAT_TO_CAT, (float) lookX, (float) lookZ, holdingForward
						));
						HydrostatParkourBridge.onLocalCatToCat(self, state);
					}
				}
				return;
			}

			// Ledge Traverse / Shimmy (A/D projected onto wallRight = (+faceNormalZ, -faceNormalX))
			float hangYawRad = self.getYRot() * Mth.DEG_TO_RAD;
			float hangSinY = Mth.sin(hangYawRad);
			float hangCosY = Mth.cos(hangYawRad);
			double worldInputX = projectInputX(moveVec.x, moveVec.y, hangSinY, hangCosY);
			double worldInputZ = projectInputZ(moveVec.x, moveVec.y, hangSinY, hangCosY);
			float traverseInput = LedgeProbe.projectTraverseInput(
				worldInputX, worldInputZ, state.catWallNormalX, state.catWallNormalZ
			);
			CatAction.setTraverseInput(state, traverseInput);
			boolean changedDir = Math.abs(traverseInput - state.lastSentTraverseInput) > 0.15f;
			boolean stoppedMoving = traverseInput == 0.0f && state.lastSentTraverseInput != 0.0f;
			if (changedDir || stoppedMoving) {
				state.lastSentTraverseInput = traverseInput;
				ClientPlayNetworking.send(new ParkourActionPayload(
					ParkourActionPayload.ACTION_CAT_TRAVERSE, traverseInput, 0.0f, false
				));
			}
			return;
		}
		if (state.catState == CatState.CLIMBING) {
			state.catClimbForwardIntent = holdingForward;
			self.setJumping(false);
			return;
		}

		// 2. Kong Space-hold effort tracking (<= 2 ticks = short/tight, >= 3 ticks = Long Kong push-off)
		if (state.vaultEffortEligible && !state.vaultEffortApplied && state.vaultActiveTicks > 0) {
			if (jumpNow) {
				state.vaultJumpHoldTicks++;
				if (VaultAction.isLongEffortHold(state.vaultJumpHoldTicks)
					&& (state.vaultStepConsumed || self.getY() >= state.obstacleTopY - 0.15)) {
					if (VaultAction.applyKongLongEffort(self, state)) {
						ClientPlayNetworking.send(new ParkourActionPayload(
							ParkourActionPayload.ACTION_KONG_EFFORT,
							state.kongDirX,
							state.kongDirZ,
							holdingForward
						));
						HydrostatParkourBridge.onLocalKongEffort(self, state);
					}
				}
			} else {
				state.vaultEffortEligible = false;
			}
		}

		float yawRad = self.getYRot() * Mth.DEG_TO_RAD;
		float sinY = Mth.sin(yawRad);
		float cosY = Mth.cos(yawRad);

		// 3. Airborne Cat Hang / Cat Leap engagement (airborne + Space pressed/held, not sneaking)
		if (!self.onGround() && jumpNow && !shiftDown && state.catCooldownTicks <= 0) {
			double catDirX = holdingForward ? projectInputX(moveVec.x, moveVec.y, sinY, cosY) : (-sinY);
			double catDirZ = holdingForward ? projectInputZ(moveVec.x, moveVec.y, sinY, cosY) : (cosY);
			if (CatAction.tryEngageCat(self, state, catDirX, catDirZ)) {
				self.setJumping(false);
				ClientPlayNetworking.send(new ParkourActionPayload(
					ParkourActionPayload.ACTION_CAT_ENGAGE,
					(float) catDirX,
					(float) catDirZ,
					holdingForward
				));
				HydrostatParkourBridge.onLocalCatEngaged(self, state);
				return;
			}
		}

		// 3b. Airborne Wall Kick (Tic-Tac): fires on fresh Space rising edge next to a solid wall
		// strictly when no grabable CAT_HANG ledge was found on this tick
		if (!self.onGround() && jumpEdge && !shiftDown && state.coyoteTicks <= 0) {
			double lookX = -sinY;
			double lookZ = cosY;
			if (WallKickAction.tryWallKick(self, state, lookX, lookZ)) {
				self.setJumping(false);
				ClientPlayNetworking.send(new ParkourActionPayload(
					ParkourActionPayload.ACTION_WALL_KICK,
					(float) lookX,
					(float) lookZ,
					holdingForward
				));
				HydrostatParkourBridge.onLocalWallKick(self, state);
				return;
			}
		}

		// 4. Grounded / 2-tick coyote Vault trigger on Space rising edge while moving forward
		if (!jumpEdge || self.isCrouching() || !holdingForward) {
			return;
		}
		if (!self.onGround() && state.coyoteTicks <= 0) {
			return;
		}

		double dirX = projectInputX(moveVec.x, moveVec.y, sinY, cosY);
		double dirZ = projectInputZ(moveVec.x, moveVec.y, sinY, cosY);

		int preferredHand;
		if (Math.abs(moveVec.x) > 0.25f) {
			preferredHand = moveVec.x > 0.0f ? -1 : 1;
		} else {
			preferredHand = state.nextHandSide;
		}

		if (VaultAction.tryTriggerVault(self, state, dirX, dirZ, preferredHand)) {
			self.setJumping(false);
			ClientPlayNetworking.send(new VaultTriggerPayload(
				(float) dirX,
				(float) dirZ,
				(byte) state.handSide,
				(byte) state.activeVaultType.ordinal(),
				state.faceNormalX,
				state.faceNormalZ
			));
			HydrostatParkourBridge.onLocalVaultTriggered(self, state);
		}
	}

	@Inject(method = "aiStep()V", at = @At("TAIL"))
	private void parcours$afterAiStep(CallbackInfo ci) {
		LocalPlayer self = (LocalPlayer) (Object) this;
		HydrostatParkourBridge.onLocalPlayerTick(self, ((ParkourActor) self).parcours$getState());
	}

	@Inject(method = "shouldStopRunSprinting()Z", at = @At("RETURN"), cancellable = true)
	private void parcours$protectSprintDuringVault(CallbackInfoReturnable<Boolean> cir) {
		if (!cir.getReturnValueZ()) {
			return;
		}
		LocalPlayer self = (LocalPlayer) (Object) this;
		ParkourState state = ((ParkourActor) self).parcours$getState();
		if ((state.vaultActiveTicks > 0 || state.stepHeightTicks > 0 || state.catState == CatState.CLIMBING)
			&& this.isSprintingPossible(self.getAbilities().flying)
			&& this.input.hasForwardImpulse()) {
			cir.setReturnValue(false);
		}
	}

	@Inject(method = "isHorizontalCollisionMinor(Lnet/minecraft/world/phys/Vec3;)Z", at = @At("RETURN"), cancellable = true)
	private void parcours$widenMinorCollisionGraze(Vec3 movement, CallbackInfoReturnable<Boolean> cir) {
		if (cir.getReturnValueZ()) {
			return;
		}
		LocalPlayer self = (LocalPlayer) (Object) this;
		ParkourState state = ((ParkourActor) self).parcours$getState();
		if (state.vaultActiveTicks > 0 || state.stepHeightTicks > 0 || state.catState == CatState.CLIMBING) {
			cir.setReturnValue(true);
			return;
		}
		if (!self.isSprinting() || FlowMotor.isBypassed(self)) {
			return;
		}

		float yawRad = self.getYRot() * Mth.DEG_TO_RAD;
		float sinY = Mth.sin(yawRad);
		float cosY = Mth.cos(yawRad);
		double wantX = projectInputX(self.xxa, self.zza, sinY, cosY);
		double wantZ = projectInputZ(self.xxa, self.zza, sinY, cosY);
		double wantLenSq = wantX * wantX + wantZ * wantZ;
		double moveLenSq = movement.x * movement.x + movement.z * movement.z;
		if (wantLenSq < 1.0e-5 || moveLenSq < 1.0e-5) {
			return;
		}
		double dot = wantX * movement.x + wantZ * movement.z;
		double cosAngle = dot / Math.sqrt(wantLenSq * moveLenSq);
		if (cosAngle > 0.809) {
			cir.setReturnValue(true);
		}
	}

	private static double projectInputX(float strafe, float forward, float sinY, float cosY) {
		return strafe * cosY - forward * sinY;
	}

	private static double projectInputZ(float strafe, float forward, float sinY, float cosY) {
		return forward * cosY + strafe * sinY;
	}
}
