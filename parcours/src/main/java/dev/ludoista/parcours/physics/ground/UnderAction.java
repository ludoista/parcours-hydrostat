package dev.ludoista.parcours.physics.ground;

import dev.ludoista.parcours.state.CatState;
import dev.ludoista.parcours.state.ParkourMode;
import dev.ludoista.parcours.state.ParkourState;
import dev.ludoista.parcours.state.RollUnderState;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import dev.ludoista.parcours.physics.vault.DiveVaultAction;
import dev.ludoista.parcours.physics.FlowMotor;
import dev.ludoista.parcours.physics.ParkourMath2D;
import dev.ludoista.parcours.physics.VoxelColumnProbe;

/**
 * Compact airborne aperture-tuck ({@code UNDER}) physics solver.
 * Funnels the player smoothly through {@code [Block, Air, Block]} windows and under suspended bars
 * using {@code Posture.COMPACT} ({@code 0.6 x 0.85}), {@code deltaMovement}, and {@code tempStepHeight}
 * (zero {@code setPosRaw} teleports).
 */
public final class UnderAction {
	public static final float MIN_AIR_SPEED_BPS = 3.4f;
	public static final float MIN_GROUND_JUMP_SPEED_BPS = 4.6f;
	public static final int UNDER_DURATION_TICKS = 8;
	public static final float MIN_UNDER_SPEED_BPT = 0.29f;
	public static final float UNDER_FLOW_GAIN = 0.08f;
	public static final float UNDER_OVERFLOW_CAP = 1.22f;

	private UnderAction() {
	}

	/**
	 * Pure vertical funneling velocity solver for passing cleanly through {@code [minSafeFeetY, maxSafeFeetY]}.
	 */
	public static double computeFunnelVy(
		double feetY,
		double currentVy,
		double minSafeFeetY,
		double maxSafeFeetY,
		boolean hasSill,
		int underTicks
	) {
		if (feetY > maxSafeFeetY) {
			// Approaching high / from above: smooth immediate duck below the lintel
			return Math.min(currentVy, (maxSafeFeetY - feetY) * 0.78 - 0.04);
		}
		if (hasSill && feetY < minSafeFeetY) {
			// Slightly low on the sill: gentle lift to clear shins cleanly over the lower block
			return Math.max(currentVy, (minSafeFeetY - feetY) * 0.55 + 0.04);
		}
		if (underTicks < 5) {
			// Inside the safe vertical band: damp vertical velocity while traversing bar thickness
			return Mth.clamp(currentVy * 0.45, -0.06, 0.05);
		}
		return currentVy;
	}

	/**
	 * Attempts to engage {@code UNDER} when airborne (or on the grounded Shift+Space sill-window bonus).
	 */
	public static boolean tryStartUnder(
		Player player,
		ParkourState state,
		double hintDirX,
		double hintDirZ,
		boolean groundedJumpBonus
	) {
		return tryStartUnder(player, state, hintDirX, hintDirZ, groundedJumpBonus, false);
	}

