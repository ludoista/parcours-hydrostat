package dev.ludoista.parcours.physics.ledge;

import dev.ludoista.parcours.state.CatState;
import dev.ludoista.parcours.state.ParkourState;
import dev.ludoista.parcours.state.Posture;
import dev.ludoista.parcours.state.VaultType;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import dev.ludoista.parcours.physics.FlowMotor;
import dev.ludoista.parcours.physics.ParkourMath2D;
import dev.ludoista.parcours.physics.wall.WallRunAction;

/**
 * Cat Hang, Cat Leap (elastic impact absorption), Ledge Traverse (including smooth outer/inner corner turns),
 * Cat-to-Cat kick-off, and rapid Climb-Up / Top-Out physics controller.
 * Operates exclusively via {@code deltaMovement} and event-terminated {@code maxUpStep} without
 * destructively cancelling {@code LivingEntity#travel}.
 */
public final class CatAction {
	public static final int CAT_RELEASE_COOLDOWN_TICKS = 6;
	public static final int CAT_DROP_RELEASE_COOLDOWN_TICKS = 4;
	public static final int CAT_TO_CAT_COOLDOWN_TICKS = 4;
	public static final int CAT_DYNO_COOLDOWN_TICKS = 5;
	public static final int CAT_TO_CAT_SAME_WALL_IGNORE_TICKS = 8;
	public static final int CLIMB_UP_MAX_TICKS = 6;
	public static final int CLIMB_RESULT_NONE = 0;
	public static final int CLIMB_RESULT_CLIMB = 1;
	public static final int CLIMB_RESULT_DYNO = 2;
	public static final int OUTER_CORNER_TURN_TICKS = 5;
	public static final int INNER_CORNER_TURN_TICKS = 4;
	/** Dot product threshold between look direction and {@code -faceNormal} separating Climb-Up (>= 0.25) from Cat-to-Cat (< 0.25). */
	public static final double CLIMB_UP_MIN_LOOK_DOT = 0.25;
	/** Smooth, cadenced lateral shimmy speed along a grabbed ledge (2.0 b/s = 0.10 b/tick). */
	public static final float TRAVERSE_SPEED_BPS = 2.0f;
	private static final float CLIMB_FLOW_BONUS = 0.12f;
	public static final float CAT_TO_CAT_FLOW_BONUS = 0.12f;
	private static final int TRAVERSE_PERIODIC_SYNC_TICKS = 4;

	private CatAction() {
	}

	/**
	 * Converts an outward wall normal {@code (faceNormalX, faceNormalZ)} into Minecraft yaw (degrees)
	 * facing directly into the wall ({@code -faceNormal}).
	 */
	public static float computeWallFacingYaw(float faceNormalX, float faceNormalZ) {
		return (float) Math.toDegrees(Math.atan2(faceNormalX, -faceNormalZ));
	}

	/**
	 * Returns {@code true} when the player is looking within the frontal cone ({@code ~±75.5°},
	 * {@code dot(lookHoriz, -faceNormal) >= 0.25}) and pressing Space should execute Climb-Up;
	 * returns {@code false} when looking sideways/behind so Space executes Cat-to-Cat kick-off.
	 */
	public static boolean shouldClimbUp(double lookX, double lookZ, float faceNormalX, float faceNormalZ) {
		double lookLen = Math.hypot(lookX, lookZ);
		double fnLen = Math.hypot(faceNormalX, faceNormalZ);
		if (lookLen < 1.0e-5 || fnLen < 1.0e-5) {
			return true;
		}
		double lx = lookX / lookLen;
		double lz = lookZ / lookLen;
		double inwardX = -faceNormalX / fnLen;
		double inwardZ = -faceNormalZ / fnLen;
		return (lx * inwardX + lz * inwardZ) >= CLIMB_UP_MIN_LOOK_DOT;
	}

