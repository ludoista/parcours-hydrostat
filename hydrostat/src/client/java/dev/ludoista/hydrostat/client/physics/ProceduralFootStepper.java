package dev.ludoista.hydrostat.client.physics;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ScaffoldingBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Clean, deterministic world-space bipedal foot-locking stepper.
 * <ul>
 *   <li>Once a swing starts, it ALWAYS completes cleanly from {@code 0.0 -> 1.0} (zero mid-swing
 *       resets, zero stuttering, zero freezing).</li>
 *   <li>Phase-locks swing duration to {@code (2 * strideAhead) / speed} with immediate opposite-leg
 *       release on touchdown while moving.</li>
 *   <li>Keeps stride reach calibrated to a 12 px single-segment leg and hooks feet onto block lips
 *       while sneaking on edges.</li>
 * </ul>
 */
public final class ProceduralFootStepper {
	private static final float STANCE_HALF_WIDTH = 0.155f;
	private static final float CROUCH_STANCE_HALF_WIDTH = 0.23f;
	private static final float CROUCH_FOOT_FWD_OFFSET = 0.12f;
	private static final float STRAFE_LANE_HALF_FWD = 0.105f;
	private static final float WALK_STEP_HALF_WIDTH = 0.095f;
	private static final float SPRINT_STEP_HALF_WIDTH = 0.075f;
	private static final float MIN_FOOT_SEPARATION_HALF = 0.065f;
	private static final float IDLE_STAGGER_FWD = 0.045f;
	private static final double MAX_STEP_UP = 0.60;
	private static final double MAX_STEP_DOWN = 0.85;
	private static final float MAX_WALK_TETHER_DIST = 0.88f;
	private static final float MAX_SPRINT_TETHER_DIST = 1.08f;
	private static final float MAX_LATERAL_TETHER_DIST = 0.68f;
	private static final float MAX_STRAFE_LATERAL_TETHER_DIST = 0.62f;

	private final FootGroundProbe groundProbe;
	private final BlockPos.MutableBlockPos edgePos = new BlockPos.MutableBlockPos();
	private final HorizontalBasis basis = new HorizontalBasis();

	private boolean initialized;
	private boolean nextTurnRight = true;
	public boolean lastSteppedRight = true;

	public double rightWorldX;
	public double rightWorldY;
	public double rightWorldZ;
	private double rightStartX;
	private double rightStartY;
	private double rightStartZ;
	private double rightTargetX;
	private double rightTargetY;
	private double rightTargetZ;
	private double rightMidObstacleY;
	private float rightPlantedYawDeg;
	public float rightSwingProgress = 1.0f;
	private float rightSwingDuration = 0.20f;
	public boolean rightSwinging;
	public boolean rightOverLedge;
	public boolean rightJustPlanted;
	public float rightStepDeltaY;

	public double leftWorldX;
	public double leftWorldY;
	public double leftWorldZ;
	private double leftStartX;
	private double leftStartY;
	private double leftStartZ;
	private double leftTargetX;
	private double leftTargetY;
	private double leftTargetZ;
	private double leftMidObstacleY;
	private float leftPlantedYawDeg;
	public float leftSwingProgress = 1.0f;
	private float leftSwingDuration = 0.20f;
	public boolean leftSwinging;
	public boolean leftOverLedge;
	public boolean leftJustPlanted;
	public float leftStepDeltaY;

	public boolean isSneakEdgePerched;
	public boolean isOnEdgeLip;
	public float edgeOverhangWorldX;
	public float edgeOverhangWorldZ;
	public float sneakOverhangWorldX;
	public float sneakOverhangWorldZ;

	public float pullVaultUp;
	public float lastPlantImpact;
	/** Smooth slope indicator: +1 ascending stairs/slabs, -1 descending, 0 flat. */
	public float stairSlopeBlend;

	// Locked front/back lane assignment during lateral strafing (prevents leg overlap while crossing)
	private boolean strafeLaneLocked;
	public boolean strafeRightInFront;
	private float idleStillTime;
	private float prevMoveDirX;
	private float prevMoveDirZ;
	private boolean hasPrevMoveDir;

	// Lightweight temporary combat stance widening bias for heavy grounded attacks while stationary/slow
	private float combatBraceTimer;
	private float combatBraceStrength;
	private float combatBraceSideSign = 1.0f;

	private double foundEdgeX;
	private double foundEdgeY;
	private double foundEdgeZ;

	public ProceduralFootStepper(FootGroundProbe groundProbe) {
		this.groundProbe = groundProbe;
	}

	public void reset(
		Level level,
		double entityX,
		double entityY,
		double entityZ,
		float bodyRotDeg
	) {
		this.basis.setFromYawDeg(bodyRotDeg);
		float forwardX = this.basis.forwardX;
		float forwardZ = this.basis.forwardZ;
		float rightX = this.basis.rightX;
		float rightZ = this.basis.rightZ;

		double rx = entityX + rightX * STANCE_HALF_WIDTH + forwardX * IDLE_STAGGER_FWD;
		double rz = entityZ + rightZ * STANCE_HALF_WIDTH + forwardZ * IDLE_STAGGER_FWD;
		double lx = entityX - rightX * STANCE_HALF_WIDTH - forwardX * IDLE_STAGGER_FWD;
		double lz = entityZ - rightZ * STANCE_HALF_WIDTH - forwardZ * IDLE_STAGGER_FWD;

		double ry = this.groundProbe.sampleGroundY(level, rx, entityY, rz, MAX_STEP_UP, MAX_STEP_DOWN);
		if (Double.isNaN(ry) && findNearestSolidBlockLip(level, rx, entityY, rz, 0.42)) {
			rx = this.foundEdgeX;
			ry = this.foundEdgeY;
			rz = this.foundEdgeZ;
		}
		double ly = this.groundProbe.sampleGroundY(level, lx, entityY, lz, MAX_STEP_UP, MAX_STEP_DOWN);
		if (Double.isNaN(ly) && findNearestSolidBlockLip(level, lx, entityY, lz, 0.42)) {
			lx = this.foundEdgeX;
			ly = this.foundEdgeY;
			lz = this.foundEdgeZ;
		}

		this.rightOverLedge = Double.isNaN(ry);
		this.leftOverLedge = Double.isNaN(ly);

		this.rightWorldX = rx;
		this.rightWorldY = this.rightOverLedge ? entityY : ry;
		this.rightWorldZ = rz;
		this.rightPlantedYawDeg = bodyRotDeg;
		this.rightSwinging = false;
		this.rightSwingProgress = 1.0f;
		this.rightJustPlanted = false;
		this.rightStepDeltaY = 0.0f;

		this.leftWorldX = lx;
		this.leftWorldY = this.leftOverLedge ? entityY : ly;
		this.leftWorldZ = lz;
		this.leftPlantedYawDeg = bodyRotDeg;
		this.leftSwinging = false;
		this.leftSwingProgress = 1.0f;
		this.leftJustPlanted = false;
		this.leftStepDeltaY = 0.0f;

		this.isSneakEdgePerched = false;
		this.isOnEdgeLip = false;
		this.edgeOverhangWorldX = 0.0f;
		this.edgeOverhangWorldZ = 0.0f;
		this.sneakOverhangWorldX = 0.0f;
		this.sneakOverhangWorldZ = 0.0f;
		this.pullVaultUp = 0.0f;
		this.lastPlantImpact = 0.0f;
		this.stairSlopeBlend = 0.0f;
		this.strafeLaneLocked = false;
		this.strafeRightInFront = true;
		this.idleStillTime = 0.0f;
		this.hasPrevMoveDir = false;
		this.combatBraceTimer = 0.0f;
		this.combatBraceStrength = 0.0f;
		this.initialized = true;
	}

	public void invalidate() {
		this.initialized = false;
		this.rightSwinging = false;
		this.leftSwinging = false;
		this.rightJustPlanted = false;
		this.leftJustPlanted = false;
		this.rightStepDeltaY = 0.0f;
		this.leftStepDeltaY = 0.0f;
		this.isSneakEdgePerched = false;
		this.isOnEdgeLip = false;
		this.idleStillTime = 0.0f;
		this.hasPrevMoveDir = false;
		this.combatBraceTimer = 0.0f;
		this.combatBraceStrength = 0.0f;
	}

	/**
	 * Applies a brief, gentle stance-widening and lead-foot bias when releasing a heavy grounded attack
	 * while stationary or moving slowly, encouraging a natural balance step without impeding movement.
	 */
	public void applyCombatBraceBias(float sideSign, float strength) {
		float clamped = clamp(strength, 0.0f, 1.0f);
		if (clamped <= 0.01f) {
			return;
		}
		this.combatBraceSideSign = sideSign >= 0.0f ? 1.0f : -1.0f;
		this.combatBraceStrength = Math.max(this.combatBraceStrength, clamped);
		this.combatBraceTimer = 0.42f;
	}