	/**
	 * Attempts to engage {@code UNDER} when airborne (or on the grounded Shift+Space sill-window bonus),
	 * with 1-tick server-packet latency tolerance so {@code ServerPlayer} shrinks to {@code Posture.COMPACT}
	 * in lockstep with the client and never triggers {@code moved wrongly!} inside the aperture.
	 */
	public static boolean tryStartUnder(
		Player player,
		ParkourState state,
		double hintDirX,
		double hintDirZ,
		boolean groundedJumpBonus,
		boolean fromServerPacket
	) {
		RollUnderState ru = state.rollUnder;
		if (FlowMotor.isBypassed(player)
			|| state.cat.state != CatState.NONE
			|| state.slide.active
			|| ru.rollActive
			|| ru.underActive
			|| (!fromServerPacket && ru.underCooldownTicks > 0)) {
			return false;
		}
		if (!fromServerPacket) {
			if (groundedJumpBonus && !player.onGround()) {
				return false;
			}
			if (!groundedJumpBonus && player.onGround()) {
				return false;
			}
		}

		double maxFlowSpeedBpt = FlowMotor.VANILLA_SPRINT_BLOCKS_PER_TICK
			* FlowMotor.computeSpeedMultiplier(FlowMotor.MAX_OVERFLOW);
		Vec3 vel = fromServerPacket ? Vec3.ZERO : player.getDeltaMovement();
		double horizBpt;
		double rawX;
		double rawZ;
		if (fromServerPacket) {
			double hintLen = Math.hypot(hintDirX, hintDirZ);
			if (!Double.isFinite(hintLen) || hintLen < 1.0e-4) {
				return false;
			}
			double stateHorizBpt = state.currentHorizontalSpeed / 20.0;
			horizBpt = Mth.clamp(Math.max(stateHorizBpt, MIN_UNDER_SPEED_BPT), MIN_UNDER_SPEED_BPT, maxFlowSpeedBpt);
			rawX = hintDirX;
			rawZ = hintDirZ;
		} else {
			double velHorizBpt = Math.hypot(vel.x, vel.z);
			double stateHorizBpt = state.currentHorizontalSpeed / 20.0;
			horizBpt = Math.max(velHorizBpt, stateHorizBpt);
			float horizBps = (float) (horizBpt * 20.0);
			float minSpeedBps = groundedJumpBonus ? MIN_GROUND_JUMP_SPEED_BPS : MIN_AIR_SPEED_BPS;
			if (horizBps < minSpeedBps) {
				return false;
			}
			rawX = velHorizBpt > 0.05 ? vel.x : hintDirX;
			rawZ = velHorizBpt > 0.05 ? vel.z : hintDirZ;
		}
		ParkourMath2D.normalizeOrDefault(rawX, rawZ, hintDirX, hintDirZ, state.scratchVel3);
		float dirX = (float) state.scratchVel3[0];
		float dirZ = (float) state.scratchVel3[1];
		if (dirX * dirX + dirZ * dirZ < 1.0e-4f) {
			return false;
		}

		UnderApertureProbe.Result probe = state.underProbeResult;
		double scanDist = fromServerPacket ? (UnderApertureProbe.MAX_SCAN_DIST + 0.45) : UnderApertureProbe.MAX_SCAN_DIST;
		boolean found = UnderApertureProbe.probe(
			player.level(), player.getX(), player.getY(), player.getZ(), dirX, dirZ, groundedJumpBonus, scanDist, probe
		);
		if (!found && fromServerPacket) {
			found = UnderApertureProbe.probe(
				player.level(), player.getX() - dirX * 0.45, player.getY(), player.getZ() - dirZ * 0.45,
				dirX, dirZ, groundedJumpBonus, scanDist + 0.45, probe
			);
		}
		if (!found) {
			return false;
		}

		if (groundedJumpBonus && !fromServerPacket) {
			double sillRel = probe.sillTopY - player.getY();
			if (!probe.hasSill || sillRel < 0.50 - 1.0e-4 || sillRel > 1.15 + 1.0e-4) {
				return false;
			}
		}

		float clampedSpeedBpt = (float) Mth.clamp(Math.max(horizBpt, MIN_UNDER_SPEED_BPT), MIN_UNDER_SPEED_BPT, maxFlowSpeedBpt);
		ru.underActive = true;
		ru.underTicks = 0;
		state.dive.clearCommitment();
		ru.underDirX = dirX;
		ru.underDirZ = dirZ;
		ru.underSpeedBpt = clampedSpeedBpt;
		ru.underLintelBottomY = probe.lintelBottomY;
		ru.underSillTopY = probe.sillTopY;
		ru.underOriginX = player.getX();
		ru.underOriginZ = player.getZ();
		ru.underEndDist = probe.barEndDist;
		ru.underAnchorX = probe.anchorX;
		ru.underAnchorZ = probe.anchorZ;
		ru.underHasSill = probe.hasSill;
		ru.underStartEventPending = true;

		state.activeMode = ParkourMode.UNDERBAR;
		FlowMotor.enterCompact(player, state, 10);
		FlowMotor.preserveSprint(player);

		if (state.flow < UNDER_OVERFLOW_CAP) {
			state.flow = Math.min(UNDER_OVERFLOW_CAP, state.flow + UNDER_FLOW_GAIN);
		}
		state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 16);
		state.syncDirty = true;
		state.maneuverSyncDirty = true;

