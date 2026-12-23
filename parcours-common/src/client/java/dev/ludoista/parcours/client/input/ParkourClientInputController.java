package dev.ludoista.parcours.client.input;

import dev.ludoista.parcours.physics.bar.CeilingGripAction;
import dev.ludoista.parcours.physics.bar.PoleAction;
import dev.ludoista.parcours.client.bridge.HydrostatParkourBridge;
import dev.ludoista.parcours.client.camera.ParkourCameraController;
import dev.ludoista.parcours.client.debug.MovementAnalyzer;
import dev.ludoista.parcours.client.platform.ParcoursClientPlatform;
import dev.ludoista.parcours.network.ParkourActionPayload;
import dev.ludoista.parcours.network.VaultTriggerPayload;
import dev.ludoista.parcours.physics.ledge.CatAction;
import dev.ludoista.parcours.physics.vault.DiveVaultAction;
import dev.ludoista.parcours.physics.vault.DiveVaultProbe;
import dev.ludoista.parcours.physics.FlowMotor;
import dev.ludoista.parcours.physics.ledge.LedgeTraverseProbe;
import dev.ludoista.parcours.physics.ground.RollAction;
import dev.ludoista.parcours.physics.ground.SlideAction;
import dev.ludoista.parcours.physics.ground.UnderAction;
import dev.ludoista.parcours.physics.vault.VaultAction;
import dev.ludoista.parcours.physics.wall.WallKickAction;
import dev.ludoista.parcours.physics.wall.WallRunAction;
import dev.ludoista.parcours.state.CatState;
import dev.ludoista.parcours.state.ParkourState;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

/**
 * Dedicated client-side input router and action orchestrator for {@link LocalPlayer} parkour actions
 * (Cat Hang/Climb/Traverse/Cat-to-Cat, Long Kong effort, Wall Kick, and Vaults).
 * Keeps {@code LocalPlayerSprintMixin} as a thin hook.
 */
public final class ParkourClientInputController {
	private static int lastLocalPlayerId = Integer.MIN_VALUE;
	private static Level lastLocalLevel;
	private static boolean wasBypassedOrDead;

	private ParkourClientInputController() {
	}

	public static void resetTracking() {
		lastLocalPlayerId = Integer.MIN_VALUE;
		lastLocalLevel = null;
		wasBypassedOrDead = false;
	}