	/**
	 * Seeds a momentum-aware landing stance on touchdown matching the airborne lead foot
	 * so the transition from landing anticipation to the first ground stride is continuous.
	 */
	public void seedLandingStance(
		Level level,
		double entityX,
		double entityY,
		double entityZ,
		float bodyRotDeg,
		float velX,
		float velZ,
		float horizSpeed,
		boolean leadRight,
		boolean isCrouching
	) {
		this.basis.setFromYawDeg(bodyRotDeg);
		float forwardX = this.basis.forwardX;
		float forwardZ = this.basis.forwardZ;
		float rightX = this.basis.rightX;
		float rightZ = this.basis.rightZ;

		boolean isMoving = horizSpeed > 0.25f;
		float dirX = isMoving ? (velX / horizSpeed) : forwardX;
		float dirZ = isMoving ? (velZ / horizSpeed) : forwardZ;

		float halfWidth = isCrouching ? CROUCH_STANCE_HALF_WIDTH : STANCE_HALF_WIDTH;
		float leadAhead = isMoving ? clamp(0.10f + horizSpeed * 0.036f, 0.10f, 0.28f) : 0.06f;
		float trailBehind = isMoving ? clamp(0.08f + horizSpeed * 0.026f, 0.08f, 0.22f) : 0.05f;
		float rAlong = leadRight ? leadAhead : -trailBehind;
		float lAlong = leadRight ? -trailBehind : leadAhead;

		double rx = entityX + rightX * halfWidth + dirX * rAlong;
		double rz = entityZ + rightZ * halfWidth + dirZ * rAlong;
		double lx = entityX - rightX * halfWidth + dirX * lAlong;
		double lz = entityZ - rightZ * halfWidth + dirZ * lAlong;

		double ry = this.groundProbe.sampleGroundY(level, rx, entityY, rz, MAX_STEP_UP, MAX_STEP_DOWN);
		if (Double.isNaN(ry) && findNearestSolidBlockLip(level, rx, entityY, rz, 0.50)) {
			rx = this.foundEdgeX;
			ry = this.foundEdgeY;
			rz = this.foundEdgeZ;
		}
		double ly = this.groundProbe.sampleGroundY(level, lx, entityY, lz, MAX_STEP_UP, MAX_STEP_DOWN);
		if (Double.isNaN(ly) && findNearestSolidBlockLip(level, lx, entityY, lz, 0.50)) {
			lx = this.foundEdgeX;
			ly = this.foundEdgeY;
			lz = this.foundEdgeZ;
		}

		this.rightOverLedge = Double.isNaN(ry);
		this.leftOverLedge = Double.isNaN(ly);

		this.rightWorldX = rx;
		this.rightWorldY = this.rightOverLedge ? entityY : ry;
		this.rightWorldZ = rz;
		this.rightPlantedYawDeg = bodyRotDeg;
		this.rightSwinging = false;
		this.rightSwingProgress = 1.0f;
		this.rightJustPlanted = false;
		this.rightStepDeltaY = 0.0f;

		this.leftWorldX = lx;
		this.leftWorldY = this.leftOverLedge ? entityY : ly;
		this.leftWorldZ = lz;
		this.leftPlantedYawDeg = bodyRotDeg;
		this.leftSwinging = false;
		this.leftSwingProgress = 1.0f;
		this.leftJustPlanted = false;
		this.leftStepDeltaY = 0.0f;

		this.lastSteppedRight = leadRight;
		this.nextTurnRight = !leadRight;
		this.isSneakEdgePerched = false;
		this.isOnEdgeLip = false;
		this.edgeOverhangWorldX = 0.0f;
		this.edgeOverhangWorldZ = 0.0f;
		this.sneakOverhangWorldX = 0.0f;
		this.sneakOverhangWorldZ = 0.0f;
		this.pullVaultUp = 0.0f;
		this.lastPlantImpact = 0.0f;
		this.stairSlopeBlend = 0.0f;
		this.strafeLaneLocked = false;
		this.initialized = true;
	}

