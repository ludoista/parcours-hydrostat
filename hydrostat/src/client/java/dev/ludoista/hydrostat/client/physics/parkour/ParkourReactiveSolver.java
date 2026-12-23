package dev.ludoista.hydrostat.client.physics.parkour;

import dev.ludoista.hydrostat.client.physics.parkour.BarPoleChoreographer;
import dev.ludoista.hydrostat.client.physics.parkour.DiveVaultChoreographer;
import dev.ludoista.hydrostat.client.physics.parkour.RollUnderChoreographer;
import dev.ludoista.hydrostat.client.physics.parkour.SlidePoseChoreographer;
import dev.ludoista.hydrostat.client.physics.parkour.WallRunChoreographer;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import dev.ludoista.hydrostat.client.physics.locomotion.ClimbPoseHelper;
import dev.ludoista.hydrostat.client.physics.math.CriticallyDampedSpring;
import dev.ludoista.hydrostat.client.physics.math.HydrostatMath;
import dev.ludoista.hydrostat.client.physics.math.MuscleJoint;
import dev.ludoista.hydrostat.client.physics.math.PoseInertializer;

/**
 * Zero-allocation, timeline-free reactive 3rd-person solver for Parcours live signals:
 * <ul>
 *   <li>Flow momentum ({@code 0..1}) driving athletic sprint posture and stride energy</li>
 *   <li>Critically damped vertical step-up absorption (eliminating visual pop when {@code maxUpStep} lifts the hitbox)</li>
 *   <li>World-space hand-pivot IK anchored directly to the real {@code VoxelShape} surface (unilateral or bilateral Kong/Cat)</li>
 *   <li>Distinct biomechanics for {@code STEP}, {@code SPEED}, {@code LAZY}, {@code KONG} (with Kong-Pre leg projection),
 *       and {@code CAT_HANG} / {@code CAT_LEAP} / {@code CAT_CLIMB}</li>
 * </ul>
 * Never uses rigid {@code 0..1} maneuver timelines; weights respond immediately to physical reach,
 * forward progression, and posture state, delegating smooth exits to {@link PoseInertializer}.
 */
public final class ParkourReactiveSolver {
	public static final int VAULT_NONE = 0;
	public static final int VAULT_STEP = 1;
	public static final int VAULT_SPEED = 2;
	public static final int VAULT_LAZY = 3;
	public static final int VAULT_KONG = 4;

	public static final int CAT_NONE = 0;
	public static final int CAT_HANGING = 1;
	public static final int CAT_CLIMBING = 2;

	public static final int MODE_NONE = 0;
	public static final int MODE_SLIDE = 1;
	public static final int MODE_ROLL = 2;
	public static final int MODE_UNDERBAR = 3;
	public static final int MODE_POLE_SPIN = 4;
	public static final int MODE_POLE_HOLD = 5;
	public static final int MODE_CEILING_GRIP = 6;
	public static final int MODE_WALL_RUN = 7;
	public static final int MODE_DIVE_VAULT = 8;
	public static final int FLAG_ROLL_FROM_DIVE = 1 << 3;
	public static final int FLAG_DIVE_SKIM = 1 << 4;

	private static final float BLOCKS_TO_PX = 16.0f;
	private static final float SHOULDER_SIDE_BLOCKS = 5.0f / 16.0f;
	private static final float STANDING_SHOULDER_Y = 1.375f;
	private static final float COMPACT_SHOULDER_Y = 0.72f;
	private static final float MAX_HAND_REACH_BLOCKS = 0.96f;
	private static final float MAX_HAND_REACH_SQ = MAX_HAND_REACH_BLOCKS * MAX_HAND_REACH_BLOCKS;
	private static final float MAX_ANCHOR_AGE_SEC = 0.65f;
	private static final double KONG_HAND_HALF_SPAN = 0.26;
	private static final double CAT_HAND_HALF_SPAN = 0.25;

	// Live signals from Parcours (all primitives)
	private float flow;
	private boolean compactPosture;
	private float compactBlend;
	private boolean prevCompactOrVault;

	// Critically damped vertical step-up absorption (in blocks; >0 pushes visual model down to absorb upward step)
	private final CriticallyDampedSpring stepAbsorbSpring = new CriticallyDampedSpring();

	// Live world-space hand anchor & vault taxonomy
	private boolean anchorActive;
	private int vaultType = VAULT_NONE;
	private int handSide = 1; // -1 = left, +1 = right, 0 = bilateral (KONG)
	private double anchorX;
	private double anchorY;
	private double anchorZ;
	private double obstacleTopY;
	private float faceNormalX;
	private float faceNormalZ;
	private float anchorAgeSec;
	private float vaultWeight;
	private float handIkWeight;
	private float rightHandIkWeight;
	private float leftHandIkWeight;

	// Airborne Kong-Pre landing preparation state (active after bilateral hands release while still airborne)
	private boolean kongAirbornePrep;
	private float kongAirPrepWeight;

	// Cat Hang / Cat Leap / Ledge Traverse / Climb-Up live state
	private int catState = CAT_NONE;
	private double catAnchorX;
	private double catAnchorY;
	private double catAnchorZ;
	private float catFaceNormalX;
	private float catFaceNormalZ;
	private float catTraverseSpeed;
	private float catTraverseSpeedSmooth;
	private float catTraversePhase;
	private boolean catClimbRightLead = true;
	private float catWeight;
	private float catClimbWeight;
	private final CriticallyDampedSpring catImpactSpring = new CriticallyDampedSpring();
	private float catSmoothHeadYawRad;
	private boolean catHeadYawInit;

	// Airborne Wall Kick (Tic-Tac) transient impulse (~0.16s, dissolved via PoseInertializer)
	private static final float WALL_KICK_DURATION_SEC = 0.16f;
	private float wallKickTimer;
	private float wallKickWeight;
	private int wallKickLegSide = 1; // +1 = right leg against wall, -1 = left leg
	private boolean wallKickPulsePending;

	// Modular maneuver choreographers (dedicated subpackage, zero allocation)
	private final SlidePoseChoreographer slideChoreographer = new SlidePoseChoreographer();
	private final RollUnderChoreographer rollUnderChoreographer = new RollUnderChoreographer();
	private final BarPoleChoreographer barPoleChoreographer = new BarPoleChoreographer();
	private final WallRunChoreographer wallRunChoreographer = new WallRunChoreographer();
	private final DiveVaultChoreographer diveVaultChoreographer = new DiveVaultChoreographer();
	private float vanillaHeadPitchRad;
	private float vanillaRightArmXRot;
	private float vanillaLeftArmXRot;
	private float vanillaRightLegXRot;
	private float vanillaLeftLegXRot;
	private float liveCeilingClearance = 3.0f;
	private double prevEntityX;
	private double prevEntityZ;
	private boolean hasPrevEntityPos;

	// Pre-allocated shared ladder/spotting scratch holders (zero allocation)
	private final ClimbPoseHelper.ArmIkResult climbArmOut = new ClimbPoseHelper.ArmIkResult();
	private final ClimbPoseHelper.SpottingResult spottingOut = new ClimbPoseHelper.SpottingResult();

	// Scratch IK outputs (zero allocation)
	private float solvedIkXRot;
	private float solvedIkZRot;
	private float solvedIkZOffPx;
	private float solvedIkWeight;

	// Solved additive outputs (read by HydrostatEntityState#bakeDeltas)
	public float activeWeight;
	public float stepAbsorbYPx;

	public float bodyXRot;
	public float bodyYRot;
	public float bodyZRot;
	public float bodyXOffsetPx;
	public float bodyYOffsetPx;
	public float bodyZOffsetPx;

	public float headXRot;
	public float headYRot;
	public float headZRot;
	public float headXOffsetPx;
	public float headYOffsetPx;
	public float headZOffsetPx;

	public float rightArmXRot;
	public float rightArmZRot;
	public float rightArmXOffsetPx;
	public float rightArmYOffsetPx;
	public float rightArmZOffsetPx;
	public float rightArmOverrideWeight;

	public float leftArmXRot;
	public float leftArmZRot;
	public float leftArmXOffsetPx;
	public float leftArmYOffsetPx;
	public float leftArmZOffsetPx;
	public float leftArmOverrideWeight;
	public boolean hasExplicitArmOffsets;
	public boolean preCancelledVanilla;

	public float rightLegXRot;
	public float rightLegYRot;
	public float rightLegZRot;
	public float rightLegXOffsetPx;
	public float rightLegYOffsetPx;
	public float rightLegZOffsetPx;
	public float leftLegXRot;
	public float leftLegYRot;
	public float leftLegZRot;
	public float leftLegXOffsetPx;
	public float leftLegYOffsetPx;
	public float leftLegZOffsetPx;
	public float legOverrideWeight;

	/** True on the frame a vault/compact/cat engagement or release should trigger PoseInertializer. */
	public boolean transitionTriggered;
	/** Requested PoseInertializer transition duration (seconds) when {@link #transitionTriggered} is true. */
	public float transitionDuration;

	public void submitFlowState(float flow, boolean compactPosture) {
		this.flow = clamp(flow, 0.0f, 1.40f);
		this.compactPosture = compactPosture;
	}

	public void submitStepAbsorption(float stepDeltaY) {
		if (!Float.isFinite(stepDeltaY) || Math.abs(stepDeltaY) <= 0.02f) {
			return;
		}
		float clamped = clamp(stepDeltaY, -0.80f, 1.60f);
		this.stepAbsorbSpring.snap(clamp(this.stepAbsorbSpring.value + clamped, -0.85f, 1.65f));
	}

	public void submitHandAnchor(
		boolean active,
		int handSide,
		double anchorX,
		double anchorY,
		double anchorZ,
		double obstacleTopY,
		boolean passThrough
	) {
		submitHandAnchor(
			active,
			handSide,
			anchorX,
			anchorY,
			anchorZ,
			obstacleTopY,
			passThrough,
			active ? (passThrough ? VAULT_SPEED : VAULT_STEP) : VAULT_NONE,
			0.0f,
			0.0f
		);
	}

