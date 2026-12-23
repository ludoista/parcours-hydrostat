package dev.ludoista.parcours.physics.vault;

import dev.ludoista.parcours.state.CatState;
import dev.ludoista.parcours.state.DiveVaultState;
import dev.ludoista.parcours.state.ParkourMode;
import dev.ludoista.parcours.state.ParkourState;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import dev.ludoista.parcours.physics.FlowMotor;
import dev.ludoista.parcours.physics.ParkourMath2D;
import dev.ludoista.parcours.physics.VoxelColumnProbe;

/**
 * Precision 1-block window Dive-Vault ({@code DIVE_VAULT}) physics solver.
 * Funnels fast, well-aligned approaches through {@code [Block, Air, Block]} windows in {@code Posture.COMPACT},
 * downgrades slow/oblique entries to {@code CONTAINED_CROUCH_STEP}, and resolves post-dive angular commitment.
 */
public final class DiveVaultAction {
	public static final int DIVE_DURATION_TICKS = 8;
	public static final int MAX_DIVE_COMMIT_AIR_TICKS = 28;
	public static final float MIN_DIVE_SPEED_BPS = 5.2f;
	public static final float MIN_DIVE_FLOW = 0.25f;
	public static final double MIN_PRECISION_APPROACH_DOT = 0.78;
	public static final double MIN_CONTAINED_APPROACH_DOT = 0.45;
	public static final float DIVE_FLOW_GAIN = 0.12f;
	public static final float DIVE_OVERFLOW_CAP = 1.24f;
	public static final double MIN_STUMBLE_DROP = 0.75;
	public static final double FLAT_TUNNEL_MAX_DROP = 0.70;
	public static final double STUMBLE_SPEED_MULT = 0.58;

	public enum AttemptOutcome {
		NONE, PRECISION_DIVE, CONTAINED_CROUCH_STEP
	}

	private DiveVaultAction() {
	}

	/** Pure deterministic classification of a confined 1-block window jump attempt. */
	public static AttemptOutcome classifyConfinedWindowAttempt(
		boolean isConfinedWindow, boolean sprinting, float horizontalSpeedBps, float flow, double approachDot
	) {
		if (!isConfinedWindow || !Double.isFinite(approachDot) || !Float.isFinite(horizontalSpeedBps) || !Float.isFinite(flow)) {
			return AttemptOutcome.NONE;
		}
		if (approachDot < MIN_CONTAINED_APPROACH_DOT) {
			return AttemptOutcome.NONE;
		}
		if (sprinting && horizontalSpeedBps >= MIN_DIVE_SPEED_BPS
			&& flow >= MIN_DIVE_FLOW && approachDot >= MIN_PRECISION_APPROACH_DOT) {
			return AttemptOutcome.PRECISION_DIVE;
		}
		return AttemptOutcome.CONTAINED_CROUCH_STEP;
	}

	/** Pure vertical ballistic corridor solver (zero {@code setPosRaw}), keeping {@code feetY + 0.85 < lintelBottomY}. */
	public static double computeDiveFunnelVy(
		double feetY, double currentVy, double sillTopY, double lintelBottomY,
		double progressDist, double barEndDist, int diveTicks, boolean openAirBelow
	) {
		if (progressDist >= barEndDist + 0.15 || (diveTicks >= 6 && openAirBelow)) {
			return currentVy;
		}
		double minSafeFeetY = sillTopY + 0.02;
		double maxSafeFeetY = lintelBottomY - 0.88;
		if (feetY > maxSafeFeetY) {
			return Math.min(currentVy, (maxSafeFeetY - feetY) * 0.80 - 0.03);
		}
		if (feetY < minSafeFeetY) {
			// Fast headroom-clamped climb so feet clear sillTopY BEFORE the front AABB edge hits the wall face
			double lift = Mth.clamp((minSafeFeetY - feetY) * 0.62 + 0.14, 0.06, 0.46);
			return Math.min(lift, Math.max(0.02, maxSafeFeetY - feetY));
		}
		return Mth.clamp(currentVy * 0.25, -0.03, 0.02);
	}