		// Synchronize step-up tolerance on BOTH client and server before early return
		if (groundedJumpBonus) {
			double sillRel = probe.sillTopY - player.getY();
			state.vault.suppressJumpTicks = 2;
			state.vault.tempStepHeight = (float) Math.min(1.20, sillRel + 0.08);
			state.vault.stepHeightTicks = Math.max(state.vault.stepHeightTicks, 4);
			state.vault.obstacleTopY = probe.sillTopY;
		} else if (probe.hasSill) {
			double minSafeFeetY = probe.sillTopY + 0.02;
			if (player.getY() < minSafeFeetY) {
				state.vault.tempStepHeight = (float) Math.min(0.68, minSafeFeetY - player.getY() + 0.08);
				state.vault.stepHeightTicks = Math.max(state.vault.stepHeightTicks, 4);
				state.vault.obstacleTopY = probe.sillTopY;
			}
		}

		if (fromServerPacket) {
			return true;
		}

		double nextVy = vel.y;
		if (groundedJumpBonus) {
			double sillRel = probe.sillTopY - player.getY();
			nextVy = Math.max(vel.y, 0.34 + 0.08 * sillRel);
			player.setOnGround(false);
		} else {
			double maxSafeFeetY = probe.lintelBottomY - 0.88;
			double minSafeFeetY = probe.hasSill ? (probe.sillTopY + 0.02) : (player.getY() - 10.0);
			nextVy = computeFunnelVy(player.getY(), vel.y, minSafeFeetY, maxSafeFeetY, probe.hasSill, 0);
		}