	public void submitHandAnchor(
		boolean active,
		int handSide,
		double anchorX,
		double anchorY,
		double anchorZ,
		double obstacleTopY,
		boolean passThrough,
		int vaultTypeOrdinal,
		float faceNormalX,
		float faceNormalZ
	) {
		if (active) {
			int resolvedType = (vaultTypeOrdinal >= VAULT_STEP && vaultTypeOrdinal <= VAULT_KONG)
				? vaultTypeOrdinal
				: (passThrough ? VAULT_SPEED : VAULT_STEP);
			boolean newEngagement = !this.anchorActive || this.vaultType != resolvedType;
			this.anchorActive = true;
			this.vaultType = resolvedType;
			this.handSide = resolvedType == VAULT_KONG ? 0 : (handSide < 0 ? -1 : 1);
			this.anchorX = anchorX;
			this.anchorY = anchorY;
			this.anchorZ = anchorZ;
			this.obstacleTopY = obstacleTopY;
			this.faceNormalX = Float.isFinite(faceNormalX) ? faceNormalX : 0.0f;
			this.faceNormalZ = Float.isFinite(faceNormalZ) ? faceNormalZ : 0.0f;
			if (newEngagement) {
				this.anchorAgeSec = 0.0f;
				this.kongAirbornePrep = false;
			}
		} else {
			if (this.anchorActive && this.vaultType == VAULT_KONG) {
				this.kongAirbornePrep = true;
			}
			this.anchorActive = false;
		}
	}

	public void submitWallHangState(
		int catStateOrdinal,
		float impactIntensity,
		double anchorX,
		double anchorY,
		double anchorZ,
		float faceNormalX,
		float faceNormalZ
	) {
		submitWallHangState(
			catStateOrdinal, impactIntensity, anchorX, anchorY, anchorZ, faceNormalX, faceNormalZ, 0.0f
		);
	}

	public void submitWallHangState(
		int catStateOrdinal,
		float impactIntensity,
		double anchorX,
		double anchorY,
		double anchorZ,
		float faceNormalX,
		float faceNormalZ,
		float traverseSpeed
	) {
		int nextState = (catStateOrdinal >= CAT_NONE && catStateOrdinal <= CAT_CLIMBING) ? catStateOrdinal : CAT_NONE;
		if (nextState == CAT_HANGING && this.catState != CAT_HANGING) {
			// Inject critically damped downward compression proportional to Cat Leap impact
			float clampedImpact = clamp(impactIntensity, 0.0f, 1.0f);
			if (clampedImpact > 0.08f) {
				this.catImpactSpring.snap(clampedImpact * 5.2f);
			}
			this.anchorActive = false;
			this.kongAirbornePrep = false;
			this.wallKickTimer = 0.0f;
			this.wallKickWeight = 0.0f;
			this.catTraversePhase = 0.0f;
			this.catHeadYawInit = false;
		}
		if (nextState == CAT_CLIMBING && this.catState != CAT_CLIMBING) {
			this.catClimbRightLead = !this.catClimbRightLead;
		}
		this.catState = nextState;
		this.catTraverseSpeed = (nextState == CAT_HANGING && Float.isFinite(traverseSpeed))
			? clamp(traverseSpeed, -4.0f, 4.0f)
			: 0.0f;
		if (nextState != CAT_NONE) {
			this.catAnchorX = anchorX;
			this.catAnchorY = anchorY;
			this.catAnchorZ = anchorZ;
			this.catFaceNormalX = Float.isFinite(faceNormalX) ? faceNormalX : 0.0f;
			this.catFaceNormalZ = Float.isFinite(faceNormalZ) ? faceNormalZ : 0.0f;
		}
	}

	/**
	 * Submits a transient airborne Wall Kick (Tic-Tac) impulse.
	 * Rapidly extends the wall-side leg against the kicked face and tilts the torso outward,
	 * then dissolves cleanly via {@link PoseInertializer} over ~0.16s.
	 */
	public void submitWallKick(float normalX, float normalZ, int kickLegSide) {
		this.wallKickLegSide = kickLegSide < 0 ? -1 : 1;
		this.wallKickTimer = WALL_KICK_DURATION_SEC;
		this.wallKickWeight = 1.0f;
		this.wallKickPulsePending = true;
	}

	/**
	 * Routes generic modular parkour maneuver signals (Slide, Roll, Underbar, Pole, etc.) to dedicated choreographers.
	 */
	public void setVanillaHeadPitchRad(float pitchRad) {
		this.vanillaHeadPitchRad = Float.isFinite(pitchRad) ? pitchRad : 0.0f;
	}

	public void setVanillaLimbXRot(float rightArmXRot, float leftArmXRot, float rightLegXRot, float leftLegXRot) {
		this.vanillaRightArmXRot = Float.isFinite(rightArmXRot) ? rightArmXRot : 0.0f;
		this.vanillaLeftArmXRot = Float.isFinite(leftArmXRot) ? leftArmXRot : 0.0f;
		this.vanillaRightLegXRot = Float.isFinite(rightLegXRot) ? rightLegXRot : 0.0f;
		this.vanillaLeftLegXRot = Float.isFinite(leftLegXRot) ? leftLegXRot : 0.0f;
	}

	public void setLiveCeilingClearance(float clearanceBlocks) {
		this.liveCeilingClearance = (Float.isFinite(clearanceBlocks) && clearanceBlocks > 0.0f) ? clearanceBlocks : 3.0f;
	}

	public void submitParkourManeuver(
		int modeOrdinal,
		int flags,
		float paramA,
		float paramB,
		float dirX,
		float dirZ,
		double anchorX,
		double anchorY,
		double anchorZ
	) {
		if (modeOrdinal == MODE_SLIDE) {
			this.slideChoreographer.submit(true, paramA, paramB, flags);
			this.rollUnderChoreographer.submitRoll(false, 1);
			this.rollUnderChoreographer.submitUnder(false);
			this.barPoleChoreographer.clear();
			this.wallRunChoreographer.clear();
			this.diveVaultChoreographer.clear();
		} else if (modeOrdinal == MODE_ROLL) {
			this.slideChoreographer.submit(false, 0.0f, 0.0f, 0);
			int side = paramA < 0.0f ? -1 : 1;
			boolean fromDive = (flags & FLAG_ROLL_FROM_DIVE) != 0;
			this.rollUnderChoreographer.submitRoll(true, side, fromDive);
			this.rollUnderChoreographer.submitUnder(false);
			this.barPoleChoreographer.clear();
			this.wallRunChoreographer.clear();
			this.diveVaultChoreographer.clear();
		} else if (modeOrdinal == MODE_UNDERBAR) {
			this.slideChoreographer.submit(false, 0.0f, 0.0f, 0);
			this.rollUnderChoreographer.submitRoll(false, 1);
			boolean hasSill = paramB > 0.0f;
			float progress = Math.abs(paramB) > 1.0e-4f
				? clamp((Math.abs(paramB) - 0.05f) / 0.95f, 0.0f, 1.0f)
				: 0.5f;
			this.rollUnderChoreographer.submitUnder(true, paramA, hasSill, progress);
			this.barPoleChoreographer.clear();
			this.wallRunChoreographer.clear();
			this.diveVaultChoreographer.clear();
		} else if (modeOrdinal == MODE_POLE_SPIN || modeOrdinal == MODE_POLE_HOLD || modeOrdinal == MODE_CEILING_GRIP) {
			this.slideChoreographer.submit(false, 0.0f, 0.0f, 0);
			this.rollUnderChoreographer.submitRoll(false, 1);
			this.rollUnderChoreographer.submitUnder(false);
			this.barPoleChoreographer.submit(modeOrdinal, flags, paramA, paramB, dirX, dirZ, anchorX, anchorY, anchorZ);
			this.wallRunChoreographer.clear();
			this.diveVaultChoreographer.clear();
		} else if (modeOrdinal == MODE_WALL_RUN) {
			this.slideChoreographer.submit(false, 0.0f, 0.0f, 0);
			this.rollUnderChoreographer.submitRoll(false, 1);
			this.rollUnderChoreographer.submitUnder(false);
			this.barPoleChoreographer.clear();
			this.wallRunChoreographer.submit(true, flags, paramA, paramB);
			this.diveVaultChoreographer.clear();
		} else if (modeOrdinal == MODE_DIVE_VAULT) {
			this.slideChoreographer.submit(false, 0.0f, 0.0f, 0);
			this.rollUnderChoreographer.submitRoll(false, 1);
			this.rollUnderChoreographer.submitUnder(false);
			this.barPoleChoreographer.clear();
			this.wallRunChoreographer.clear();
			this.diveVaultChoreographer.submit(true, flags, paramA, paramB);
		} else {
			this.slideChoreographer.submit(false, 0.0f, 0.0f, 0);
			this.rollUnderChoreographer.submitRoll(false, 1);
			this.rollUnderChoreographer.submitUnder(false);
			this.barPoleChoreographer.clear();
			this.wallRunChoreographer.clear();
			this.diveVaultChoreographer.clear();
		}
	}

	public boolean isRollVisualActive() {
		return this.rollUnderChoreographer.isRollActive();
	}

	public float getRollPhase() {
		return this.rollUnderChoreographer.getRollPhase();
	}

	public float getUnderWeight() {
		return this.rollUnderChoreographer.getUnderWeight();
	}

	public float getSlideWeight() {
		return this.slideChoreographer.getWeight();
	}

	public float getBarPoleWeight() {
		return this.barPoleChoreographer.getWeight();
	}

	public float getWallRunWeight() {
		return this.wallRunChoreographer.getWeight();
	}

	public float getDiveVaultWeight() {
		return this.diveVaultChoreographer.getWeight();
	}

	public float getProneGroundWeight() {
		return clamp(Math.max(this.rollUnderChoreographer.getUnderWeight(), this.diveVaultChoreographer.getWeight()), 0.0f, 1.0f);
	}

	public float getSlideRollWeight() {
		return clamp(Math.max(this.slideChoreographer.getWeight(), this.rollUnderChoreographer.isRollActive() ? 1.0f : 0.0f), 0.0f, 1.0f);
	}

	public boolean isSlideActiveOrBlending() {
		return this.slideChoreographer.isActive() || this.slideChoreographer.getWeight() > 0.005f;
	}