	/**
	 * Pure lateral funneling & corner-slide nudge solver for {@code DIVE_VAULT} and {@code UNDERBAR}.
	 * While the player is still overlapping the aperture ({@code progressDist < barEndDist + 0.15}),
	 * nudges velocity gently toward the open aperture center {@code (anchorX, anchorZ)} — strengthening
	 * on {@code horizontalCollision} so oblique corner grazes slide smoothly through without stalling.
	 * Writes {@code [nudgeX, nudgeZ]} into {@code outNudgeXz}.
	 */
	public static void computeCornerNudge(
		double px, double pz, double anchorX, double anchorZ, double dirX, double dirZ,
		boolean horizontalCollision, double progressDist, double barEndDist, double[] outNudgeXz
	) {
		outNudgeXz[0] = 0.0;
		outNudgeXz[1] = 0.0;
		if (progressDist >= barEndDist + 0.15) {
			return;
		}
		double rightX = -dirZ;
		double rightZ = dirX;
		double latOffset = (anchorX - px) * rightX + (anchorZ - pz) * rightZ;
		if (!Double.isFinite(latOffset)) {
			return;
		}
		double nudgeMag;
		if (horizontalCollision) {
			nudgeMag = Mth.clamp(latOffset * 0.65, -0.14, 0.14);
		} else if (Math.abs(latOffset) > 0.04) {
			nudgeMag = Mth.clamp(latOffset * 0.25, -0.045, 0.045);
		} else {
			return;
		}
		outNudgeXz[0] = rightX * nudgeMag;
		outNudgeXz[1] = rightZ * nudgeMag;
	}

	/**
	 * Pure traversal completion gate: prevents {@code DIVE_VAULT} / {@code UNDERBAR} from terminating
	 * mid-window while {@code progressDist < barEndDist + 0.05}, capped by {@code maxDurationTicks}.
	 */
	public static boolean shouldFinishTraversal(
		int ticks, int baseDurationTicks, int maxDurationTicks, double progressDist, double barEndDist
	) {
		if (ticks >= maxDurationTicks) {
			return true;
		}
		return ticks >= baseDurationTicks && progressDist >= barEndDist + 0.05;
	}

	/** Pure horizontal speed penalty applied on a Pitch-Debt Stumble landing. */
	public static double computeStumbleSpeedBpt(double landingHorizBpt) {
		return Double.isFinite(landingHorizBpt) ? Math.max(0.0, landingHorizBpt * STUMBLE_SPEED_MULT) : 0.0;
	}

	/** Pure Flow penalty applied on a Pitch-Debt Stumble landing. */
	public static float computeStumbleFlow(float flow) {
		return Float.isFinite(flow) ? Math.max(0.0f, flow * 0.55f - 0.12f) : 0.0f;
	}

	/** Triggers {@code PRECISION_DIVE} or safe {@code CONTAINED_CROUCH_STEP} on a confined 1-block window. */
	public static AttemptOutcome tryTriggerConfinedWindow(
		Player player, ParkourState state, double hintDirX, double hintDirZ, boolean fromServerPacket
	) {
		DiveVaultState dive = state.dive;
		if (FlowMotor.isBypassed(player) || state.cat.state != CatState.NONE || state.slide.active
			|| state.rollUnder.rollActive || state.rollUnder.underActive || state.bar.isAnyActive()
			|| state.wallRun.active || dive.active || (!fromServerPacket && dive.cooldownTicks > 0)) {
			return AttemptOutcome.NONE;
		}
		if (!fromServerPacket && !player.onGround() && state.coyoteTicks <= 0) {
			return AttemptOutcome.NONE;
		}

		Vec3 vel = fromServerPacket ? Vec3.ZERO : player.getDeltaMovement();
		double horizBpt = fromServerPacket
			? Math.max(state.currentHorizontalSpeed / 20.0, 0.19)
			: Math.max(Math.hypot(vel.x, vel.z), state.currentHorizontalSpeed / 20.0);
		float horizBps = (float) (horizBpt * 20.0);

		ParkourMath2D.normalizeOrDefault(hintDirX, hintDirZ, vel.x, vel.z, state.scratchVel3);
		float dirX = (float) state.scratchVel3[0], dirZ = (float) state.scratchVel3[1];
		if (dirX * dirX + dirZ * dirZ < 1.0e-4f) return AttemptOutcome.NONE;

		DiveVaultProbe.Result probe = state.diveProbeResult;
		if (!DiveVaultProbe.probe(player.level(), player.getX(), player.getY(), player.getZ(), dirX, dirZ, fromServerPacket, probe)) {
			return AttemptOutcome.NONE;
		}

		AttemptOutcome outcome = classifyConfinedWindowAttempt(
			probe.isConfinedWindow,
			player.isSprinting() || fromServerPacket,
			fromServerPacket ? Math.max(horizBps, MIN_DIVE_SPEED_BPS) : horizBps,
			fromServerPacket ? Math.max(state.flow, MIN_DIVE_FLOW) : state.flow,
			probe.approachDot
		);
		if (outcome == AttemptOutcome.NONE) return AttemptOutcome.NONE;

		boolean fastPrecision = player.isSprinting() && horizBps >= MIN_DIVE_SPEED_BPS
			&& state.flow >= MIN_DIVE_FLOW && probe.approachDot >= MIN_PRECISION_APPROACH_DOT;
		double speedBpt = fromServerPacket
			? Mth.clamp(Math.max(horizBpt, 0.19), 0.19, 0.43)
			: (fastPrecision
				? Mth.clamp(Math.max(horizBpt * 1.05, 0.32), 0.32, 0.43)
				: Mth.clamp(Math.max(horizBpt, 0.19), 0.19, 0.43));

		dive.active = true;
		dive.diveTicks = 0;
		dive.diveCommitted = true;
		dive.diveCommitAirTicks = 0;
		dive.dirX = dirX;
		dive.dirZ = dirZ;
		dive.diveSpeedBpt = (float) speedBpt;
		dive.dominantSide = player.getMainArm() == HumanoidArm.RIGHT ? 1 : -1;
		dive.originX = player.getX();
		dive.originZ = player.getZ();
		dive.diveSillTopY = probe.sillTopY;
		dive.diveLintelBottomY = probe.lintelBottomY;
		dive.diveEndDist = probe.barEndDist;
		dive.anchorX = probe.anchorX;
		dive.anchorY = probe.anchorY;
		dive.anchorZ = probe.anchorZ;
		dive.diveStartEventPending = true;

		int durationTicks = computeDiveDurationTicks(probe.barEndDist, dive.diveSpeedBpt);
		state.activeMode = ParkourMode.DIVE_VAULT;
		FlowMotor.enterCompact(player, state, Math.max(10, fromServerPacket ? (durationTicks + 2) : durationTicks));
		FlowMotor.preserveSprint(player);
		state.vault.suppressJumpTicks = 2;
		if (state.flow < DIVE_OVERFLOW_CAP) {
			state.flow = Math.min(DIVE_OVERFLOW_CAP, state.flow + DIVE_FLOW_GAIN);
		}
		state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, Math.max(16, durationTicks + 6));
		state.maneuverSyncDirty = true;
		state.syncDirty = true;

