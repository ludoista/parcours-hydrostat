package dev.ludoista.parcours.physics;

import dev.ludoista.parcours.state.CatState;
import dev.ludoista.parcours.state.ParkourState;
import dev.ludoista.parcours.state.Posture;
import dev.ludoista.parcours.state.VaultType;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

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
		if (FlowMotor.isBypassed(player) || state.catState != CatState.NONE) {
			return false;
		}
		if (player.onGround() || state.catCooldownTicks > 0) {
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
			state.airborneFromVault,
			state.vaultAirTicks,
			state.catCooldownTicks,
			res
		)) {
			return false;
		}
		if (LedgeProbe.isOriginWallBlocked(
			state.catIgnoreWallTicks,
			state.catIgnoreWallNormalX,
			state.catIgnoreWallNormalZ,
			state.catIgnoreBlockX,
			state.catIgnoreBlockZ,
			res.faceNormalX,
			res.faceNormalZ,
			res.anchorX,
			res.anchorZ
		)) {
			return false;
		}

		float incomingHorizBps = Math.max(state.currentHorizontalSpeed, (float) (Math.hypot(vel.x, vel.z) * 20.0));
		float impact = LedgeProbe.computeCatImpactIntensity(incomingHorizBps, vel.y, state.airborneFromVault);

		resetCatTransientState(state);
		state.catState = CatState.HANGING;
		state.dive.clearCommitment();
		state.catRequireSpaceRelease = true;
		state.catIgnoreWallTicks = 0;
		state.wallKickCount = 0;
		state.lastWallKickNormalX = 0.0f;
		state.lastWallKickNormalZ = 0.0f;
		if (state.wallRun.active) {
			WallRunAction.stopWallRun(player, state);
		}
		state.wallRun.resetAirborneHistory();
		state.ledgeAnchorX = res.anchorX;
		state.ledgeAnchorY = res.anchorY;
		state.ledgeAnchorZ = res.anchorZ;
		state.ledgeTopY = res.ledgeTopY;
		state.catHangX = res.hangX;
		state.catHangY = res.hangY;
		state.catHangZ = res.hangZ;
		state.catWallNormalX = res.faceNormalX;
		state.catWallNormalZ = res.faceNormalZ;
		state.catImpactIntensity = impact;
		state.catStandingClearance = res.hasStandingClearance;
		state.catTraverseDistance = 0.0f;
		state.catLastSoundDistance = 0.0f;

		// Elastic vertical absorption for Cat Leap (0.10..0.30 blocks damped over 2-3 ticks)
		if (impact > 0.15f) {
			state.catElasticDropOffset = 0.10f + 0.20f * impact;
			state.catElasticTicks = 3;
		}

		// Clear any active vault/airborne state and absorb fall damage legitimately
		state.activeVaultType = VaultType.NONE;
		state.vaultActiveTicks = 0;
		state.airborneFromVault = false;
		state.vaultAirTicks = 0;
		state.kongPushPending = false;
		state.vaultEffortEligible = false;
		state.suppressJumpTicks = 2;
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
		if (state.catState != CatState.HANGING || FlowMotor.isBypassed(player)) {
			return CLIMB_RESULT_NONE;
		}
		if (LedgeProbe.hasClimbUpClearance(
			player.level(),
			state.ledgeProbeResult.scratchPos,
			state.ledgeAnchorX,
			state.ledgeTopY,
			state.ledgeAnchorZ,
			state.catWallNormalX,
			state.catWallNormalZ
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
		if (state.catState != CatState.HANGING || FlowMotor.isBypassed(player)) {
			return false;
		}
		resetCatTransientState(state);
		state.catState = CatState.NONE;
		state.catCooldownTicks = CAT_DYNO_COOLDOWN_TICKS;
		state.catIgnoreWallTicks = 0;
		state.wallKickCount = 0;
		state.lastWallKickNormalX = 0.0f;
		state.lastWallKickNormalZ = 0.0f;
		if (state.wallRun.active) {
			WallRunAction.stopWallRun(player, state);
		}
		state.wallRun.resetAirborneHistory();

		state.suppressJumpTicks = 2;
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
		if (state.catState != CatState.HANGING || FlowMotor.isBypassed(player)) {
			return false;
		}
		resetCatTransientState(state);
		state.catState = CatState.CLIMBING;
		state.catClimbTicks = CLIMB_UP_MAX_TICKS;
		state.catClimbForwardIntent = holdingForward;

		// Compact tuck for smooth top-out even into 1-block vents/windows
		FlowMotor.enterCompact(player, state, 4);

		// Event-terminated maxUpStep to clear the lip cleanly without halting X/Z
		state.obstacleTopY = state.ledgeTopY;
		state.tempStepHeight = computeClimbStepHeight(player, state);
		state.stepHeightTicks = 2;
		state.suppressJumpTicks = 2;
		state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 16);
		state.catClimbEventPending = true;
		state.syncDirty = true;

		double inwardX = -state.catWallNormalX;
		double inwardZ = -state.catWallNormalZ;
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
		if (state.catState != CatState.HANGING || FlowMotor.isBypassed(player)) {
			return false;
		}

		float fnX = state.catWallNormalX;
		float fnZ = state.catWallNormalZ;
		double[] vel = state.scratchVel3;
		computeCatToCatVelocity(lookX, lookZ, fnX, fnZ, state.flow, vel);

		state.catIgnoreWallTicks = CAT_TO_CAT_SAME_WALL_IGNORE_TICKS;
		state.catIgnoreWallNormalX = fnX;
		state.catIgnoreWallNormalZ = fnZ;
		state.catIgnoreBlockX = Mth.floor(state.ledgeAnchorX);
		state.catIgnoreBlockZ = Mth.floor(state.ledgeAnchorZ);

		resetCatTransientState(state);
		state.catState = CatState.NONE;
		state.catCooldownTicks = CAT_TO_CAT_COOLDOWN_TICKS;
		state.wallKickCount = 0;
		state.lastWallKickNormalX = 0.0f;
		state.lastWallKickNormalZ = 0.0f;
		if (state.wallRun.active) {
			WallRunAction.stopWallRun(player, state);
		}
		state.wallRun.resetAirborneHistory();

		state.flow = Math.min(1.0f, state.flow + CAT_TO_CAT_FLOW_BONUS);
		state.suppressJumpTicks = 2;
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
		if (state.catState == CatState.NONE) {
			return;
		}
		resetCatTransientState(state);
		state.catState = CatState.NONE;
		state.catCooldownTicks = pushAwayFromWall ? CAT_RELEASE_COOLDOWN_TICKS : CAT_DROP_RELEASE_COOLDOWN_TICKS;
		state.syncDirty = true;

		if (pushAwayFromWall) {
			player.setDeltaMovement(state.catWallNormalX * 0.10, -0.04, state.catWallNormalZ * 0.10);
		} else {
			// Vertical drop tight against the wall so catching a lower slab/ledge is effortless
			player.setDeltaMovement(0.0, -0.06, 0.0);
		}
	}

	/**
	 * Called from {@link FlowMotor#beforeTravelInAir} to hold Cat Hang position or drive Climb-Up ascent.
	 */
	public static void beforeTravelInAir(Player player, ParkourState state) {
		if (state.catState == CatState.NONE) {
			return;
		}

		// Safety break: water/lava/flying/mount, strong knockback, or broken ledge block (skip mid-corner arc)
		if (FlowMotor.isBypassed(player)
			|| (player.hurtTime > 0 && player.getDeltaMovement().lengthSqr() > 0.09)
			|| (!state.catCornerTurning && !LedgeProbe.isLedgeStillSolid(
				player.level(), state.ledgeProbeResult.scratchPos, state.ledgeAnchorX, state.ledgeAnchorY, state.ledgeAnchorZ
			))) {
			releaseCat(player, state, false);
			return;
		}

		state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 8);
		player.resetFallDistance();

		if (state.catState == CatState.HANGING) {
			if (state.catElasticTicks > 0) {
				state.catElasticTicks--;
				state.catElasticDropOffset *= 0.48f;
				if (state.catElasticTicks == 0) {
					state.catElasticDropOffset = 0.0f;
				}
			}
			stepTraverse(player, state);
			double targetX = state.catHangX;
			double targetY = state.catHangY - state.catElasticDropOffset;
			double targetZ = state.catHangZ;
			player.setDeltaMovement(
				(targetX - player.getX()) * 0.60,
				(targetY - player.getY()) * 0.60,
				(targetZ - player.getZ()) * 0.60
			);
		} else if (state.catState == CatState.CLIMBING) {
			double inwardX = -state.catWallNormalX;
			double inwardZ = -state.catWallNormalZ;
			Vec3 vel = player.getDeltaMovement();
			if (player.getY() < state.ledgeTopY - 0.08) {
				// Refresh 1-tick step height while rising toward the lip (still shut off on arrival)
				state.tempStepHeight = computeClimbStepHeight(player, state);
				state.stepHeightTicks = Math.max(state.stepHeightTicks, 1);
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
		if (state.catState != CatState.HANGING || !Float.isFinite(traverseInput)) {
			state.catTraverseInput = 0.0f;
			return;
		}
		state.catTraverseInput = Math.max(-1.0f, Math.min(1.0f, traverseInput));
	}

	private static void stepTraverse(Player player, ParkourState state) {
		// Active outer/inner corner arc interpolation (4-5 ticks, zero teleport, smooth normal rotation)
		if (state.catCornerTurning) {
			stepCornerTurn(!player.level().isClientSide(), state);
			return;
		}

		float input = state.catTraverseInput;
		if (Math.abs(input) <= 0.05f) {
			stopTraverse(player, state);
			return;
		}

		double stepDist = input * (TRAVERSE_SPEED_BPS / 20.0);
		double nextTopY = LedgeProbe.probeTraverseStep(
			player.level(),
			state.ledgeProbeResult,
			state.ledgeAnchorX,
			state.ledgeTopY,
			state.ledgeAnchorZ,
			state.catHangX,
			state.catHangZ,
			state.catWallNormalX,
			state.catWallNormalZ,
			stepDist
		);
		if (Double.isNaN(nextTopY)) {
			// Check for valid inner or outer 90° corner turn before stopping
			double dirSign = stepDist > 0.0 ? 1.0 : -1.0;
			LedgeProbe.CornerResult corner = state.ledgeProbeResult.cornerResult;
			if (LedgeProbe.probeCornerTurn(
				player.level(),
				state.ledgeProbeResult,
				state.ledgeAnchorX,
				state.ledgeTopY,
				state.ledgeAnchorZ,
				state.catHangX,
				state.catHangY,
				state.catHangZ,
				state.catWallNormalX,
				state.catWallNormalZ,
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

		if (!ParkourMath2D.wallRight(state.catWallNormalX, state.catWallNormalZ, state.scratchVel3)) {
			state.catTraverseSpeed = 0.0f;
			return;
		}
		double wallRightX = state.scratchVel3[0];
		double wallRightZ = state.scratchVel3[1];

		state.ledgeAnchorX += wallRightX * stepDist;
		state.ledgeAnchorZ += wallRightZ * stepDist;
		state.ledgeTopY = nextTopY;
		state.ledgeAnchorY = nextTopY;
		state.catHangX += wallRightX * stepDist;
		state.catHangY = nextTopY - LedgeProbe.HANG_FEET_BELOW_LEDGE;
		state.catHangZ += wallRightZ * stepDist;

		state.catTraverseSpeed = (float) (stepDist * 20.0);
		state.catTraverseDistance += (float) Math.abs(stepDist);

		if (!player.level().isClientSide()) {
			state.catTraverseSyncTicks++;
			if (Math.abs(state.catTraverseSpeed - state.lastSyncedTraverseSpeed) > 0.25f
				|| state.catTraverseSyncTicks >= TRAVERSE_PERIODIC_SYNC_TICKS) {
				state.syncDirty = true;
				state.catTraverseSyncTicks = 0;
			}
		}
	}

	/**
	 * Initializes a smooth 4–5 tick corner-wrap arc around an outer or inner 90° corner.
	 */
	public static void beginCornerTurn(ParkourState state, LedgeProbe.CornerResult corner, float dirSign) {
		int totalTicks = corner.cornerType == LedgeProbe.CORNER_OUTER ? OUTER_CORNER_TURN_TICKS : INNER_CORNER_TURN_TICKS;
		state.catCornerTurning = true;
		state.catCornerTotalTicks = totalTicks;
		state.catCornerTicks = totalTicks;
		state.catCornerDirSign = dirSign >= 0.0f ? 1.0f : -1.0f;

		state.catCornerStartHangX = state.catHangX;
		state.catCornerStartHangY = state.catHangY;
		state.catCornerStartHangZ = state.catHangZ;
		state.catCornerMidHangX = corner.midHangX;
		state.catCornerMidHangY = corner.midHangY;
		state.catCornerMidHangZ = corner.midHangZ;
		state.catCornerEndHangX = corner.newHangX;
		state.catCornerEndHangY = corner.newHangY;
		state.catCornerEndHangZ = corner.newHangZ;

		state.catCornerStartAnchorX = state.ledgeAnchorX;
		state.catCornerStartAnchorY = state.ledgeAnchorY;
		state.catCornerStartAnchorZ = state.ledgeAnchorZ;
		state.catCornerEndAnchorX = corner.newAnchorX;
		state.catCornerEndAnchorY = corner.newAnchorY;
		state.catCornerEndAnchorZ = corner.newAnchorZ;

		state.catCornerStartNormalX = state.catWallNormalX;
		state.catCornerStartNormalZ = state.catWallNormalZ;
		state.catCornerEndNormalX = corner.newFaceNormalX;
		state.catCornerEndNormalZ = corner.newFaceNormalZ;

		state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 14);
		state.syncDirty = true;
	}

	/**
	 * Advances an active corner turn by 1 tick along the quadratic Bezier arc and normal rotation.
	 */
	public static void stepCornerTurn(boolean isServer, ParkourState state) {
		if (!state.catCornerTurning) {
			return;
		}
		state.catCornerTicks = Math.max(0, state.catCornerTicks - 1);
		double total = Math.max(1, state.catCornerTotalTicks);
		double t = 1.0 - (state.catCornerTicks / total);
		double s = t * t * (3.0 - 2.0 * t); // smoothstep C^1 arc progression
		double invS = 1.0 - s;

		// Quadratic Bezier hang position around the corner vertex (zero clipping, zero teleport)
		double prevX = state.catHangX;
		double prevZ = state.catHangZ;
		state.catHangX = invS * invS * state.catCornerStartHangX
			+ 2.0 * invS * s * state.catCornerMidHangX
			+ s * s * state.catCornerEndHangX;
		state.catHangY = invS * invS * state.catCornerStartHangY
			+ 2.0 * invS * s * state.catCornerMidHangY
			+ s * s * state.catCornerEndHangY;
		state.catHangZ = invS * invS * state.catCornerStartHangZ
			+ 2.0 * invS * s * state.catCornerMidHangZ
			+ s * s * state.catCornerEndHangZ;

		state.ledgeAnchorX = Mth.lerp(s, state.catCornerStartAnchorX, state.catCornerEndAnchorX);
		state.ledgeAnchorY = Mth.lerp(s, state.catCornerStartAnchorY, state.catCornerEndAnchorY);
		state.ledgeAnchorZ = Mth.lerp(s, state.catCornerStartAnchorZ, state.catCornerEndAnchorZ);
		state.ledgeTopY = state.ledgeAnchorY;

		// Smoothly rotate faceNormal toward the new perpendicular face
		float nx = (float) Mth.lerp(s, state.catCornerStartNormalX, state.catCornerEndNormalX);
		float nz = (float) Mth.lerp(s, state.catCornerStartNormalZ, state.catCornerEndNormalZ);
		float nLen = Mth.sqrt(nx * nx + nz * nz);
		if (nLen > 1.0e-4f) {
			state.catWallNormalX = nx / nLen;
			state.catWallNormalZ = nz / nLen;
		} else {
			state.catWallNormalX = state.catCornerEndNormalX;
			state.catWallNormalZ = state.catCornerEndNormalZ;
		}

		double stepDist = Math.hypot(state.catHangX - prevX, state.catHangZ - prevZ);
		state.catTraverseSpeed = state.catCornerDirSign * TRAVERSE_SPEED_BPS * 0.9f;
		state.catTraverseDistance += (float) stepDist;
		state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 14);

		if (state.catCornerTicks <= 0) {
			state.catCornerTurning = false;
			state.catWallNormalX = state.catCornerEndNormalX;
			state.catWallNormalZ = state.catCornerEndNormalZ;
			state.catHangX = state.catCornerEndHangX;
			state.catHangY = state.catCornerEndHangY;
			state.catHangZ = state.catCornerEndHangZ;
			state.ledgeAnchorX = state.catCornerEndAnchorX;
			state.ledgeAnchorY = state.catCornerEndAnchorY;
			state.ledgeAnchorZ = state.catCornerEndAnchorZ;
			state.ledgeTopY = state.catCornerEndAnchorY;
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
		if (state.catState == CatState.HANGING) {
			// Cancel gravity applied at the end of LivingEntity#travelInAir without cancelling travel()
			player.setDeltaMovement(0.0, 0.0, 0.0);
			player.resetFallDistance();
			return;
		}

		if (state.catState == CatState.CLIMBING) {
			state.catClimbTicks--;
			double deltaY = player.getY() - state.preMoveY;
			boolean reachedTop = player.getY() >= state.ledgeTopY - 0.08;

			if (reachedTop) {
				// Immediate shutdown of elevated maxUpStep
				state.stepHeightTicks = 0;
				state.tempStepHeight = 0.0f;
				state.catState = CatState.NONE;
				state.catClimbTicks = 0;
				state.catCooldownTicks = CAT_RELEASE_COOLDOWN_TICKS;
				state.flow = Math.min(1.0f, state.flow + CLIMB_FLOW_BONUS);

				if (deltaY >= 0.25) {
					state.lastStepUpDeltaY = (float) deltaY;
					state.stepUpEventPending = true;
				}

				double inwardX = -state.catWallNormalX;
				double inwardZ = -state.catWallNormalZ;
				if (state.catClimbForwardIntent) {
					FlowMotor.preserveSprint(player);
					player.setDeltaMovement(inwardX * 0.29, 0.0, inwardZ * 0.29);
					state.preLandingHorizSpeed = 0.29;
				} else {
					Vec3 vel = player.getDeltaMovement();
					double toAnchorN = (state.ledgeAnchorX - player.getX()) * inwardX
						+ (state.ledgeAnchorZ - player.getZ()) * inwardZ;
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
			} else if (state.catClimbTicks <= 0) {
				releaseCat(player, state, false);
			}
		}
	}

	private static void resetCatTransientState(ParkourState state) {
		state.catClimbTicks = 0;
		state.catCornerTurning = false;
		state.catCornerTicks = 0;
		state.catElasticDropOffset = 0.0f;
		state.catElasticTicks = 0;
		state.catRequireSpaceRelease = false;
		state.catRequireBackwardRelease = false;
		state.sneakDropArmedTicks = 0;
		state.sneakDropWindowTicks = 0;
		state.catTraverseInput = 0.0f;
		state.catTraverseSpeed = 0.0f;
		state.lastSentTraverseInput = 0.0f;
		state.catTraverseSyncTicks = 0;
		state.stepHeightTicks = 0;
		state.tempStepHeight = 0.0f;
	}

	private static void stopTraverse(Player player, ParkourState state) {
		state.catTraverseSpeed = 0.0f;
		state.catTraverseSyncTicks = 0;
		if (!player.level().isClientSide() && Math.abs(state.lastSyncedTraverseSpeed) > 0.05f) {
			state.syncDirty = true;
		}
	}

	private static float computeClimbStepHeight(Player player, ParkourState state) {
		return (float) Math.max(0.65, state.ledgeTopY - player.getY() + 0.14);
	}
}