	/**
	 * Feeds live relative ground heights and overhead ceiling clearance for procedural Slide biomechanics.
	 */
	public void submitSlideEnvironment(float frontRelY, float backRelY, float ceilingClearanceBlocks) {
		this.slideChoreographer.submitEnvironment(frontRelY, backRelY, ceilingClearanceBlocks);
	}

	public float getLegOverrideWeight() {
		return this.legOverrideWeight;
	}

	public float getFlow() {
		return this.flow;
	}

	public float getCompactBlend() {
		return this.compactBlend;
	}

	public boolean isCompactPosture() {
		return this.compactPosture;
	}

	public boolean isProneOrCompact() {
		return this.compactPosture
			|| this.rollUnderChoreographer.isLowCeilingCrawlActive()
			|| this.rollUnderChoreographer.isUnderExplicitActive()
			|| this.diveVaultChoreographer.isActive();
	}

	public int getVaultType() {
		return this.vaultType;
	}

	public int getCatState() {
		return this.catState;
	}

	public boolean isCatActive() {
		return this.catState != CAT_NONE || this.catWeight > 0.01f || this.catClimbWeight > 0.01f;
	}

	public boolean hasValidCatNormal() {
		return (this.catFaceNormalX * this.catFaceNormalX + this.catFaceNormalZ * this.catFaceNormalZ) > 0.01f;
	}

	public float getCatFaceNormalX() {
		return this.catFaceNormalX;
	}

	public float getCatFaceNormalZ() {
		return this.catFaceNormalZ;
	}

	public float getWallKickWeight() {
		return this.wallKickWeight;
	}

	public float getCatCombinedWeight() {
		return Math.max(this.catWeight, this.catClimbWeight);
	}

	public float getLiveCeilingClearance() {
		return this.liveCeilingClearance;
	}

	public boolean isUnderAxialSpinActive() {
		return this.rollUnderChoreographer.isUnderAxialSpinActive();
	}

	public int getBarPoleRenderMode() {
		return this.barPoleChoreographer.getRenderMode();
	}

	public float getBarPoleClimbPhase() {
		return this.barPoleChoreographer.getClimbPhase();
	}

	public float getBarPoleLegPendulumPitch() {
		return this.barPoleChoreographer.getLegPendulumPitch();
	}

	public float getBarPoleLegPendulumRoll() {
		return this.barPoleChoreographer.getLegPendulumRoll();
	}

	/**
	 * Convenience overload assuming neutral head look relative to the wall for legacy callers.
	 */
	public void step(
		float dt,
		double entityX,
		double entityY,
		double entityZ,
		float fwdX,
		float fwdZ,
		float rightX,
		float rightZ,
		float velForward,
		boolean onGround,
		boolean bypassed
	) {
		step(dt, entityX, entityY, entityZ, fwdX, fwdZ, rightX, rightZ, velForward, onGround, bypassed, 0.0f, 0.0f);
	}

	/**
	 * Advances reactive signals once per world render frame (zero heap allocations).
	 *
	 * @param relHeadYawDeg   signed head yaw relative to the wall-facing direction ({@code -180..+180 deg})
	 * @param vanillaHeadYRad vanilla {@code head.yRot} set by {@code HumanoidModel#setupAnim} (radians)
	 */
	public void step(
		float dt,
		double entityX,
		double entityY,
		double entityZ,
		float fwdX,
		float fwdZ,
		float rightX,
		float rightZ,
		float velForward,
		boolean onGround,
		boolean bypassed,
		float relHeadYawDeg,
		float vanillaHeadYRad
	) {
		step(dt, entityX, entityY, entityZ, fwdX, fwdZ, rightX, rightZ, velForward, onGround, bypassed, relHeadYawDeg, vanillaHeadYRad, false);
	}

	/**
	 * Advances reactive signals once per world render frame (zero heap allocations).
	 *
	 * @param relHeadYawDeg   signed head yaw relative to the wall-facing direction ({@code -180..+180 deg})
	 * @param vanillaHeadYRad vanilla {@code head.yRot} set by {@code HumanoidModel#setupAnim} (radians)
	 * @param isCrouching     {@code true} when Vanilla {@code HumanoidModel#setupAnim} pre-applied crouching pose offsets
	 */
	public void step(
		float dt,
		double entityX,
		double entityY,
		double entityZ,
		float fwdX,
		float fwdZ,
		float rightX,
		float rightZ,
		float velForward,
		boolean onGround,
		boolean bypassed,
		float relHeadYawDeg,
		float vanillaHeadYRad,
		boolean isCrouching
	) {
		step(dt, entityX, entityY, entityZ, fwdX, fwdZ, rightX, rightZ, velForward, onGround, bypassed, relHeadYawDeg, vanillaHeadYRad, isCrouching, true);
	}

	/**
	 * Advances reactive signals once per world render frame (zero heap allocations).
	 */
	public void step(
		float dt,
		double entityX,
		double entityY,
		double entityZ,
		float fwdX,
		float fwdZ,
		float rightX,
		float rightZ,
		float velForward,
		boolean onGround,
		boolean bypassed,
		float relHeadYawDeg,
		float vanillaHeadYRad,
		boolean isCrouching,
		boolean rightDominant
	) {
		step(dt, entityX, entityY, entityZ, fwdX, fwdZ, rightX, rightZ, velForward, onGround, bypassed, relHeadYawDeg, vanillaHeadYRad, isCrouching, rightDominant, false);
	}

	/**
	 * Advances reactive signals once per world render frame (zero heap allocations).
	 */
	public void step(
		float dt,
		double entityX,
		double entityY,
		double entityZ,
		float fwdX,
		float fwdZ,
		float rightX,
		float rightZ,
		float velForward,
		boolean onGround,
		boolean bypassed,
		float relHeadYawDeg,
		float vanillaHeadYRad,
		boolean isCrouching,
		boolean rightDominant,
		boolean isCompactHitbox
	) {
		step(
			dt, entityX, entityY, entityZ, fwdX, fwdZ, rightX, rightZ,
			velForward, onGround, bypassed, relHeadYawDeg, vanillaHeadYRad,
			isCrouching, rightDominant, isCompactHitbox, null, 0.0f, 0.0f
		);
	}