	/**
	 * Runs immediately after {@code ClientInput#tick()} (before {@code shouldStopRunSprinting()} in
	 * {@code LocalPlayer#aiStep}) so Slide activates before vanilla Shift crouch/sprint cancellation.
	 */
	public static void onAfterInputTickSlide(
		LocalPlayer self,
		ClientInput input,
		ParkourState state,
		boolean jumpEdge,
		boolean shiftEdge
	) {
		if (checkResetOnContextChange(self) || FlowMotor.isBypassed(self)
			|| state.cat.state != CatState.NONE || state.bar.isAnyActive() || state.wallRun.active) {
			return;
		}
		boolean shiftDown = input.keyPresses.shift();
		Vec2 moveVec = input.getMoveVector();
		boolean holdingForward = moveVec.y > 0.1f;

		if (state.slide.active) {
			if (jumpEdge) {
				if (SlideAction.trySlideJump(self, state)) {
					self.setJumping(false);
					ParcoursClientPlatform.INSTANCE.sendToServer(new ParkourActionPayload(
						ParkourActionPayload.ACTION_SLIDE_STOP, 1.0f, 0.0f, true
					));
					HydrostatParkourBridge.onLocalSlideStopped(self, state);
				}
				return;
			}
			if (state.slide.commitTicks == 0 && !shiftDown) {
				SlideAction.stopSlide(self, state, true);
				ParcoursClientPlatform.INSTANCE.sendToServer(new ParkourActionPayload(
					ParkourActionPayload.ACTION_SLIDE_STOP, 0.0f, 0.0f, true
				));
				HydrostatParkourBridge.onLocalSlideStopped(self, state);
			}
			return;
		}

		if (state.rollUnder.rollActive || state.rollUnder.underActive || state.dive.active) {
			if ((state.rollUnder.underActive || state.dive.active) && !self.onGround() && shiftDown) {
				boolean shouldSendArm = state.rollUnder.rollArmedTicks <= 4;
				RollAction.armRoll(state);
				if (shouldSendArm) {
					ParcoursClientPlatform.INSTANCE.sendToServer(new ParkourActionPayload(ParkourActionPayload.ACTION_ROLL_ARM, 0.0f, 0.0f, holdingForward));
				}
			}
			return;
		}
		if (state.dive.diveCommitted && !self.onGround() && shiftDown) {
			boolean shouldSendArm = shiftEdge || state.rollUnder.rollArmedTicks <= 4;
			RollAction.armRoll(state);
			if (shouldSendArm) {
				ParcoursClientPlatform.INSTANCE.sendToServer(new ParkourActionPayload(ParkourActionPayload.ACTION_ROLL_ARM, 0.0f, 0.0f, holdingForward));
			}
		}

		// Airborne Shift: arm landing Parkour Roll AND check forward UNDER aperture
		if (!self.onGround() && shiftDown) {
			boolean shouldSendArm = shiftEdge || state.rollUnder.rollArmedTicks <= 4;
			RollAction.armRoll(state);
			if (shouldSendArm) {
				ParcoursClientPlatform.INSTANCE.sendToServer(new ParkourActionPayload(ParkourActionPayload.ACTION_ROLL_ARM, 0.0f, 0.0f, holdingForward));
			}
			float yawRad = self.getYRot() * Mth.DEG_TO_RAD;
			float sinY = Mth.sin(yawRad);
			float cosY = Mth.cos(yawRad);
			double dirX = holdingForward ? projectInputX(moveVec.x, moveVec.y, sinY, cosY) : (-sinY);
			double dirZ = holdingForward ? projectInputZ(moveVec.x, moveVec.y, sinY, cosY) : (cosY);
			if (UnderAction.tryStartUnder(self, state, dirX, dirZ, false)) {
				if (MovementAnalyzer.isRecording()) {
					MovementAnalyzer.logEvent("UNDER_AIR_TRIGGERED lintel=" + state.rollUnder.underLintelBottomY + " hasSill=" + state.rollUnder.underHasSill);
				}
				ParcoursClientPlatform.INSTANCE.sendToServer(new ParkourActionPayload(
					ParkourActionPayload.ACTION_UNDER_START, state.rollUnder.underDirX, state.rollUnder.underDirZ, false
				));
				HydrostatParkourBridge.onLocalUnderStarted(self, state);
			} else if (MovementAnalyzer.isRecording()) {
				MovementAnalyzer.logEvent("UNDER_AIR_MISS reason=" + state.underProbeResult.diagReason
					+ " hBps=" + state.currentHorizontalSpeed + " y=" + self.getY());
			}
			return;
		}

		// Grounded fluency bonus: Shift + Space while running at a [Block, Air, Block] sill window
		if (self.onGround() && shiftDown && jumpEdge && holdingForward) {
			float yawRad = self.getYRot() * Mth.DEG_TO_RAD;
			float sinY = Mth.sin(yawRad);
			float cosY = Mth.cos(yawRad);
			double dirX = projectInputX(moveVec.x, moveVec.y, sinY, cosY);
			double dirZ = projectInputZ(moveVec.x, moveVec.y, sinY, cosY);
			if (UnderAction.tryStartUnder(self, state, dirX, dirZ, true)) {
				if (MovementAnalyzer.isRecording()) {
					MovementAnalyzer.logEvent("UNDER_GROUND_TRIGGERED lintel=" + state.rollUnder.underLintelBottomY);
				}
				self.setJumping(false);
				ParcoursClientPlatform.INSTANCE.sendToServer(new ParkourActionPayload(
					ParkourActionPayload.ACTION_UNDER_START, state.rollUnder.underDirX, state.rollUnder.underDirZ, true
				));
				HydrostatParkourBridge.onLocalUnderStarted(self, state);
				return;
			}
		}

		if (shiftEdge && self.onGround()) {
			float yawRad = self.getYRot() * Mth.DEG_TO_RAD;
			float sinY = Mth.sin(yawRad);
			float cosY = Mth.cos(yawRad);
			double slideHintX = holdingForward ? projectInputX(moveVec.x, moveVec.y, sinY, cosY) : (-sinY);
			double slideHintZ = holdingForward ? projectInputZ(moveVec.x, moveVec.y, sinY, cosY) : (cosY);
			int prefTuck = Math.abs(moveVec.x) > 0.25f ? (moveVec.x > 0.0f ? -1 : 1) : 0;
			if (SlideAction.tryStartSlide(self, state, slideHintX, slideHintZ, prefTuck, false)) {
				if (MovementAnalyzer.isRecording()) {
					MovementAnalyzer.logEvent("SLIDE_START hBps=" + state.currentHorizontalSpeed + " downhill=" + state.slide.onDownhillSlope);
				}
				state.cat.sneakDropArmedTicks = 0;
				ParcoursClientPlatform.INSTANCE.sendToServer(new ParkourActionPayload(
					ParkourActionPayload.ACTION_SLIDE_START,
					state.slide.dirX,
					state.slide.dirZ,
					state.slide.tuckSide < 0
				));
				HydrostatParkourBridge.onLocalSlideStarted(self, state);
			}
		}
	}