	public void step(
		Level level,
		double entityX,
		double entityY,
		double entityZ,
		float bodyRotDeg,
		float velX,
		float velY,
		float velZ,
		float horizSpeed,
		float localAccFwd,
		boolean onGround,
		boolean justLanded,
		boolean leadRightOnLand,
		boolean isCrouching,
		float sprintBlend,
		float gaitSnappiness,
		float extraLiftBlocks,
		float dt
	) {
		this.rightJustPlanted = false;
		this.leftJustPlanted = false;
		this.lastPlantImpact = 0.0f;
		this.isSneakEdgePerched = false;
		this.isOnEdgeLip = false;
		this.edgeOverhangWorldX = 0.0f;
		this.edgeOverhangWorldZ = 0.0f;
		this.sneakOverhangWorldX = 0.0f;
		this.sneakOverhangWorldZ = 0.0f;
		this.pullVaultUp = 0.0f;

		if (!this.initialized || level == null) {
			reset(level, entityX, entityY, entityZ, bodyRotDeg);
			return;
		}
		if (justLanded) {
			seedLandingStance(level, entityX, entityY, entityZ, bodyRotDeg, velX, velZ, horizSpeed, leadRightOnLand, isCrouching);
			return;
		}

		this.basis.setFromYawDeg(bodyRotDeg);
		float forwardX = this.basis.forwardX;
		float forwardZ = this.basis.forwardZ;
		float rightX = this.basis.rightX;
		float rightZ = this.basis.rightZ;

		if (!onGround) {
			float airFollow = clamp(dt * 12.0f, 0.0f, 1.0f);
			double airRX = entityX + rightX * STANCE_HALF_WIDTH + forwardX * 0.04;
			double airRZ = entityZ + rightZ * STANCE_HALF_WIDTH + forwardZ * 0.04;
			double airLX = entityX - rightX * STANCE_HALF_WIDTH - forwardX * 0.04;
			double airLZ = entityZ - rightZ * STANCE_HALF_WIDTH - forwardZ * 0.04;

			this.rightWorldX += (airRX - this.rightWorldX) * airFollow;
			this.rightWorldY += (entityY - this.rightWorldY) * airFollow;
			this.rightWorldZ += (airRZ - this.rightWorldZ) * airFollow;
			this.rightSwinging = false;
			this.rightSwingProgress = 1.0f;
			this.rightOverLedge = false;

			this.leftWorldX += (airLX - this.leftWorldX) * airFollow;
			this.leftWorldY += (entityY - this.leftWorldY) * airFollow;
			this.leftWorldZ += (airLZ - this.leftWorldZ) * airFollow;
			this.leftSwinging = false;
			this.leftSwingProgress = 1.0f;
			this.leftOverLedge = false;
			return;
		}

		// Universal edge-lip support (both standing AND crouching!):
		// Whenever the player's center hangs over a ledge/void, find the nearest solid block lip supporting the hitbox.
		boolean hasSneakEdgeLip = false;
		double edgeLipX = entityX;
		double edgeLipY = entityY;
		double edgeLipZ = entityZ;
		boolean centerHasGround = !Double.isNaN(this.groundProbe.sampleGroundY(level, entityX, entityY, entityZ, 0.35, 0.45));
		if (!centerHasGround && findNearestSolidBlockLip(level, entityX, entityY, entityZ, 0.58)) {
			hasSneakEdgeLip = true;
			edgeLipX = this.foundEdgeX;
			edgeLipY = this.foundEdgeY;
			edgeLipZ = this.foundEdgeZ;
			this.isOnEdgeLip = true;
			this.edgeOverhangWorldX = (float) (entityX - edgeLipX);
			this.edgeOverhangWorldZ = (float) (entityZ - edgeLipZ);
			if (isCrouching) {
				this.isSneakEdgePerched = true;
				this.sneakOverhangWorldX = this.edgeOverhangWorldX;
				this.sneakOverhangWorldZ = this.edgeOverhangWorldZ;
			}
		}

		float stagger = isCrouching ? 0.02f : IDLE_STAGGER_FWD;
		float movingBlend = clamp((horizSpeed - 0.14f) / 0.60f, 0.0f, 1.0f);
		float idleOffset = stagger * (1.0f - movingBlend);

		float safeSprintBlend = isCrouching ? 0.0f : clamp(sprintBlend, 0.0f, 1.0f);
		boolean isMoving = horizSpeed > 0.34f;
		boolean isBraking = localAccFwd < -3.2f && horizSpeed > 0.45f;
		float moveDirX = isMoving ? (velX / horizSpeed) : forwardX;
		float moveDirZ = isMoving ? (velZ / horizSpeed) : forwardZ;
		float fwdAlign = Math.abs(moveDirX * forwardX + moveDirZ * forwardZ);

		// Detect sharp direction cuts (- -> + or + -> -) and launch bursts (0 -> +) on the very first frame
		boolean isDirectionCut = false;
		if (isMoving) {
			if (this.hasPrevMoveDir) {
				float dirDot = moveDirX * this.prevMoveDirX + moveDirZ * this.prevMoveDirZ;
				isDirectionCut = dirDot < 0.20f;
			}
			this.prevMoveDirX = moveDirX;
			this.prevMoveDirZ = moveDirZ;
			this.hasPrevMoveDir = true;
		} else {
			this.hasPrevMoveDir = false;
		}
		boolean isAccelBurst = isMoving && (isDirectionCut || (localAccFwd > 3.2f && horizSpeed > 0.38f));

		if (!isMoving && !this.rightSwinging && !this.leftSwinging) {
			this.idleStillTime = Math.min(3.0f, this.idleStillTime + dt);
		} else {
			this.idleStillTime = 0.0f;
		}

		// Smooth stair/slab slope detector (+1 ascending, -1 descending, 0 flat)
		float targetSlope = 0.0f;
		if (isMoving) {
			float velSlope = clamp(velY / 2.2f, -1.0f, 1.0f);
			float avgStepY = (this.rightStepDeltaY + this.leftStepDeltaY) * 0.5f;
			float stepSlope = clamp(avgStepY / 0.55f, -1.0f, 1.0f);
			targetSlope = Math.abs(velSlope) > Math.abs(stepSlope) ? velSlope : stepSlope;
		}
		this.stairSlopeBlend += (targetSlope - this.stairSlopeBlend) * clamp(dt * 9.0f, 0.0f, 1.0f);
		if (Math.abs(targetSlope) < 0.02f && Math.abs(this.stairSlopeBlend) < 0.01f) {
			this.stairSlopeBlend = 0.0f;
		}

		if (!isMoving) {
			float decay = clamp(1.0f - dt * 5.0f, 0.0f, 1.0f);
			if (!this.rightSwinging) {
				this.rightStepDeltaY *= decay;
				if (Math.abs(this.rightStepDeltaY) < 1.0e-4f) {
					this.rightStepDeltaY = 0.0f;
				}
			}
			if (!this.leftSwinging) {
				this.leftStepDeltaY *= decay;
				if (Math.abs(this.leftStepDeltaY) < 1.0e-4f) {
					this.leftStepDeltaY = 0.0f;
				}
			}
		}

		// Biomechanical lateral strafe crossover:
		// Lock one leg to the front lane (+forward) and the other to the back lane (-forward) until stopping
		// so legs cleanly cross laterally without overlapping!
		boolean isStrafing = isMoving && !hasSneakEdgeLip && fwdAlign < 0.48f;
		if (isStrafing) {
			if (!this.strafeLaneLocked) {
				double rFwd = (this.rightWorldX - entityX) * forwardX + (this.rightWorldZ - entityZ) * forwardZ;
				double lFwd = (this.leftWorldX - entityX) * forwardX + (this.leftWorldZ - entityZ) * forwardZ;
				if (Math.abs(rFwd - lFwd) > 0.03) {
					this.strafeRightInFront = rFwd >= lFwd;
				} else {
					float movingRight = moveDirX * rightX + moveDirZ * rightZ;
					this.strafeRightInFront = movingRight < 0.0f;
				}
				this.strafeLaneLocked = true;
			}
		} else if (!isMoving || fwdAlign > 0.60f) {
			this.strafeLaneLocked = false;
		}

		double baseCenterX = hasSneakEdgeLip ? edgeLipX : entityX;
		double baseCenterZ = hasSneakEdgeLip ? edgeLipZ : entityZ;
		// Unified trajectory-aligned lane axis:
		// - Straight walk/sprint: perpendicular to forward (= body right)
		// - Diagonal: perpendicular to travel direction (eliminates opposite-diagonal foot dragging!)
		// - Lateral strafe: front/back lanes along body forward (one foot cleanly in front of the other sideways!)
		float laneAxisX;
		float laneAxisZ;
		float laneHalfWidth;
		if (isStrafing) {
			float laneSign = this.strafeRightInFront ? 1.0f : -1.0f;
			laneAxisX = forwardX * laneSign;
			laneAxisZ = forwardZ * laneSign;
			laneHalfWidth = STRAFE_LANE_HALF_FWD;
		} else if (isMoving && !hasSneakEdgeLip) {
			float perpX = -moveDirZ;
			float perpZ = moveDirX;
			if (perpX * rightX + perpZ * rightZ < 0.0f) {
				perpX = -perpX;
				perpZ = -perpZ;
			}
			laneAxisX = perpX;
			laneAxisZ = perpZ;
			laneHalfWidth = isCrouching
				? CROUCH_STANCE_HALF_WIDTH
				: Mth.lerp(movingBlend, STANCE_HALF_WIDTH, Mth.lerp(safeSprintBlend, WALK_STEP_HALF_WIDTH, SPRINT_STEP_HALF_WIDTH));
		} else {
			laneAxisX = rightX;
			laneAxisZ = rightZ;
			laneHalfWidth = hasSneakEdgeLip
				? 0.115f
				: (isCrouching ? CROUCH_STANCE_HALF_WIDTH : STANCE_HALF_WIDTH);
		}
		float crouchFwdShift = (isCrouching && !hasSneakEdgeLip) ? CROUCH_FOOT_FWD_OFFSET : 0.0f;

		if (this.combatBraceTimer > 0.0f) {
			this.combatBraceTimer = Math.max(0.0f, this.combatBraceTimer - dt);
			if (this.combatBraceTimer <= 1.0e-4f || isMoving) {
				this.combatBraceStrength = 0.0f;
				this.combatBraceTimer = 0.0f;
			}
		}
		float braceWeight = (!isMoving && !hasSneakEdgeLip && !isCrouching && this.combatBraceTimer > 0.0f)
			? this.combatBraceStrength * clamp(this.combatBraceTimer / 0.42f, 0.0f, 1.0f)
			: 0.0f;
		if (braceWeight > 1.0e-4f) {
			laneHalfWidth += 0.055f * braceWeight;
			idleOffset += this.combatBraceSideSign * 0.085f * braceWeight;
		}

		double restRX = baseCenterX + laneAxisX * laneHalfWidth + forwardX * (crouchFwdShift + idleOffset);
		double restRZ = baseCenterZ + laneAxisZ * laneHalfWidth + forwardZ * (crouchFwdShift + idleOffset);
		double restLX = baseCenterX - laneAxisX * laneHalfWidth + forwardX * (crouchFwdShift - idleOffset);
		double restLZ = baseCenterZ - laneAxisZ * laneHalfWidth + forwardZ * (crouchFwdShift - idleOffset);

		// Keep rest anchors on solid ground near edges so neither foot floats over void or drags endlessly
		if (Double.isNaN(this.groundProbe.sampleGroundY(level, restRX, entityY, restRZ, MAX_STEP_UP, MAX_STEP_DOWN))) {
			if (findNearestSolidBlockLip(level, restRX, entityY, restRZ, 0.55)) {
				restRX = this.foundEdgeX;
				restRZ = this.foundEdgeZ;
			} else if (hasSneakEdgeLip) {
				restRX = edgeLipX;
				restRZ = edgeLipZ;
			} else if (centerHasGround) {
				restRX = entityX;
				restRZ = entityZ;
			}
		}
		if (Double.isNaN(this.groundProbe.sampleGroundY(level, restLX, entityY, restLZ, MAX_STEP_UP, MAX_STEP_DOWN))) {
			if (findNearestSolidBlockLip(level, restLX, entityY, restLZ, 0.55)) {
				restLX = this.foundEdgeX;
				restLZ = this.foundEdgeZ;
			} else if (hasSneakEdgeLip) {
				restLX = edgeLipX;
				restLZ = edgeLipZ;
			} else if (centerHasGround) {
				restLX = entityX;
				restLZ = entityZ;
			}
		}

		// Directional stride scaling: fluid crossover steps sideways (strafe) and full reach on diagonals!
		float dirStrideScale = isStrafing ? 0.78f : Mth.lerp(fwdAlign, 0.85f, 1.0f);
		float strideAhead = computeStrideAhead(horizSpeed, safeSprintBlend, isCrouching, isBraking) * dirStrideScale;
		float activeTetherDist = Mth.lerp(safeSprintBlend, MAX_WALK_TETHER_DIST, MAX_SPRINT_TETHER_DIST) * (isStrafing ? 0.86f : 1.0f);
		float activeLateralTether = isStrafing ? MAX_STRAFE_LATERAL_TETHER_DIST : MAX_LATERAL_TETHER_DIST;

		// Always finish active swings cleanly (NEVER reset mid-swing!),
		// pulling oversized swing targets back within high-traction braking reach if the player stops or cuts direction.
		if (this.rightSwinging) {
			clampActiveRightTargetForBraking(level, entityX, entityY, entityZ, restRX, restRZ, laneAxisX, laneAxisZ, velX, velZ, horizSpeed, activeTetherDist, isStrafing, dt);
			advanceRightSwing(horizSpeed, safeSprintBlend, gaitSnappiness, forwardX, forwardZ, rightX, rightZ, isStrafing, extraLiftBlocks, dt);
		} else {
			clampTetherAndHeightRight(level, entityY, restRX, restRZ, laneAxisX, laneAxisZ, activeTetherDist, activeLateralTether, hasSneakEdgeLip, edgeLipX, edgeLipY, edgeLipZ);
		}

		if (this.leftSwinging) {
			clampActiveLeftTargetForBraking(level, entityX, entityY, entityZ, restLX, restLZ, laneAxisX, laneAxisZ, velX, velZ, horizSpeed, activeTetherDist, isStrafing, dt);
			advanceLeftSwing(horizSpeed, safeSprintBlend, gaitSnappiness, forwardX, forwardZ, rightX, rightZ, isStrafing, extraLiftBlocks, dt);
		} else {
			clampTetherAndHeightLeft(level, entityY, restLX, restLZ, laneAxisX, laneAxisZ, activeTetherDist, activeLateralTether, hasSneakEdgeLip, edgeLipX, edgeLipY, edgeLipZ);
		}

		// Strictly prevent swing overlap during strafing, diagonal movement, and walking/small movements
		// so one foot always finishes planting cleanly before the other lifts (only straight sprint uses flight overlap).
		boolean allowOverlap = safeSprintBlend > 0.35f && !isStrafing && fwdAlign >= 0.85f;
		float overlapGate = allowOverlap ? Mth.lerp(safeSprintBlend, 0.92f, 0.78f) : 1.0f;
		boolean canStartRight = !this.rightSwinging && (!this.leftSwinging || this.leftSwingProgress >= overlapGate);
		boolean canStartLeft = !this.leftSwinging && (!this.rightSwinging || this.rightSwingProgress >= overlapGate);

		double dRX = this.rightWorldX - restRX;
		double dRZ = this.rightWorldZ - restRZ;
		double dLX = this.leftWorldX - restLX;
		double dLZ = this.leftWorldZ - restLZ;

		float errR = (float) Math.sqrt(dRX * dRX + dRZ * dRZ);
		float errL = (float) Math.sqrt(dLX * dLX + dLZ * dLZ);
		float yawDiffR = Math.abs(Mth.wrapDegrees(bodyRotDeg - this.rightPlantedYawDeg));
		float yawDiffL = Math.abs(Mth.wrapDegrees(bodyRotDeg - this.leftPlantedYawDeg));
		float vertErrR = (float) Math.abs(this.rightWorldY - entityY);
		float vertErrL = (float) Math.abs(this.leftWorldY - entityY);

		float alongR = (float) (dRX * moveDirX + dRZ * moveDirZ);
		float alongL = (float) (dLX * moveDirX + dLZ * moveDirZ);
		float sideErrR = (float) Math.abs(dRX * (-moveDirZ) + dRZ * moveDirX);
		float sideErrL = (float) Math.abs(dLX * (-moveDirZ) + dLZ * moveDirX);

		float backTrigger = isCrouching
			? clamp(0.18f + horizSpeed * 0.028f, 0.18f, 0.25f)
			: clamp((0.27f + horizSpeed * 0.040f + safeSprintBlend * 0.14f) * dirStrideScale, 0.23f, 0.56f);

		float maxVertErr = Math.abs(this.stairSlopeBlend) > 0.20f ? 1.45f : 0.65f;
		boolean wantRight = shouldTriggerStep(alongR, sideErrR, errR, yawDiffR, vertErrR, maxVertErr, this.rightOverLedge, isMoving, backTrigger, hasSneakEdgeLip, this.idleStillTime);
		boolean wantLeft = shouldTriggerStep(alongL, sideErrL, errL, yawDiffL, vertErrL, maxVertErr, this.leftOverLedge, isMoving, backTrigger, hasSneakEdgeLip, this.idleStillTime);

		// Biomechanical idle return: never drag planted feet on the floor!
		// Instead, after standing still past the idle timer, lift and step the foot cleanly back into its rest stance.
		// (shouldTriggerStep already handles the timer gate and threshold.)

		// On a tight block corner/edge where both feet share limited solid space, never jitter up and down
		// ("anxious leg" tapping) once a foot is already safely planted on solid ground near its rest spot.
		double restSepSq = (restRX - restLX) * (restRX - restLX) + (restRZ - restLZ) * (restRZ - restLZ);
		boolean tightEdgeSpace = hasSneakEdgeLip || restSepSq < 0.014;
		if (tightEdgeSpace && !isMoving) {
			if (!this.rightOverLedge && errR < 0.30f && vertErrR < 0.65f) {
				wantRight = false;
			}
			if (!this.leftOverLedge && errL < 0.30f && vertErrL < 0.65f) {
				wantLeft = false;
			}
		}

		// Immediate opposite-leg release on touchdown while moving so a trailing/dragging leg lifts right away
		if (isMoving) {
			if (this.rightJustPlanted && !this.leftSwinging && (alongL < 0.05f || errL > 0.10f)) {
				wantLeft = true;
			} else if (this.leftJustPlanted && !this.rightSwinging && (alongR < 0.05f || errR > 0.10f)) {
				wantRight = true;
			}
		}

		// Decisive takeoff from standstill / acceleration burst / direction cut:
		// Launch the first step IMMEDIATELY on intentional acceleration or direction reversal so the foot
		// leads the movement instead of letting the body drift ahead first!
		boolean committedMove = isAccelBurst || horizSpeed > 0.55f || errR > 0.14f || errL > 0.14f;
		if (isMoving && committedMove && !this.rightSwinging && !this.leftSwinging && !wantRight && !wantLeft) {
			float takeoffLimit = isAccelBurst ? 0.08f : -0.02f;
			if (alongR <= alongL && alongR < takeoffLimit) {
				wantRight = true;
			} else if (alongL < takeoffLimit) {
				wantLeft = true;
			}
		}

		if (wantRight && wantLeft && canStartRight && canStartLeft) {
			// Always prioritize pulling out the leg that is most lagging behind or stretched out of place
			float urgencyR = -alongR + errR * 0.65f;
			float urgencyL = -alongL + errL * 0.65f;
			if (urgencyR > urgencyL + 0.02f) {
				beginRightSwing(level, entityX, entityY, entityZ, restRX, restRZ, bodyRotDeg, laneAxisX, laneAxisZ, velX, velY, velZ, moveDirX, moveDirZ, horizSpeed, safeSprintBlend, strideAhead, isCrouching, isStrafing, hasSneakEdgeLip, edgeLipX, edgeLipY, edgeLipZ, extraLiftBlocks, isBraking);
				this.nextTurnRight = false;
			} else if (urgencyL > urgencyR + 0.02f) {
				beginLeftSwing(level, entityX, entityY, entityZ, restLX, restLZ, bodyRotDeg, laneAxisX, laneAxisZ, velX, velY, velZ, moveDirX, moveDirZ, horizSpeed, safeSprintBlend, strideAhead, isCrouching, isStrafing, hasSneakEdgeLip, edgeLipX, edgeLipY, edgeLipZ, extraLiftBlocks, isBraking);
				this.nextTurnRight = true;
			} else if (this.nextTurnRight) {
				beginRightSwing(level, entityX, entityY, entityZ, restRX, restRZ, bodyRotDeg, laneAxisX, laneAxisZ, velX, velY, velZ, moveDirX, moveDirZ, horizSpeed, safeSprintBlend, strideAhead, isCrouching, isStrafing, hasSneakEdgeLip, edgeLipX, edgeLipY, edgeLipZ, extraLiftBlocks, isBraking);
				this.nextTurnRight = false;
			} else {
				beginLeftSwing(level, entityX, entityY, entityZ, restLX, restLZ, bodyRotDeg, laneAxisX, laneAxisZ, velX, velY, velZ, moveDirX, moveDirZ, horizSpeed, safeSprintBlend, strideAhead, isCrouching, isStrafing, hasSneakEdgeLip, edgeLipX, edgeLipY, edgeLipZ, extraLiftBlocks, isBraking);
				this.nextTurnRight = true;
			}
		} else if (wantRight && canStartRight) {
			beginRightSwing(level, entityX, entityY, entityZ, restRX, restRZ, bodyRotDeg, laneAxisX, laneAxisZ, velX, velY, velZ, moveDirX, moveDirZ, horizSpeed, safeSprintBlend, strideAhead, isCrouching, isStrafing, hasSneakEdgeLip, edgeLipX, edgeLipY, edgeLipZ, extraLiftBlocks, isBraking);
			this.nextTurnRight = false;
		} else if (wantLeft && canStartLeft) {
			beginLeftSwing(level, entityX, entityY, entityZ, restLX, restLZ, bodyRotDeg, laneAxisX, laneAxisZ, velX, velY, velZ, moveDirX, moveDirZ, horizSpeed, safeSprintBlend, strideAhead, isCrouching, isStrafing, hasSneakEdgeLip, edgeLipX, edgeLipY, edgeLipZ, extraLiftBlocks, isBraking);
			this.nextTurnRight = true;
		}

		if (isMoving) {
			float activeSin = 0.0f;
			if (this.rightSwinging) {
				activeSin = Math.max(activeSin, Mth.sin(this.rightSwingProgress * Mth.PI));
			}
			if (this.leftSwinging) {
				activeSin = Math.max(activeSin, Mth.sin(this.leftSwingProgress * Mth.PI));
			}
			this.pullVaultUp = activeSin * movingBlend;
		}
	}