	/**
	 * Advances reactive signals once per world render frame (zero heap allocations).
	 */
	public void step(
		float dt,
		double entityX,
		double entityY,
		double entityZ,
		float fwdX,
		float fwdZ,
		float rightX,
		float rightZ,
		float velForward,
		boolean onGround,
		boolean bypassed,
		float relHeadYawDeg,
		float vanillaHeadYRad,
		boolean isCrouching,
		boolean rightDominant,
		boolean isCompactHitbox,
		Level level,
		float bodyRotDeg,
		float lookYawRateRad
	) {
		this.transitionTriggered = false;
		this.transitionDuration = PoseInertializer.DEFAULT_TRANSITION_DURATION;
		this.hasExplicitArmOffsets = false;
		this.preCancelledVanilla = false;
		dt = HydrostatMath.sanitizeDt(dt, MuscleJoint.MAX_DT);
		this.prevEntityX = entityX;
		this.prevEntityZ = entityZ;
		this.hasPrevEntityPos = true;
		if (bypassed) {
			this.anchorActive = false;
			this.compactPosture = false;
			this.kongAirbornePrep = false;
			this.catState = CAT_NONE;
			this.wallKickTimer = 0.0f;
			this.wallKickWeight = 0.0f;
			this.wallKickPulsePending = false;
			this.slideChoreographer.clear();
			this.rollUnderChoreographer.clear();
			this.barPoleChoreographer.clear();
			this.wallRunChoreographer.clear();
			this.diveVaultChoreographer.clear();
			this.flow = 0.0f;
		}

		// 0a. Advance modular Slide & Roll/Under choreographers and propagate C^2 PoseInertializer transitions
		this.slideChoreographer.step(dt, bypassed, velForward);
		if (this.slideChoreographer.consumeTransitionTriggered()) {
			this.transitionTriggered = true;
		}
		boolean lowCeilingProne = (this.liveCeilingClearance > 0.05f && this.liveCeilingClearance <= 1.25f)
			&& !this.slideChoreographer.isActive()
			&& !this.rollUnderChoreographer.isRollActive()
			&& !this.rollUnderChoreographer.isUnderExplicitActive()
			&& !this.diveVaultChoreographer.isActive()
			&& !this.anchorActive
			&& !this.wallRunChoreographer.isActive()
			&& this.barPoleChoreographer.getActiveMode() == BarPoleChoreographer.MODE_NONE;
		this.rollUnderChoreographer.step(dt, bypassed, this.liveCeilingClearance, lowCeilingProne, entityX, entityZ);
		if (this.rollUnderChoreographer.consumeTransitionTriggered()) {
			this.transitionTriggered = true;
			this.transitionDuration = this.rollUnderChoreographer.getExitTransitionDuration();
		}
		this.barPoleChoreographer.step(dt, bypassed, fwdX, fwdZ, rightX, rightZ);
		if (this.barPoleChoreographer.consumeTransitionTriggered()) {
			this.transitionTriggered = true;
		}
		this.wallRunChoreographer.step(dt, bypassed);
		if (this.wallRunChoreographer.consumeTransitionTriggered()) {
			this.transitionTriggered = true;
		}
		this.diveVaultChoreographer.step(dt, bypassed);
		if (this.diveVaultChoreographer.consumeTransitionTriggered()) {
			this.transitionTriggered = true;
			this.transitionDuration = RollUnderChoreographer.FAST_EXIT_TRANSITION_DURATION;
		}

		// 0. Transient Wall Kick (Tic-Tac) impulse decay (~0.16s, dissolved via PoseInertializer)
		if (this.wallKickPulsePending) {
			this.transitionTriggered = true;
			this.wallKickPulsePending = false;
		}
		if (onGround) {
			this.wallKickTimer = 0.0f;
			this.wallKickWeight = 0.0f;
		} else if (dt > 0.0f && this.wallKickTimer > 0.0f) {
			this.wallKickTimer = Math.max(0.0f, this.wallKickTimer - dt);
			float frac = this.wallKickTimer / WALL_KICK_DURATION_SEC;
			// Smooth quadratic falloff so peak extension holds crisply then dissolves into inertializer
			this.wallKickWeight = frac * frac;
			if (this.wallKickTimer <= 1.0e-4f) {
				this.wallKickTimer = 0.0f;
				this.wallKickWeight = 0.0f;
				this.transitionTriggered = true;
			}
		}

		// 1. Critically damped spring decay for step-up vertical absorption (~0.11s settling time)
		if (dt > 0.0f && this.stepAbsorbSpring.isActive(0.0f, 1.0e-4f, 1.0e-4f)) {
			this.stepAbsorbSpring.stepWithSnap(0.0f, 28.0f, dt, 1.0e-3f, 1.0e-2f);
		}
		this.stepAbsorbYPx = this.stepAbsorbSpring.value * BLOCKS_TO_PX;

		// Critically damped Cat Leap impact compression spring (~0.14s settle)
		if (dt > 0.0f && this.catImpactSpring.isActive(0.0f, 1.0e-3f, 1.0e-3f)) {
			this.catImpactSpring.stepWithSnap(0.0f, 22.0f, dt, 0.01f, 0.05f);
		}

		// 2. Smooth compact posture & Cat weights
		float compactTarget = this.compactPosture ? 1.0f : 0.0f;
		float catHangTarget = this.catState == CAT_HANGING ? 1.0f : 0.0f;
		float catClimbTarget = this.catState == CAT_CLIMBING ? 1.0f : 0.0f;
		if (dt > 0.0f) {
			float rate = compactTarget > this.compactBlend ? 22.0f : 14.0f;
			this.compactBlend += (compactTarget - this.compactBlend) * clamp(dt * rate, 0.0f, 1.0f);
			if (compactTarget == 0.0f && this.compactBlend < 0.005f) {
				this.compactBlend = 0.0f;
			}

			float catRate = catHangTarget > this.catWeight ? 26.0f : 16.0f;
			this.catWeight += (catHangTarget - this.catWeight) * clamp(dt * catRate, 0.0f, 1.0f);
			if (catHangTarget == 0.0f && this.catWeight < 0.005f) {
				this.catWeight = 0.0f;
			}

			float climbRate = catClimbTarget > this.catClimbWeight ? 24.0f : 14.0f;
			this.catClimbWeight += (catClimbTarget - this.catClimbWeight) * clamp(dt * climbRate, 0.0f, 1.0f);
			if (catClimbTarget == 0.0f && this.catClimbWeight < 0.005f) {
				this.catClimbWeight = 0.0f;
			}

			float traverseRate = Math.abs(this.catTraverseSpeed) > 0.05f ? 16.0f : 12.0f;
			this.catTraverseSpeedSmooth += (this.catTraverseSpeed - this.catTraverseSpeedSmooth) * clamp(dt * traverseRate, 0.0f, 1.0f);
			if (Math.abs(this.catTraverseSpeed) < 0.01f && Math.abs(this.catTraverseSpeedSmooth) < 0.02f) {
				this.catTraverseSpeedSmooth = 0.0f;
			}
			if (Math.abs(this.catTraverseSpeedSmooth) > 0.02f) {
				this.catTraversePhase += this.catTraverseSpeedSmooth * dt * 6.8f;
				if (this.catTraversePhase > Mth.TWO_PI) {
					this.catTraversePhase -= Mth.TWO_PI;
				} else if (this.catTraversePhase < -Mth.TWO_PI) {
					this.catTraversePhase += Mth.TWO_PI;
				}
			}
		}

		// 2b. If Cat Hang or Cat Climb is active, solve Ladder-aligned Cat biomechanics + anatomical spotting
		float totalCatW = Math.max(this.catWeight, this.catClimbWeight);
		if (totalCatW > 0.005f) {
			decayVaultWeights(dt, 0.0f, 0.0f, 0.0f, 0.0f);
			boolean nowActive = this.compactPosture || this.anchorActive || this.kongAirbornePrep || this.catState != CAT_NONE;
			if (nowActive != this.prevCompactOrVault) {
				this.transitionTriggered = true;
				this.prevCompactOrVault = nowActive;
			}
			this.activeWeight = Math.max(totalCatW, this.compactBlend);
			solveCatPose(dt, entityX, entityY, entityZ, fwdX, fwdZ, rightX, rightZ, relHeadYawDeg, vanillaHeadYRad);
			return;
		} else {
			this.catHeadYawInit = false;
		}

		// 2c. If airborne Wall Kick (Tic-Tac) impulse is active without a vault/cat override, solve kick pose
		if (this.wallKickWeight > 0.005f && !this.anchorActive) {
			decayVaultWeights(dt, 0.0f, 0.0f, 0.0f, 0.0f);
			this.activeWeight = Math.max(this.wallKickWeight, this.compactBlend);
			solveWallKickPose();
			return;
		}

		// 2d. If Parkour Roll is active, solve coupled 6-part rolling ball kinematics (no weight-scaled theta!)
		if (this.rollUnderChoreographer.isRollActive()) {
			decayVaultWeights(dt, 0.0f, 0.0f, 0.0f, 0.0f);
			this.activeWeight = 1.0f;
			this.rollUnderChoreographer.applyRollTo(
				this, isCrouching, rightDominant, this.vanillaHeadPitchRad, vanillaHeadYRad,
				this.vanillaRightArmXRot, this.vanillaLeftArmXRot, this.vanillaRightLegXRot, this.vanillaLeftLegXRot
			);
			return;
		}

		// 2e. If Precision 1-block Dive-Vault is actively running, delegate to DiveVaultChoreographer first
		if (this.diveVaultChoreographer.isActive() && this.diveVaultChoreographer.getWeight() > 0.005f && !this.anchorActive) {
			decayVaultWeights(dt, 0.0f, 0.0f, 0.0f, 0.0f);
			this.activeWeight = Math.max(this.diveVaultChoreographer.getWeight(), this.compactBlend);
			this.diveVaultChoreographer.applyTo(
				this, isCrouching, rightDominant, this.vanillaHeadPitchRad, vanillaHeadYRad,
				this.vanillaRightArmXRot, this.vanillaLeftArmXRot, this.vanillaRightLegXRot, this.vanillaLeftLegXRot
			);
			return;
		}

		// 2e1. If explicit Under-bar aperture tuck is active, delegate to RollUnderChoreographer
		if (this.rollUnderChoreographer.isUnderExplicitActive() && this.rollUnderChoreographer.getUnderWeight() > 0.005f && !this.anchorActive) {
			decayVaultWeights(dt, 0.0f, 0.0f, 0.0f, 0.0f);
			this.activeWeight = Math.max(this.rollUnderChoreographer.getUnderWeight(), this.compactBlend);
			this.rollUnderChoreographer.applyUnderTo(
				this, isCrouching, rightDominant, this.vanillaHeadPitchRad, vanillaHeadYRad,
				this.vanillaRightArmXRot, this.vanillaLeftArmXRot, this.vanillaRightLegXRot, this.vanillaLeftLegXRot
			);
			return;
		}

		// 2f. If Pole Spin / Pole Hold / Ceiling Grip is active (or dissolving), delegate to BarPoleChoreographer
		if (this.barPoleChoreographer.getWeight() > 0.005f && !this.anchorActive) {
			decayVaultWeights(dt, 0.0f, 0.0f, 0.0f, 0.0f);
			this.activeWeight = Math.max(this.barPoleChoreographer.getWeight(), this.compactBlend);
			this.barPoleChoreographer.applyTo(
				this, level, entityX, entityY, entityZ, fwdX, fwdZ, rightX, rightZ, isCrouching,
				this.vanillaRightArmXRot, this.vanillaLeftArmXRot, this.vanillaRightLegXRot, this.vanillaLeftLegXRot,
				bodyRotDeg, relHeadYawDeg, vanillaHeadYRad, lookYawRateRad
			);
			return;
		}

		// 2f2. If Horizontal Wall-Run is active (or dissolving), delegate to WallRunChoreographer
		if (this.wallRunChoreographer.getWeight() > 0.005f && !this.anchorActive) {
			decayVaultWeights(dt, 0.0f, 0.0f, 0.0f, 0.0f);
			this.activeWeight = Math.max(this.wallRunChoreographer.getWeight(), this.compactBlend);
			this.wallRunChoreographer.applyTo(this);
			return;
		}

		// 2g. Evaluate Slide choreographer BEFORE passive lowCeilingProne so Slide is never hijacked by 1-block crawl
		if (this.slideChoreographer.getWeight() > 0.005f && !this.anchorActive) {
			decayVaultWeights(dt, 0.0f, 0.0f, 0.0f, 0.0f);
			this.activeWeight = Math.max(this.slideChoreographer.getWeight(), this.compactBlend);
			this.slideChoreographer.applyTo(this, isCrouching, rightDominant);
			return;
		}

		// 2h. Passive low-ceiling 1-block prone crawl (or dissolving underbar) when Slide is not active
		if (this.rollUnderChoreographer.getUnderWeight() > 0.005f && !this.anchorActive && !this.slideChoreographer.isActive()) {
			decayVaultWeights(dt, 0.0f, 0.0f, 0.0f, 0.0f);
			this.activeWeight = Math.max(this.rollUnderChoreographer.getUnderWeight(), this.compactBlend);
			this.rollUnderChoreographer.applyUnderTo(
				this, isCrouching, rightDominant, this.vanillaHeadPitchRad, vanillaHeadYRad,
				this.vanillaRightArmXRot, this.vanillaLeftArmXRot, this.vanillaRightLegXRot, this.vanillaLeftLegXRot
			);
			return;
		}

		// 2i. If Precision 1-block Dive-Vault is dissolving (and not replaced by low-ceiling crawl), finish blend-out
		if (this.diveVaultChoreographer.getWeight() > 0.005f && !this.anchorActive) {
			decayVaultWeights(dt, 0.0f, 0.0f, 0.0f, 0.0f);
			this.activeWeight = Math.max(this.diveVaultChoreographer.getWeight(), this.compactBlend);
			this.diveVaultChoreographer.applyTo(
				this, isCrouching, rightDominant, this.vanillaHeadPitchRad, vanillaHeadYRad,
				this.vanillaRightArmXRot, this.vanillaLeftArmXRot, this.vanillaRightLegXRot, this.vanillaLeftLegXRot
			);
			return;
		}

		// 3. Evaluate live world-space hand anchor reach & progression for Vaults
		float targetRightIk = 0.0f;
		float desiredRightXRot = 0.0f;
		float desiredRightZRot = 0.0f;

		float targetLeftIk = 0.0f;
		float desiredLeftXRot = 0.0f;
		float desiredLeftZRot = 0.0f;

		if (this.anchorActive) {
			this.anchorAgeSec += dt;
			double shY = entityY + Mth.lerp(this.compactBlend, STANDING_SHOULDER_Y, COMPACT_SHOULDER_Y);

			if (this.vaultType == VAULT_KONG) {
				// Bilateral symmetric anchors: anchor ± 0.26 * tangent(faceNormal)
				float tanX;
				float tanZ;
				float fnLenSq = this.faceNormalX * this.faceNormalX + this.faceNormalZ * this.faceNormalZ;
				if (fnLenSq > 0.01f) {
					float invFn = 1.0f / (float) Math.sqrt(fnLenSq);
					float fnx = this.faceNormalX * invFn;
					float fnz = this.faceNormalZ * invFn;
					tanX = fnz;
					tanZ = -fnx;
					if (tanX * rightX + tanZ * rightZ < 0.0f) {
						tanX = -tanX;
						tanZ = -tanZ;
					}
				} else {
					tanX = rightX;
					tanZ = rightZ;
				}

				double rAnchorX = this.anchorX + tanX * KONG_HAND_HALF_SPAN;
				double rAnchorZ = this.anchorZ + tanZ * KONG_HAND_HALF_SPAN;
				double lAnchorX = this.anchorX - tanX * KONG_HAND_HALF_SPAN;
				double lAnchorZ = this.anchorZ - tanZ * KONG_HAND_HALF_SPAN;

				boolean rightInReach = solveSingleHandIk(
					entityX + rightX * SHOULDER_SIDE_BLOCKS, shY, entityZ + rightZ * SHOULDER_SIDE_BLOCKS,
					rAnchorX, this.anchorY, rAnchorZ,
					fwdX, fwdZ, rightX, rightZ, velForward, MAX_HAND_REACH_BLOCKS, MAX_HAND_REACH_SQ
				);
				if (rightInReach) {
					targetRightIk = this.solvedIkWeight;
					desiredRightXRot = this.solvedIkXRot;
					desiredRightZRot = this.solvedIkZRot;
				}

				boolean leftInReach = solveSingleHandIk(
					entityX - rightX * SHOULDER_SIDE_BLOCKS, shY, entityZ - rightZ * SHOULDER_SIDE_BLOCKS,
					lAnchorX, this.anchorY, lAnchorZ,
					fwdX, fwdZ, rightX, rightZ, velForward, MAX_HAND_REACH_BLOCKS, MAX_HAND_REACH_SQ
				);
				if (leftInReach) {
					targetLeftIk = this.solvedIkWeight;
					desiredLeftXRot = this.solvedIkXRot;
					desiredLeftZRot = this.solvedIkZRot;
				}

				if (this.anchorAgeSec > MAX_ANCHOR_AGE_SEC || (!rightInReach && !leftInReach)) {
					this.anchorActive = false;
					if (!onGround) {
						this.kongAirbornePrep = true;
					}
				}
			} else {
				// Unilateral hand plant (STEP, SPEED, LAZY)
				double shSide = this.handSide * SHOULDER_SIDE_BLOCKS;
				boolean inReach = solveSingleHandIk(
					entityX + rightX * shSide, shY, entityZ + rightZ * shSide,
					this.anchorX, this.anchorY, this.anchorZ,
					fwdX, fwdZ, rightX, rightZ, velForward, MAX_HAND_REACH_BLOCKS, MAX_HAND_REACH_SQ
				);
				if (this.anchorAgeSec > MAX_ANCHOR_AGE_SEC || !inReach) {
					this.anchorActive = false;
				} else if (this.handSide > 0) {
					targetRightIk = this.solvedIkWeight;
					desiredRightXRot = this.solvedIkXRot;
					desiredRightZRot = this.solvedIkZRot;
				} else {
					targetLeftIk = this.solvedIkWeight;
					desiredLeftXRot = this.solvedIkXRot;
					desiredLeftZRot = this.solvedIkZRot;
				}
			}
		}

		// Kong airborne landing preparation ends naturally on ground contact
		if (onGround) {
			this.kongAirbornePrep = false;
		}
		float targetKongPrep = (this.kongAirbornePrep && !this.anchorActive && !onGround && !bypassed) ? 1.0f : 0.0f;

		float targetHandIk = Math.max(targetRightIk, targetLeftIk);
		float targetVault = this.anchorActive ? Math.max(targetHandIk, this.compactBlend * 0.85f) : 0.0f;

		decayVaultWeights(dt, targetRightIk, targetLeftIk, targetVault, targetKongPrep);

		boolean nowActive = this.compactPosture || this.anchorActive || this.kongAirbornePrep || this.catState != CAT_NONE;
		if (nowActive != this.prevCompactOrVault) {
			this.transitionTriggered = true;
			this.prevCompactOrVault = nowActive;
		}

		this.activeWeight = Math.max(Math.max(this.vaultWeight, this.compactBlend), this.kongAirPrepWeight);
		if (this.activeWeight < 0.004f) {
			clearPoseOutputs();
			return;
		}

		// 4. Vault-type-specific biomechanics (all zero-alloc, clearance-driven)
		this.headYRot = 0.0f;
		this.bodyZOffsetPx = 0.0f;
		this.rightArmZOffsetPx = 0.0f;
		this.leftArmZOffsetPx = 0.0f;
		this.rightLegZOffsetPx = 0.0f;
		this.leftLegZOffsetPx = 0.0f;

		float w = this.vaultWeight;
		float c = this.compactBlend;
		float clearanceNeed = clamp((float) (this.obstacleTopY - (entityY - 0.15)), 0.0f, 1.0f);

		switch (this.vaultType) {
			case VAULT_KONG -> solveKongPose(
				w, c, clearanceNeed, desiredRightXRot, desiredRightZRot, desiredLeftXRot, desiredLeftZRot
			);
			case VAULT_LAZY -> solveLazyPose(
				w, c, clearanceNeed, desiredRightXRot, desiredRightZRot, desiredLeftXRot, desiredLeftZRot
			);
			case VAULT_STEP -> solveStepPose(
				w, c, clearanceNeed, desiredRightXRot, desiredRightZRot, desiredLeftXRot, desiredLeftZRot
			);
			default -> solveSpeedPose(
				w, c, clearanceNeed, desiredRightXRot, desiredRightZRot, desiredLeftXRot, desiredLeftZRot
			);
		}

		// Low-ceiling head/torso clearance clamp during Vaults/Compact so HEAD_TOP never clips overhead blocks
		if (this.liveCeilingClearance < 1.55f) {
			float ceilModelY = 24.0f - this.liveCeilingClearance * BLOCKS_TO_PX;
			float minSafeNeckY = ceilModelY + 8.0f;
			float curNeckY = (isCrouching ? 3.2f : 0.0f) + this.bodyYOffsetPx;
			float blend = clamp((1.55f - this.liveCeilingClearance) / 0.35f, 0.0f, 1.0f);
			if (curNeckY < minSafeNeckY) {
				float pushDownPx = (minSafeNeckY - curNeckY) * blend;
				this.bodyYOffsetPx += pushDownPx;
				this.headYOffsetPx += pushDownPx;
			}
			// In a 1-block gap (< 1.35 clearance), pitch torso horizontal and trail legs so the silhouette fits inside
			if (this.liveCeilingClearance < 1.35f) {
				float flatBlend = clamp((1.35f - this.liveCeilingClearance) / 0.25f, 0.0f, 1.0f) * Math.max(c, w);
				if (flatBlend > 0.05f) {
					this.bodyXRot = Math.max(this.bodyXRot, 1.28f * flatBlend);
					this.headXRot = Math.max(this.headXRot, 0.72f * flatBlend);
					this.rightLegXRot = Mth.lerp(flatBlend, this.rightLegXRot, 1.22f);
					this.leftLegXRot = Mth.lerp(flatBlend, this.leftLegXRot, 1.12f);
					this.rightLegYOffsetPx = Mth.lerp(flatBlend, this.rightLegYOffsetPx, 4.4f);
					this.leftLegYOffsetPx = Mth.lerp(flatBlend, this.leftLegYOffsetPx, 4.4f);
					this.legOverrideWeight = Math.max(this.legOverrideWeight, 0.92f * flatBlend);
				}
			}
		}
	}