	/**
	 * Pure deterministic velocity solver for Cat-to-Cat wall kick-off, writing {@code [vx, vy, vz]} into {@code outVel}.
	 * Calibrated to cleanly clear 3.5–4.5 block gaps between walls or reach higher opposing ledges.
	 */
	public static void computeCatToCatVelocity(
		double lookX,
		double lookZ,
		float faceNormalX,
		float faceNormalZ,
		float flow,
		double[] outVel
	) {
		ParkourMath2D.normalizeOrDefault(faceNormalX, faceNormalZ, 0.0, 1.0, outVel);
		double fnX = outVel[0];
		double fnZ = outVel[1];

		ParkourMath2D.normalizeOrDefault(lookX, lookZ, fnX, fnZ, outVel);
		// Guarantee minimum separation away from origin wall along faceNormal so player never scrapes the wall
		ParkourMath2D.clampOutwardDirection(outVel[0], outVel[1], fnX, fnZ, 0.35, outVel);
		double dirX = outVel[0];
		double dirZ = outVel[1];

		float clampedFlow = Mth.clamp(flow, 0.0f, 1.0f);
		double hSpeed = 0.50 + 0.06 * clampedFlow; // ~3.7-4.4 blocks across air drag
		double vy = 0.46 + 0.04 * clampedFlow;     // 0.46..0.50 controlled athletic arc

		outVel[0] = dirX * hSpeed;
		outVel[1] = vy;
		outVel[2] = dirZ * hSpeed;
	}

	/**
	 * Attempts to engage {@link CatState#HANGING} (or high-energy Cat Leap) while airborne near a valid ledge.
	 */
	public static boolean tryEngageCat(Player player, ParkourState state, double dirX, double dirZ) {
		if (FlowMotor.isBypassed(player) || state.cat.state != CatState.NONE) {
			return false;
		}
		if (player.onGround() || state.cat.cooldownTicks > 0) {
			return false;
		}

		Vec3 vel = player.getDeltaMovement();
		LedgeProbe.Result res = state.ledgeProbeResult;
		if (!LedgeProbe.probe(
			player.level(),
			player.getX(),
			player.getY(),
			player.getZ(),
			dirX,
			dirZ,
			vel.y,
			player.onGround(),
			state.vault.airborneFromVault,
			state.vault.vaultAirTicks,
			state.cat.cooldownTicks,
			res
		)) {
			return false;
		}
		if (LedgeProbe.isOriginWallBlocked(
			state.cat.ignoreWallTicks,
			state.cat.ignoreWallNormalX,
			state.cat.ignoreWallNormalZ,
			state.cat.ignoreBlockX,
			state.cat.ignoreBlockZ,
			res.faceNormalX,
			res.faceNormalZ,
			res.anchorX,
			res.anchorZ
		)) {
			return false;
		}

		float incomingHorizBps = Math.max(state.currentHorizontalSpeed, (float) (Math.hypot(vel.x, vel.z) * 20.0));
		float impact = LedgeProbe.computeCatImpactIntensity(incomingHorizBps, vel.y, state.vault.airborneFromVault);

		resetCatTransientState(state);
		state.cat.state = CatState.HANGING;
		state.dive.clearCommitment();
		state.cat.requireSpaceRelease = true;
		state.cat.ignoreWallTicks = 0;
		state.wallKick.count = 0;
		state.wallKick.lastNormalX = 0.0f;
		state.wallKick.lastNormalZ = 0.0f;
		if (state.wallRun.active) {
			WallRunAction.stopWallRun(player, state);
		}
		state.wallRun.resetAirborneHistory();
		state.cat.ledgeAnchorX = res.anchorX;
		state.cat.ledgeAnchorY = res.anchorY;
		state.cat.ledgeAnchorZ = res.anchorZ;
		state.cat.ledgeTopY = res.ledgeTopY;
		state.cat.hangX = res.hangX;
		state.cat.hangY = res.hangY;
		state.cat.hangZ = res.hangZ;
		state.cat.wallNormalX = res.faceNormalX;
		state.cat.wallNormalZ = res.faceNormalZ;
		state.cat.impactIntensity = impact;
		state.cat.standingClearance = res.hasStandingClearance;
		state.cat.traverseDistance = 0.0f;
		state.cat.lastSoundDistance = 0.0f;

		// Elastic vertical absorption for Cat Leap (0.10..0.30 blocks damped over 2-3 ticks)
		if (impact > 0.15f) {
			state.cat.elasticDropOffset = 0.10f + 0.20f * impact;
			state.cat.elasticTicks = 3;
		}

		// Clear any active vault/airborne state and absorb fall damage legitimately
		state.vault.activeVaultType = VaultType.NONE;
		state.vault.vaultActiveTicks = 0;
		state.vault.airborneFromVault = false;
		state.vault.vaultAirTicks = 0;
		state.vault.kongPushPending = false;
		state.vault.vaultEffortEligible = false;
		state.vault.suppressJumpTicks = 2;
		state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 20);
		state.catEngageEventPending = true;
		state.syncDirty = true;