	public static void onBeforeSuperAiStep(
		LocalPlayer self,
		ClientInput input,
		ParkourState state,
		boolean jumpNow,
		boolean jumpEdge
	) {
		boolean shiftDown = input.keyPresses.shift();
		Vec2 moveVec = input.getMoveVector();
		boolean holdingForward = moveVec.y > 0.1f;
		boolean holdingBackward = moveVec.y < -0.1f;

		if (checkResetOnContextChange(self) || FlowMotor.isBypassed(self)) {
			return;
		}

		// Active Slide, Roll, or Dive-Vault suppresses vanilla jump/vault/cat triggers until exited
		if (state.slide.active || state.rollUnder.rollActive || state.dive.active) {
			self.setJumping(false);
			return;
		}

		// 1. Active Pole Spin / Pole Hold / Ceiling Grip controls (zero extra keys)
		if (state.bar.poleSpinActive || state.bar.poleHoldActive) {
			handlePoleInput(self, state, jumpNow, jumpEdge, shiftDown, holdingForward, moveVec);
			return;
		}
		if (state.bar.ceilingGripActive) {
			handleCeilingGripInput(self, state, jumpNow, jumpEdge, shiftDown, moveVec);
			return;
		}

		// 1b. Active Cat Hang / Climb-Up controls (zero extra keys)
		if (state.cat.state == CatState.HANGING) {
			handleCatHangingInput(self, state, jumpNow, jumpEdge, shiftDown, holdingForward, holdingBackward, moveVec);
			return;
		}
		if (state.cat.state == CatState.CLIMBING) {
			state.cat.climbForwardIntent = holdingForward;
			self.setJumping(false);
			return;
		}

		// 1c. Active Horizontal Wall-Run controls (Kick-Off on Space tap or outward-look Space release; Stop on Shift / release W)
		if (state.wallRun.active) {
			handleWallRunInput(self, state, jumpNow, jumpEdge, shiftDown, holdingForward);
			return;
		}

		// 2. Kong Space-hold effort tracking (<= 2 ticks = short/tight, >= 3 ticks = Long Kong push-off)
		handleKongEffortInput(self, state, jumpNow, holdingForward);

		float yawRad = self.getYRot() * Mth.DEG_TO_RAD;
		float sinY = Mth.sin(yawRad);
		float cosY = Mth.cos(yawRad);

		// Clear post-exit Space-release gate once Space is actually released
		if (!jumpNow) {
			state.bar.requireSpaceRelease = false;
		}

		// 2b. Track natural sneak-edge drop (hold S + Shift to edge, release Shift to drop -> auto-catch Cat Hang)
		if (self.onGround()) {
			state.cat.sneakDropWindowTicks = 0;
			if (jumpEdge) {
				state.cat.sneakDropArmedTicks = 0;
			} else if (shiftDown) {
				state.cat.sneakDropArmedTicks = 12;
			} else if (state.cat.sneakDropArmedTicks > 0) {
				state.cat.sneakDropArmedTicks--;
			}
		} else {
			if (state.cat.sneakDropArmedTicks > 0) {
				state.cat.sneakDropArmedTicks = 0;
				if (!jumpNow && self.getDeltaMovement().y <= 0.12) {
					state.cat.sneakDropWindowTicks = 16;
				}
			}
			if (state.cat.sneakDropWindowTicks > 0) {
				if (self.getDeltaMovement().y > 0.18) {
					state.cat.sneakDropWindowTicks = 0;
				} else {
					state.cat.sneakDropWindowTicks--;
				}
			}
		}

		// 2c-pre. Frontal approach to a 1-block window (dist <= 0.65m): trigger DiveVaultAction BEFORE sill collision zeroes vel.z
		if (!shiftDown && !self.isCrouching() && holdingForward && (jumpNow || self.isSprinting())
			&& (self.onGround() || state.coyoteTicks > 0) && state.dive.cooldownTicks <= 0) {
			double appDirX = projectInputX(moveVec.x, moveVec.y, sinY, cosY);
			double appDirZ = projectInputZ(moveVec.x, moveVec.y, sinY, cosY);
			if (DiveVaultProbe.probe(self.level(), self.getX(), self.getY(), self.getZ(), appDirX, appDirZ, false, state.diveProbeResult)
				&& state.diveProbeResult.barStartDist <= 0.65
				&& state.diveProbeResult.approachDot >= DiveVaultAction.MIN_CONTAINED_APPROACH_DOT) {
				if (DiveVaultAction.tryTriggerConfinedWindow(self, state, appDirX, appDirZ, false) == DiveVaultAction.AttemptOutcome.PRECISION_DIVE) {
					if (MovementAnalyzer.isRecording()) {
						MovementAnalyzer.logEvent("DIVE_VAULT_TRIGGERED PROXIMITY dist=" + state.diveProbeResult.barStartDist
							+ " sill=" + state.dive.diveSillTopY + " lin=" + state.dive.diveLintelBottomY + " spdBpt=" + state.dive.diveSpeedBpt);
					}
					self.setJumping(false);
					ParcoursClientPlatform.INSTANCE.sendToServer(new ParkourActionPayload(
						ParkourActionPayload.ACTION_DIVE_VAULT_START, state.dive.dirX, state.dive.dirZ, true
					));
					HydrostatParkourBridge.onLocalDiveVaultTriggered(self, state);
					return;
				}
			}
		}

		// 2c. Grounded / 2-tick coyote Vault & Confined Dive-Vault trigger BEFORE pole grab (Run by Fun:
		// fences/railings <= 1.5 blocks must flow cleanly into Vault/Step, never hijack into POLE_HOLD)
		if (jumpEdge && !self.isCrouching() && holdingForward && (self.onGround() || state.coyoteTicks > 0)) {
			double dirX = projectInputX(moveVec.x, moveVec.y, sinY, cosY);
			double dirZ = projectInputZ(moveVec.x, moveVec.y, sinY, cosY);

			// Confined 1-block window Dive-Vault (Space without Shift) BEFORE open-air VaultAction
			if (!shiftDown) {
				DiveVaultAction.AttemptOutcome diveOutcome = DiveVaultAction.tryTriggerConfinedWindow(self, state, dirX, dirZ, false);
				if (diveOutcome == DiveVaultAction.AttemptOutcome.PRECISION_DIVE) {
					if (MovementAnalyzer.isRecording()) {
						MovementAnalyzer.logEvent("DIVE_VAULT_TRIGGERED PRECISION sill=" + state.dive.diveSillTopY + " lin=" + state.dive.diveLintelBottomY + " spdBpt=" + state.dive.diveSpeedBpt);
					}
					self.setJumping(false);
					ParcoursClientPlatform.INSTANCE.sendToServer(new ParkourActionPayload(
						ParkourActionPayload.ACTION_DIVE_VAULT_START, state.dive.dirX, state.dive.dirZ, true
					));
					HydrostatParkourBridge.onLocalDiveVaultTriggered(self, state);
					return;
				}
			}

			int preferredHand = Math.abs(moveVec.x) > 0.25f
				? (moveVec.x > 0.0f ? -1 : 1)
				: state.vault.nextHandSide;

			if (VaultAction.tryTriggerVault(self, state, dirX, dirZ, preferredHand)) {
				if (MovementAnalyzer.isRecording()) {
					MovementAnalyzer.logEvent("VAULT_TRIGGERED type=" + state.vault.activeVaultType + " hand=" + state.vault.handSide + " topY=" + state.vault.obstacleTopY + " pt=" + state.vault.passThrough);
				}
				self.setJumping(false);
				ParcoursClientPlatform.INSTANCE.sendToServer(new VaultTriggerPayload(
					(float) dirX,
					(float) dirZ,
					(byte) state.vault.handSide
				));
				HydrostatParkourBridge.onLocalVaultTriggered(self, state);
				return;
			}
		}

		// 2d. Vertical Pole grab (POLE_SPIN at >= 4.6 b/s tangential, or airborne/tall-pole POLE_HOLD)
		if (jumpNow && !shiftDown && !state.bar.requireSpaceRelease && state.bar.poleCooldownTicks <= 0) {
			Vec3 dm = self.getDeltaMovement();
			boolean wantSpin = true;
			boolean eligibleForPole = !self.onGround()
				|| jumpEdge
				|| state.currentHorizontalSpeed >= PoleAction.MIN_SPIN_ENTRY_SPEED_BPS;
			if (eligibleForPole && PoleAction.tryGrabPole(self, state, dm.x, dm.z, wantSpin)) {
				if (MovementAnalyzer.isRecording()) {
					MovementAnalyzer.logEvent("POLE_GRAB mode=" + state.activeMode + " omega=" + state.bar.orbitOmega + " y=[" + state.bar.poleBottomY + ".." + state.bar.poleTopY + "] orbClr=" + state.poleProbeResult.orbitalClearance);
				}
				self.setJumping(false);
				ParcoursClientPlatform.INSTANCE.sendToServer(new ParkourActionPayload(
					ParkourActionPayload.ACTION_BAR_POLE_GRAB,
					(float) dm.x,
					(float) dm.z,
					wantSpin
				));
				HydrostatParkourBridge.onLocalBarGrabbed(self, state);
				return;
			}
		}

		// 2e. Airborne Ceiling Grip grab (Space held beneath parcours:ceiling_grips with >= 1.9 clearance)
		if (!self.onGround() && jumpNow && !shiftDown && !state.bar.requireSpaceRelease && state.bar.ceilingCooldownTicks <= 0) {
			if (CeilingGripAction.tryGrabCeiling(self, state)) {
				if (MovementAnalyzer.isRecording()) {
					MovementAnalyzer.logEvent("CEILING_GRAB gripY=" + state.bar.ceilingGripY);
				}
				self.setJumping(false);
				ParcoursClientPlatform.INSTANCE.sendToServer(new ParkourActionPayload(
					ParkourActionPayload.ACTION_BAR_CEILING_GRAB,
					-sinY,
					cosY,
					false
				));
				HydrostatParkourBridge.onLocalBarGrabbed(self, state);
				return;
			}
		}

		// 3. Airborne Cat Hang / Cat Leap engagement (Space pressed/held, OR auto-catch after sneak-edge drop)
		boolean autoSneakDropCatch = state.cat.sneakDropWindowTicks > 0 && !shiftDown;
		if (!self.onGround() && (jumpNow || autoSneakDropCatch) && !shiftDown && state.cat.cooldownTicks <= 0) {
			double catDirX = holdingForward ? projectInputX(moveVec.x, moveVec.y, sinY, cosY) : (-sinY);
			double catDirZ = holdingForward ? projectInputZ(moveVec.x, moveVec.y, sinY, cosY) : (cosY);
			if (CatAction.tryEngageCat(self, state, catDirX, catDirZ)) {
				if (MovementAnalyzer.isRecording()) {
					MovementAnalyzer.logEvent("CAT_ENGAGE ledgeY=" + state.cat.ledgeTopY + " imp=" + state.cat.impactIntensity);
				}
				state.cat.requireBackwardRelease = holdingBackward;
				state.cat.sneakDropWindowTicks = 0;
				self.setJumping(false);
				ParcoursClientPlatform.INSTANCE.sendToServer(new ParkourActionPayload(
					ParkourActionPayload.ACTION_CAT_ENGAGE,
					(float) catDirX,
					(float) catDirZ,
					holdingForward
				));
				HydrostatParkourBridge.onLocalCatEngaged(self, state);
				return;
			}
		}

		// 3a. Airborne Horizontal Wall-Run (holding W + Space, oblique angle 12..44 deg, speed >= 5.5 b/s, flow >= 0.25)
		if (!self.onGround() && jumpNow && holdingForward && !shiftDown && state.coyoteTicks <= 0) {
			double hintX = projectInputX(moveVec.x, moveVec.y, sinY, cosY);
			double hintZ = projectInputZ(moveVec.x, moveVec.y, sinY, cosY);
			if (WallRunAction.tryStartWallRun(self, state, hintX, hintZ)) {
				if (MovementAnalyzer.isRecording()) {
					MovementAnalyzer.logEvent("WALL_RUN_START side=" + state.wallRun.wallSide + " hBps=" + state.currentHorizontalSpeed);
				}
				self.setJumping(false);
				ParcoursClientPlatform.INSTANCE.sendToServer(new ParkourActionPayload(
					ParkourActionPayload.ACTION_WALL_RUN_START,
					(float) hintX,
					(float) hintZ,
					true
				));
				HydrostatParkourBridge.onLocalWallRunStarted(self, state);
				return;
			}
		}

		// 3b. Airborne Wall Kick (Tic-Tac): fires on fresh Space rising edge next to a solid wall
		// strictly when no grabable CAT_HANG ledge was found on this tick
		if (!self.onGround() && jumpEdge && !shiftDown && state.coyoteTicks <= 0) {
			double lookX = -sinY;
			double lookZ = cosY;
			if (WallKickAction.tryWallKick(self, state, lookX, lookZ)) {
				if (MovementAnalyzer.isRecording()) {
					MovementAnalyzer.logEvent("WALL_KICK count=" + state.wallKick.count + " leg=" + state.wallKick.legSide);
				}
				self.setJumping(false);
				ParcoursClientPlatform.INSTANCE.sendToServer(new ParkourActionPayload(
					ParkourActionPayload.ACTION_WALL_KICK,
					(float) lookX,
					(float) lookZ,
					holdingForward
				));
				HydrostatParkourBridge.onLocalWallKick(self, state);
				return;
			}
		}
	}