	/**
	 * Solves Ladder-aligned Cat Hang (wall-hugging torso, shared 3D spherical shoulder-to-ledge IK,
	 * braced wall feet, Cat Leap impact compression, anatomical look-behind spotting with torso twist,
	 * lean-out, and look-side arm release), Ledge Traverse (alternating hand-over-hand horizontal shimmy +
	 * opposite-limb foot steps driven by {@code catTraverseSpeed}), and Cat Climb-Up (shared ladder top-out drape).
	 */
	private void solveCatPose(
		float dt,
		double entityX,
		double entityY,
		double entityZ,
		float fwdX,
		float fwdZ,
		float rightX,
		float rightZ,
		float relHeadYawDeg,
		float vanillaHeadYRad
	) {
		float hangW = this.catWeight;
		float climbW = this.catClimbWeight;
		float totalW = clamp(Math.max(hangW, climbW), 0.0f, 1.0f);
		float climbBlend = totalW > 1.0e-4f ? clamp(climbW / (hangW + climbW + 1.0e-4f), 0.0f, 1.0f) : 0.0f;

		// Wall tangent (wallRight = (+faceNormalZ, -faceNormalX))
		float tanX;
		float tanZ;
		float fnLenSq = this.catFaceNormalX * this.catFaceNormalX + this.catFaceNormalZ * this.catFaceNormalZ;
		if (fnLenSq > 0.01f) {
			float invFn = 1.0f / (float) Math.sqrt(fnLenSq);
			float fnx = this.catFaceNormalX * invFn;
			float fnz = this.catFaceNormalZ * invFn;
			tanX = fnz;
			tanZ = -fnx;
			if (tanX * rightX + tanZ * rightZ < 0.0f) {
				tanX = -tanX;
				tanZ = -tanZ;
			}
		} else {
			tanX = rightX;
			tanZ = rightZ;
		}

		// Shared ladder/spotting look-behind decomposition (active during CAT_HANG, faded out during CAT_CLIMB)
		float spottingWeight = hangW * (1.0f - climbBlend);
		ClimbPoseHelper.solveSpotting(relHeadYawDeg, spottingWeight, this.spottingOut);

		// Linearly smooth clamped head yaw so crossing ±180° sweeps cleanly across the front (never Exorcist snap)
		if (!this.catHeadYawInit || dt <= 0.0f) {
			this.catSmoothHeadYawRad = this.spottingOut.clampedHeadYawRad;
			this.catHeadYawInit = true;
		} else {
			this.catSmoothHeadYawRad += (this.spottingOut.clampedHeadYawRad - this.catSmoothHeadYawRad)
				* clamp(dt * 12.0f, 0.0f, 1.0f);
		}
		// Additive head.yRot compensation bringing vanillaHeadYRad into anatomical ±80° range
		float headCompDelta = (this.catSmoothHeadYawRad - vanillaHeadYRad) * spottingWeight;

		// Ledge traverse rhythm (horizontal hand-over-hand cycle synced with real lateral speed)
		float traverseActivity = clamp(Math.abs(this.catTraverseSpeedSmooth) / 1.4f, 0.0f, 1.0f) * (1.0f - climbBlend);
		float traverseDirSign = this.catTraverseSpeedSmooth > 0.02f ? 1.0f : (this.catTraverseSpeedSmooth < -0.02f ? -1.0f : 0.0f);
		float phaseSin = Mth.sin(this.catTraversePhase);
		float phaseCos = Mth.cos(this.catTraversePhase);

		// Alternating hand reaches (180° out of phase): one hand plants while the other lifts & reaches along the ledge
		float rHandReach = Math.max(0.0f, phaseSin) * traverseActivity;
		float lHandReach = Math.max(0.0f, -phaseSin) * traverseActivity;
		double rLatShift = phaseCos * 0.16 * traverseActivity;
		double lLatShift = -phaseCos * 0.16 * traverseActivity;
		double rLiftY = 0.065 * rHandReach;
		double lLiftY = 0.065 * lHandReach;

		// Bilateral ledge anchors in world space: anchor ± 0.25 * tangent + alternating traverse reach
		double shY = entityY + Mth.lerp(this.compactBlend, STANDING_SHOULDER_Y, COMPACT_SHOULDER_Y);
		double rAnchorX = this.catAnchorX + tanX * (CAT_HAND_HALF_SPAN + rLatShift);
		double rAnchorZ = this.catAnchorZ + tanZ * (CAT_HAND_HALF_SPAN + rLatShift);
		double lAnchorX = this.catAnchorX - tanX * (CAT_HAND_HALF_SPAN - lLatShift);
		double lAnchorZ = this.catAnchorZ - tanZ * (CAT_HAND_HALF_SPAN - lLatShift);

		// Shared ladder 3D spherical shoulder-to-hold solver
		ClimbPoseHelper.solveSphericalArmToHold(
			entityX + rightX * SHOULDER_SIDE_BLOCKS, shY, entityZ + rightZ * SHOULDER_SIDE_BLOCKS,
			rAnchorX, this.catAnchorY + rLiftY, rAnchorZ,
			fwdX, fwdZ, rightX, rightZ, 1.0f, rHandReach,
			this.climbArmOut
		);
		float armXR = this.climbArmOut.xRot;
		float armZR = this.climbArmOut.zRot;
		float armZOffR = this.climbArmOut.zOffPx;

		ClimbPoseHelper.solveSphericalArmToHold(
			entityX - rightX * SHOULDER_SIDE_BLOCKS, shY, entityZ - rightZ * SHOULDER_SIDE_BLOCKS,
			lAnchorX, this.catAnchorY + lLiftY, lAnchorZ,
			fwdX, fwdZ, rightX, rightZ, -1.0f, lHandReach,
			this.climbArmOut
		);
		float armXL = this.climbArmOut.xRot;
		float armZL = this.climbArmOut.zRot;
		float armZOffL = this.climbArmOut.zOffPx;

		// 3-point Cat-to-Cat spotting pose: when looking far behind (>105°), release the look-side arm
		// into an open balance/launch posture while the opposite hand remains firmly anchored on the ledge
		float rRelease = this.spottingOut.rightArmRelease;
		float lRelease = this.spottingOut.leftArmRelease;
		if (rRelease > 0.005f) {
			armXR = Mth.lerp(rRelease, armXR, ClimbPoseHelper.SPOTTING_RELEASED_ARM_X_ROT);
			armZR = Mth.lerp(rRelease, armZR, ClimbPoseHelper.SPOTTING_RELEASED_ARM_Z_ROT);
			armZOffR += ClimbPoseHelper.SPOTTING_RELEASED_ARM_Z_OFF_PX * rRelease;
		}
		if (lRelease > 0.005f) {
			armXL = Mth.lerp(lRelease, armXL, ClimbPoseHelper.SPOTTING_RELEASED_ARM_X_ROT);
			armZL = Mth.lerp(lRelease, armZL, -ClimbPoseHelper.SPOTTING_RELEASED_ARM_Z_ROT);
			armZOffL += ClimbPoseHelper.SPOTTING_RELEASED_ARM_Z_OFF_PX * lRelease;
		}

		// Shared ladder top-out palm press over the ledge lip during CAT_CLIMB
		if (climbBlend > 0.01f) {
			armXR = Mth.lerp(climbBlend, armXR, ClimbPoseHelper.TOP_OUT_ARM_X_ROT);
			armXL = Mth.lerp(climbBlend, armXL, ClimbPoseHelper.TOP_OUT_ARM_X_ROT);
			armZR = Mth.lerp(climbBlend, armZR, ClimbPoseHelper.TOP_OUT_ARM_Z_ROT);
			armZL = Mth.lerp(climbBlend, armZL, -ClimbPoseHelper.TOP_OUT_ARM_Z_ROT);
			armZOffR = Mth.lerp(climbBlend, armZOffR, ClimbPoseHelper.TOP_OUT_ARM_Z_OFF_PX);
			armZOffL = Mth.lerp(climbBlend, armZOffL, ClimbPoseHelper.TOP_OUT_ARM_Z_OFF_PX);
		}

		// Rhythmic shoulder twist/sway during traverse + anatomical spotting twist & lean-out
		float traverseYaw = phaseSin * 0.14f * traverseActivity;
		float traverseRoll = (phaseSin * 0.09f - traverseDirSign * 0.04f) * traverseActivity;
		float traverseBobPx = Math.abs(phaseSin) * 0.55f * traverseActivity;

		// Shared ladder torso geometry + spotting twist/lean-out (interpolated via climbBlend to prevent hangW + climbW > 1 overshoot)
		this.bodyXRot = Mth.lerp(climbBlend, ClimbPoseHelper.WALL_TORSO_PITCH_RAD, ClimbPoseHelper.TOP_OUT_TORSO_PITCH_RAD) * totalW
			+ this.spottingOut.torsoPitchDeltaRad;
		this.bodyYRot = (traverseYaw * hangW) + this.spottingOut.torsoYawRad;
		this.bodyZRot = (traverseRoll * hangW) + this.spottingOut.torsoRollDeltaRad;
		this.bodyYOffsetPx = Mth.lerp(climbBlend, this.catImpactSpring.value + traverseBobPx, ClimbPoseHelper.TOP_OUT_TORSO_Y_OFF_PX) * totalW;
		this.bodyZOffsetPx = Mth.lerp(climbBlend, ClimbPoseHelper.WALL_TORSO_Z_OFF_PX, ClimbPoseHelper.TOP_OUT_TORSO_Z_OFF_PX) * totalW
			+ this.spottingOut.torsoZOffDeltaPx;

		// Head stays anatomically clamped (no 180° Exorcist snap) while looking around freely
		this.headXRot = ClimbPoseHelper.TOP_OUT_HEAD_PITCH_RAD * climbW;
		this.headYRot = headCompDelta;
		this.headZRot = 0.0f;

		this.rightArmXRot = armXR;
		this.rightArmZRot = armZR;
		this.rightArmZOffsetPx = armZOffR;
		this.rightArmOverrideWeight = totalW;

		this.leftArmXRot = armXL;
		this.leftArmZRot = armZL;
		this.leftArmZOffsetPx = armZOffL;
		this.leftArmOverrideWeight = totalW;

		// Ladder-aligned wall-braced legs: opposite-limb foot steps during traverse (right foot with left hand)
		float rFootStep = lHandReach;
		float lFootStep = rHandReach;

		float hangRightLegX = -0.68f - rFootStep * 0.24f;
		float hangLeftLegX = -0.44f - lFootStep * 0.24f;
		float hangRightLegZ = 0.08f + (phaseCos * 0.24f + rFootStep * 0.10f) * traverseActivity;
		float hangLeftLegZ = -0.08f + (-phaseCos * 0.24f - lFootStep * 0.10f) * traverseActivity;
		float hangRightLegY = -2.2f - rFootStep * 0.95f;
		float hangLeftLegY = -1.2f - lFootStep * 0.95f;
		float hangRightLegZOff = -1.6f - rFootStep * 0.65f;
		float hangLeftLegZOff = -1.1f - lFootStep * 0.65f;

		// Shared ladder top-out alternating lead/trail leg step-up during CAT_CLIMB
		float climbRightLegX = this.catClimbRightLead ? ClimbPoseHelper.TOP_OUT_LEAD_LEG_X_ROT : ClimbPoseHelper.TOP_OUT_TRAIL_LEG_X_ROT;
		float climbLeftLegX = this.catClimbRightLead ? ClimbPoseHelper.TOP_OUT_TRAIL_LEG_X_ROT : ClimbPoseHelper.TOP_OUT_LEAD_LEG_X_ROT;
		float climbRightLegY = this.catClimbRightLead ? ClimbPoseHelper.TOP_OUT_LEAD_LEG_Y_OFF_PX : ClimbPoseHelper.TOP_OUT_TRAIL_LEG_Y_OFF_PX;
		float climbLeftLegY = this.catClimbRightLead ? ClimbPoseHelper.TOP_OUT_TRAIL_LEG_Y_OFF_PX : ClimbPoseHelper.TOP_OUT_LEAD_LEG_Y_OFF_PX;
		float climbRightLegZOff = this.catClimbRightLead ? ClimbPoseHelper.TOP_OUT_LEAD_LEG_Z_OFF_PX : ClimbPoseHelper.TOP_OUT_TRAIL_LEG_Z_OFF_PX;
		float climbLeftLegZOff = this.catClimbRightLead ? ClimbPoseHelper.TOP_OUT_TRAIL_LEG_Z_OFF_PX : ClimbPoseHelper.TOP_OUT_LEAD_LEG_Z_OFF_PX;

		this.legOverrideWeight = totalW;
		this.rightLegXRot = Mth.lerp(climbBlend, hangRightLegX, climbRightLegX) * totalW;
		this.leftLegXRot = Mth.lerp(climbBlend, hangLeftLegX, climbLeftLegX) * totalW;
		this.rightLegZRot = Mth.lerp(climbBlend, hangRightLegZ, 0.04f) * totalW;
		this.leftLegZRot = Mth.lerp(climbBlend, hangLeftLegZ, -0.04f) * totalW;
		this.rightLegYOffsetPx = Mth.lerp(climbBlend, hangRightLegY, climbRightLegY) * totalW + this.catImpactSpring.value * 0.45f * hangW;
		this.leftLegYOffsetPx = Mth.lerp(climbBlend, hangLeftLegY, climbLeftLegY) * totalW + this.catImpactSpring.value * 0.45f * hangW;
		this.rightLegZOffsetPx = Mth.lerp(climbBlend, hangRightLegZOff, climbRightLegZOff) * totalW;
		this.leftLegZOffsetPx = Mth.lerp(climbBlend, hangLeftLegZOff, climbLeftLegZOff) * totalW;
	}