		player.setDeltaMovement(0.0, 0.0, 0.0);
		player.resetFallDistance();
		return true;
	}

	/**
	 * Pure deterministic upward velocity for a vertical Wall-Run / Dyno hop from {@link CatState#HANGING}
	 * when overhead clearance above the grabbed slab/crevice is insufficient for a {@code Climb-Up}.
	 */
	public static double computeWallDynoVy(float flow) {
		float clampedFlow = Mth.clamp(flow, 0.0f, 1.0f);
		return 0.46 + 0.04 * clampedFlow;
	}

	/**
	 * Starts a rapid Climb-Up / Top-Out when overhead clearance is sufficient ({@code >= 0.90} blocks),
	 * or falls back to a vertical Wall-Run / Dyno hop along the wall when hanging on a slab/crevice
	 * beneath an overhanging wall.
	 *
	 * @return {@link #CLIMB_RESULT_CLIMB}, {@link #CLIMB_RESULT_DYNO}, or {@link #CLIMB_RESULT_NONE}
	 */
	public static int tryClimbUpOrDyno(Player player, ParkourState state, boolean holdingForward) {
		if (state.cat.state != CatState.HANGING || FlowMotor.isBypassed(player)) {
			return CLIMB_RESULT_NONE;
		}
		if (LedgeProbe.hasClimbUpClearance(
			player.level(),
			state.ledgeProbeResult.scratchPos,
			state.cat.ledgeAnchorX,
			state.cat.ledgeTopY,
			state.cat.ledgeAnchorZ,
			state.cat.wallNormalX,
			state.cat.wallNormalZ
		)) {
			return startClimbUp(player, state, holdingForward) ? CLIMB_RESULT_CLIMB : CLIMB_RESULT_NONE;
		}
		return performWallDyno(player, state) ? CLIMB_RESULT_DYNO : CLIMB_RESULT_NONE;
	}

	/**
	 * Executes a vertical Wall-Run / Dyno hop straight up along the grabbed wall when overhead clearance
	 * prevents a Climb-Up (e.g. slab slit in a wall). Keeps horizontal push at zero so the player can either
	 * catch a higher ledge/slab or drop straight back onto the original hold without flying backward.
	 */
	public static boolean performWallDyno(Player player, ParkourState state) {
		if (state.cat.state != CatState.HANGING || FlowMotor.isBypassed(player)) {
			return false;
		}
		resetCatTransientState(state);
		state.cat.state = CatState.NONE;
		state.cat.cooldownTicks = CAT_DYNO_COOLDOWN_TICKS;
		state.cat.ignoreWallTicks = 0;
		state.wallKick.count = 0;
		state.wallKick.lastNormalX = 0.0f;
		state.wallKick.lastNormalZ = 0.0f;
		if (state.wallRun.active) {
			WallRunAction.stopWallRun(player, state);
		}
		state.wallRun.resetAirborneHistory();

		state.vault.suppressJumpTicks = 2;
		state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 16);
		state.syncDirty = true;

		player.setDeltaMovement(0.0, computeWallDynoVy(state.flow), 0.0);
		player.resetFallDistance();
		return true;
	}

	/**
	 * Starts a rapid Climb-Up / Top-Out from {@link CatState#HANGING} on a fresh Space rising edge.
	 */
	public static boolean startClimbUp(Player player, ParkourState state, boolean holdingForward) {
		if (state.cat.state != CatState.HANGING || FlowMotor.isBypassed(player)) {
			return false;
		}
		resetCatTransientState(state);
		state.cat.state = CatState.CLIMBING;
		state.cat.climbTicks = CLIMB_UP_MAX_TICKS;
		state.cat.climbForwardIntent = holdingForward;

		// Compact tuck for smooth top-out even into 1-block vents/windows
		FlowMotor.enterCompact(player, state, 4);

		// Event-terminated maxUpStep to clear the lip cleanly without halting X/Z
		state.vault.obstacleTopY = state.cat.ledgeTopY;
		state.vault.tempStepHeight = computeClimbStepHeight(player, state);
		state.vault.stepHeightTicks = 2;
		state.vault.suppressJumpTicks = 2;
		state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 16);
		state.catClimbEventPending = true;
		state.syncDirty = true;

		double inwardX = -state.cat.wallNormalX;
		double inwardZ = -state.cat.wallNormalZ;
		player.setDeltaMovement(inwardX * 0.16, 0.38, inwardZ * 0.16);
		player.resetFallDistance();
		return true;
	}

	/**
	 * Executes an athletic Cat-to-Cat wall kick-off from {@link CatState#HANGING} when the player looks
	 * sideways/behind ({@code dot(lookHoriz, -faceNormal) < 0.25}) and presses Space.
	 * Uses a short 4-tick cooldown plus origin-wall anti-regrab so holding Space immediately catches an opposing ledge.
	 */
	public static boolean performCatToCat(Player player, ParkourState state, double lookX, double lookZ) {
		if (state.cat.state != CatState.HANGING || FlowMotor.isBypassed(player)) {
			return false;
		}

		float fnX = state.cat.wallNormalX;
		float fnZ = state.cat.wallNormalZ;
		double[] vel = state.scratchVel3;
		computeCatToCatVelocity(lookX, lookZ, fnX, fnZ, state.flow, vel);

		state.cat.ignoreWallTicks = CAT_TO_CAT_SAME_WALL_IGNORE_TICKS;
		state.cat.ignoreWallNormalX = fnX;
		state.cat.ignoreWallNormalZ = fnZ;
		state.cat.ignoreBlockX = Mth.floor(state.cat.ledgeAnchorX);
		state.cat.ignoreBlockZ = Mth.floor(state.cat.ledgeAnchorZ);

		resetCatTransientState(state);
		state.cat.state = CatState.NONE;
		state.cat.cooldownTicks = CAT_TO_CAT_COOLDOWN_TICKS;
		state.wallKick.count = 0;
		state.wallKick.lastNormalX = 0.0f;
		state.wallKick.lastNormalZ = 0.0f;
		if (state.wallRun.active) {
			WallRunAction.stopWallRun(player, state);
		}
		state.wallRun.resetAirborneHistory();

		state.flow = Math.min(1.0f, state.flow + CAT_TO_CAT_FLOW_BONUS);
		state.vault.suppressJumpTicks = 2;
		state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 18);
		state.syncDirty = true;

		player.setDeltaMovement(vel[0], vel[1], vel[2]);
		player.resetFallDistance();
		return true;
	}

	/**
	 * Releases {@link CatState#HANGING} or aborts {@link CatState#CLIMBING} cleanly with anti-regrab cooldown.
	 */
	public static void releaseCat(Player player, ParkourState state, boolean pushAwayFromWall) {
		if (state.cat.state == CatState.NONE) {
			return;
		}
		resetCatTransientState(state);
		state.cat.state = CatState.NONE;
		state.cat.cooldownTicks = pushAwayFromWall ? CAT_RELEASE_COOLDOWN_TICKS : CAT_DROP_RELEASE_COOLDOWN_TICKS;
		state.syncDirty = true;

		if (pushAwayFromWall) {
			player.setDeltaMovement(state.cat.wallNormalX * 0.10, -0.04, state.cat.wallNormalZ * 0.10);
		} else {
			// Vertical drop tight against the wall so catching a lower slab/ledge is effortless
			player.setDeltaMovement(0.0, -0.06, 0.0);
		}
	}

	/**
	 * Called from {@link FlowMotor#beforeTravelInAir} to hold Cat Hang position or drive Climb-Up ascent.
	 */
	public static void beforeTravelInAir(Player player, ParkourState state) {
		if (state.cat.state == CatState.NONE) {
			return;
		}

		// Safety break: water/lava/flying/mount, strong knockback, or broken ledge block (skip mid-corner arc)
		if (FlowMotor.isBypassed(player)
			|| (player.hurtTime > 0 && player.getDeltaMovement().lengthSqr() > 0.09)
			|| (!state.cat.corner.turning && !LedgeProbe.isLedgeStillSolid(
				player.level(), state.ledgeProbeResult.scratchPos, state.cat.ledgeAnchorX, state.cat.ledgeAnchorY, state.cat.ledgeAnchorZ
			))) {
			releaseCat(player, state, false);
			return;
		}

		state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 8);
		player.resetFallDistance();

		if (state.cat.state == CatState.HANGING) {
			if (state.cat.elasticTicks > 0) {
				state.cat.elasticTicks--;
				state.cat.elasticDropOffset *= 0.48f;
				if (state.cat.elasticTicks == 0) {
					state.cat.elasticDropOffset = 0.0f;
				}
			}
			stepTraverse(player, state);
			double targetX = state.cat.hangX;
			double targetY = state.cat.hangY - state.cat.elasticDropOffset;
			double targetZ = state.cat.hangZ;
			player.setDeltaMovement(
				(targetX - player.getX()) * 0.60,
				(targetY - player.getY()) * 0.60,
				(targetZ - player.getZ()) * 0.60
			);
		} else if (state.cat.state == CatState.CLIMBING) {
			double inwardX = -state.cat.wallNormalX;
			double inwardZ = -state.cat.wallNormalZ;
			Vec3 vel = player.getDeltaMovement();
			if (player.getY() < state.cat.ledgeTopY - 0.08) {
				// Refresh 1-tick step height while rising toward the lip (still shut off on arrival)
				state.vault.tempStepHeight = computeClimbStepHeight(player, state);
				state.vault.stepHeightTicks = Math.max(state.vault.stepHeightTicks, 1);
				player.setDeltaMovement(inwardX * 0.20, Math.max(vel.y, 0.30), inwardZ * 0.20);
			} else {
				player.setDeltaMovement(inwardX * 0.26, Math.min(vel.y, 0.02), inwardZ * 0.26);
			}
		}
	}

	/**
	 * Updates desired signed lateral traverse input ({@code -1..+1} along {@code wallRight}) while in {@link CatState#HANGING}.
	 */
	public static void setTraverseInput(ParkourState state, float traverseInput) {
		if (state.cat.state != CatState.HANGING || !Float.isFinite(traverseInput)) {
			state.cat.traverseInput = 0.0f;
			return;
		}
		state.cat.traverseInput = Math.max(-1.0f, Math.min(1.0f, traverseInput));
	}

	private static void stepTraverse(Player player, ParkourState state) {
		// Active outer/inner corner arc interpolation (4-5 ticks, zero teleport, smooth normal rotation)
		if (state.cat.corner.turning) {
			stepCornerTurn(!player.level().isClientSide(), state);
			return;
		}

		float input = state.cat.traverseInput;
		if (Math.abs(input) <= 0.05f) {
			stopTraverse(player, state);
			return;
		}

		double stepDist = input * (TRAVERSE_SPEED_BPS / 20.0);
		double nextTopY = LedgeTraverseProbe.probeTraverseStep(
			player.level(),
			state.ledgeProbeResult,
			state.cat.ledgeAnchorX,
			state.cat.ledgeTopY,
			state.cat.ledgeAnchorZ,
			state.cat.hangX,
			state.cat.hangZ,
			state.cat.wallNormalX,
			state.cat.wallNormalZ,
			stepDist
		);
		if (Double.isNaN(nextTopY)) {
			// Check for valid inner or outer 90° corner turn before stopping
			double dirSign = stepDist > 0.0 ? 1.0 : -1.0;
			LedgeTraverseProbe.CornerResult corner = state.ledgeProbeResult.cornerResult;
			if (LedgeTraverseProbe.probeCornerTurn(
				player.level(),
				state.ledgeProbeResult,
				state.cat.ledgeAnchorX,
				state.cat.ledgeTopY,
				state.cat.ledgeAnchorZ,
				state.cat.hangX,
				state.cat.hangY,
				state.cat.hangZ,
				state.cat.wallNormalX,
				state.cat.wallNormalZ,
				dirSign,
				corner
			)) {
				beginCornerTurn(state, corner, (float) dirSign);
				stepCornerTurn(!player.level().isClientSide(), state);
				return;
			}

			// Reached dead end of ledge or blocked side wall: stop cleanly without dropping
			stopTraverse(player, state);
			return;
		}

		if (!ParkourMath2D.wallRight(state.cat.wallNormalX, state.cat.wallNormalZ, state.scratchVel3)) {
			state.cat.traverseSpeed = 0.0f;
			return;
		}
		double wallRightX = state.scratchVel3[0];
		double wallRightZ = state.scratchVel3[1];

		state.cat.ledgeAnchorX += wallRightX * stepDist;
		state.cat.ledgeAnchorZ += wallRightZ * stepDist;
		state.cat.ledgeTopY = nextTopY;
		state.cat.ledgeAnchorY = nextTopY;
		state.cat.hangX += wallRightX * stepDist;
		state.cat.hangY = nextTopY - LedgeProbe.HANG_FEET_BELOW_LEDGE;
		state.cat.hangZ += wallRightZ * stepDist;

		state.cat.traverseSpeed = (float) (stepDist * 20.0);
		state.cat.traverseDistance += (float) Math.abs(stepDist);

		if (!player.level().isClientSide()) {
			state.cat.traverseSyncTicks++;
			if (Math.abs(state.cat.traverseSpeed - state.cat.lastSyncedTraverseSpeed) > 0.25f
				|| state.cat.traverseSyncTicks >= TRAVERSE_PERIODIC_SYNC_TICKS) {
				state.syncDirty = true;
				state.cat.traverseSyncTicks = 0;
			}
		}
	}

	/**
	 * Initializes a smooth 4–5 tick corner-wrap arc around an outer or inner 90° corner.
	 */
	public static void beginCornerTurn(ParkourState state, LedgeTraverseProbe.CornerResult corner, float dirSign) {
		int totalTicks = corner.cornerType == LedgeTraverseProbe.CORNER_OUTER ? OUTER_CORNER_TURN_TICKS : INNER_CORNER_TURN_TICKS;
		state.cat.corner.turning = true;
		state.cat.corner.totalTicks = totalTicks;
		state.cat.corner.ticks = totalTicks;
		state.cat.corner.dirSign = dirSign >= 0.0f ? 1.0f : -1.0f;

		state.cat.corner.startHangX = state.cat.hangX;
		state.cat.corner.startHangY = state.cat.hangY;
		state.cat.corner.startHangZ = state.cat.hangZ;
		state.cat.corner.midHangX = corner.midHangX;
		state.cat.corner.midHangY = corner.midHangY;
		state.cat.corner.midHangZ = corner.midHangZ;
		state.cat.corner.endHangX = corner.newHangX;
		state.cat.corner.endHangY = corner.newHangY;
		state.cat.corner.endHangZ = corner.newHangZ;

		state.cat.corner.startAnchorX = state.cat.ledgeAnchorX;
		state.cat.corner.startAnchorY = state.cat.ledgeAnchorY;
		state.cat.corner.startAnchorZ = state.cat.ledgeAnchorZ;
		state.cat.corner.endAnchorX = corner.newAnchorX;
		state.cat.corner.endAnchorY = corner.newAnchorY;
		state.cat.corner.endAnchorZ = corner.newAnchorZ;

		state.cat.corner.startNormalX = state.cat.wallNormalX;
		state.cat.corner.startNormalZ = state.cat.wallNormalZ;
		state.cat.corner.endNormalX = corner.newFaceNormalX;
		state.cat.corner.endNormalZ = corner.newFaceNormalZ;

		state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 14);
		state.syncDirty = true;
	}

	/**
	 * Advances an active corner turn by 1 tick along the quadratic Bezier arc and normal rotation.
	 */
	public static void stepCornerTurn(boolean isServer, ParkourState state) {
		if (!state.cat.corner.turning) {
			return;
		}
		state.cat.corner.ticks = Math.max(0, state.cat.corner.ticks - 1);
		double total = Math.max(1, state.cat.corner.totalTicks);
		double t = 1.0 - (state.cat.corner.ticks / total);
		double s = t * t * (3.0 - 2.0 * t); // smoothstep C^1 arc progression
		double invS = 1.0 - s;

		// Quadratic Bezier hang position around the corner vertex (zero clipping, zero teleport)
		double prevX = state.cat.hangX;
		double prevZ = state.cat.hangZ;
		state.cat.hangX = invS * invS * state.cat.corner.startHangX
			+ 2.0 * invS * s * state.cat.corner.midHangX
			+ s * s * state.cat.corner.endHangX;
		state.cat.hangY = invS * invS * state.cat.corner.startHangY
			+ 2.0 * invS * s * state.cat.corner.midHangY
			+ s * s * state.cat.corner.endHangY;
		state.cat.hangZ = invS * invS * state.cat.corner.startHangZ
			+ 2.0 * invS * s * state.cat.corner.midHangZ
			+ s * s * state.cat.corner.endHangZ;

		state.cat.ledgeAnchorX = Mth.lerp(s, state.cat.corner.startAnchorX, state.cat.corner.endAnchorX);
		state.cat.ledgeAnchorY = Mth.lerp(s, state.cat.corner.startAnchorY, state.cat.corner.endAnchorY);
		state.cat.ledgeAnchorZ = Mth.lerp(s, state.cat.corner.startAnchorZ, state.cat.corner.endAnchorZ);
		state.cat.ledgeTopY = state.cat.ledgeAnchorY;

		// Smoothly rotate faceNormal toward the new perpendicular face
		float nx = (float) Mth.lerp(s, state.cat.corner.startNormalX, state.cat.corner.endNormalX);
		float nz = (float) Mth.lerp(s, state.cat.corner.startNormalZ, state.cat.corner.endNormalZ);
		float nLen = Mth.sqrt(nx * nx + nz * nz);
		if (nLen > 1.0e-4f) {
			state.cat.wallNormalX = nx / nLen;
			state.cat.wallNormalZ = nz / nLen;
		} else {
			state.cat.wallNormalX = state.cat.corner.endNormalX;
			state.cat.wallNormalZ = state.cat.corner.endNormalZ;
		}

		double stepDist = Math.hypot(state.cat.hangX - prevX, state.cat.hangZ - prevZ);
		state.cat.traverseSpeed = state.cat.corner.dirSign * TRAVERSE_SPEED_BPS * 0.9f;
		state.cat.traverseDistance += (float) stepDist;
		state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 14);

		if (state.cat.corner.ticks <= 0) {
			state.cat.corner.turning = false;
			state.cat.wallNormalX = state.cat.corner.endNormalX;
			state.cat.wallNormalZ = state.cat.corner.endNormalZ;
			state.cat.hangX = state.cat.corner.endHangX;
			state.cat.hangY = state.cat.corner.endHangY;
			state.cat.hangZ = state.cat.corner.endHangZ;
			state.cat.ledgeAnchorX = state.cat.corner.endAnchorX;
			state.cat.ledgeAnchorY = state.cat.corner.endAnchorY;
			state.cat.ledgeAnchorZ = state.cat.corner.endAnchorZ;
			state.cat.ledgeTopY = state.cat.corner.endAnchorY;
			state.syncDirty = true;
		} else if (isServer) {
			// Sync midpoint so tracking clients see smooth corner rotation
			state.syncDirty = true;
		}
	}

	/**
	 * Called from {@link FlowMotor#afterTravelInAir} to neutralize post-move gravity in Cat Hang
	 * and complete Climb-Up seamlessly into running flow upon reaching {@code ledgeTopY}.
	 */
	public static void afterTravelInAir(Player player, ParkourState state) {
		if (state.cat.state == CatState.HANGING) {
			// Cancel gravity applied at the end of LivingEntity#travelInAir without cancelling travel()
			player.setDeltaMovement(0.0, 0.0, 0.0);
			player.resetFallDistance();
			return;
		}

		if (state.cat.state == CatState.CLIMBING) {
			state.cat.climbTicks--;
			double deltaY = player.getY() - state.preMoveY;
			boolean reachedTop = player.getY() >= state.cat.ledgeTopY - 0.08;

			if (reachedTop) {
				// Immediate shutdown of elevated maxUpStep
				state.vault.stepHeightTicks = 0;
				state.vault.tempStepHeight = 0.0f;
				state.cat.state = CatState.NONE;
				state.cat.climbTicks = 0;
				state.cat.cooldownTicks = CAT_RELEASE_COOLDOWN_TICKS;
				state.flow = Math.min(1.0f, state.flow + CLIMB_FLOW_BONUS);

				if (deltaY >= 0.25) {
					state.lastStepUpDeltaY = (float) deltaY;
					state.stepUpEventPending = true;
				}

				double inwardX = -state.cat.wallNormalX;
				double inwardZ = -state.cat.wallNormalZ;
				if (state.cat.climbForwardIntent) {
					FlowMotor.preserveSprint(player);
					player.setDeltaMovement(inwardX * 0.29, 0.0, inwardZ * 0.29);
					state.preLandingHorizSpeed = 0.29;
				} else {
					Vec3 vel = player.getDeltaMovement();
					double toAnchorN = (state.cat.ledgeAnchorX - player.getX()) * inwardX
						+ (state.cat.ledgeAnchorZ - player.getZ()) * inwardZ;
					double nVel = Mth.clamp(toAnchorN * 0.42, -0.16, 0.16);
					double tanX = -inwardZ;
					double tanZ = inwardX;
					double tVel = (vel.x * tanX + vel.z * tanZ) * 0.35;
					player.setDeltaMovement(
						inwardX * nVel + tanX * tVel,
						Math.min(vel.y, 0.0),
						inwardZ * nVel + tanZ * tVel
					);
				}

				player.resetFallDistance();
				state.syncDirty = true;
			} else if (state.cat.climbTicks <= 0) {
				releaseCat(player, state, false);
			}
		}
	}

	private static void resetCatTransientState(ParkourState state) {
		state.cat.climbTicks = 0;
		state.cat.corner.turning = false;
		state.cat.corner.ticks = 0;
		state.cat.elasticDropOffset = 0.0f;
		state.cat.elasticTicks = 0;
		state.cat.requireSpaceRelease = false;
		state.cat.requireBackwardRelease = false;
		state.cat.sneakDropArmedTicks = 0;
		state.cat.sneakDropWindowTicks = 0;
		state.cat.traverseInput = 0.0f;
		state.cat.traverseSpeed = 0.0f;
		state.cat.lastSentTraverseInput = 0.0f;
		state.cat.traverseSyncTicks = 0;
		state.vault.stepHeightTicks = 0;
		state.vault.tempStepHeight = 0.0f;
	}

	private static void stopTraverse(Player player, ParkourState state) {
		state.cat.traverseSpeed = 0.0f;
		state.cat.traverseSyncTicks = 0;
		if (!player.level().isClientSide() && Math.abs(state.cat.lastSyncedTraverseSpeed) > 0.05f) {
			state.syncDirty = true;
		}
	}

	private static float computeClimbStepHeight(Player player, ParkourState state) {
		return (float) Math.max(0.65, state.cat.ledgeTopY - player.getY() + 0.14);
	}
}