	public static void onAfterAiStep(LocalPlayer self, ParkourState state) {
		boolean bypassedOrDead = checkResetOnContextChange(self) || FlowMotor.isBypassed(self);
		if (bypassedOrDead) {
			if (!wasBypassedOrDead) {
				wasBypassedOrDead = true;
				ParkourCameraController.reset();
			}
			HydrostatParkourBridge.onLocalPlayerBypassed(self, state);
			return;
		}
		wasBypassedOrDead = false;
		HydrostatParkourBridge.onLocalPlayerTick(self, state);
	}

	public static boolean isMinorWallGraze(LocalPlayer self, ParkourState state, Vec3 movement) {
		if (state.vault.vaultActiveTicks > 0 || state.vault.stepHeightTicks > 0 || state.cat.state == CatState.CLIMBING
			|| state.slide.active || state.rollUnder.rollActive || state.rollUnder.underActive
			|| state.dive.active || state.wallRun.active) {
			return true;
		}
		if (!self.isSprinting() || FlowMotor.isBypassed(self)) {
			return false;
		}
		float yawRad = self.getYRot() * Mth.DEG_TO_RAD;
		float sinY = Mth.sin(yawRad);
		float cosY = Mth.cos(yawRad);
		double wantX = projectInputX(self.xxa, self.zza, sinY, cosY);
		double wantZ = projectInputZ(self.xxa, self.zza, sinY, cosY);
		double wantLenSq = wantX * wantX + wantZ * wantZ;
		double moveLenSq = movement.x * movement.x + movement.z * movement.z;
		if (wantLenSq < 1.0e-5 || moveLenSq < 1.0e-5) {
			return false;
		}
		double dot = wantX * movement.x + wantZ * movement.z;
		double cosAngle = dot / Math.sqrt(wantLenSq * moveLenSq);
		return cosAngle > 0.809;
	}