	/**
	 * Solves the athletic airborne Wall Kick (Tic-Tac) impulse pose:
	 * extends the wall-side leg out against the kicked face, tucks the free leg,
	 * tilts the torso away from the wall ({@code bodyZRot}), and flares balance arms cleanly.
	 */
	private void solveWallKickPose() {
		float w = this.wallKickWeight;
		float side = this.wallKickLegSide; // +1 = right leg kicks wall, -1 = left leg kicks wall

		this.bodyXRot = 0.14f * w;
		this.bodyYRot = -side * 0.20f * w;
		// Tilt torso outward away from the kicked wall (side > 0 means wall on right -> lean left -> negative zRot)
		this.bodyZRot = -side * 0.30f * w;
		this.bodyYOffsetPx = -0.35f * w;
		this.bodyZOffsetPx = 0.25f * w;

		this.headXRot = -0.08f * w;
		this.headYRot = 0.0f;
		this.headZRot = side * 0.12f * w;

		// Counter-balance arms (wall-side arm stays slightly braced, free arm opens out for launch balance)
		this.rightArmXRot = (side > 0.0f ? -0.35f : -0.62f) * w;
		this.rightArmZRot = (side > 0.0f ? 0.32f : 0.68f) * w;
		this.rightArmZOffsetPx = 0.0f;
		this.rightArmOverrideWeight = 0.65f * w;

		this.leftArmXRot = (side < 0.0f ? -0.35f : -0.62f) * w;
		this.leftArmZRot = (side < 0.0f ? -0.32f : -0.68f) * w;
		this.leftArmZOffsetPx = 0.0f;
		this.leftArmOverrideWeight = 0.65f * w;

		// Kicking leg extends out toward the wall; opposite leg tucks upward into the launch
		this.legOverrideWeight = w;
		if (side > 0.0f) {
			this.rightLegXRot = -0.22f * w;
			this.rightLegZRot = 0.58f * w;
			this.rightLegYOffsetPx = 0.30f * w;
			this.rightLegZOffsetPx = -0.55f * w;

			this.leftLegXRot = -0.76f * w;
			this.leftLegZRot = -0.14f * w;
			this.leftLegYOffsetPx = -1.65f * w;
			this.leftLegZOffsetPx = -1.25f * w;
		} else {
			this.leftLegXRot = -0.22f * w;
			this.leftLegZRot = -0.58f * w;
			this.leftLegYOffsetPx = 0.30f * w;
			this.leftLegZOffsetPx = -0.55f * w;

			this.rightLegXRot = -0.76f * w;
			this.rightLegZRot = 0.14f * w;
			this.rightLegYOffsetPx = -1.65f * w;
			this.rightLegZOffsetPx = -1.25f * w;
		}
	}