	/**
	 * Finds the EXACT continuous closest point on the top surface of any reachable solid block
	 * within {@code maxRadius} of {@code (originX, originZ)}. Zero discrete jumps, zero heap allocations.
	 */
	private boolean findNearestSolidBlockLip(Level level, double originX, double entityY, double originZ, double maxRadius) {
		if (level == null) {
			return false;
		}
		int centerBx = Mth.floor(originX);
		int centerBz = Mth.floor(originZ);
		int baseBy = Mth.floor(entityY - 0.05);
		double maxRadiusSq = maxRadius * maxRadius;
		double bestDistSq = Double.POSITIVE_INFINITY;
		boolean found = false;

		for (int ox = -1; ox <= 1; ox++) {
			int bx = centerBx + ox;
			for (int oz = -1; oz <= 1; oz++) {
				int bz = centerBz + oz;
				for (int oy = 1; oy >= -1; oy--) {
					int by = baseBy + oy;
					this.edgePos.set(bx, by, bz);
					BlockState state = level.getBlockState(this.edgePos);
					if (state.isAir()) {
						continue;
					}
					double topY;
					double sMinX;
					double sMaxX;
					double sMinZ;
					double sMaxZ;
					if (state.is(Blocks.SCAFFOLDING)) {
						double scaffTop = by + 1.0;
						if (scaffTop <= entityY + 0.12 && scaffTop >= entityY - MAX_STEP_DOWN) {
							topY = scaffTop;
						} else if (state.getValue(ScaffoldingBlock.BOTTOM)
							&& (by + 0.125) <= entityY + 0.15
							&& (by + 0.125) >= entityY - MAX_STEP_DOWN) {
							topY = by + 0.125;
						} else {
							continue;
						}
						sMinX = bx;
						sMaxX = bx + 1.0;
						sMinZ = bz;
						sMaxZ = bz + 1.0;
					} else {
						VoxelShape shape = state.getCollisionShape(level, this.edgePos);
						if (shape.isEmpty()) {
							continue;
						}
						double shapeMaxY = shape.max(Direction.Axis.Y);
						topY = by + shapeMaxY;
						if (topY < entityY - MAX_STEP_DOWN || topY > entityY + MAX_STEP_UP) {
							continue;
						}
						sMinX = bx + shape.min(Direction.Axis.X);
						sMaxX = bx + shape.max(Direction.Axis.X);
						sMinZ = bz + shape.min(Direction.Axis.Z);
						sMaxZ = bz + shape.max(Direction.Axis.Z);
					}

					// Check that headroom above this block is not blocked by a solid full block directly above
					this.edgePos.set(bx, by + 1, bz);
					BlockState aboveState = level.getBlockState(this.edgePos);
					if (!aboveState.isAir()
						&& !aboveState.is(Blocks.SCAFFOLDING)
						&& !aboveState.is(Blocks.POWDER_SNOW)
						&& !aboveState.is(Blocks.COBWEB)
						&& !aboveState.is(BlockTags.CLIMBABLE)) {
						VoxelShape aboveShape = aboveState.getCollisionShape(level, this.edgePos);
						if (!aboveShape.isEmpty() && (by + 1 + aboveShape.min(Direction.Axis.Y)) < topY + 0.35) {
							continue;
						}
					}

					double padX = Math.min(0.05, (sMaxX - sMinX) * 0.25);
					double padZ = Math.min(0.05, (sMaxZ - sMinZ) * 0.25);

					double cx = originX < (sMinX + padX) ? (sMinX + padX) : (originX > (sMaxX - padX) ? (sMaxX - padX) : originX);
					double cz = originZ < (sMinZ + padZ) ? (sMinZ + padZ) : (originZ > (sMaxZ - padZ) ? (sMaxZ - padZ) : originZ);

					double dx = cx - originX;
					double dz = cz - originZ;
					double distSq = dx * dx + dz * dz;
					if (distSq <= maxRadiusSq && distSq < bestDistSq) {
						double exactY = this.groundProbe.sampleGroundY(level, cx, entityY, cz, MAX_STEP_UP, MAX_STEP_DOWN);
						if (!Double.isNaN(exactY)) {
							bestDistSq = distSq;
							this.foundEdgeX = cx;
							this.foundEdgeY = exactY;
							this.foundEdgeZ = cz;
							found = true;
							break;
						}
					}
				}
			}
		}

		// Also consider edges of walkable solid-collision entities (shulkers, boats, happy ghasts, etc.)
		if (this.groundProbe.findClosestEntityPlatformPoint(originX, entityY, originZ, MAX_STEP_UP, MAX_STEP_DOWN, maxRadiusSq)
			&& this.groundProbe.foundPlatDistSq < bestDistSq) {
			this.foundEdgeX = this.groundProbe.foundPlatX;
			this.foundEdgeY = this.groundProbe.foundPlatY;
			this.foundEdgeZ = this.groundProbe.foundPlatZ;
			found = true;
		}
		return found;
	}