	private static boolean checkResetOnContextChange(LocalPlayer self) {
		int id = self.getId();
		Level level = self.level();
		if (id != lastLocalPlayerId || level != lastLocalLevel) {
			lastLocalPlayerId = id;
			lastLocalLevel = level;
			ParkourCameraController.reset();
		}
		return !self.isAlive();
	}

	private static void handleWallRunInput(
		LocalPlayer self,
		ParkourState state,
		boolean jumpNow,
		boolean jumpEdge,
		boolean shiftDown,
		boolean holdingForward
	) {
		self.setJumping(false);
		if (!jumpNow) {
			state.wallRun.requireSpaceRelease = false;
		}
		float yawRad = self.getYRot() * Mth.DEG_TO_RAD;
		double lookX = -Mth.sin(yawRad);
		double lookZ = Mth.cos(yawRad);
		double lookDotNormal = lookX * state.wallRun.wallNormalX + lookZ * state.wallRun.wallNormalZ;

		boolean tapKick = jumpEdge && !state.wallRun.requireSpaceRelease;
		boolean lookReleaseKick = !jumpNow
			&& state.wallRun.ticks >= WallRunAction.MIN_TICKS_FOR_LOOK_RELEASE_KICK
			&& lookDotNormal > WallRunAction.LOOK_OUTWARD_DOT_THRESHOLD;
		if (tapKick || lookReleaseKick) {
			if (WallRunAction.performKickOff(self, state, lookX, lookZ)) {
				ParcoursClientPlatform.INSTANCE.sendToServer(new ParkourActionPayload(
					ParkourActionPayload.ACTION_WALL_RUN_JUMP,
					(float) lookX,
					(float) lookZ,
					holdingForward
				));
				HydrostatParkourBridge.onLocalWallRunKickOff(self, state);
			}
			return;
		}
		if (shiftDown || !holdingForward || !jumpNow) {
			WallRunAction.stopWallRun(self, state);
			ParcoursClientPlatform.INSTANCE.sendToServer(new ParkourActionPayload(
				ParkourActionPayload.ACTION_WALL_RUN_STOP, 0.0f, 0.0f, false
			));
			HydrostatParkourBridge.onLocalWallRunStopped(self, state);
		}
	}