	private void solveStepPose(
		float w,
		float c,
		float clearanceNeed,
		float desiredRightXRot,
		float desiredRightZRot,
		float desiredLeftXRot,
		float desiredLeftZRot
	) {
		solveUnilateralVaultPose(
			w, c, clearanceNeed, desiredRightXRot, desiredRightZRot, desiredLeftXRot, desiredLeftZRot,
			0.18f, 0.22f, 0.08f, 0.10f, 1.2f, 0.70f,
			0.32f, 0.0f, 0.22f, 0.52f, 0.65f, 0.50f, 0.10f, 2.2f, 1.2f, 0.44f, -0.82f, 1.0f
		);
	}

	private void solveSpeedPose(
		float w,
		float c,
		float clearanceNeed,
		float desiredRightXRot,
		float desiredRightZRot,
		float desiredLeftXRot,
		float desiredLeftZRot
	) {
		solveUnilateralVaultPose(
			w, c, clearanceNeed, desiredRightXRot, desiredRightZRot, desiredLeftXRot, desiredLeftZRot,
			0.34f, 0.18f, 0.30f, 0.22f, 1.6f, 0.65f,
			0.55f, 0.20f, 0.46f, 0.72f, 0.80f, 0.55f, 0.48f, 3.2f, 1.6f, 0.52f, -0.68f, 0.85f
		);
	}

	private void solveLazyPose(
		float w,
		float c,
		float clearanceNeed,
		float desiredRightXRot,
		float desiredRightZRot,
		float desiredLeftXRot,
		float desiredLeftZRot
	) {
		solveUnilateralVaultPose(
			w, c, clearanceNeed, desiredRightXRot, desiredRightZRot, desiredLeftXRot, desiredLeftZRot,
			0.24f, 0.16f, 0.36f, 0.38f, 1.5f, 0.65f,
			-0.32f, 0.24f, 0.54f, 0.78f, 0.82f, 0.60f, 0.68f, 3.4f, 1.8f, -0.35f, -0.62f, 0.92f
		);
	}

	private void solveUnilateralVaultPose(
		float w,
		float c,
		float clearanceNeed,
		float desiredRightXRot,
		float desiredRightZRot,
		float desiredLeftXRot,
		float desiredLeftZRot,
		float bodyPitchC,
		float bodyPitchW,
		float bodyRollScale,
		float bodyYawScale,
		float bodyYOffsetScale,
		float headRollCounterScale,
		float freeArmXRotW,
		float freeArmXRotC,
		float freeArmZRotScale,
		float freeArmWeightScale,
		float legTuckC,
		float minClearanceW,
		float lateralSweepScale,
		float tuckLiftC,
		float tuckLiftW,
		float plantSideLegXRot,
		float swingSideLegXRot,
		float leftLegLateralScale
	) {
		float sideSign = this.handSide < 0 ? -1.0f : 1.0f;

		this.bodyXRot = bodyPitchC * c + bodyPitchW * w;
		this.bodyZRot = -sideSign * bodyRollScale * w;
		this.bodyYRot = sideSign * bodyYawScale * w;
		this.bodyYOffsetPx = bodyYOffsetScale * c;

		this.headXRot = -this.bodyXRot * 0.55f;
		this.headZRot = -this.bodyZRot * headRollCounterScale;

		float freeXRot = freeArmXRotW * w + freeArmXRotC * c;
		float freeZRot = -sideSign * freeArmZRotScale * w;
		applyUnilateralArms(
			sideSign, desiredRightXRot, desiredRightZRot, desiredLeftXRot, desiredLeftZRot,
			freeXRot, freeZRot, w * freeArmWeightScale
		);

		float legTuck = clamp(Math.max(c * legTuckC, w * Math.max(minClearanceW, clearanceNeed)), 0.0f, 1.0f);
		this.legOverrideWeight = legTuck;
		float lateralSweep = -sideSign * lateralSweepScale * w;
		float tuckLiftPx = -tuckLiftC * c - tuckLiftW * w;

		this.rightLegXRot = (sideSign > 0 ? plantSideLegXRot : swingSideLegXRot) * legTuck;
		this.leftLegXRot = (sideSign > 0 ? swingSideLegXRot : plantSideLegXRot) * legTuck;
		this.rightLegZRot = lateralSweep;
		this.leftLegZRot = lateralSweep * leftLegLateralScale;
		this.rightLegYOffsetPx = tuckLiftPx;
		this.leftLegYOffsetPx = tuckLiftPx;
	}