	private static float computeStrideAhead(float horizSpeed, float sprintBlend, boolean isCrouching, boolean isBraking) {
		if (horizSpeed <= 0.20f) {
			return 0.0f;
		}
		if (isBraking) {
			return clamp(0.16f + horizSpeed * 0.025f, 0.16f, 0.30f);
		}
		if (isCrouching) {
			return clamp(0.15f + horizSpeed * 0.028f, 0.15f, 0.22f);
		}
		// True touchdown-ahead stride: because velScale = 0.96 predicts where the torso will be at touchdown,
		// strideAhead is the ACTUAL distance in front of the player's body (well ahead of the head at apex!):
		// Walk (~4.3 b/s): ~0.46 blocks (~7.4 px ahead of center, clearly past the 4 px head front)
		// Sprint (~5.6 b/s): ~0.64 blocks (~10.2 px ahead of center)
		float walkStride = clamp(0.24f + horizSpeed * 0.052f, 0.24f, 0.47f);
		return walkStride + sprintBlend * 0.18f;
	}

	private static boolean shouldTriggerStep(
		float alongMove,
		float sideErr,
		float totalErr,
		float yawDiffDeg,
		float vertErr,
		float maxVertErr,
		boolean overLedge,
		boolean isMoving,
		float backTrigger,
		boolean hasSneakEdgeLip,
		float idleStillTime
	) {
		if (hasSneakEdgeLip && overLedge) {
			return true;
		}
		if (isMoving) {
			if (alongMove < -backTrigger) {
				return true;
			}
			if (sideErr > 0.24f) {
				return true;
			}
			return vertErr > maxVertErr;
		}
		// Biomechanical idle return: wait until clearly settled (idleStillTime >= 0.28s) so tiny stops
		// don't tap feet, then lift and step cleanly back to rest stance (err > 0.09 or yaw > 18 deg).
		if (idleStillTime < 0.28f) {
			return false;
		}
		if (!overLedge && totalErr > 0.09f) {
			return true;
		}
		return yawDiffDeg > 18.0f || (!overLedge && vertErr > 0.65f);
	}

	private void beginRightSwing(
		Level level,
		double entityX,
		double entityY,
		double entityZ,
		double restRX,
		double restRZ,
		float bodyRotDeg,
		float laneAxisX,
		float laneAxisZ,
		float velX,
		float velY,
		float velZ,
		float moveDirX,
		float moveDirZ,
		float horizSpeed,
		float sprintBlend,
		float strideAhead,
		boolean isCrouching,
		boolean isStrafing,
		boolean hasSneakEdgeLip,
		double edgeLipX,
		double edgeLipY,
		double edgeLipZ,
		float extraLiftBlocks,
		boolean isBraking
	) {
		this.rightStartX = this.rightWorldX;
		this.rightStartY = this.rightWorldY;
		this.rightStartZ = this.rightWorldZ;
		this.rightSwingDuration = computeSwingDuration(horizSpeed, strideAhead, isCrouching, extraLiftBlocks);

		float velScale = isBraking ? 0.32f : 0.96f;
		double futureRestX = restRX + velX * this.rightSwingDuration * velScale;
		double futureRestZ = restRZ + velZ * this.rightSwingDuration * velScale;
		double predictedY = entityY + clamp(velY * this.rightSwingDuration * 0.90f, -1.45f, 1.85f);
		double dynStepUp = (velY > 0.30f || this.stairSlopeBlend > 0.15f) ? Mth.lerp(sprintBlend, 1.15f, 1.85f) : MAX_STEP_UP;
		double dynStepDown = (velY < -0.30f || this.stairSlopeBlend < -0.15f) ? Mth.lerp(sprintBlend, 1.25f, 1.95f) : MAX_STEP_DOWN;
		float leadX = moveDirX * strideAhead;
		float leadZ = moveDirZ * strideAhead;

		boolean wasOverLedge = this.rightOverLedge;
		selectSmartLandingTarget(level, entityX, entityY, predictedY, entityZ, futureRestX, futureRestZ, restRX, restRZ, laneAxisX, laneAxisZ, leadX, leadZ, dynStepUp, dynStepDown, isCrouching, isStrafing, hasSneakEdgeLip, edgeLipX, edgeLipY, edgeLipZ, true);

		// Anti-anxious-leg guard: never lift a foot just to slam it back down on the exact same spot
		// (or repeatedly fail to find solid ground when perched on the extreme corner tip of a block).
		double tdx = this.rightTargetX - this.rightStartX;
		double tdy = this.rightTargetY - this.rightStartY;
		double tdz = this.rightTargetZ - this.rightStartZ;
		double moveDistSq = tdx * tdx + tdy * tdy + tdz * tdz;
		double minUsefulStepSq = horizSpeed <= 0.34f ? (0.075 * 0.075) : (0.03 * 0.03);
		if (moveDistSq < minUsefulStepSq || (horizSpeed <= 0.20f && wasOverLedge && this.rightOverLedge)) {
			this.rightPlantedYawDeg = bodyRotDeg;
			return;
		}

		this.rightPlantedYawDeg = bodyRotDeg;
		this.rightStepDeltaY = (float) (this.rightTargetY - this.rightStartY);
		this.rightSwingProgress = 0.0f;
		this.rightSwinging = true;
		this.lastSteppedRight = true;
	}