	private static void handlePoleInput(
		LocalPlayer self,
		ParkourState state,
		boolean jumpNow,
		boolean jumpEdge,
		boolean shiftDown,
		boolean holdingForward,
		Vec2 moveVec
	) {
		self.setJumping(false);
		float yawRad = self.getYRot() * Mth.DEG_TO_RAD;
		double lookX = -Mth.sin(yawRad);
		double lookZ = Mth.cos(yawRad);

		if (state.bar.poleSpinActive) {
			boolean releaseEject = !jumpNow && state.bar.spinTicks >= PoleAction.MIN_SPIN_TICKS_FOR_RELEASE;
			boolean tapEject = jumpEdge && !state.bar.requireSpaceRelease;
			if (!jumpNow) {
				state.bar.requireSpaceRelease = false;
			}
			if (releaseEject || tapEject) {
				if (PoleAction.ejectOrJump(self, state, lookX, lookZ, true)) {
					if (MovementAnalyzer.isRecording()) {
						Vec3 outV = self.getDeltaMovement();
						MovementAnalyzer.logEvent("POLE_SPIN_EJECT reason=" + (releaseEject ? "RELEASE" : "TAP") + " ticks=" + state.bar.spinTicks + " outBps=" + (Math.hypot(outV.x, outV.z) * 20.0));
					}
					ParcoursClientPlatform.INSTANCE.sendToServer(new ParkourActionPayload(
						ParkourActionPayload.ACTION_BAR_POLE_EXIT, (float) lookX, (float) lookZ, true
					));
					HydrostatParkourBridge.onLocalPoleEjected(self, state);
				}
				return;
			}
			if (shiftDown) {
				if (MovementAnalyzer.isRecording()) {
					MovementAnalyzer.logEvent("POLE_SPIN_STOP_SHIFT ticks=" + state.bar.spinTicks);
				}
				PoleAction.stopPole(self, state);
				ParcoursClientPlatform.INSTANCE.sendToServer(new ParkourActionPayload(
					ParkourActionPayload.ACTION_BAR_POLE_EXIT, 0.0f, 0.0f, false
				));
				return;
			}
			// Boost angular velocity when holding W or directional input aligned with orbital tangent
			double worldInX = projectInputX(moveVec.x, moveVec.y, Mth.sin(yawRad), Mth.cos(yawRad));
			double worldInZ = projectInputZ(moveVec.x, moveVec.y, Mth.sin(yawRad), Mth.cos(yawRad));
			double sign = state.bar.orbitOmega >= 0.0 ? 1.0 : -1.0;
			double tx = -Math.sin(state.bar.orbitTheta) * sign;
			double tz = Math.cos(state.bar.orbitTheta) * sign;
			boolean boosting = holdingForward || (worldInX * tx + worldInZ * tz > 0.25);
			state.bar.spinBoostInput = boosting;
			if (boosting != state.bar.lastSentBool || ++state.bar.inputSyncTicks >= 5) {
				state.bar.lastSentBool = boosting;
				state.bar.inputSyncTicks = 0;
				ParcoursClientPlatform.INSTANCE.sendToServer(new ParkourActionPayload(
					ParkourActionPayload.ACTION_BAR_POLE_INPUT, 0.0f, 0.0f, boosting
				));
			}
			return;
		}

		// POLE_HOLD: W climbs up, Shift performs Fireman Slide, Space does Pole Jump
		if (!jumpNow) {
			state.bar.requireSpaceRelease = false;
		}
		if (jumpEdge && !state.bar.requireSpaceRelease) {
			if (PoleAction.ejectOrJump(self, state, lookX, lookZ)) {
				if (MovementAnalyzer.isRecording()) {
					MovementAnalyzer.logEvent("POLE_HOLD_JUMP");
				}
				ParcoursClientPlatform.INSTANCE.sendToServer(new ParkourActionPayload(
					ParkourActionPayload.ACTION_BAR_POLE_EXIT, (float) lookX, (float) lookZ, true
				));
				HydrostatParkourBridge.onLocalPoleEjected(self, state);
			}
			return;
		}
		float climbIn = shiftDown ? 0.0f : Mth.clamp(moveVec.y, -1.0f, 1.0f);
		float turnIn = climbIn > 0.1f ? 0.0f : Mth.clamp(moveVec.x, -1.0f, 1.0f);
		state.bar.climbInput = climbIn;
		state.bar.holdTurnInput = turnIn;
		state.bar.firemanSliding = shiftDown;
		double holdWorldInX = projectInputX(moveVec.x, moveVec.y, Mth.sin(yawRad), Mth.cos(yawRad));
		double holdWorldInZ = projectInputZ(moveVec.x, moveVec.y, Mth.sin(yawRad), Mth.cos(yawRad));
		if (!shiftDown && PoleAction.tryTransitionToCeiling(self, state, holdWorldInX, holdWorldInZ)) {
			if (MovementAnalyzer.isRecording()) {
				MovementAnalyzer.logEvent("POLE_TO_CEILING gripY=" + state.bar.ceilingGripY);
			}
			ParcoursClientPlatform.INSTANCE.sendToServer(new ParkourActionPayload(
				ParkourActionPayload.ACTION_BAR_CEILING_GRAB, (float) holdWorldInX, (float) holdWorldInZ, true
			));
			HydrostatParkourBridge.onLocalBarGrabbed(self, state);
			return;
		}
		if (Math.abs(climbIn - state.bar.lastSentInputX) > 0.1f
			|| Math.abs(turnIn - state.bar.lastSentInputZ) > 0.1f
			|| shiftDown != state.bar.lastSentBool
			|| ++state.bar.inputSyncTicks >= 6) {
			state.bar.lastSentInputX = climbIn;
			state.bar.lastSentInputZ = turnIn;
			state.bar.lastSentBool = shiftDown;
			state.bar.inputSyncTicks = 0;
			ParcoursClientPlatform.INSTANCE.sendToServer(new ParkourActionPayload(
				ParkourActionPayload.ACTION_BAR_POLE_INPUT, climbIn, turnIn, shiftDown
			));
		}
	}