	private void solveKongPose(
		float w,
		float c,
		float clearanceNeed,
		float desiredRightXRot,
		float desiredRightZRot,
		float desiredLeftXRot,
		float desiredLeftZRot
	) {
		float prep = this.kongAirPrepWeight;

		this.bodyXRot = 0.42f * c + 0.34f * w + 0.12f * prep;
		this.bodyZRot = 0.0f;
		this.bodyYRot = 0.0f;
		this.bodyYOffsetPx = 1.8f * c + 0.6f * w;

		this.headXRot = -this.bodyXRot * 0.62f;
		this.headZRot = 0.0f;

		if (this.rightHandIkWeight > 0.005f || this.leftHandIkWeight > 0.005f) {
			this.rightArmXRot = desiredRightXRot;
			this.rightArmZRot = desiredRightZRot;
			this.rightArmOverrideWeight = this.rightHandIkWeight;

			this.leftArmXRot = desiredLeftXRot;
			this.leftArmZRot = desiredLeftZRot;
			this.leftArmOverrideWeight = this.leftHandIkWeight;
		} else if (prep > 0.005f) {
			this.rightArmXRot = 0.38f * prep;
			this.rightArmZRot = 0.24f * prep;
			this.rightArmOverrideWeight = prep * 0.55f;

			this.leftArmXRot = 0.38f * prep;
			this.leftArmZRot = -0.24f * prep;
			this.leftArmOverrideWeight = prep * 0.55f;
		} else {
			this.rightArmXRot = 0.0f;
			this.rightArmZRot = 0.0f;
			this.rightArmOverrideWeight = 0.0f;
			this.leftArmXRot = 0.0f;
			this.leftArmZRot = 0.0f;
			this.leftArmOverrideWeight = 0.0f;
		}

		float tuckW = clamp(Math.max(c * 0.85f, w * Math.max(0.65f, clearanceNeed)), 0.0f, 1.0f);
		float combinedLegW = clamp(Math.max(tuckW, prep * 0.85f), 0.0f, 1.0f);
		this.legOverrideWeight = combinedLegW;

		float plantFactor = clamp(this.handIkWeight, 0.0f, 1.0f);
		float tuckXRot = 0.62f * tuckW;
		float prepXRot = -0.44f * prep;
		float finalLegXRot = Mth.lerp(plantFactor, prepXRot, tuckXRot);
		float finalLegYOff = Mth.lerp(plantFactor, -1.6f * prep, -3.8f * tuckW);

		this.rightLegXRot = finalLegXRot;
		this.leftLegXRot = finalLegXRot;
		this.rightLegZRot = 0.0f;
		this.leftLegZRot = 0.0f;
		this.rightLegYOffsetPx = finalLegYOff;
		this.leftLegYOffsetPx = finalLegYOff;
	}

	private void applyUnilateralArms(
		float sideSign,
		float desiredRightXRot,
		float desiredRightZRot,
		float desiredLeftXRot,
		float desiredLeftZRot,
		float freeXRot,
		float freeZRot,
		float freeWeight
	) {
		if (sideSign > 0.0f) {
			this.rightArmXRot = desiredRightXRot;
			this.rightArmZRot = desiredRightZRot;
			this.rightArmOverrideWeight = this.rightHandIkWeight;

			this.leftArmXRot = freeXRot;
			this.leftArmZRot = freeZRot;
			this.leftArmOverrideWeight = freeWeight;
		} else {
			this.leftArmXRot = desiredLeftXRot;
			this.leftArmZRot = desiredLeftZRot;
			this.leftArmOverrideWeight = this.leftHandIkWeight;

			this.rightArmXRot = freeXRot;
			this.rightArmZRot = freeZRot;
			this.rightArmOverrideWeight = freeWeight;
		}
	}

	private boolean solveSingleHandIk(
		double shX,
		double shY,
		double shZ,
		double targetX,
		double targetY,
		double targetZ,
		float fwdX,
		float fwdZ,
		float rightX,
		float rightZ,
		float velForward,
		float maxReach,
		float maxReachSq
	) {
		double dx = targetX - shX;
		double dy = targetY - shY;
		double dz = targetZ - shZ;
		double distSq = dx * dx + dy * dy + dz * dz;

		float localForward = (float) (dx * fwdX + dz * fwdZ);
		float localRight = (float) (dx * rightX + dz * rightZ);
		float localDown = (float) (-dy);

		if (distSq > maxReachSq * 1.55f || localForward < -0.62f) {
			this.solvedIkWeight = 0.0f;
			return false;
		}

		float dist = (float) Math.sqrt(distSq);
		float reachFade = 1.0f - smoothstep(maxReach * 0.72f, maxReach * 1.20f, dist);
		float behindFade = smoothstep(-0.62f, -0.18f, localForward);
		float speedGate = smoothstep(-0.5f, 1.2f, velForward);
		this.solvedIkWeight = clamp(reachFade * behindFade * Math.max(0.35f, speedGate), 0.0f, 1.0f);

		float horizDown = (float) Math.hypot(localRight, localDown);
		// In ModelPart space: +Y is down, -Z is forward. Overhead grab (dy > 0 -> localDown < 0) maps cleanly via atan2!
		float pitch = (float) Math.atan2(-localForward, localDown);
		this.solvedIkXRot = clamp(pitch, -2.85f, 1.15f);
		this.solvedIkZRot = clamp((float) Math.atan2(localRight, Math.max(0.10f, horizDown)), -1.10f, 1.10f);
		return true;
	}

	public void reset() {
		this.flow = 0.0f;
		this.compactPosture = false;
		this.compactBlend = 0.0f;
		this.prevCompactOrVault = false;
		this.stepAbsorbSpring.reset();
		this.stepAbsorbYPx = 0.0f;
		this.anchorActive = false;
		this.vaultType = VAULT_NONE;
		this.handSide = 1;
		this.faceNormalX = 0.0f;
		this.faceNormalZ = 0.0f;
		this.anchorAgeSec = 0.0f;
		this.vaultWeight = 0.0f;
		this.handIkWeight = 0.0f;
		this.rightHandIkWeight = 0.0f;
		this.leftHandIkWeight = 0.0f;
		this.kongAirbornePrep = false;
		this.kongAirPrepWeight = 0.0f;
		this.catState = CAT_NONE;
		this.catTraverseSpeed = 0.0f;
		this.catTraverseSpeedSmooth = 0.0f;
		this.catTraversePhase = 0.0f;
		this.catClimbRightLead = true;
		this.catWeight = 0.0f;
		this.catClimbWeight = 0.0f;
		this.catImpactSpring.reset();
		this.catSmoothHeadYawRad = 0.0f;
		this.catHeadYawInit = false;
		this.wallKickTimer = 0.0f;
		this.wallKickWeight = 0.0f;
		this.wallKickLegSide = 1;
		this.wallKickPulsePending = false;
		this.slideChoreographer.reset();
		this.rollUnderChoreographer.reset();
		this.barPoleChoreographer.reset();
		this.wallRunChoreographer.reset();
		this.diveVaultChoreographer.reset();
		this.vanillaHeadPitchRad = 0.0f;
		this.vanillaRightArmXRot = 0.0f;
		this.vanillaLeftArmXRot = 0.0f;
		this.vanillaRightLegXRot = 0.0f;
		this.vanillaLeftLegXRot = 0.0f;
		this.liveCeilingClearance = 3.0f;
		this.activeWeight = 0.0f;
		this.transitionTriggered = false;
		clearPoseOutputs();
	}

	private void decayVaultWeights(float dt, float targetRightIk, float targetLeftIk, float targetVault, float targetKongPrep) {
		if (dt <= 0.0f) {
			return;
		}
		float rRate = targetRightIk > this.rightHandIkWeight ? 30.0f : 16.0f;
		this.rightHandIkWeight += (targetRightIk - this.rightHandIkWeight) * clamp(dt * rRate, 0.0f, 1.0f);
		if (targetRightIk == 0.0f && this.rightHandIkWeight < 0.005f) {
			this.rightHandIkWeight = 0.0f;
		}

		float lRate = targetLeftIk > this.leftHandIkWeight ? 30.0f : 16.0f;
		this.leftHandIkWeight += (targetLeftIk - this.leftHandIkWeight) * clamp(dt * lRate, 0.0f, 1.0f);
		if (targetLeftIk == 0.0f && this.leftHandIkWeight < 0.005f) {
			this.leftHandIkWeight = 0.0f;
		}

		this.handIkWeight = Math.max(this.rightHandIkWeight, this.leftHandIkWeight);

		float vaultRate = targetVault > this.vaultWeight ? 24.0f : 13.0f;
		this.vaultWeight += (targetVault - this.vaultWeight) * clamp(dt * vaultRate, 0.0f, 1.0f);
		if (targetVault == 0.0f && this.vaultWeight < 0.005f) {
			this.vaultWeight = 0.0f;
		}

		float prepRate = targetKongPrep > this.kongAirPrepWeight ? 18.0f : 15.0f;
		this.kongAirPrepWeight += (targetKongPrep - this.kongAirPrepWeight) * clamp(dt * prepRate, 0.0f, 1.0f);
		if (targetKongPrep == 0.0f && this.kongAirPrepWeight < 0.005f) {
			this.kongAirPrepWeight = 0.0f;
		}
	}

	private void clearPoseOutputs() {
		this.bodyXRot = 0.0f;
		this.bodyYRot = 0.0f;
		this.bodyZRot = 0.0f;
		this.bodyXOffsetPx = 0.0f;
		this.bodyYOffsetPx = 0.0f;
		this.bodyZOffsetPx = 0.0f;
		this.headXRot = 0.0f;
		this.headYRot = 0.0f;
		this.headZRot = 0.0f;
		this.headXOffsetPx = 0.0f;
		this.headYOffsetPx = 0.0f;
		this.headZOffsetPx = 0.0f;
		this.rightArmXRot = 0.0f;
		this.rightArmZRot = 0.0f;
		this.rightArmXOffsetPx = 0.0f;
		this.rightArmYOffsetPx = 0.0f;
		this.rightArmZOffsetPx = 0.0f;
		this.rightArmOverrideWeight = 0.0f;
		this.leftArmXRot = 0.0f;
		this.leftArmZRot = 0.0f;
		this.leftArmXOffsetPx = 0.0f;
		this.leftArmYOffsetPx = 0.0f;
		this.leftArmZOffsetPx = 0.0f;
		this.leftArmOverrideWeight = 0.0f;
		this.hasExplicitArmOffsets = false;
		this.preCancelledVanilla = false;
		this.rightLegXRot = 0.0f;
		this.rightLegYRot = 0.0f;
		this.rightLegZRot = 0.0f;
		this.rightLegXOffsetPx = 0.0f;
		this.rightLegYOffsetPx = 0.0f;
		this.rightLegZOffsetPx = 0.0f;
		this.leftLegXRot = 0.0f;
		this.leftLegYRot = 0.0f;
		this.leftLegZRot = 0.0f;
		this.leftLegXOffsetPx = 0.0f;
		this.leftLegYOffsetPx = 0.0f;
		this.leftLegZOffsetPx = 0.0f;
		this.legOverrideWeight = 0.0f;
	}

	private static float smoothstep(float edge0, float edge1, float x) {
		return HydrostatMath.smoothstep(edge0, edge1, x);
	}

	private static float clamp(float value, float min, float max) {
		return HydrostatMath.clampFiniteZero(value, min, max);
	}
}