	private void beginLeftSwing(
		Level level,
		double entityX,
		double entityY,
		double entityZ,
		double restLX,
		double restLZ,
		float bodyRotDeg,
		float laneAxisX,
		float laneAxisZ,
		float velX,
		float velY,
		float velZ,
		float moveDirX,
		float moveDirZ,
		float horizSpeed,
		float sprintBlend,
		float strideAhead,
		boolean isCrouching,
		boolean isStrafing,
		boolean hasSneakEdgeLip,
		double edgeLipX,
		double edgeLipY,
		double edgeLipZ,
		float extraLiftBlocks,
		boolean isBraking
	) {
		this.leftStartX = this.leftWorldX;
		this.leftStartY = this.leftWorldY;
		this.leftStartZ = this.leftWorldZ;
		this.leftSwingDuration = computeSwingDuration(horizSpeed, strideAhead, isCrouching, extraLiftBlocks);

		float velScale = isBraking ? 0.32f : 0.96f;
		double futureRestX = restLX + velX * this.leftSwingDuration * velScale;
		double futureRestZ = restLZ + velZ * this.leftSwingDuration * velScale;
		double predictedY = entityY + clamp(velY * this.leftSwingDuration * 0.90f, -1.45f, 1.85f);
		double dynStepUp = (velY > 0.30f || this.stairSlopeBlend > 0.15f) ? Mth.lerp(sprintBlend, 1.15f, 1.85f) : MAX_STEP_UP;
		double dynStepDown = (velY < -0.30f || this.stairSlopeBlend < -0.15f) ? Mth.lerp(sprintBlend, 1.25f, 1.95f) : MAX_STEP_DOWN;
		float leadX = moveDirX * strideAhead;
		float leadZ = moveDirZ * strideAhead;

		boolean wasOverLedge = this.leftOverLedge;
		selectSmartLandingTarget(level, entityX, entityY, predictedY, entityZ, futureRestX, futureRestZ, restLX, restLZ, laneAxisX, laneAxisZ, leadX, leadZ, dynStepUp, dynStepDown, isCrouching, isStrafing, hasSneakEdgeLip, edgeLipX, edgeLipY, edgeLipZ, false);

		double tdx = this.leftTargetX - this.leftStartX;
		double tdy = this.leftTargetY - this.leftStartY;
		double tdz = this.leftTargetZ - this.leftStartZ;
		double moveDistSq = tdx * tdx + tdy * tdy + tdz * tdz;
		double minUsefulStepSq = horizSpeed <= 0.34f ? (0.075 * 0.075) : (0.03 * 0.03);
		if (moveDistSq < minUsefulStepSq || (horizSpeed <= 0.20f && wasOverLedge && this.leftOverLedge)) {
			this.leftPlantedYawDeg = bodyRotDeg;
			return;
		}

		this.leftPlantedYawDeg = bodyRotDeg;
		this.leftStepDeltaY = (float) (this.leftTargetY - this.leftStartY);
		this.leftSwingProgress = 0.0f;
		this.leftSwinging = true;
		this.lastSteppedRight = false;
	}

	private void selectSmartLandingTarget(
		Level level,
		double entityX,
		double entityY,
		double predictedY,
		double entityZ,
		double futureRestX,
		double futureRestZ,
		double curRestX,
		double curRestZ,
		float rightX,
		float rightZ,
		float leadX,
		float leadZ,
		double dynStepUp,
		double dynStepDown,
		boolean isCrouching,
		boolean isStrafing,
		boolean hasSneakEdgeLip,
		double edgeLipX,
		double edgeLipY,
		double edgeLipZ,
		boolean isRight
	) {
		double candX = futureRestX + leadX;
		double candZ = futureRestZ + leadZ;

		// Anti-scissor guard during open-ground walking/sprinting.
		// On tight edges (slackline mode), DISABLE lateral repulsion whenever pushing outward would leave solid ground!
		if (!hasSneakEdgeLip && !isStrafing) {
			double relLat = (candX - entityX) * rightX + (candZ - entityZ) * rightZ;
			if (isRight && relLat < MIN_FOOT_SEPARATION_HALF) {
				double push = MIN_FOOT_SEPARATION_HALF - relLat;
				double px = candX + rightX * push;
				double pz = candZ + rightZ * push;
				if (!Double.isNaN(this.groundProbe.sampleGroundY(level, px, predictedY, pz, dynStepUp, dynStepDown))) {
					candX = px;
					candZ = pz;
				}
			} else if (!isRight && relLat > -MIN_FOOT_SEPARATION_HALF) {
				double push = -MIN_FOOT_SEPARATION_HALF - relLat;
				double px = candX + rightX * push;
				double pz = candZ + rightZ * push;
				if (!Double.isNaN(this.groundProbe.sampleGroundY(level, px, predictedY, pz, dynStepUp, dynStepDown))) {
					candX = px;
					candZ = pz;
				}
			}
		}

		double hitY = this.groundProbe.sampleGroundY(level, candX, predictedY, candZ, dynStepUp, dynStepDown);

		// Slackline edge walking: if the full forward stride fell slightly off the side of a block,
		// IMMEDIATELY pull it sideways onto the solid block AHEAD (one foot right in front of the other!)
		// instead of retreating back to curRest and dragging the leg.
		if (Double.isNaN(hitY) && findNearestSolidBlockLip(level, candX, predictedY, candZ, 0.50)) {
			candX = this.foundEdgeX;
			candZ = this.foundEdgeZ;
			hitY = this.foundEdgeY;
		}
		if (Double.isNaN(hitY) && (Math.abs(leadX) > 0.04f || Math.abs(leadZ) > 0.04f)) {
			candX = futureRestX + leadX * 0.45f;
			candZ = futureRestZ + leadZ * 0.45f;
			hitY = this.groundProbe.sampleGroundY(level, candX, predictedY, candZ, dynStepUp, dynStepDown);
			if (Double.isNaN(hitY) && findNearestSolidBlockLip(level, candX, predictedY, candZ, 0.50)) {
				candX = this.foundEdgeX;
				candZ = this.foundEdgeZ;
				hitY = this.foundEdgeY;
			}
		}
		if (Double.isNaN(hitY)) {
			candX = futureRestX;
			candZ = futureRestZ;
			hitY = this.groundProbe.sampleGroundY(level, candX, predictedY, candZ, dynStepUp, dynStepDown);
			if (Double.isNaN(hitY) && findNearestSolidBlockLip(level, candX, predictedY, candZ, 0.55)) {
				candX = this.foundEdgeX;
				candZ = this.foundEdgeZ;
				hitY = this.foundEdgeY;
			}
		}
		if (Double.isNaN(hitY)) {
			candX = curRestX;
			candZ = curRestZ;
			hitY = this.groundProbe.sampleGroundY(level, candX, entityY, candZ, MAX_STEP_UP, MAX_STEP_DOWN);
		}
		if (Double.isNaN(hitY)) {
			if (findNearestSolidBlockLip(level, candX, entityY, candZ, 0.60)) {
				candX = this.foundEdgeX;
				candZ = this.foundEdgeZ;
				hitY = this.foundEdgeY;
			} else if (hasSneakEdgeLip) {
				candX = edgeLipX;
				candZ = edgeLipZ;
				hitY = edgeLipY;
			} else if (findNearestSolidBlockLip(level, entityX, entityY, entityZ, 0.65)) {
				candX = this.foundEdgeX;
				candZ = this.foundEdgeZ;
				hitY = this.foundEdgeY;
			}
		}

		// Center landing foot cleanly onto stair/slab flat treads instead of perching on a step nosing/edge
		if (!Double.isNaN(hitY) && level != null) {
			int bx = Mth.floor(candX);
			int by = Mth.floor(hitY - 0.02);
			int bz = Mth.floor(candZ);
			this.edgePos.set(bx, by, bz);
			BlockState landingState = level.getBlockState(this.edgePos);
			if (landingState.getBlock() instanceof StairBlock || landingState.getBlock() instanceof SlabBlock) {
				double lx = candX - bx;
				double lz = candZ - bz;
				// Gently nudge away from 0.0 / 0.5 / 1.0 stair nosing boundaries toward the nearest flat tread center (0.25 or 0.75)
				double targetLx = lx < 0.5 ? 0.25 : 0.75;
				double targetLz = lz < 0.5 ? 0.25 : 0.75;
				double refX = bx + Mth.lerp(0.55, lx, targetLx);
				double refZ = bz + Mth.lerp(0.55, lz, targetLz);
				double refY = this.groundProbe.sampleGroundY(level, refX, hitY, refZ, 0.15, 0.15);
				if (!Double.isNaN(refY) && Math.abs(refY - hitY) < 0.05) {
					candX = refX;
					candZ = refZ;
					hitY = refY;
				}
			}
		}

		// Clean edge-case fallback: if truly over void with no ground found, rest at entityY - 0.16 (never float above!)
		boolean overLedge = Double.isNaN(hitY);
		double finalY = overLedge ? (entityY - 0.16) : hitY;

		double startX = isRight ? this.rightStartX : this.leftStartX;
		double startY = isRight ? this.rightStartY : this.leftStartY;
		double startZ = isRight ? this.rightStartZ : this.leftStartZ;
		double midRefY = Math.max(Math.max(entityY, predictedY), finalY);
		double mid1X = Mth.lerp(0.38, startX, candX);
		double mid1Z = Mth.lerp(0.38, startZ, candZ);
		double mid2X = Mth.lerp(0.68, startX, candX);
		double mid2Z = Mth.lerp(0.68, startZ, candZ);
		double mid1Y = this.groundProbe.sampleGroundY(level, mid1X, midRefY, mid1Z, dynStepUp, MAX_STEP_DOWN);
		double mid2Y = this.groundProbe.sampleGroundY(level, mid2X, midRefY, mid2Z, dynStepUp, MAX_STEP_DOWN);
		double midObstacle = Math.max(startY, finalY);
		if (!Double.isNaN(mid1Y) && mid1Y > midObstacle) {
			midObstacle = mid1Y;
		}
		if (!Double.isNaN(mid2Y) && mid2Y > midObstacle) {
			midObstacle = mid2Y;
		}

		if (isRight) {
			this.rightTargetX = candX;
			this.rightTargetY = finalY;
			this.rightTargetZ = candZ;
			this.rightMidObstacleY = midObstacle;
			this.rightOverLedge = overLedge;
		} else {
			this.leftTargetX = candX;
			this.leftTargetY = finalY;
			this.leftTargetZ = candZ;
			this.leftMidObstacleY = midObstacle;
			this.leftOverLedge = overLedge;
		}
	}