		player.setDeltaMovement(dirX * ru.underSpeedBpt, nextVy, dirZ * ru.underSpeedBpt);
		return true;
	}

	/**
	 * Applies vertical funneling, lateral corner-slide nudging, and conserves horizontal speed before {@code LivingEntity#travelInAir}.
	 */
	public static void beforeTravelInAir(Player player, ParkourState state) {
		RollUnderState ru = state.rollUnder;
		if (!ru.underActive) {
			return;
		}
		if (FlowMotor.isBypassed(player) || state.cat.state != CatState.NONE || state.slide.active || ru.rollActive) {
			stopUnder(state);
			return;
		}
		if (!player.level().isClientSide()) {
			state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 6);
			return;
		}

		double progressDist = (player.getX() - ru.underOriginX) * ru.underDirX + (player.getZ() - ru.underOriginZ) * ru.underDirZ;
		double feetY = player.getY();
		double maxSafeFeetY = ru.underLintelBottomY - 0.88;
		double apertureFloorY = ru.underSillTopY;
		double minSafeFeetY = ru.underHasSill ? (apertureFloorY + 0.02) : (feetY - 10.0);
		Vec3 vel = player.getDeltaMovement();
		double nextVy = computeFunnelVy(feetY, vel.y, minSafeFeetY, maxSafeFeetY, ru.underHasSill, ru.underTicks);
		if (ru.underHasSill && feetY < apertureFloorY + 0.02) {
			nextVy = Math.max(nextVy, (apertureFloorY + 0.04 - feetY) * 0.65);
		}

		if (ru.underHasSill && feetY < minSafeFeetY && progressDist < ru.underEndDist + 0.15) {
			double safeStepCap = Math.max(0.0, maxSafeFeetY - feetY);
			state.vault.tempStepHeight = (float) Math.min(Math.min(0.68, safeStepCap), minSafeFeetY - feetY + 0.08);
			state.vault.stepHeightTicks = Math.max(state.vault.stepHeightTicks, 3);
			state.vault.obstacleTopY = ru.underSillTopY;
		}

		double keepSpeed = Math.max(Math.hypot(vel.x, vel.z), ru.underSpeedBpt);
		double vx = ru.underDirX * keepSpeed;
		double vz = ru.underDirZ * keepSpeed;

		// Corner-slide lateral funneling toward the open aperture center while still crossing the window
		if (progressDist < ru.underEndDist + 0.15) {
			DiveVaultAction.computeCornerNudge(
				player.getX(), player.getZ(), ru.underAnchorX, ru.underAnchorZ,
				ru.underDirX, ru.underDirZ, player.horizontalCollision,
				progressDist, ru.underEndDist, state.scratchVel3
			);
			vx += state.scratchVel3[0];
			vz += state.scratchVel3[1];

			if ((ru.underTicks < 4 || player.horizontalCollision) && player.level() != null) {
				double rightX = -ru.underDirZ;
				double rightZ = ru.underDirX;
				double probeFwdX = player.getX() + ru.underDirX * 0.35;
				double probeFwdY = Math.min(feetY + 0.45, maxSafeFeetY + 0.45);
				double probeFwdZ = player.getZ() + ru.underDirZ * 0.35;
				boolean rightSolid = VoxelColumnProbe.isPointSolidAt(
					player.level(), state.underProbeResult.scratchPos,
					probeFwdX + rightX * 0.34, probeFwdY, probeFwdZ + rightZ * 0.34
				);
				boolean leftSolid = VoxelColumnProbe.isPointSolidAt(
					player.level(), state.underProbeResult.scratchPos,
					probeFwdX - rightX * 0.34, probeFwdY, probeFwdZ - rightZ * 0.34
				);
				double nudge = player.horizontalCollision ? 0.095 : 0.045;
				if (rightSolid && !leftSolid) {
					vx -= rightX * nudge;
					vz -= rightZ * nudge;
				} else if (leftSolid && !rightSolid) {
					vx += rightX * nudge;
					vz += rightZ * nudge;
				}
			}
		}

		player.setDeltaMovement(vx, nextVy, vz);
	}

	/**
	 * Effective vertical aperture gap (blocks) sent as {@code paramA} from frame 0 so the choreographer
	 * matches the real sill-to-lintel window immediately on approach.
	 */
	public static float computeEffectiveGap(Player player, RollUnderState ru) {
		double baseY = ru.underHasSill ? Math.max(player.getY(), ru.underSillTopY) : player.getY();
		return (float) (ru.underLintelBottomY - baseY);
	}

	/**
	 * Signed normalized progress sent as {@code paramB}: positive when {@code hasSill == true},
	 * negative when {@code hasSill == false}, magnitude {@code 0.05..1.0} driving overhead bar pull-through.
	 */
	public static float encodeProgressParamB(RollUnderState ru) {
		float progress = Mth.clamp((ru.underTicks + 1) / (float) UNDER_DURATION_TICKS, 0.0f, 1.0f);
		float mag = 0.05f + 0.95f * progress;
		return ru.underHasSill ? mag : -mag;
	}

	/**
	 * Advances Under-bar ticks, emits step-up smoothing when clearing a sill, and preserves momentum.
	 */
	public static void afterTravelInAir(Player player, ParkourState state) {
		RollUnderState ru = state.rollUnder;
		if (!ru.underActive) {
			return;
		}
		double stepDelta = player.getY() - state.preMoveY;
		if (stepDelta > 0.12 && state.vault.stepHeightTicks > 0) {
			state.lastStepUpDeltaY = (float) stepDelta;
			state.stepUpEventPending = true;
		}

		ru.underTicks++;
		FlowMotor.enterCompact(player, state, 2);
		FlowMotor.preserveSprint(player);
		state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 6);

		double progressDist = (player.getX() - ru.underOriginX) * ru.underDirX + (player.getZ() - ru.underOriginZ) * ru.underDirZ;
		if (DiveVaultAction.shouldFinishTraversal(ru.underTicks, UNDER_DURATION_TICKS, UNDER_DURATION_TICKS + 4, progressDist, ru.underEndDist)) {
			stopUnder(state);
		}
	}

	public static void stopUnder(ParkourState state) {
		RollUnderState ru = state.rollUnder;
		if (!ru.underActive) {
			return;
		}
		ru.underActive = false;
		ru.underTicks = 0;
		ru.underCooldownTicks = 4;
		state.compactMinTicks = 0;
		if (state.activeMode == ParkourMode.UNDERBAR) {
			state.activeMode = ParkourMode.NONE;
			state.maneuverSyncDirty = true;
		}
		state.syncDirty = true;
	}
}