		double minSafeFeetY = probe.sillTopY + 0.02;
		if (player.getY() < minSafeFeetY) {
			state.vault.tempStepHeight = (float) Math.min(1.30, minSafeFeetY - player.getY() + 0.08);
			state.vault.stepHeightTicks = Math.max(state.vault.stepHeightTicks, 4);
			state.vault.obstacleTopY = probe.sillTopY;
		}

		if (fromServerPacket) return AttemptOutcome.PRECISION_DIVE;

		// If very close to the sill while grounded, stay grounded for tick 0 so native stepUp lifts smoothly without wall-snag
		double nextVy = (player.onGround() && probe.barStartDist <= 0.72)
			? 0.0
			: computeDiveFunnelVy(player.getY(), vel.y, probe.sillTopY, probe.lintelBottomY, 0.0, probe.barEndDist, 0, false);
		player.setDeltaMovement(dirX * dive.diveSpeedBpt, nextVy, dirZ * dive.diveSpeedBpt);
		return AttemptOutcome.PRECISION_DIVE;
	}

	/** Applies horizontal torpedo velocity, corner-slide funneling, and vertical corridor clamp before {@code LivingEntity#travelInAir}. */
	public static void beforeTravelInAir(Player player, ParkourState state) {
		DiveVaultState dive = state.dive;
		if (!dive.active) return;
		if (FlowMotor.isBypassed(player) || state.cat.state != CatState.NONE || state.slide.active || state.rollUnder.rollActive) {
			stopDive(state);
			return;
		}
		if (!player.level().isClientSide()) {
			state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 6);
			return;
		}
		double progressDist = (player.getX() - dive.originX) * dive.dirX + (player.getZ() - dive.originZ) * dive.dirZ;
		double feetY = player.getY();
		boolean openAirBelow = !player.onGround()
			&& VoxelColumnProbe.isVerticalBandClear(
				player.level(), state.diveProbeResult.scratchPos, player.getX(), feetY - 0.50, feetY - 0.04, player.getZ()
			);
		Vec3 vel = player.getDeltaMovement();
		double nextVy = computeDiveFunnelVy(
			feetY, vel.y, dive.diveSillTopY, dive.diveLintelBottomY, progressDist, dive.diveEndDist, dive.diveTicks, openAirBelow
		);
		double minSafeFeetY = dive.diveSillTopY + 0.02;
		double maxSafeFeetY = dive.diveLintelBottomY - 0.88;
		if (progressDist < dive.diveEndDist + 0.15 && feetY < minSafeFeetY) {
			double safeStepCap = Math.max(0.0, maxSafeFeetY - feetY);
			state.vault.tempStepHeight = (float) Math.min(Math.min(1.30, safeStepCap), minSafeFeetY - feetY + 0.08);
			state.vault.stepHeightTicks = Math.max(state.vault.stepHeightTicks, 4);
			state.vault.obstacleTopY = dive.diveSillTopY;
		}
		double keepSpeed = Math.max(Math.hypot(vel.x, vel.z), dive.diveSpeedBpt);
		double vx = dive.dirX * keepSpeed;
		double vz = dive.dirZ * keepSpeed;

		if (progressDist < dive.diveEndDist + 0.15) {
			computeCornerNudge(
				player.getX(), player.getZ(), dive.anchorX, dive.anchorZ,
				dive.dirX, dive.dirZ, player.horizontalCollision,
				progressDist, dive.diveEndDist, state.scratchVel3
			);
			vx += state.scratchVel3[0];
			vz += state.scratchVel3[1];
			if (player.horizontalCollision && Math.hypot(state.scratchVel3[0], state.scratchVel3[1]) < 0.02 && player.level() != null) {
				double rightX = -dive.dirZ, rightZ = dive.dirX;
				double probeFwdX = player.getX() + dive.dirX * 0.35;
				double probeFwdY = Math.min(feetY + 0.42, maxSafeFeetY + 0.42);
				double probeFwdZ = player.getZ() + dive.dirZ * 0.35;
				boolean rightSolid = VoxelColumnProbe.isPointSolidAt(
					player.level(), state.diveProbeResult.scratchPos,
					probeFwdX + rightX * 0.34, probeFwdY, probeFwdZ + rightZ * 0.34
				);
				boolean leftSolid = VoxelColumnProbe.isPointSolidAt(
					player.level(), state.diveProbeResult.scratchPos,
					probeFwdX - rightX * 0.34, probeFwdY, probeFwdZ - rightZ * 0.34
				);
				if (rightSolid && !leftSolid) {
					vx -= rightX * 0.095;
					vz -= rightZ * 0.095;
				} else if (leftSolid && !rightSolid) {
					vx += rightX * 0.095;
					vz += rightZ * 0.095;
				}
			}
		}
		player.setDeltaMovement(vx, nextVy, vz);
	}

	/** Advances active Dive-Vault duration and preserves compact posture + sprint until past the exit edge. */
	public static void afterTravelInAir(Player player, ParkourState state) {
		DiveVaultState dive = state.dive;
		if (!dive.active) return;
		double stepDelta = player.getY() - state.preMoveY;
		if (stepDelta > 0.12 && state.vault.stepHeightTicks > 0) {
			state.lastStepUpDeltaY = (float) stepDelta;
			state.stepUpEventPending = true;
		}
		dive.diveTicks++;
		FlowMotor.enterCompact(player, state, 2);
		FlowMotor.preserveSprint(player);
		state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 6);
		double progressDist = (player.getX() - dive.originX) * dive.dirX + (player.getZ() - dive.originZ) * dive.dirZ;
		int durationTicks = computeDiveDurationTicks(dive.diveEndDist, dive.diveSpeedBpt);
		if (shouldFinishTraversal(dive.diveTicks, durationTicks, durationTicks + 4, progressDist, dive.diveEndDist)) {
			stopDive(state);
		}
	}

	/** Scales dive traversal ticks with window depth (8 ticks for 1-block, up to 13 ticks for 2-block tunnels). */
	public static int computeDiveDurationTicks(double barEndDist, float diveSpeedBpt) {
		double speed = Math.max(0.28, diveSpeedBpt);
		int needed = (int) Math.ceil((Math.max(1.0, barEndDist) + 0.35) / speed);
		return Mth.clamp(needed, DIVE_DURATION_TICKS, 13);
	}

	/** Ends active traversal while preserving {@code diveCommitted} for airborne Dive Roll / Stumble resolution. */
	public static void stopDive(ParkourState state) {
		DiveVaultState dive = state.dive;
		if (!dive.active) return;
		dive.active = false;
		dive.diveTicks = 0;
		dive.cooldownTicks = 5;
		state.compactMinTicks = 0;
		if (state.activeMode == ParkourMode.DIVE_VAULT) {
			state.activeMode = ParkourMode.NONE;
			state.maneuverSyncDirty = true;
		}
		state.syncDirty = true;
	}

	/** Resolves {@code diveCommitted} on touchdown when the player did not Roll. */
	public static boolean resolveDiveCommitmentOnLanding(Player player, ParkourState state, double effectiveDrop) {
		DiveVaultState dive = state.dive;
		if (!dive.diveCommitted) return false;
		dive.clearCommitment();
		if (effectiveDrop < MIN_STUMBLE_DROP) return false;

		Vec3 vel = player.getDeltaMovement();
		double horizBpt = Math.hypot(vel.x, vel.z);
		if (horizBpt > 1.0e-4) {
			double scale = computeStumbleSpeedBpt(horizBpt) / horizBpt;
			player.setDeltaMovement(vel.x * scale, vel.y, vel.z * scale);
		}
		state.landingPreserveTicks = 0;
		state.preLandingHorizSpeed = 0.0;
		state.flow = computeStumbleFlow(state.flow);
		dive.stumbleEventPending = true;
		state.syncDirty = true;
		return true;
	}
}