	private void advanceRightSwing(float horizSpeed, float sprintBlend, float gaitSnappiness, float forwardX, float forwardZ, float rightX, float rightZ, boolean isStrafing, float extraLiftBlocks, float dt) {
		this.rightSwingProgress += dt / this.rightSwingDuration;

		if (this.rightSwingProgress >= 1.0f) {
			this.rightSwingProgress = 1.0f;
			this.rightSwinging = false;
			this.rightWorldX = this.rightTargetX;
			this.rightWorldY = this.rightTargetY;
			this.rightWorldZ = this.rightTargetZ;
			if (!this.rightOverLedge) {
				this.rightJustPlanted = true;
				this.lastPlantImpact = clamp(0.32f + horizSpeed * 0.16f, 0.32f, 1.0f);
			}
			return;
		}

		float t = this.rightSwingProgress;
		float s = sculptSwingProgress(t, gaitSnappiness);
		float arcProfile = sculptSwingArc(t, gaitSnappiness);
		if (isStrafing) {
			// During lateral crossover, push the front-lane leg slightly further forward and the back-lane leg
			// slightly further back at mid-pass so the crossing legs never overlap!
			float laneSign = this.strafeRightInFront ? 1.0f : -1.0f;
			float fwdClearance = 0.045f * laneSign * arcProfile;
			this.rightWorldX = Mth.lerp(s, this.rightStartX, this.rightTargetX) + forwardX * fwdClearance;
			this.rightWorldZ = Mth.lerp(s, this.rightStartZ, this.rightTargetZ) + forwardZ * fwdClearance;
		} else {
			float lateralClearance = (0.075f + 0.045f * sprintBlend) * arcProfile * clamp(horizSpeed / 2.2f, 0.0f, 1.0f);
			this.rightWorldX = Mth.lerp(s, this.rightStartX, this.rightTargetX) + rightX * lateralClearance;
			this.rightWorldZ = Mth.lerp(s, this.rightStartZ, this.rightTargetZ) + rightZ * lateralClearance;
		}

		double baseLinearY = Mth.lerp(s, this.rightStartY, this.rightTargetY);
		double stepRise = Math.max(0.0, this.rightMidObstacleY - baseLinearY);
		double clearance = 0.14 + clamp(horizSpeed * 0.025f, 0.0f, 0.14f) + sprintBlend * 0.08f + extraLiftBlocks + stepRise * 1.05;
		this.rightWorldY = baseLinearY + arcProfile * clearance;
	}

	private void advanceLeftSwing(float horizSpeed, float sprintBlend, float gaitSnappiness, float forwardX, float forwardZ, float rightX, float rightZ, boolean isStrafing, float extraLiftBlocks, float dt) {
		this.leftSwingProgress += dt / this.leftSwingDuration;

		if (this.leftSwingProgress >= 1.0f) {
			this.leftSwingProgress = 1.0f;
			this.leftSwinging = false;
			this.leftWorldX = this.leftTargetX;
			this.leftWorldY = this.leftTargetY;
			this.leftWorldZ = this.leftTargetZ;
			if (!this.leftOverLedge) {
				this.leftJustPlanted = true;
				this.lastPlantImpact = clamp(0.32f + horizSpeed * 0.16f, 0.32f, 1.0f);
			}
			return;
		}

		float t = this.leftSwingProgress;
		float s = sculptSwingProgress(t, gaitSnappiness);
		float arcProfile = sculptSwingArc(t, gaitSnappiness);
		if (isStrafing) {
			float laneSign = this.strafeRightInFront ? -1.0f : 1.0f;
			float fwdClearance = 0.045f * laneSign * arcProfile;
			this.leftWorldX = Mth.lerp(s, this.leftStartX, this.leftTargetX) + forwardX * fwdClearance;
			this.leftWorldZ = Mth.lerp(s, this.leftStartZ, this.leftTargetZ) + forwardZ * fwdClearance;
		} else {
			float lateralClearance = (0.075f + 0.045f * sprintBlend) * arcProfile * clamp(horizSpeed / 2.2f, 0.0f, 1.0f);
			this.leftWorldX = Mth.lerp(s, this.leftStartX, this.leftTargetX) - rightX * lateralClearance;
			this.leftWorldZ = Mth.lerp(s, this.leftStartZ, this.leftTargetZ) - rightZ * lateralClearance;
		}

		double baseLinearY = Mth.lerp(s, this.leftStartY, this.leftTargetY);
		double stepRise = Math.max(0.0, this.leftMidObstacleY - baseLinearY);
		double clearance = 0.14 + clamp(horizSpeed * 0.025f, 0.0f, 0.14f) + sprintBlend * 0.08f + extraLiftBlocks + stepRise * 1.05;
		this.leftWorldY = baseLinearY + arcProfile * clearance;
	}

	/**
	 * Strictly monotonic asymmetric swing progression: fast liftoff, brief hang near the apex,
	 * and a crisp, decisive plant with exact endpoints {@code f(0) = 0} and {@code f(1) = 1}.
	 */
	public static float sculptSwingProgress(float t, float snappiness) {
		float tc = clamp(t, 0.0f, 1.0f);
		// Derivative: 1 + 2*PI*a*cos(2*PI*t) >= 1 - 2*PI*0.115 > 0.27 > 0 (strictly monotonic)
		float a = clamp((snappiness - 0.5f) * 0.075f, 0.0f, 0.115f);
		return clamp(tc + a * Mth.sin(Mth.TWO_PI * tc), 0.0f, 1.0f);
	}

	/**
	 * Asymmetric vertical clearance arc: fast early lift peaking before mid-swing, slight hang,
	 * and crisp descent to {@code 0.0f} at {@code t = 0} and {@code t = 1}.
	 */
	public static float sculptSwingArc(float t, float snappiness) {
		float tc = clamp(t, 0.0f, 1.0f);
		float warp = clamp(0.18f * snappiness, 0.08f, 0.36f);
		float u = clamp(tc + tc * (1.0f - tc) * warp, 0.0f, 1.0f);
		return Mth.sin(u * Mth.PI);
	}

	/**
	 * High-traction braking guard: if the player stops or cuts direction mid-swing, smoothly pull
	 * the swing's landing target back within realistic reach of the current body so feet never
	 * overshoot 1 block away like sliding on ice (while still finishing the swing cleanly).
	 */
	private void clampActiveRightTargetForBraking(
		Level level,
		double entityX,
		double entityY,
		double entityZ,
		double restRX,
		double restRZ,
		float rightX,
		float rightZ,
		float velX,
		float velZ,
		float horizSpeed,
		float maxTetherDist,
		boolean isStrafing,
		float dt
	) {
		float remTime = Math.max(0.0f, (1.0f - this.rightSwingProgress) * this.rightSwingDuration);
		double anchorX = restRX + velX * remTime * 0.95;
		double anchorZ = restRZ + velZ * remTime * 0.95;
		double dx = this.rightTargetX - anchorX;
		double dz = this.rightTargetZ - anchorZ;
		double distSq = dx * dx + dz * dz;
		float allowedReach = clamp(0.26f + horizSpeed * 0.115f, 0.26f, maxTetherDist);
		boolean adjusted = false;
		if (distSq > allowedReach * allowedReach) {
			double inv = allowedReach / Math.sqrt(distSq);
			double clampedX = anchorX + dx * inv;
			double clampedZ = anchorZ + dz * inv;
			float pull = clamp(dt * 18.0f, 0.0f, 1.0f);
			this.rightTargetX = Mth.lerp(pull, this.rightTargetX, clampedX);
			this.rightTargetZ = Mth.lerp(pull, this.rightTargetZ, clampedZ);
			adjusted = true;
		}
		if (!isStrafing) {
			double relLat = (this.rightTargetX - entityX) * rightX + (this.rightTargetZ - entityZ) * rightZ;
			if (relLat < MIN_FOOT_SEPARATION_HALF) {
				double push = MIN_FOOT_SEPARATION_HALF - relLat;
				double pushedX = this.rightTargetX + rightX * push;
				double pushedZ = this.rightTargetZ + rightZ * push;
				// Never push a foot off a block ledge into the void just for lateral separation!
				if (!Double.isNaN(this.groundProbe.sampleGroundY(level, pushedX, entityY, pushedZ, MAX_STEP_UP, MAX_STEP_DOWN))) {
					this.rightTargetX = pushedX;
					this.rightTargetZ = pushedZ;
					adjusted = true;
				}
			}
		}
		if (adjusted) {
			double gy = this.groundProbe.sampleGroundY(level, this.rightTargetX, entityY, this.rightTargetZ, MAX_STEP_UP, MAX_STEP_DOWN);
			if (!Double.isNaN(gy)) {
				this.rightTargetY = gy;
				this.rightOverLedge = false;
			} else if (findNearestSolidBlockLip(level, this.rightTargetX, entityY, this.rightTargetZ, 0.55)) {
				this.rightTargetX = this.foundEdgeX;
				this.rightTargetY = this.foundEdgeY;
				this.rightTargetZ = this.foundEdgeZ;
				this.rightOverLedge = false;
			}
		}
	}