	private static void handleCeilingGripInput(
		LocalPlayer self,
		ParkourState state,
		boolean jumpNow,
		boolean jumpEdge,
		boolean shiftDown,
		Vec2 moveVec
	) {
		self.setJumping(false);
		if (!jumpNow) {
			state.bar.requireSpaceRelease = false;
		}
		float yawRad = self.getYRot() * Mth.DEG_TO_RAD;
		float sinY = Mth.sin(yawRad);
		float cosY = Mth.cos(yawRad);
		float worldInX = (float) projectInputX(moveVec.x, moveVec.y, sinY, cosY);
		float worldInZ = (float) projectInputZ(moveVec.x, moveVec.y, sinY, cosY);
		boolean hasMoveIntent = (worldInX * worldInX + worldInZ * worldInZ) > 0.04f;
		boolean blockedAtEdge = hasMoveIntent && state.bar.ceilingSpeedBps < 0.25f;
		if (shiftDown || blockedAtEdge) {
			if (CeilingGripAction.tryTransitionToPole(self, state, shiftDown, blockedAtEdge, worldInX, worldInZ)) {
				if (MovementAnalyzer.isRecording()) {
					MovementAnalyzer.logEvent("CEILING_TO_POLE poleY=[" + state.bar.poleBottomY + ".." + state.bar.poleTopY + "]");
				}
				ParcoursClientPlatform.INSTANCE.sendToServer(new ParkourActionPayload(
					ParkourActionPayload.ACTION_BAR_POLE_GRAB, worldInX, worldInZ, false
				));
				HydrostatParkourBridge.onLocalBarGrabbed(self, state);
				return;
			}
		}
		if (shiftDown) {
			if (MovementAnalyzer.isRecording()) {
				MovementAnalyzer.logEvent("CEILING_RELEASE_SHIFT dist=" + state.bar.ceilingTraverseDist);
			}
			CeilingGripAction.releaseCeiling(self, state);
			ParcoursClientPlatform.INSTANCE.sendToServer(new ParkourActionPayload(
				ParkourActionPayload.ACTION_BAR_CEILING_EXIT, 0.0f, 0.0f, false
			));
			return;
		}
		if (jumpEdge && !state.bar.requireSpaceRelease) {
			if (CeilingGripAction.performLacheExit(self, state, -sinY, cosY)) {
				if (MovementAnalyzer.isRecording()) {
					MovementAnalyzer.logEvent("CEILING_LACHE dist=" + state.bar.ceilingTraverseDist);
				}
				ParcoursClientPlatform.INSTANCE.sendToServer(new ParkourActionPayload(
					ParkourActionPayload.ACTION_BAR_CEILING_EXIT, -sinY, cosY, true
				));
				HydrostatParkourBridge.onLocalCeilingLache(self, state);
			}
			return;
		}
		CeilingGripAction.setMoveInput(state, worldInX, worldInZ);
		if (Math.abs(state.bar.ceilingMoveX - state.bar.lastSentInputX) > 0.12f
			|| Math.abs(state.bar.ceilingMoveZ - state.bar.lastSentInputZ) > 0.12f
			|| ++state.bar.inputSyncTicks >= 5) {
			state.bar.lastSentInputX = state.bar.ceilingMoveX;
			state.bar.lastSentInputZ = state.bar.ceilingMoveZ;
			state.bar.inputSyncTicks = 0;
			ParcoursClientPlatform.INSTANCE.sendToServer(new ParkourActionPayload(
				ParkourActionPayload.ACTION_BAR_CEILING_INPUT,
				state.bar.ceilingMoveX,
				state.bar.ceilingMoveZ,
				false
			));
		}
	}