	private void clampActiveLeftTargetForBraking(
		Level level,
		double entityX,
		double entityY,
		double entityZ,
		double restLX,
		double restLZ,
		float rightX,
		float rightZ,
		float velX,
		float velZ,
		float horizSpeed,
		float maxTetherDist,
		boolean isStrafing,
		float dt
	) {
		float remTime = Math.max(0.0f, (1.0f - this.leftSwingProgress) * this.leftSwingDuration);
		double anchorX = restLX + velX * remTime * 0.95;
		double anchorZ = restLZ + velZ * remTime * 0.95;
		double dx = this.leftTargetX - anchorX;
		double dz = this.leftTargetZ - anchorZ;
		double distSq = dx * dx + dz * dz;
		float allowedReach = clamp(0.26f + horizSpeed * 0.115f, 0.26f, maxTetherDist);
		boolean adjusted = false;
		if (distSq > allowedReach * allowedReach) {
			double inv = allowedReach / Math.sqrt(distSq);
			double clampedX = anchorX + dx * inv;
			double clampedZ = anchorZ + dz * inv;
			float pull = clamp(dt * 18.0f, 0.0f, 1.0f);
			this.leftTargetX = Mth.lerp(pull, this.leftTargetX, clampedX);
			this.leftTargetZ = Mth.lerp(pull, this.leftTargetZ, clampedZ);
			adjusted = true;
		}
		if (!isStrafing) {
			double relLat = (this.leftTargetX - entityX) * rightX + (this.leftTargetZ - entityZ) * rightZ;
			if (relLat > -MIN_FOOT_SEPARATION_HALF) {
				double push = -MIN_FOOT_SEPARATION_HALF - relLat;
				double pushedX = this.leftTargetX + rightX * push;
				double pushedZ = this.leftTargetZ + rightZ * push;
				// Never push a foot off a block ledge into the void just for lateral separation!
				if (!Double.isNaN(this.groundProbe.sampleGroundY(level, pushedX, entityY, pushedZ, MAX_STEP_UP, MAX_STEP_DOWN))) {
					this.leftTargetX = pushedX;
					this.leftTargetZ = pushedZ;
					adjusted = true;
				}
			}
		}
		if (adjusted) {
			double gy = this.groundProbe.sampleGroundY(level, this.leftTargetX, entityY, this.leftTargetZ, MAX_STEP_UP, MAX_STEP_DOWN);
			if (!Double.isNaN(gy)) {
				this.leftTargetY = gy;
				this.leftOverLedge = false;
			} else if (findNearestSolidBlockLip(level, this.leftTargetX, entityY, this.leftTargetZ, 0.55)) {
				this.leftTargetX = this.foundEdgeX;
				this.leftTargetY = this.foundEdgeY;
				this.leftTargetZ = this.foundEdgeZ;
				this.leftOverLedge = false;
			}
		}
	}

	private void clampTetherAndHeightRight(
		Level level,
		double entityY,
		double restRX,
		double restRZ,
		float rightX,
		float rightZ,
		float maxTetherDist,
		float maxLateralTetherDist,
		boolean hasSneakEdgeLip,
		double edgeLipX,
		double edgeLipY,
		double edgeLipZ
	) {
		double dx = this.rightWorldX - restRX;
		double dz = this.rightWorldZ - restRZ;
		double lateral = dx * rightX + dz * rightZ;
		boolean clamped = false;
		if (Math.abs(lateral) > maxLateralTetherDist) {
			double excess = lateral - Math.copySign(maxLateralTetherDist, lateral);
			dx -= rightX * excess;
			dz -= rightZ * excess;
			clamped = true;
		}
		double distSq = dx * dx + dz * dz;
		if (distSq > maxTetherDist * maxTetherDist) {
			double inv = maxTetherDist / Math.sqrt(distSq);
			dx *= inv;
			dz *= inv;
			clamped = true;
		}
		if (clamped) {
			this.rightWorldX = restRX + dx;
			this.rightWorldZ = restRZ + dz;
			double gy = this.groundProbe.sampleGroundY(level, this.rightWorldX, entityY, this.rightWorldZ, MAX_STEP_UP, MAX_STEP_DOWN);
			if (Double.isNaN(gy)) {
				if (findNearestSolidBlockLip(level, this.rightWorldX, entityY, this.rightWorldZ, 0.42)) {
					this.rightWorldX = this.foundEdgeX;
					this.rightWorldY = this.foundEdgeY;
					this.rightWorldZ = this.foundEdgeZ;
					this.rightOverLedge = false;
				} else if (hasSneakEdgeLip) {
					this.rightWorldX = edgeLipX;
					this.rightWorldY = edgeLipY;
					this.rightWorldZ = edgeLipZ;
					this.rightOverLedge = false;
				} else {
					this.rightOverLedge = true;
					this.rightWorldY = entityY - 0.16;
				}
			} else {
				this.rightOverLedge = false;
				this.rightWorldY = gy;
			}
		} else if (this.rightOverLedge) {
			if (findNearestSolidBlockLip(level, this.rightWorldX, entityY, this.rightWorldZ, 0.42)) {
				this.rightWorldX = this.foundEdgeX;
				this.rightWorldY = this.foundEdgeY;
				this.rightWorldZ = this.foundEdgeZ;
				this.rightOverLedge = false;
			} else if (hasSneakEdgeLip) {
				this.rightWorldX = edgeLipX;
				this.rightWorldY = edgeLipY;
				this.rightWorldZ = edgeLipZ;
				this.rightOverLedge = false;
			} else {
				this.rightWorldY = entityY - 0.16;
			}
		}
	}

	private void clampTetherAndHeightLeft(
		Level level,
		double entityY,
		double restLX,
		double restLZ,
		float rightX,
		float rightZ,
		float maxTetherDist,
		float maxLateralTetherDist,
		boolean hasSneakEdgeLip,
		double edgeLipX,
		double edgeLipY,
		double edgeLipZ
	) {
		double dx = this.leftWorldX - restLX;
		double dz = this.leftWorldZ - restLZ;
		double lateral = dx * rightX + dz * rightZ;
		boolean clamped = false;
		if (Math.abs(lateral) > maxLateralTetherDist) {
			double excess = lateral - Math.copySign(maxLateralTetherDist, lateral);
			dx -= rightX * excess;
			dz -= rightZ * excess;
			clamped = true;
		}
		double distSq = dx * dx + dz * dz;
		if (distSq > maxTetherDist * maxTetherDist) {
			double inv = maxTetherDist / Math.sqrt(distSq);
			dx *= inv;
			dz *= inv;
			clamped = true;
		}
		if (clamped) {
			this.leftWorldX = restLX + dx;
			this.leftWorldZ = restLZ + dz;
			double gy = this.groundProbe.sampleGroundY(level, this.leftWorldX, entityY, this.leftWorldZ, MAX_STEP_UP, MAX_STEP_DOWN);
			if (Double.isNaN(gy)) {
				if (findNearestSolidBlockLip(level, this.leftWorldX, entityY, this.leftWorldZ, 0.42)) {
					this.leftWorldX = this.foundEdgeX;
					this.leftWorldY = this.foundEdgeY;
					this.leftWorldZ = this.foundEdgeZ;
					this.leftOverLedge = false;
				} else if (hasSneakEdgeLip) {
					this.leftWorldX = edgeLipX;
					this.leftWorldY = edgeLipY;
					this.leftWorldZ = edgeLipZ;
					this.leftOverLedge = false;
				} else {
					this.leftOverLedge = true;
					this.leftWorldY = entityY - 0.16;
				}
			} else {
				this.leftOverLedge = false;
				this.leftWorldY = gy;
			}
		} else if (this.leftOverLedge) {
			if (findNearestSolidBlockLip(level, this.leftWorldX, entityY, this.leftWorldZ, 0.42)) {
				this.leftWorldX = this.foundEdgeX;
				this.leftWorldY = this.foundEdgeY;
				this.leftWorldZ = this.foundEdgeZ;
				this.leftOverLedge = false;
			} else if (hasSneakEdgeLip) {
				this.leftWorldX = edgeLipX;
				this.leftWorldY = edgeLipY;
				this.leftWorldZ = edgeLipZ;
				this.leftOverLedge = false;
			} else {
				this.leftWorldY = entityY - 0.16;
			}
		}
	}

	private static float computeSwingDuration(
		float horizSpeed,
		float strideAhead,
		boolean isCrouching,
		float extraLiftBlocks
	) {
		float base;
		if (horizSpeed > 0.35f && strideAhead > 0.05f) {
			base = (2.0f * strideAhead) / horizSpeed;
		} else {
			base = isCrouching ? 0.26f : 0.23f;
		}
		float wadeSlowdown = extraLiftBlocks * 0.20f;
		return clamp(base + wadeSlowdown, 0.14f, 0.28f);
	}

	private static float clamp(float value, float min, float max) {
		return value < min ? min : (value > max ? max : value);
	}
}