	private static void handleCatHangingInput(
		LocalPlayer self,
		ParkourState state,
		boolean jumpNow,
		boolean jumpEdge,
		boolean shiftDown,
		boolean holdingForward,
		boolean holdingBackward,
		Vec2 moveVec
	) {
		if (!jumpNow) {
			state.cat.requireSpaceRelease = false;
		}
		if (!holdingBackward) {
			state.cat.requireBackwardRelease = false;
		}
		self.setJumping(false);

		boolean releaseBackward = holdingBackward && !state.cat.requireBackwardRelease;
		if (shiftDown || releaseBackward) {
			// Shift drops straight down tight against the wall (easy to catch lower slabs/ledges); S pushes away
			boolean pushAway = releaseBackward && !shiftDown;
			CatAction.releaseCat(self, state, pushAway);
			ParcoursClientPlatform.INSTANCE.sendToServer(new ParkourActionPayload(ParkourActionPayload.ACTION_CAT_RELEASE, 0.0f, 0.0f, pushAway));
			return;
		}
		if (jumpEdge && !state.cat.requireSpaceRelease) {
			float spotYawRad = self.getYRot() * Mth.DEG_TO_RAD;
			double lookX = -Mth.sin(spotYawRad);
			double lookZ = Mth.cos(spotYawRad);
			if (CatAction.shouldClimbUp(lookX, lookZ, state.cat.wallNormalX, state.cat.wallNormalZ)) {
				int climbRes = CatAction.tryClimbUpOrDyno(self, state, holdingForward);
				if (climbRes == CatAction.CLIMB_RESULT_CLIMB) {
					ParcoursClientPlatform.INSTANCE.sendToServer(new ParkourActionPayload(ParkourActionPayload.ACTION_CAT_CLIMB, 0.0f, 0.0f, holdingForward));
					HydrostatParkourBridge.onLocalCatClimb(self, state);
				} else if (climbRes == CatAction.CLIMB_RESULT_DYNO) {
					ParcoursClientPlatform.INSTANCE.sendToServer(new ParkourActionPayload(ParkourActionPayload.ACTION_CAT_CLIMB, 0.0f, 0.0f, holdingForward));
					HydrostatParkourBridge.onLocalCatDyno(self, state);
				}
			} else if (CatAction.performCatToCat(self, state, lookX, lookZ)) {
				ParcoursClientPlatform.INSTANCE.sendToServer(new ParkourActionPayload(
					ParkourActionPayload.ACTION_CAT_TO_CAT, (float) lookX, (float) lookZ, holdingForward
				));
				HydrostatParkourBridge.onLocalCatToCat(self, state);
			}
			return;
		}

		// Ledge Traverse / Shimmy (A/D projected onto wallRight = (+faceNormalZ, -faceNormalX))
		float hangYawRad = self.getYRot() * Mth.DEG_TO_RAD;
		float hangSinY = Mth.sin(hangYawRad);
		float hangCosY = Mth.cos(hangYawRad);
		double worldInputX = projectInputX(moveVec.x, moveVec.y, hangSinY, hangCosY);
		double worldInputZ = projectInputZ(moveVec.x, moveVec.y, hangSinY, hangCosY);
		float traverseInput = LedgeTraverseProbe.projectTraverseInput(
			worldInputX, worldInputZ, state.cat.wallNormalX, state.cat.wallNormalZ
		);
		CatAction.setTraverseInput(state, traverseInput);
		boolean changedDir = Math.abs(traverseInput - state.cat.lastSentTraverseInput) > 0.15f;
		boolean stoppedMoving = traverseInput == 0.0f && state.cat.lastSentTraverseInput != 0.0f;
		if (changedDir || stoppedMoving) {
			state.cat.lastSentTraverseInput = traverseInput;
			ParcoursClientPlatform.INSTANCE.sendToServer(new ParkourActionPayload(
				ParkourActionPayload.ACTION_CAT_TRAVERSE, traverseInput, 0.0f, false
			));
		}
	}

	private static void handleKongEffortInput(LocalPlayer self, ParkourState state, boolean jumpNow, boolean holdingForward) {
		if (!state.vault.vaultEffortEligible || state.vault.vaultEffortApplied || state.vault.vaultActiveTicks <= 0) {
			return;
		}
		if (jumpNow) {
			state.vault.vaultJumpHoldTicks++;
			if (VaultAction.isLongEffortHold(state.vault.vaultJumpHoldTicks)
				&& (state.vault.vaultStepConsumed || self.getY() >= state.vault.obstacleTopY - 0.15)) {
				if (VaultAction.applyKongLongEffort(self, state)) {
					ParcoursClientPlatform.INSTANCE.sendToServer(new ParkourActionPayload(
						ParkourActionPayload.ACTION_KONG_EFFORT,
						state.vault.kongDirX,
						state.vault.kongDirZ,
						holdingForward
					));
					HydrostatParkourBridge.onLocalKongEffort(self, state);
				}
			}
		} else {
			state.vault.vaultEffortEligible = false;
		}
	}

	private static double projectInputX(float strafe, float forward, float sinY, float cosY) {
		return strafe * cosY - forward * sinY;
	}

	private static double projectInputZ(float strafe, float forward, float sinY, float cosY) {
		return forward * cosY + strafe * sinY;
	}
}
