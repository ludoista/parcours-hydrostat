package dev.ludoista.hydrostat.client.state;

import dev.ludoista.hydrostat.client.compat.bettercombat.BetterCombatBlendMath;
import dev.ludoista.hydrostat.client.compat.bettercombat.BetterCombatCompatBridge;
import dev.ludoista.hydrostat.client.compat.bettercombat.BetterCombatSnapshot;
import dev.ludoista.hydrostat.client.config.HydrostatConfig;
import dev.ludoista.hydrostat.client.physics.locomotion.ClimbPoseHelper;
import dev.ludoista.hydrostat.client.physics.locomotion.ClimbRungSolver;
import dev.ludoista.hydrostat.client.physics.choreography.ElytraWingsuitChoreographer;
import dev.ludoista.hydrostat.client.physics.probe.EnvironmentContextProbe;
import dev.ludoista.hydrostat.client.physics.probe.FootGroundProbe;
import dev.ludoista.hydrostat.client.physics.locomotion.GroundedGaitChoreographer;
import dev.ludoista.hydrostat.client.physics.choreography.HeldToolChoreographer;
import dev.ludoista.hydrostat.client.physics.choreography.HurtReactionSolver;
import dev.ludoista.hydrostat.client.physics.choreography.LimbEnvironmentIkSolver;
import dev.ludoista.hydrostat.client.physics.choreography.MountVehicleSolver;
import dev.ludoista.hydrostat.client.physics.choreography.SwimCrawlSolver;
import dev.ludoista.hydrostat.client.physics.math.HydrostatMath;
import dev.ludoista.hydrostat.client.physics.math.MuscleJoint;
import dev.ludoista.hydrostat.client.physics.parkour.ParkourReactiveSolver;
import dev.ludoista.hydrostat.client.physics.math.PoseInertializer;
import dev.ludoista.hydrostat.client.physics.locomotion.ProceduralFootStepper;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Avatar;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUseAnimation;
import net.minecraft.world.item.SwingAnimationType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import org.joml.Quaternionf;

/**
 * Per-player physical state stored outside the singleton {@code PlayerModel}.
 * Runs directional world-space foot-locking IK ({@link ProceduralFootStepper}), rigid-body voxel
 * repulsion &amp; limb anti-clipping ({@link EnvironmentContextProbe}), world-space hand-on-wall
 * 3D spherical IK, anatomical sprint biomechanics, and 3-phase ballistic jump physics
 * with zero per-frame heap allocations.
 */
public final class HydrostatEntityState {
	/** Hard visual displacement cap: 0.25 blocks = 4.0 model pixels (16 px = 1 block). */
	public static final float MAX_VISUAL_OFFSET_PX = 4.0f;

	private static final float TORSO_HEIGHT_PX = 12.0f;
	private static final float HIP_HALF_WIDTH_PX = 1.9f;
	private static final float SHOULDER_X_PX = 5.0f;
	private static final float SHOULDER_Y_PX = 2.0f;
	private static final float SHOULDER_HEIGHT_BLOCKS = 1.375f;
	private static final float BLOCKS_TO_MODEL_PX = 16.0f;
	private static final float ANGLE_EPSILON = 1.0e-4f;
	private static final float DEG_TO_RAD = Mth.PI / 180.0f;
	private static final double TELEPORT_DIST_SQ = 9.0;
	private static final long MAX_FRAME_GAP_BEFORE_RESET = 2L;

	private static final float MAX_TORSO_PITCH = 0.64f;
	private static final float MAX_TORSO_ROLL = 0.42f;
	private static final float MAX_TORSO_YAW = 0.52f;
	private static final float MAX_HEAD_YAW = 0.34f;
	private static final float MAX_HEAD_PITCH = 0.32f;
	private static final float MAX_ARM_PITCH = 0.55f;
	private static final float MAX_ARM_ROLL = 0.42f;
	private static final float MIN_SQUASH_PX = -1.3f;
	private static final float MAX_SQUASH_PX = 3.8f;
	private static final float MAX_HIP_ROLL = 0.24f;
	private static final float MAX_TOTAL_LEG_XROT = 1.48f;
	private static final float MAX_TOTAL_LEG_ZROT = 0.85f;
	private static final float MAX_LEG_YROT = 0.35f;
	private static final float MAX_LEG_X_PIVOT_PX = 1.05f;

	private long lastSimulatedFrame = -1L;
	private boolean hasHistory;

	private double prevX;
	private double prevY;
	private double prevZ;
	private float filteredVelX;
	private float filteredVelY;
	private float filteredVelZ;
	private float prevFilteredVelX;
	private float prevFilteredVelY;
	private float prevFilteredVelZ;
	private float filteredHorizSpeed;
	private float prevFilteredHorizSpeed;
	private float prevBodyRotDeg;
	private float prevLookYawDeg;
	private boolean wasOnGround = true;
	private boolean wasInWater;
	private boolean wasClimbing;
	private boolean wasMounted;
	private boolean wasVehicleOnGround = true;
	private boolean wasFootGroundActive;
	private float mountedBlend = 0.0f;
	private boolean wasJumpTakeoff;
	private boolean jumpLeadRight = true;
	private boolean hasTakeoffPoint;
	private double takeoffWorldX;
	private double takeoffWorldY;
	private double takeoffWorldZ;
	private float peakFallDistance;
	private float peakFallSpeed;
	private float airborneTime;
	private float groundedTime = 1.0f;
	private float edgeTeeterTime;
	private float simTime;
	private float poseWeight = 1.0f;
	private float waterFootBlend = 1.0f;
	private float waterTreadBlend = 0.0f;
	private float wadeBlend = 0.0f;
	private float swimStrokePhase = 0.0f;
	public float swimWallUpright = 0.0f;
	public float swimCeilingDropBlocks = 0.0f;
	public float activeCrawlBlend = 0.0f;
	private float crawlPhase = 0.0f;
	private float climbBlend = 0.0f;
	private float climbTopOutBlend = 0.0f;
	private float climbTopBalanceBlend = 0.0f;
	private float climbSingleStepBlend = 0.0f;
	private float scaffPullFwdPx = 0.0f;
	private float scaffPullRightPx = 0.0f;
	private boolean climbTopStepRightLead = true;
	private boolean wasClimbTopStep;
	private float climbHeadYawCompRad = 0.0f;
	private float smoothClimbHeadYawRad = 0.0f;
	private final BlockPos.MutableBlockPos scratchBlockPos = new BlockPos.MutableBlockPos();
	private float groundedLegBlend = 0.0f;
	private float airborneLegBlend = 0.0f;
	private float proceduralArmBlend = 0.0f;
	private float rightArmFreeBlend = 1.0f;
	private float leftArmFreeBlend = 1.0f;
	private float rightArmInertiaBlend = 1.0f;
	private float leftArmInertiaBlend = 1.0f;
	private float prevSwingAnimation = 0.0f;

	// Smooth hip-centered swimming & Elytra wingsuit rotation, turn banking, and wall-facing climb yaw read by AvatarRendererMixin
	public float smoothSwimBlend;
	public float smoothSwimPitchDeg;
	public float swimBankRollDeg;
	public float smoothElytraBlend;
	public float smoothElytraPitchDeg;
	public float elytraBankRollDeg;
	public float elytraWallSplatBlend;
	public float elytraWallSplatPushX;
	public float elytraWallSplatPushZ;
	public float elytraWallSplatYawDeltaDeg;
	public float elytraLandingFlareBlend;
	public float elytraAvoidShiftX;
	public float elytraAvoidShiftY;
	public float elytraAvoidShiftZ;
	public float climbBodyYawDeltaDeg;

	// Non-oscillatory hip baseline (terrain + sprint stance drop) for exact in-phase head stabilization
	private float currentHipStaticYPx;
	private boolean lastIsCrouching;
	private float lastSprintFactor;

	// Instantaneous analytic IK results for legs (zero spring lag = zero floor sliding)
	private float solvedRightLegXOff;
	private float solvedRightLegYOff;
	private float solvedRightLegZOff;
	private float solvedRightLegXRotDelta;
	private float solvedRightLegYRotDelta;
	private float solvedRightLegZRotDelta;

	private float solvedLeftLegXOff;
	private float solvedLeftLegYOff;
	private float solvedLeftLegZOff;
	private float solvedLeftLegXRotDelta;
	private float solvedLeftLegYRotDelta;
	private float solvedLeftLegZRotDelta;

	// Exact vanilla arm/leg walk-swing cancellation factors (recomputed even when dt == 0)
	private float rightArmVanillaCancelXRot;
	private float leftArmVanillaCancelXRot;
	private float lastTotalLegCancelRight;
	private float lastTotalLegCancelLeft;
	private float lastVanillaRightLegXRot;
	private float lastVanillaLeftLegXRot;
	private boolean wasParkourLegOverride;
	private float lastDesiredRightLegXRot;
	private float lastDesiredLeftLegXRot;
	private float lastRightVanillaArmFactor;
	private float lastLeftVanillaArmFactor;
	private float lastRightItemLiftCancel;
	private float lastLeftItemLiftCancel;

	// Universal Better Combat + PAL per-bone ownership weights & combat synergy state (zero allocation)
	private final BetterCombatSnapshot bcSnapshot = new BetterCombatSnapshot();
	private float bcRightArmWeight;
	private float bcLeftArmWeight;
	private float bcBodyWeight;
	private float bcHeadWeight;
	private float bcRightLegWeight;
	private float bcLeftLegWeight;
	private float bcTwoHandedPoseBlend;
	private float bcAttackingBlend;
	private float bcFullBodyBlend;
	private boolean prevBcInUpswing;
	private boolean prevBcAttackActive;
	private boolean wasBcFullBodyActive;

	// Simple, organic procedural damage reaction solver (independent of Better Combat)
	private final HurtReactionSolver hurtReaction = new HurtReactionSolver();
	private float prevRawVelX;
	private float prevRawVelZ;

	// Rigid-body head/torso repulsion limits computed per frame
	private float maxAllowedForwardPitch = MAX_TORSO_PITCH;
	private float maxAllowedBackwardPitch = -MAX_TORSO_PITCH;

	private static final int MUSCLE_JOINT_COUNT = 44;

	private final MuscleJoint[] allJoints = new MuscleJoint[MUSCLE_JOINT_COUNT];
	private int registeredJointCount;

	// Upper-body inertial & hydrostatic muscle joints
	private final MuscleJoint torsoPitch = registerJoint(-MAX_TORSO_PITCH, MAX_TORSO_PITCH);
	private final MuscleJoint torsoRoll = registerJoint(-MAX_TORSO_ROLL, MAX_TORSO_ROLL);
	private final MuscleJoint torsoYawDrag = registerJoint(-MAX_TORSO_YAW, MAX_TORSO_YAW);
	private final MuscleJoint headYawDrag = registerJoint(-MAX_HEAD_YAW, MAX_HEAD_YAW);
	private final MuscleJoint headPitchDrag = registerJoint(-MAX_HEAD_PITCH, MAX_HEAD_PITCH);
	private final MuscleJoint armPitchInertia = registerJoint(-MAX_ARM_PITCH, MAX_ARM_PITCH);
	private final MuscleJoint armRollInertia = registerJoint(-MAX_ARM_ROLL, MAX_ARM_ROLL);
	private final MuscleJoint verticalSquash = registerJoint(MIN_SQUASH_PX, MAX_SQUASH_PX);

	// Dedicated additive landing absorption & recovery layer (runs smoothly over active locomotion)
	private final MuscleJoint landingSquash = registerJoint(-0.40f, 3.8f);
	private final MuscleJoint landingLean = registerJoint(-0.10f, 0.48f);
	private final MuscleJoint landingArmBrace = registerJoint(-0.12f, 0.75f);

	// World-space foot-locking stepper, grounded gait choreographer, held-tool choreographer & pelvis coupling
	private final FootGroundProbe footProbe = new FootGroundProbe();
	private final ProceduralFootStepper footStepper = new ProceduralFootStepper(this.footProbe);
	private final GroundedGaitChoreographer gaitChoreographer = new GroundedGaitChoreographer();
	private final HeldToolChoreographer toolChoreographer = new HeldToolChoreographer();
	private final ElytraWingsuitChoreographer elytraChoreographer = new ElytraWingsuitChoreographer();
	private final ClimbRungSolver climbRungSolver = new ClimbRungSolver();
	private final MountVehicleSolver mountVehicleSolver = new MountVehicleSolver();
	private final LimbEnvironmentIkSolver limbIkSolver = new LimbEnvironmentIkSolver();
	private final SwimCrawlSolver swimCrawlSolver = new SwimCrawlSolver();
	private final MuscleJoint hipYOffset = registerJoint(-MAX_VISUAL_OFFSET_PX, MAX_VISUAL_OFFSET_PX);
	private final MuscleJoint hipRoll = registerJoint(-MAX_HIP_ROLL, MAX_HIP_ROLL);

	// Smooth airborne leg pose joints (departure stretch, pure mid-air inertia, ballistic landing reach)
	private final MuscleJoint airRightLegY = registerJoint(-3.6f, 3.2f);
	private final MuscleJoint airRightLegZ = registerJoint(-3.6f, 3.6f);
	private final MuscleJoint airRightLegXRot = registerJoint(-1.05f, 0.95f);
	private final MuscleJoint airRightLegZRot = registerJoint(-0.55f, 0.55f);
	private final MuscleJoint airLeftLegY = registerJoint(-3.6f, 3.2f);
	private final MuscleJoint airLeftLegZ = registerJoint(-3.6f, 3.6f);
	private final MuscleJoint airLeftLegXRot = registerJoint(-1.05f, 0.95f);
	private final MuscleJoint airLeftLegZRot = registerJoint(-0.55f, 0.55f);

	// Environment sensor, rigid-body repulsion & smooth 3D arm/body contact joints
	private final EnvironmentContextProbe envProbe = new EnvironmentContextProbe();
	private final MuscleJoint rightArmProcXRot = registerJoint(-2.85f, 1.95f);
	private final MuscleJoint rightArmProcYRot = registerJoint(-1.25f, 1.25f);
	private final MuscleJoint rightArmProcZRot = registerJoint(-1.75f, 1.75f);
	private final MuscleJoint rightArmProcXOff = registerJoint(-2.4f, 2.4f);
	private final MuscleJoint rightArmProcZOff = registerJoint(-2.4f, 2.4f);

	private final MuscleJoint leftArmProcXRot = registerJoint(-2.85f, 1.95f);
	private final MuscleJoint leftArmProcYRot = registerJoint(-1.25f, 1.25f);
	private final MuscleJoint leftArmProcZRot = registerJoint(-1.75f, 1.75f);
	private final MuscleJoint leftArmProcXOff = registerJoint(-2.4f, 2.4f);
	private final MuscleJoint leftArmProcZOff = registerJoint(-2.4f, 2.4f);

	private final MuscleJoint contextTorsoXOff = registerJoint(-3.2f, 3.2f);
	private final MuscleJoint contextTorsoYOff = registerJoint(-2.0f, 3.6f);
	private final MuscleJoint contextTorsoZOff = registerJoint(-3.0f, 3.2f);
	private final MuscleJoint contextTorsoPitch = registerJoint(-0.38f, 0.50f);
	private final MuscleJoint contextTorsoRoll = registerJoint(-0.30f, 0.30f);

	// Pose-space inertialization for smooth state/bypass/combat transitions
	private final PoseInertializer poseInertializer = new PoseInertializer();
	private final ParkourReactiveSolver parkourSolver = new ParkourReactiveSolver();
	private final ClimbPoseHelper.ArmIkResult ladderArmIkOut = new ClimbPoseHelper.ArmIkResult();
	private boolean prevBypassInWater;
	private boolean prevBypassElytra;
	private boolean prevBypassClimbing;
	private boolean prevBypassMounted;
	private final MuscleJoint contextHeadPitch = registerJoint(-0.30f, 0.28f);
	private final MuscleJoint actionHeadRoll = registerJoint(-0.18f, 0.18f);

	// Universal ArmPose transition dampers: absorb instantaneous Vanilla snaps (spyglass, spear, shield, bow, item switch)
	private final MuscleJoint rightPoseTransX = registerJoint(-2.6f, 2.6f);
	private final MuscleJoint rightPoseTransY = registerJoint(-2.2f, 2.2f);
	private final MuscleJoint rightPoseTransZ = registerJoint(-2.2f, 2.2f);
	private final MuscleJoint leftPoseTransX = registerJoint(-2.6f, 2.6f);
	private final MuscleJoint leftPoseTransY = registerJoint(-2.2f, 2.2f);
	private final MuscleJoint leftPoseTransZ = registerJoint(-2.2f, 2.2f);
	private HumanoidModel.ArmPose prevRightArmPose;
	private HumanoidModel.ArmPose prevLeftArmPose;
	private float lastVanillaRightX, lastVanillaRightY, lastVanillaRightZ;
	private float lastVanillaLeftX, lastVanillaLeftY, lastVanillaLeftZ;
	private boolean hasVanillaArmCapture;
	private long lastArmCaptureFrame = -1L;

	public float rightArmPoseTransX;
	public float rightArmPoseTransY;
	public float rightArmPoseTransZ;
	public float leftArmPoseTransX;
	public float leftArmPoseTransY;
	public float leftArmPoseTransZ;

	// Pre-allocated quaternion synced to torso rotation for zero-allocation WingsLayer transforms
	public final Quaternionf bodyPoseQuat = new Quaternionf();

	// Cached additive deltas read by PlayerModelMixin (zero allocation, idempotent per frame)
	public boolean hasActiveDeltas;
	public float bodyXRot;
	public float bodyYRot;
	public float bodyZRot;
	public float bodyXOffset;
	public float bodyYOffset;
	public float bodyZOffset;

	public float headXRot;
	public float headYRot;
	public float headZRot;
	public float headXOffset;
	public float headYOffset;
	public float headZOffset;

	public float rightArmXRot;
	public float rightArmYRot;
	public float rightArmZRot;
	public float rightArmXOffset;
	public float rightArmYOffset;
	public float rightArmZOffset;

	public float leftArmXRot;
	public float leftArmYRot;
	public float leftArmZRot;
	public float leftArmXOffset;
	public float leftArmYOffset;
	public float leftArmZOffset;

	public float rightLegXOffset;
	public float rightLegYOffset;
	public float rightLegZOffset;
	public float rightLegXRot;
	public float rightLegYRot;
	public float rightLegZRot;

	public float leftLegXOffset;
	public float leftLegYOffset;
	public float leftLegZOffset;
	public float leftLegXRot;
	public float leftLegYRot;
	public float leftLegZRot;

	public long lastSimulatedFrame() {
		return this.lastSimulatedFrame;
	}

	public boolean copyDebugPoseSnapshot(float[] out) {
		if (out == null || out.length < 48) {
			return false;
		}
		out[0] = this.bodyXOffset;
		out[1] = this.bodyYOffset;
		out[2] = this.bodyZOffset;
		out[3] = this.bodyXRot;
		out[4] = this.bodyYRot;
		out[5] = this.bodyZRot;

		out[6] = this.headXOffset;
		out[7] = this.headYOffset;
		out[8] = this.headZOffset;
		out[9] = this.headXRot;
		out[10] = this.headYRot;
		out[11] = this.headZRot;

		out[12] = this.rightArmXOffset;
		out[13] = this.rightArmYOffset;
		out[14] = this.rightArmZOffset;
		out[15] = this.rightArmXRot;
		out[16] = this.rightArmYRot;
		out[17] = this.rightArmZRot;

		out[18] = this.leftArmXOffset;
		out[19] = this.leftArmYOffset;
		out[20] = this.leftArmZOffset;
		out[21] = this.leftArmXRot;
		out[22] = this.leftArmYRot;
		out[23] = this.leftArmZRot;

		out[24] = this.rightLegXOffset;
		out[25] = this.rightLegYOffset;
		out[26] = this.rightLegZOffset;
		out[27] = this.rightLegXRot;
		out[28] = this.rightLegYRot;
		out[29] = this.rightLegZRot;

		out[30] = this.leftLegXOffset;
		out[31] = this.leftLegYOffset;
		out[32] = this.leftLegZOffset;
		out[33] = this.leftLegXRot;
		out[34] = this.leftLegYRot;
		out[35] = this.leftLegZRot;

		out[36] = this.parkourSolver.activeWeight;
		out[37] = this.parkourSolver.getUnderWeight();
		out[38] = this.parkourSolver.getRollPhase();
		out[39] = this.parkourSolver.getCompactBlend();
		out[40] = this.parkourSolver.stepAbsorbYPx;
		out[41] = this.parkourSolver.getLegOverrideWeight();
		out[42] = this.lastVanillaRightLegXRot;
		out[43] = this.parkourSolver.bodyYOffsetPx;
		out[44] = this.parkourSolver.bodyZOffsetPx;
		out[45] = this.hasActiveDeltas ? 1.0f : 0.0f;
		out[46] = this.poseInertializer.isActive() ? 1.0f : 0.0f;
		out[47] = this.prevBodyRotDeg;
		if (out.length >= 64) {
			out[48] = this.parkourSolver.getBarPoleWeight();
			out[49] = this.parkourSolver.getDiveVaultWeight();
			out[50] = this.parkourSolver.getWallRunWeight();
			out[51] = this.parkourSolver.getSlideWeight();
			out[52] = this.parkourSolver.getCatCombinedWeight();
			out[53] = this.parkourSolver.getWallKickWeight();
			out[54] = this.parkourSolver.rightArmOverrideWeight;
			out[55] = this.parkourSolver.leftArmOverrideWeight;
			out[56] = this.parkourSolver.getLiveCeilingClearance();
			out[57] = this.parkourSolver.isUnderAxialSpinActive() ? 1.0f : 0.0f;
			out[58] = this.poseInertializer.getRemainingSeconds();
			out[59] = (float) this.parkourSolver.getBarPoleRenderMode();
			out[60] = this.parkourSolver.getBarPoleClimbPhase();
			out[61] = this.parkourSolver.getBarPoleLegPendulumPitch();
			out[62] = this.parkourSolver.getBarPoleLegPendulumRoll();
			out[63] = this.lastSprintFactor;
		}
		return true;
	}

	/**
	 * Captures instantaneous Vanilla {@link HumanoidModel.ArmPose} snaps (spyglass, spear, shield, bow, item switch)
	 * at most once per real world render frame and injects the exact angular delta into critically-damped
	 * transition dampers so every Vanilla pose change eases smoothly instead of clicking.
	 */
	public void captureVanillaArmTransition(
		HumanoidModel.ArmPose rightPose,
		float rX,
		float rY,
		float rZ,
		HumanoidModel.ArmPose leftPose,
		float lX,
		float lY,
		float lZ
	) {
		if (this.lastArmCaptureFrame == this.lastSimulatedFrame) {
			return;
		}
		this.lastArmCaptureFrame = this.lastSimulatedFrame;

		if (this.hasVanillaArmCapture) {
			if (rightPose != this.prevRightArmPose && this.bcRightArmWeight < 0.15f) {
				this.rightPoseTransX.addValue(this.lastVanillaRightX - rX);
				this.rightPoseTransY.addValue(this.lastVanillaRightY - rY);
				this.rightPoseTransZ.addValue(this.lastVanillaRightZ - rZ);
			}
			if (leftPose != this.prevLeftArmPose && this.bcLeftArmWeight < 0.15f) {
				this.leftPoseTransX.addValue(this.lastVanillaLeftX - lX);
				this.leftPoseTransY.addValue(this.lastVanillaLeftY - lY);
				this.leftPoseTransZ.addValue(this.lastVanillaLeftZ - lZ);
			}
		}

		this.prevRightArmPose = rightPose;
		this.prevLeftArmPose = leftPose;
		this.lastVanillaRightX = rX;
		this.lastVanillaRightY = rY;
		this.lastVanillaRightZ = rZ;
		this.lastVanillaLeftX = lX;
		this.lastVanillaLeftY = lY;
		this.lastVanillaLeftZ = lZ;
		this.hasVanillaArmCapture = true;

		float wR = this.poseWeight * (1.0f - this.bcRightArmWeight);
		float wL = this.poseWeight * (1.0f - this.bcLeftArmWeight);
		this.rightArmPoseTransX = this.rightPoseTransX.value() * wR;
		this.rightArmPoseTransY = this.rightPoseTransY.value() * wR;
		this.rightArmPoseTransZ = this.rightPoseTransZ.value() * wR;
		this.leftArmPoseTransX = this.leftPoseTransX.value() * wL;
		this.leftArmPoseTransY = this.leftPoseTransY.value() * wL;
		this.leftArmPoseTransZ = this.leftPoseTransZ.value() * wL;
	}

	/**
	 * Updates this entity's physical state at most once per real world render frame.
	 */
	public void update(
		Avatar avatar,
		AvatarRenderState renderState,
		long worldFrameId,
		float dt,
		float partialTick,
		boolean isLocalPlayer,
		HitResult localHitResult
	) {
		if (this.lastSimulatedFrame == worldFrameId) {
			return;
		}

		HydrostatConfig config = HydrostatConfig.get();
		if (!config.enabled || config.globalIntensity <= 1.0e-4f) {
			this.lastSimulatedFrame = worldFrameId;
			this.hasHistory = false;
			clearDeltas();
			return;
		}

		double curX = renderState.x;
		double curY = renderState.y;
		double curZ = renderState.z;
		float bodyRotDeg = renderState.bodyRot;
		boolean onGround = avatar.onGround();

		long frameGap = this.lastSimulatedFrame >= 0L ? (worldFrameId - this.lastSimulatedFrame) : 0L;
		this.lastSimulatedFrame = worldFrameId;

		if (dt <= 1.0e-6f) {
			if (this.hasHistory) {
				float pausedWalkSpeed = renderState.walkAnimationSpeed;
				float pausedSpeedValue = safeSpeedValue(renderState);
				float pausedWalkPhase = renderState.walkAnimationPos * 0.6662f;
				float pausedVanillaRightLeg = computeVanillaLegXRot(pausedWalkPhase, pausedWalkSpeed, pausedSpeedValue);
				float pausedVanillaRightArm = computeVanillaArmXRot(pausedWalkPhase, pausedWalkSpeed, pausedSpeedValue, true);
				float pausedVanillaLeftArm = computeVanillaArmXRot(pausedWalkPhase, pausedWalkSpeed, pausedSpeedValue, false);

				this.lastVanillaRightLegXRot = pausedVanillaRightLeg;
				this.lastVanillaLeftLegXRot = -pausedVanillaRightLeg;
				this.solvedRightLegXRotDelta = this.lastDesiredRightLegXRot - pausedVanillaRightLeg * this.lastTotalLegCancelRight;
				this.solvedLeftLegXRotDelta = this.lastDesiredLeftLegXRot + pausedVanillaRightLeg * this.lastTotalLegCancelLeft;
				this.rightArmVanillaCancelXRot = -pausedVanillaRightArm * this.lastRightVanillaArmFactor + this.lastRightItemLiftCancel;
				this.leftArmVanillaCancelXRot = -pausedVanillaLeftArm * this.lastLeftVanillaArmFactor + this.lastLeftItemLiftCancel;
				bakeDeltas(config, 0.0f);
			}
			return;
		}

		double dx = curX - this.prevX;
		double dy = curY - this.prevY;
		double dz = curZ - this.prevZ;
		double distSq = dx * dx + dy * dy + dz * dz;

		// Allow larger single-frame travel while flying at high speed with Elytra (e.g. chunk-generation hitches)
		// so discovering new chunks never triggers a false teleport reset!
		double effectiveTeleportDistSq = renderState.isFallFlying ? 400.0 : TELEPORT_DIST_SQ;
		if (!this.hasHistory || frameGap > MAX_FRAME_GAP_BEFORE_RESET || distSq > effectiveTeleportDistSq) {
			resetHistory(avatar, renderState, config, curX, curY, curZ, bodyRotDeg, onGround);
			bakeDeltas(config, 0.0f);
			return;
		}

		float clampedDt = dt > MuscleJoint.MAX_DT ? MuscleJoint.MAX_DT : dt;
		this.simTime += clampedDt;

		// True 20-TPS tick velocity from Entity (xo/yo/zo -> getX/Y/Z) for LocalPlayer;
		// for RemotePlayer in multiplayer, network position packets interpolate smoothly via renderState.x/y/z
		// while xo/yo/zo can stall between packets, so we blend with interpolated frame velocity!
		boolean isMounted = renderState.isPassenger;
		Entity vehicle = isMounted ? avatar.getVehicle() : null;
		Entity velSource = vehicle != null ? vehicle : avatar;
		float tickVelX = (float) ((velSource.getX() - velSource.xo) * 20.0);
		float tickVelY = (float) ((velSource.getY() - velSource.yo) * 20.0);
		float tickVelZ = (float) ((velSource.getZ() - velSource.zo) * 20.0);
		float rawVelX;
		float rawVelY;
		float rawVelZ;
		if (isLocalPlayer) {
			rawVelX = tickVelX;
			rawVelY = tickVelY;
			rawVelZ = tickVelZ;
		} else {
			float interpVelX = clamp((float) (dx / clampedDt), -45.0f, 45.0f);
			float interpVelY = clamp((float) (dy / clampedDt), -45.0f, 45.0f);
			float interpVelZ = clamp((float) (dz / clampedDt), -45.0f, 45.0f);
			float tickHorizSq = tickVelX * tickVelX + tickVelZ * tickVelZ;
			float interpHorizSq = interpVelX * interpVelX + interpVelZ * interpVelZ;
			if (tickHorizSq < 0.04f && interpHorizSq > 0.04f) {
				rawVelX = interpVelX;
				rawVelY = interpVelY;
				rawVelZ = interpVelZ;
			} else {
				rawVelX = tickVelX * 0.45f + interpVelX * 0.55f;
				rawVelY = tickVelY * 0.45f + interpVelY * 0.55f;
				rawVelZ = tickVelZ * 0.45f + interpVelZ * 0.55f;
			}
		}

		float targetMounted = isMounted ? 1.0f : 0.0f;
		this.mountedBlend += (targetMounted - this.mountedBlend) * clamp(clampedDt * (isMounted ? 12.0f : 11.0f), 0.0f, 1.0f);
		if (!isMounted && this.mountedBlend < 0.004f) {
			this.mountedBlend = 0.0f;
		}
		float nonMountWeight = 1.0f - this.mountedBlend;

		float velAlpha = clampedDt * 14.0f;
		if (velAlpha > 1.0f) {
			velAlpha = 1.0f;
		}
		this.prevFilteredVelX = this.filteredVelX;
		this.prevFilteredVelY = this.filteredVelY;
		this.prevFilteredVelZ = this.filteredVelZ;
		this.filteredVelX += (rawVelX - this.filteredVelX) * velAlpha;
		this.filteredVelY += (rawVelY - this.filteredVelY) * velAlpha;
		this.filteredVelZ += (rawVelZ - this.filteredVelZ) * velAlpha;

		float rawHorizSpeed = Mth.sqrt(rawVelX * rawVelX + rawVelZ * rawVelZ);
		// Preserve reversal sign ONLY on >90-deg opposite-direction cuts so smooth turns have zero chord-shortening dip
		boolean reversingCut = (rawVelX * this.filteredVelX + rawVelZ * this.filteredVelZ) < -0.05f;
		float signedRawSpeed = reversingCut ? -rawHorizSpeed : rawHorizSpeed;
		this.prevFilteredHorizSpeed = this.filteredHorizSpeed;
		this.filteredHorizSpeed = Math.max(0.0f, this.filteredHorizSpeed + (signedRawSpeed - this.filteredHorizSpeed) * velAlpha);
		float tangentialAcc = clamp((this.filteredHorizSpeed - this.prevFilteredHorizSpeed) / clampedDt, -26.0f, 26.0f);

		float accX = clamp((this.filteredVelX - this.prevFilteredVelX) / clampedDt, -26.0f, 26.0f);
		float accY = clamp((this.filteredVelY - this.prevFilteredVelY) / clampedDt, -30.0f, 30.0f);
		float accZ = clamp((this.filteredVelZ - this.prevFilteredVelZ) / clampedDt, -26.0f, 26.0f);

		float yawRad = bodyRotDeg * DEG_TO_RAD;
		float sinYaw = Mth.sin(yawRad);
		float cosYaw = Mth.cos(yawRad);
		float forwardX = -sinYaw;
		float forwardZ = cosYaw;
		float rightX = -cosYaw;
		float rightZ = -sinYaw;

		float localVelFwd = this.filteredVelX * forwardX + this.filteredVelZ * forwardZ;
		float localVelRight = this.filteredVelX * rightX + this.filteredVelZ * rightZ;
		float localAccFwd = accX * forwardX + accZ * forwardZ;
		float localAccRight = accX * rightX + accZ * rightZ;
		float horizSpeed = Mth.sqrt(localVelFwd * localVelFwd + localVelRight * localVelRight);
		// Single source of truth for Walk / Sprint regime weights across stepper, torso, legs, and arms
		float gaitWalkBlend = !renderState.isCrouching ? clamp((horizSpeed - 0.14f) / 0.60f, 0.0f, 1.0f) : 0.0f;
		float gaitSprintBlend = !renderState.isCrouching ? clamp((horizSpeed - 4.55f) / 0.95f, 0.0f, 1.0f) : 0.0f;

		float deltaYawDeg = Mth.wrapDegrees(bodyRotDeg - this.prevBodyRotDeg);
		float yawRateRad = clamp(deltaYawDeg / clampedDt, -540.0f, 540.0f) * DEG_TO_RAD;
		float lookYawDeg = bodyRotDeg + renderState.yRot;
		float deltaLookYawDeg = Mth.wrapDegrees(lookYawDeg - this.prevLookYawDeg);
		float lookYawRateRad = clamp(deltaLookYawDeg / clampedDt, -720.0f, 720.0f) * DEG_TO_RAD;
		float elytraYawRateRad = Math.abs(lookYawRateRad) > Math.abs(yawRateRad) ? lookYawRateRad : yawRateRad;

		// Refresh nearby solid-collision entity platforms (shulkers, boats, happy ghasts) once per frame
		// BEFORE evaluating onGround / inWater so walking on floating boats or flying happy ghasts never flickers!
		if (!isMounted) {
			this.footProbe.refreshSolidEntityPlatforms(avatar, curX, curY, curZ, partialTick);
		}
		boolean standingOnEntityPlatform = !isMounted
			&& rawVelY < 1.6f
			&& this.footProbe.isStandingOnEntityPlatform(curX, curY, curZ);
		if (standingOnEntityPlatform) {
			onGround = true;
		}
		// In multiplayer, RemotePlayer does not run client-side move() collision, so avatar.onGround()
		// can flicker or lag behind network packets. Verify ground contact directly against world VoxelShapes!
		if (!isLocalPlayer && !isMounted && !standingOnEntityPlatform && !renderState.isFallFlying && avatar.level() != null) {
			double remoteFloorY = this.footProbe.sampleGroundY(avatar.level(), curX, curY, curZ, 0.24, 0.30);
			if (!Double.isNaN(remoteFloorY)) {
				float floorGap = (float) (curY - remoteFloorY);
				if (floorGap <= 0.16f && rawVelY < 1.6f) {
					onGround = true;
				} else if (floorGap > 0.24f) {
					onGround = false;
				}
			} else if (Math.abs(rawVelY) > 0.65f) {
				onGround = false;
			}
		}

		boolean inWater = !isMounted && !standingOnEntityPlatform && (avatar.isInWater() || renderState.isInWater);
		this.swimCrawlSolver.update(
			this.envProbe, this.footProbe, avatar.level(),
			isMounted, inWater, renderState.isVisuallySwimming, avatar.getPose() == Pose.SWIMMING,
			renderState.swimAmount, renderState.xRot,
			curX, curY, curZ, forwardX, forwardZ, yawRateRad,
			config.turnLeanIntensity, config.globalIntensity, clampedDt
		);
		this.smoothSwimBlend = this.swimCrawlSolver.smoothSwimBlend;
		this.smoothSwimPitchDeg = this.swimCrawlSolver.smoothSwimPitchDeg;
		this.swimBankRollDeg = this.swimCrawlSolver.swimBankRollDeg;
		this.swimWallUpright = this.swimCrawlSolver.swimWallUpright;
		this.swimCeilingDropBlocks = this.swimCrawlSolver.swimCeilingDropBlocks;
		this.activeCrawlBlend = this.swimCrawlSolver.activeCrawlBlend;
		float swimBlend = this.swimCrawlSolver.swimBlend;
		float nonSwimWeight = this.swimCrawlSolver.nonSwimWeight;
		boolean isCrawling = this.swimCrawlSolver.isCrawling;
		float crawlBlend = this.swimCrawlSolver.crawlBlend;
		float waterSwimBlend = this.swimCrawlSolver.waterSwimBlend;
		float nonWaterSwimWeight = this.swimCrawlSolver.nonWaterSwimWeight;

		// Smooth hip-centered Elytra wingsuit flight, Shift airbrake/flare, mid-air kinetic impacts, and wall-splat.
		// Never probe Elytra walls/cones while crawling or standing on ground!
		boolean isElytraFlying = renderState.isFallFlying && !renderState.isAutoSpinAttack && !isMounted && !isCrawling;
		boolean elytraWallHit = false;
		float elytraWallNx = -forwardX;
		float elytraWallNz = -forwardZ;
		float elytraWallDist = 10.0f;
		if ((isElytraFlying || (this.smoothElytraBlend > 0.01f && !onGround && !isCrawling)) && avatar.level() != null) {
			float lookYawRad = (bodyRotDeg + renderState.yRot) * DEG_TO_RAD;
			float lookDirX = -Mth.sin(lookYawRad);
			float lookDirZ = Mth.cos(lookYawRad);
			float elytraHorizSpeed = Mth.sqrt(rawVelX * rawVelX + rawVelZ * rawVelZ);
			float travelDirX = elytraHorizSpeed > 1.2f ? (rawVelX / elytraHorizSpeed) : lookDirX;
			float travelDirZ = elytraHorizSpeed > 1.2f ? (rawVelZ / elytraHorizSpeed) : lookDirZ;
			// Predictive look-ahead range scales with flight speed so fast impacts are detected BEFORE the frame of contact
			float maxProbeDist = clamp(0.95f + elytraHorizSpeed * 0.085f, 0.95f, 2.15f);
			float stepSize = (maxProbeDist - 0.34f) / 5.0f;

			for (int h = 0; h < 2; h++) {
				double probeY = curY + (h == 0 ? 0.30 : 0.65);
				for (int step = 0; step <= 5; step++) {
					float dist = 0.34f + step * stepSize;
					double hitX = curX + travelDirX * dist;
					double hitZ = curZ + travelDirZ * dist;
					if (this.envProbe.isPointInsideSolid(avatar.level(), hitX, probeY, hitZ)) {
						elytraWallHit = true;
						if (dist < elytraWallDist) {
							elytraWallDist = dist;
							// Infer exact cardinal face normal at the predicted hit point (not lagging bodyRot!)
							double prevXProbe = curX + travelDirX * Math.max(0.0f, dist - stepSize);
							double prevZProbe = curZ + travelDirZ * Math.max(0.0f, dist - stepSize);
							int hitBx = Mth.floor(hitX);
							int hitBz = Mth.floor(hitZ);
							int prevBx = Mth.floor(prevXProbe);
							int prevBz = Mth.floor(prevZProbe);
							if (hitBx != prevBx && hitBz == prevBz) {
								elytraWallNx = prevBx > hitBx ? 1.0f : -1.0f;
								elytraWallNz = 0.0f;
							} else if (hitBz != prevBz && hitBx == prevBx) {
								elytraWallNx = 0.0f;
								elytraWallNz = prevBz > hitBz ? 1.0f : -1.0f;
							} else {
								elytraWallNx = -travelDirX;
								elytraWallNz = -travelDirZ;
							}
						}
						break;
					}
				}
			}

			// Clean cardinal-only wall normal fallback: only overrides when no closer raymarch hit exists and face opposes travel (score > 0)
			double probeY = curY + 0.35;
			float bestWallScore = 0.0f;
			boolean cardinalCanOverride = !elytraWallHit || 0.42f < elytraWallDist;
			if (cardinalCanOverride) {
				if (this.envProbe.isPointInsideSolid(avatar.level(), curX + 0.45, probeY, curZ)
					&& !this.envProbe.isPointInsideSolid(avatar.level(), curX - 0.45, probeY, curZ)) {
					float score = travelDirX;
					if (score > bestWallScore) {
						bestWallScore = score;
						elytraWallHit = true;
						elytraWallNx = -1.0f;
						elytraWallNz = 0.0f;
						elytraWallDist = 0.42f;
					}
				}
				if (this.envProbe.isPointInsideSolid(avatar.level(), curX - 0.45, probeY, curZ)
					&& !this.envProbe.isPointInsideSolid(avatar.level(), curX + 0.45, probeY, curZ)) {
					float score = -travelDirX;
					if (score > bestWallScore) {
						bestWallScore = score;
						elytraWallHit = true;
						elytraWallNx = 1.0f;
						elytraWallNz = 0.0f;
						elytraWallDist = 0.42f;
					}
				}
				if (this.envProbe.isPointInsideSolid(avatar.level(), curX, probeY, curZ + 0.45)
					&& !this.envProbe.isPointInsideSolid(avatar.level(), curX, probeY, curZ - 0.45)) {
					float score = travelDirZ;
					if (score > bestWallScore) {
						bestWallScore = score;
						elytraWallHit = true;
						elytraWallNx = 0.0f;
						elytraWallNz = -1.0f;
						elytraWallDist = 0.42f;
					}
				}
				if (this.envProbe.isPointInsideSolid(avatar.level(), curX, probeY, curZ - 0.45)
					&& !this.envProbe.isPointInsideSolid(avatar.level(), curX, probeY, curZ + 0.45)) {
					float score = -travelDirZ;
					if (score > bestWallScore) {
						elytraWallHit = true;
						elytraWallNx = 0.0f;
						elytraWallNz = 1.0f;
						elytraWallDist = 0.42f;
					}
				}
			}
		}
		float lookYawRadElytra = (bodyRotDeg + renderState.yRot) * DEG_TO_RAD;
		float elytraLookDirX = -Mth.sin(lookYawRadElytra);
		float elytraLookDirZ = Mth.cos(lookYawRadElytra);
		float elytraGroundDist = (isElytraFlying && !onGround && avatar.level() != null)
			? this.envProbe.measureAirborneGroundDist(avatar.level(), curX, curY, curZ, 9.5)
			: 10.0f;

		// Predictive 4-ray cone obstacle probe along look/flight direction (zero allocation, active only during Elytra flight)
		float coneLeftClear = 1.0f;
		float coneRightClear = 1.0f;
		float coneUpClear = 1.0f;
		float coneDownClear = 1.0f;
		float coneRightDirX = -elytraLookDirZ;
		float coneRightDirZ = elytraLookDirX;
		if (isElytraFlying && !onGround && avatar.level() != null) {
			float lookPitchRadE = clamp(renderState.xRot, -70.0f, 70.0f) * DEG_TO_RAD;
			float cosLP = Mth.cos(lookPitchRadE);
			float look3DX = elytraLookDirX * cosLP;
			float look3DY = -Mth.sin(lookPitchRadE);
			float look3DZ = elytraLookDirZ * cosLP;
			float spd3D = Mth.sqrt(rawVelX * rawVelX + rawVelY * rawVelY + rawVelZ * rawVelZ);
			float coneFwdX = spd3D > 3.5f ? (rawVelX / spd3D * 0.65f + look3DX * 0.35f) : look3DX;
			float coneFwdY = spd3D > 3.5f ? (rawVelY / spd3D * 0.65f + look3DY * 0.35f) : look3DY;
			float coneFwdZ = spd3D > 3.5f ? (rawVelZ / spd3D * 0.65f + look3DZ * 0.35f) : look3DZ;
			float invCF = Mth.invSqrt(Math.max(1.0e-5f, coneFwdX * coneFwdX + coneFwdY * coneFwdY + coneFwdZ * coneFwdZ));
			coneFwdX *= invCF;
			coneFwdY *= invCF;
			coneFwdZ *= invCF;

			float horizLenSq = coneFwdX * coneFwdX + coneFwdZ * coneFwdZ;
			if (horizLenSq > 1.0e-4f) {
				float invH = Mth.invSqrt(horizLenSq);
				// Right vector perpendicular to horizontal flight heading: (fwdX, fwdZ) -> (-fwdZ, fwdX)
				coneRightDirX = -coneFwdZ * invH;
				coneRightDirZ = coneFwdX * invH;
			}

			float coneMaxDist = clamp(3.6f + spd3D * 0.32f, 3.6f, 8.5f);
			double originY = curY + 0.45;
			// Generous radial bubble around the player + 4-step forward cone (16 lightweight point checks)
			// so the character dodges well before getting glued to walls, trees, or pillars!
			for (int step = 1; step <= 4; step++) {
				float frac = step / 4.0f;
				float d = coneMaxDist * frac;
				float spread = 0.88f + d * 0.44f; // generous radial buffer + ~24-28 deg cone
				double cx = curX + coneFwdX * d;
				double cy = originY + coneFwdY * d;
				double cz = curZ + coneFwdZ * d;
				float clearVal = (step - 1) * 0.22f; // strong early response even on mid/far hits
				if (coneRightClear > clearVal && this.envProbe.isPointInsideSolid(avatar.level(), cx + coneRightDirX * spread, cy, cz + coneRightDirZ * spread)) {
					coneRightClear = clearVal;
				}
				if (coneLeftClear > clearVal && this.envProbe.isPointInsideSolid(avatar.level(), cx - coneRightDirX * spread, cy, cz - coneRightDirZ * spread)) {
					coneLeftClear = clearVal;
				}
				if (coneUpClear > clearVal && this.envProbe.isPointInsideSolid(avatar.level(), cx, cy + spread * 0.88, cz)) {
					coneUpClear = clearVal;
				}
				if (coneDownClear > clearVal && this.envProbe.isPointInsideSolid(avatar.level(), cx, cy - spread * 0.88, cz)) {
					coneDownClear = clearVal;
				}
			}
		}

		this.elytraChoreographer.evaluate(
			isElytraFlying,
			onGround,
			avatar.isShiftKeyDown(),
			renderState.xRot,
			elytraYawRateRad,
			rawVelX,
			rawVelY,
			rawVelZ,
			avatar.hurtTime,
			elytraWallHit,
			elytraWallNx,
			elytraWallNz,
			elytraWallDist,
			elytraGroundDist,
			elytraLookDirX,
			elytraLookDirZ,
			coneLeftClear,
			coneRightClear,
			coneUpClear,
			coneDownClear,
			coneRightDirX,
			coneRightDirZ,
			this.simTime,
			config.turnLeanIntensity,
			config.globalIntensity,
			config.stiffness,
			config.damping,
			clampedDt
		);
		this.smoothElytraBlend = this.elytraChoreographer.smoothElytraBlend;
		this.smoothElytraPitchDeg = this.elytraChoreographer.smoothElytraPitchDeg;
		this.elytraBankRollDeg = this.elytraChoreographer.elytraBankRollDeg;
		this.elytraWallSplatBlend = this.elytraChoreographer.wallSplatBlend;
		this.elytraWallSplatPushX = this.elytraChoreographer.wallSplatPushX;
		this.elytraWallSplatPushZ = this.elytraChoreographer.wallSplatPushZ;
		this.elytraLandingFlareBlend = this.elytraChoreographer.landingFlareBlend;
		this.elytraAvoidShiftX = this.elytraChoreographer.avoidShiftX;
		this.elytraAvoidShiftY = this.elytraChoreographer.avoidShiftY;
		this.elytraAvoidShiftZ = this.elytraChoreographer.avoidShiftZ;
		this.elytraWallSplatYawDeltaDeg = 0.0f;
		float elytraBlend = this.smoothElytraBlend;
		float nonElytraWeight = 1.0f - elytraBlend;
		float swimSpeed3D = Mth.sqrt(
			this.filteredVelX * this.filteredVelX
				+ this.filteredVelY * this.filteredVelY
				+ this.filteredVelZ * this.filteredVelZ
		);
		if (waterSwimBlend > 0.01f) {
			this.swimStrokePhase += clampedDt * (2.6f + clamp(swimSpeed3D * 0.80f, 0.0f, 4.2f));
		}
		float crawlSpeed = clamp(horizSpeed, 0.0f, 3.5f);
		float crawlMove = smoothstep(0.05f, 0.70f, crawlSpeed);
		if (crawlBlend > 0.01f && crawlSpeed > 0.04f) {
			float crawlDir = localVelFwd < -0.15f ? -1.0f : 1.0f;
			this.crawlPhase += clampedDt * crawlDir * (1.4f + crawlSpeed * 3.1f);
		}

		// Bell curve peaking at 1.0 right at smoothSwimBlend = 0.5 (standing <-> swimming transition)
		float swimMid = clamp(4.0f * this.smoothSwimBlend * (1.0f - this.smoothSwimBlend), 0.0f, 1.0f);
		boolean isShallowWater = inWater
			&& !avatar.isUnderWater()
			&& !renderState.isVisuallySwimming
			&& this.smoothSwimBlend < 0.35f;
		BlockState stateBelow = avatar.getBlockStateOn();
		BlockState stateInside = avatar.getInBlockState();
		boolean inSlowBlock = avatar.isInPowderSnow
			|| stateInside.is(Blocks.COBWEB)
			|| stateInside.is(Blocks.POWDER_SNOW)
			|| stateBelow.is(Blocks.SOUL_SAND)
			|| stateBelow.is(Blocks.HONEY_BLOCK);

		float targetPoseWeight = computePoseWeight(avatar, renderState, isShallowWater, onGround, swimBlend);
		float poseLerpRate = targetPoseWeight > this.poseWeight ? 9.5f : 12.0f;
		this.poseWeight += (targetPoseWeight - this.poseWeight) * clamp(clampedDt * poseLerpRate, 0.0f, 1.0f);

		boolean onClimbable = avatar.onClimbable();
		boolean inScaffolding = stateInside.is(Blocks.SCAFFOLDING) || stateBelow.is(Blocks.SCAFFOLDING);
		// Never engage climbing while walking on a floor at the base of a ladder or inside scaffolding unless actively climbing/suspended
		boolean scaffHasFloorUnder = inScaffolding && avatar.level() != null
			&& !Double.isNaN(this.footProbe.sampleGroundY(avatar.level(), curX, curY, curZ, 0.18, 0.30));
		boolean isClimbing = onClimbable && !inWater && !isMounted && (
			inScaffolding
				? (rawVelY > 0.45f || rawVelY < -0.35f || (!onGround && !scaffHasFloorUnder))
				: (!onGround || rawVelY > 0.45f)
		);
		float targetClimb = isClimbing ? 1.0f : 0.0f;
		this.climbBlend += (targetClimb - this.climbBlend) * clamp(clampedDt * (isClimbing ? 13.0f : 15.0f), 0.0f, 1.0f);
		if (targetClimb <= 1.0e-4f && this.climbBlend < 0.004f) {
			this.climbBlend = 0.0f;
			this.climbRungSolver.invalidateAnchors();
		}
		// Shift only locks holds when actually stationary; climbing UP/DOWN while holding Shift still steps normally!
		boolean climbShiftLocked = (avatar.isSuppressingSlidingDownLadder() || renderState.isCrouching)
			&& Math.abs(this.filteredVelY) < 0.25f
			&& Math.abs(rawVelY) < 0.25f;
		if (this.climbBlend > 0.01f) {
			this.climbRungSolver.stepClimbRungAnchors(this.envProbe, avatar.level(), curX, curY, curZ, forwardX, forwardZ, rightX, rightZ, this.filteredVelY, climbShiftLocked, clampedDt);
		} else {
			this.climbRungSolver.clearBackingWall();
		}

		// Keep the body rock-solid facing either the climbable wall, a Parcours CAT wall, OR the mount/vehicle's forward heading
		// (shortest-angle update prevents 360 spin across +-180 deg behind the player, and gentle exit rate prevents any click).
		float climbLookAwayDeg = 0.0f;
		float mountLookAwayDeg = 0.0f;
		boolean parkourCatYawLock = this.parkourSolver.getCatState() == ParkourReactiveSolver.CAT_HANGING
			&& this.parkourSolver.hasValidCatNormal();
		if (this.climbBlend > 0.05f && this.climbRungSolver.hasBackingWall) {
			float wallFacingYawDeg = ClimbPoseHelper.computeWallFacingYawDeg(this.climbRungSolver.wallNormalX, this.climbRungSolver.wallNormalZ);
			float exactWallDelta = Mth.wrapDegrees(wallFacingYawDeg - bodyRotDeg);
			// Shortest-angle step to exactWallDelta so crossing +-180 behind the player NEVER spins the body!
			float shortestDiff = Mth.wrapDegrees(exactWallDelta - this.climbBodyYawDeltaDeg);
			float enterRate = isClimbing ? 13.0f : 6.0f;
			this.climbBodyYawDeltaDeg = Mth.wrapDegrees(this.climbBodyYawDeltaDeg + shortestDiff * clamp(clampedDt * enterRate, 0.0f, 1.0f));
			climbLookAwayDeg = Mth.wrapDegrees((bodyRotDeg + renderState.yRot) - wallFacingYawDeg);
		} else if (parkourCatYawLock) {
			float catWallYawDeg = ClimbPoseHelper.computeWallFacingYawDeg(
				this.parkourSolver.getCatFaceNormalX(), this.parkourSolver.getCatFaceNormalZ()
			);
			float exactCatDelta = Mth.wrapDegrees(catWallYawDeg - bodyRotDeg);
			float shortestDiff = Mth.wrapDegrees(exactCatDelta - this.climbBodyYawDeltaDeg);
			this.climbBodyYawDeltaDeg = Mth.wrapDegrees(this.climbBodyYawDeltaDeg + shortestDiff * clamp(clampedDt * 18.0f, 0.0f, 1.0f));
		} else if (this.mountedBlend > 0.05f && vehicle != null) {
			float vehicleYawDeg = this.mountVehicleSolver.resolveVehicleYawDeg(
				avatar.level(), vehicle, bodyRotDeg, renderState.yRot,
				this.filteredVelX, this.filteredVelZ, horizSpeed, clampedDt
			);
			float exactMountDelta = Mth.wrapDegrees(vehicleYawDeg - bodyRotDeg);
			float shortestDiff = Mth.wrapDegrees(exactMountDelta - this.climbBodyYawDeltaDeg);
			float enterRate = isMounted ? 15.0f : 7.0f;
			this.climbBodyYawDeltaDeg = Mth.wrapDegrees(this.climbBodyYawDeltaDeg + shortestDiff * clamp(clampedDt * enterRate, 0.0f, 1.0f));
			mountLookAwayDeg = Mth.wrapDegrees((bodyRotDeg + renderState.yRot) - vehicleYawDeg);
		} else {
			this.mountVehicleSolver.clearMinecartYaw();
			// Smooth, gentle unwrap back to Vanilla bodyRot when stepping off ladder/mount (zero click/snap!)
			this.climbBodyYawDeltaDeg += (0.0f - this.climbBodyYawDeltaDeg) * clamp(clampedDt * 5.8f, 0.0f, 1.0f);
			if (Math.abs(this.climbBodyYawDeltaDeg) < 0.08f) {
				this.climbBodyYawDeltaDeg = 0.0f;
			}
		}

		// Biomechanical head failsafe: clamp head to +-86 deg relative to the wall/mount-facing torso and
		// interpolate LINEARLY (never wrapping behind the neck!), so crossing the rear barrier sweeps
		// the head cleanly around the FRONT to look over the opposite shoulder.
		float vanillaHeadYRad = renderState.yRot * DEG_TO_RAD;
		float desiredHeadRelTorsoRad = clamp(
			Mth.wrapDegrees(renderState.yRot - this.climbBodyYawDeltaDeg) * DEG_TO_RAD,
			-1.50f,
			1.50f
		);
		if (!this.parkourSolver.isCatActive()
			&& (Math.abs(this.climbBodyYawDeltaDeg) > 0.08f || this.climbBlend > 0.01f || this.mountedBlend > 0.01f)) {
			this.smoothClimbHeadYawRad += (desiredHeadRelTorsoRad - this.smoothClimbHeadYawRad) * clamp(clampedDt * 11.0f, 0.0f, 1.0f);
			this.climbHeadYawCompRad = this.smoothClimbHeadYawRad - vanillaHeadYRad;
		} else {
			this.smoothClimbHeadYawRad = vanillaHeadYRad;
			this.climbHeadYawCompRad = 0.0f;
		}

		float climbRightArmRelease = smoothstep(88.0f, 132.0f, climbLookAwayDeg) * this.climbBlend;
		float climbLeftArmRelease = smoothstep(88.0f, 132.0f, -climbLookAwayDeg) * this.climbBlend;

		// Effective body basis while climbing (already rotated to face the climbable wall!)
		float climbYawRad = (bodyRotDeg + this.climbBodyYawDeltaDeg) * DEG_TO_RAD;
		float climbFwdX = -Mth.sin(climbYawRad);
		float climbFwdZ = Mth.cos(climbYawRad);
		float climbRightX = -Mth.cos(climbYawRad);
		float climbRightZ = -Mth.sin(climbYawRad);
		// Detect reaching the top of a climbable & 1-block single-ladder special cases:
		// - Tall ladder + open ledge -> drape upper body forward over the block ahead (climbTopOutBlend)
		// - 1-block ladder + open top -> step up with legs while arms balance out (climbSingleStepBlend)
		// - Any ladder + solid wall continuing above -> climb with legs & balance upright on top (climbTopBalanceBlend)
		float targetTopOut = 0.0f;
		float targetTopBalance = 0.0f;
		float targetSingleStep = 0.0f;
		if (this.climbBlend > 0.10f && avatar.level() != null && this.filteredVelY > -0.45f) {
			int curBx = Mth.floor(curX);
			int curBz = Mth.floor(curZ);
			boolean aboveStillClimbable = avatar.level()
				.getBlockState(this.scratchBlockPos.set(curBx, Mth.floor(curY + 1.05), curBz))
				.is(BlockTags.CLIMBABLE);
			if (!aboveStillClimbable) {
				boolean belowStillClimbable = avatar.level()
					.getBlockState(this.scratchBlockPos.set(curBx, Mth.floor(curY - 0.55), curBz))
					.is(BlockTags.CLIMBABLE);
				boolean isSingleLadder = !belowStillClimbable;
				// Probe dead-center of the backing block behind the climbable wall face
				double ledgeX = curBx + 0.5 - this.climbRungSolver.wallNormalX * 0.95;
				double ledgeZ = curBz + 0.5 - this.climbRungSolver.wallNormalZ * 0.95;
				boolean wallContinuesAhead = this.envProbe.isPointInsideSolid(avatar.level(), ledgeX, curY + 1.15, ledgeZ);
				if (wallContinuesAhead) {
					targetTopBalance = this.climbBlend;
				} else {
					double ledgeTopY = this.envProbe.sampleSolidTopY(avatar.level(), ledgeX, curY + 0.55, ledgeZ);
					if (Double.isNaN(ledgeTopY)) {
						ledgeTopY = this.envProbe.sampleSolidTopY(avatar.level(), ledgeX, curY - 0.15, ledgeZ);
					}
					if (!Double.isNaN(ledgeTopY)
						&& curY >= ledgeTopY - 1.35
						&& !this.envProbe.isPointInsideSolid(avatar.level(), ledgeX, ledgeTopY + 0.35, ledgeZ)) {
						float lipProgress = smoothstep((float) (ledgeTopY - 1.35), (float) (ledgeTopY - 0.15), (float) curY);
						if (isSingleLadder) {
							targetSingleStep = lipProgress * this.climbBlend;
						} else {
							targetTopOut = lipProgress * this.climbBlend;
						}
					}
				}
			}
		}
		boolean nowClimbTopStep = targetTopOut > 0.05f || targetSingleStep > 0.05f;
		if (nowClimbTopStep && !this.wasClimbTopStep) {
			this.climbTopStepRightLead = !this.climbTopStepRightLead;
		}
		this.wasClimbTopStep = nowClimbTopStep;
		this.climbTopOutBlend += (targetTopOut - this.climbTopOutBlend) * clamp(clampedDt * (targetTopOut > this.climbTopOutBlend ? 12.0f : 8.5f), 0.0f, 1.0f);
		this.climbTopBalanceBlend += (targetTopBalance - this.climbTopBalanceBlend) * clamp(clampedDt * (targetTopBalance > this.climbTopBalanceBlend ? 10.0f : 11.0f), 0.0f, 1.0f);
		this.climbSingleStepBlend += (targetSingleStep - this.climbSingleStepBlend) * clamp(clampedDt * (targetSingleStep > this.climbSingleStepBlend ? 12.0f : 9.0f), 0.0f, 1.0f);
		float nonClimbWeight = 1.0f - this.climbBlend;

		// Continuous water-to-land leg factor & procedural water-treading blend
		float targetWaterFoot = nonSwimWeight * nonClimbWeight;
		if (inWater && !onGround) {
			targetWaterFoot *= isShallowWater ? 0.55f : 0.0f;
		}
		this.waterFootBlend += (targetWaterFoot - this.waterFootBlend) * clamp(clampedDt * 8.5f, 0.0f, 1.0f);

		float targetWaterTread = (inWater && !onGround) ? nonSwimWeight : 0.0f;
		this.waterTreadBlend += (targetWaterTread - this.waterTreadBlend) * clamp(clampedDt * 7.5f, 0.0f, 1.0f);

		boolean justJumped = this.wasOnGround && !onGround && !inWater && !isClimbing && !this.wasClimbing && !isMounted && !this.wasMounted;
		boolean justLanded = !this.wasOnGround && onGround && !inWater && !this.wasInWater && !isClimbing && !this.wasClimbing && !isMounted && !this.wasMounted;
		if (justJumped) {
			this.wasJumpTakeoff = rawVelY > 1.8f || this.filteredVelY > 1.5f;
			// Strictly alternate lead foot on bunny-hops / quick chained jumps; otherwise alternate from last ground step
			if (this.groundedTime < 0.38f) {
				this.jumpLeadRight = !this.jumpLeadRight;
			} else {
				this.jumpLeadRight = !this.footStepper.lastSteppedRight;
			}
			this.groundedTime = 0.0f;
			this.takeoffWorldX = curX;
			this.takeoffWorldY = curY;
			this.takeoffWorldZ = curZ;
			this.hasTakeoffPoint = true;
			// Pelvis-led takeoff lag impulse: hips launch upward FIRST, feet & arms trail briefly behind
			if (this.wasJumpTakeoff && this.poseWeight > 1.0e-4f) {
				float takeoffLag = clamp(config.globalIntensity * this.poseWeight, 0.0f, 1.3f);
				this.airRightLegY.addImpulse(14.0f * takeoffLag);
				this.airLeftLegY.addImpulse(14.0f * takeoffLag);
				this.armPitchInertia.addImpulse(2.2f * config.armInertiaIntensity * takeoffLag);
			}
		} else if (onGround || inWater || isClimbing) {
			if (onGround) {
				this.groundedTime = Math.min(2.0f, this.groundedTime + clampedDt);
			}
			this.hasTakeoffPoint = false;
			this.wasJumpTakeoff = false;
		}

		float landingScale = config.landingSquashIntensity * config.globalIntensity * this.poseWeight;
		float squashTarget = 0.0f;
		float airArmFlare = 0.0f;
		float airGroundDist = 0.0f;
		boolean vehicleOnGround = vehicle != null ? vehicle.onGround() : onGround;

		if (isMounted) {
			if (!vehicleOnGround) {
				float curDownSpeed = Math.max(0.0f, Math.max(-rawVelY, -this.filteredVelY));
				if (curDownSpeed > this.peakFallSpeed) {
					this.peakFallSpeed = curDownSpeed;
				}
			} else {
				boolean vehicleJustLanded = this.wasMounted && !this.wasVehicleOnGround;
				if (vehicleJustLanded && landingScale > 1.0e-4f) {
					float impact = Math.max(0.0f, this.peakFallSpeed - 2.0f) * 0.42f;
					if (impact > 0.14f) {
						float severity = clamp((impact - 0.08f) / 4.0f, 0.0f, 1.0f);
						float shaped = 0.22f + 0.78f * Mth.sqrt(severity);
						this.landingSquash.addImpulse(48.0f * shaped * landingScale);
						this.landingLean.addImpulse(5.4f * shaped * landingScale);
						this.headPitchDrag.addImpulse(-2.2f * shaped * landingScale);
					}
				}
				this.peakFallSpeed = 0.0f;
			}
			this.peakFallDistance = 0.0f;
			this.airborneTime = 0.0f;
			// Vertical saddle/seat compression from bumps, hills, waves, or horse jumps
			squashTarget = clamp(-accY * 0.032f - this.filteredVelY * 0.045f, -0.75f, 1.05f) * landingScale;
		} else if (!onGround && !inWater && !isClimbing) {
			this.airborneTime += clampedDt;
			float fallDist = (float) avatar.fallDistance;
			if (fallDist > this.peakFallDistance) {
				this.peakFallDistance = fallDist;
			}
			float curDownSpeed = Math.max(0.0f, Math.max(-rawVelY, -this.filteredVelY));
			if (curDownSpeed > this.peakFallSpeed) {
				this.peakFallSpeed = curDownSpeed;
			}
			airGroundDist = this.envProbe.measureAirborneGroundDist(avatar.level(), curX, curY, curZ);
			float stretch = clamp(this.airborneTime * 0.95f + Math.max(0.0f, this.filteredVelY) * 0.11f, 0.0f, 1.15f);
			squashTarget = -stretch * landingScale;
			airArmFlare = clamp(Math.max(0.0f, -this.filteredVelY) * 0.032f + smoothstep(0.10f, 0.80f, this.airborneTime) * 0.14f, 0.0f, 0.36f);
		} else {
			if (this.elytraChoreographer.touchdownImpactSeverity > 0.01f && landingScale > 1.0e-4f) {
				float sev = this.elytraChoreographer.touchdownImpactSeverity;
				this.landingSquash.addImpulse(64.0f * sev * landingScale);
				this.landingLean.addImpulse(6.8f * sev * landingScale);
				this.landingArmBrace.addImpulse(11.0f * sev * config.armInertiaIntensity * landingScale);
				this.headPitchDrag.addImpulse(-2.2f * sev * landingScale);
			}
			if (justLanded && landingScale > 1.0e-4f) {
				float fallSpeedImpact = Math.max(0.0f, this.peakFallSpeed - 1.9f) * 0.38f;
				float impact = Math.max(this.peakFallDistance, fallSpeedImpact);
				if (impact > 0.16f) {
					float severity = clamp((impact - 0.10f) / 4.2f, 0.0f, 1.0f);
					float shaped = 0.24f + 0.76f * Mth.sqrt(severity);
					this.landingSquash.addImpulse(74.0f * shaped * landingScale);
					this.landingLean.addImpulse(7.8f * shaped * landingScale);
					this.landingArmBrace.addImpulse(12.5f * shaped * config.armInertiaIntensity * landingScale);
					this.headPitchDrag.addImpulse(-2.6f * shaped * landingScale);
				}
			}
			this.peakFallDistance = 0.0f;
			this.peakFallSpeed = 0.0f;
			this.airborneTime = 0.0f;
		}

		this.prevX = curX;
		this.prevY = curY;
		this.prevZ = curZ;
		this.prevBodyRotDeg = bodyRotDeg;
		this.prevLookYawDeg = bodyRotDeg + renderState.yRot;
		this.wasOnGround = onGround;
		this.wasInWater = inWater;
		this.wasClimbing = isClimbing;
		this.wasMounted = isMounted;
		this.wasVehicleOnGround = vehicleOnGround;

		float g = config.globalIntensity * this.poseWeight;
		float crouchDamp = renderState.isCrouching ? 0.65f : 1.0f;
		float turnScale = config.turnLeanIntensity * g * crouchDamp;
		float accelScale = config.accelPitchIntensity * g * crouchDamp;
		float armScale = config.armInertiaIntensity * g;

		// Sample Better Combat + PAL per-bone ownership weights & attack metadata (zero allocation, NO_OP when absent)
		BetterCombatCompatBridge.sample(avatar, config.betterCombatCompatEnabled, this.bcSnapshot);
		this.bcRightArmWeight = smoothBcWeight(this.bcRightArmWeight, this.bcSnapshot.rightArmWeight, clampedDt);
		this.bcLeftArmWeight = smoothBcWeight(this.bcLeftArmWeight, this.bcSnapshot.leftArmWeight, clampedDt);
		this.bcBodyWeight = smoothBcWeight(this.bcBodyWeight, this.bcSnapshot.bodyWeight, clampedDt);
		this.bcHeadWeight = smoothBcWeight(this.bcHeadWeight, this.bcSnapshot.headWeight, clampedDt);
		this.bcRightLegWeight = smoothBcWeight(this.bcRightLegWeight, this.bcSnapshot.rightLegWeight, clampedDt);
		this.bcLeftLegWeight = smoothBcWeight(this.bcLeftLegWeight, this.bcSnapshot.leftLegWeight, clampedDt);
		this.bcTwoHandedPoseBlend = smoothBcWeight(this.bcTwoHandedPoseBlend, this.bcSnapshot.twoHandedPoseWeight, clampedDt);
		this.bcAttackingBlend = smoothBcWeight(this.bcAttackingBlend, this.bcSnapshot.attackingWeight, clampedDt);
		this.bcFullBodyBlend = smoothBcWeight(this.bcFullBodyBlend, this.bcSnapshot.fullBodyWeight, clampedDt);

		float bcRightArmFree = 1.0f - this.bcRightArmWeight;
		float bcLeftArmFree = 1.0f - this.bcLeftArmWeight;
		float bcBodyFree = 1.0f - this.bcBodyWeight;
		float bcHeadFree = 1.0f - this.bcHeadWeight;
		float bcRightLegFree = 1.0f - this.bcRightLegWeight;
		float bcLeftLegFree = 1.0f - this.bcLeftLegWeight;
		float bcFullBodyFree = 1.0f - this.bcFullBodyBlend;

		// 1. ENVIRONMENT SENSING & RIGID-BODY REPULSION FIELD
		boolean canContextAware = config.contextAwareEnabled
			&& config.contextAwareIntensity > 1.0e-4f
			&& this.poseWeight > 1.0e-4f
			&& !isMounted
			&& nonMountWeight > 0.20f;
		float ctxScale = canContextAware ? clamp(config.contextAwareIntensity * g * nonMountWeight, 0.0f, 1.6f) : 0.0f;

		if (canContextAware) {
			this.envProbe.probe(avatar.level(), curX, curY, curZ, bodyRotDeg, this.filteredVelX, this.filteredVelZ, worldFrameId);
		} else {
			this.limbIkSolver.reset();
		}

		float targetWade = 0.0f;
		if (canContextAware && (isShallowWater || inSlowBlock)) {
			float waterWeight = isShallowWater ? (this.envProbe.deepWaistWater ? 1.0f : 0.70f) * nonSwimWeight : 0.0f;
			float slowWeight = inSlowBlock ? 1.0f : 0.0f;
			targetWade = clamp(Math.max(waterWeight, slowWeight), 0.0f, 1.0f);
		}
		this.wadeBlend += (targetWade - this.wadeBlend) * clamp(clampedDt * 7.5f, 0.0f, 1.0f);
		float wadeFactor = this.wadeBlend;

		// 2. DIRECTIONAL COMMITTED FOOT-LOCKING + CONTINUOUS 4-PHASE JUMP PHYSICS
		boolean footSystemActive = config.footAdaptationEnabled
			&& config.footAdaptationIntensity > 1.0e-4f
			&& this.poseWeight > 1.0e-4f
			&& this.waterFootBlend > 0.01f
			&& nonMountWeight > 0.01f;

		float legMasterWeight = footSystemActive
			? clamp(config.footAdaptationIntensity, 0.0f, 1.0f)
				* clamp(config.globalIntensity, 0.0f, 1.0f)
				* this.poseWeight
				* this.waterFootBlend
				* nonMountWeight
				* bcFullBodyFree
			: 0.0f;

		boolean footGroundActive = onGround && !isMounted && this.waterFootBlend > 0.30f && this.climbBlend < 0.40f;
		boolean justResumedFootGround = !this.wasFootGroundActive && footGroundActive;
		this.wasFootGroundActive = footGroundActive;
		boolean bcFullBodyActive = this.bcFullBodyBlend > 0.25f;
		boolean bcFullBodyJustEnded = this.wasBcFullBodyActive && !bcFullBodyActive && footGroundActive;
		this.wasBcFullBodyActive = bcFullBodyActive;

		float baseLegWeight = config.footAdaptationEnabled && config.footAdaptationIntensity > 1.0e-4f
			? clamp(config.footAdaptationIntensity, 0.0f, 1.0f)
				* clamp(config.globalIntensity, 0.0f, 1.0f)
				* this.poseWeight
				* nonMountWeight
			: 0.0f;
		float waterTreadLegWeight = baseLegWeight * this.waterTreadBlend;
		float swimLegWeight = baseLegWeight * swimBlend;
		float climbLegWeight = baseLegWeight * this.climbBlend;
		float elytraLegWeight = baseLegWeight * elytraBlend;

		float targetGroundedBlend = (footSystemActive && onGround && !isClimbing && !isMounted) ? (legMasterWeight * nonElytraWeight) : 0.0f;
		float targetAirborneBlend = (footSystemActive && !onGround && !inWater && !isClimbing && !isMounted && elytraBlend < 0.05f)
			? legMasterWeight
			: Math.max(elytraLegWeight, Math.max(climbLegWeight, Math.max(waterTreadLegWeight, swimLegWeight)));
		this.groundedLegBlend += (targetGroundedBlend - this.groundedLegBlend) * clamp(clampedDt * (onGround ? 14.0f : 20.0f), 0.0f, 1.0f);
		this.airborneLegBlend += (targetAirborneBlend - this.airborneLegBlend) * clamp(clampedDt * 16.0f, 0.0f, 1.0f);

		// Trigger Pose-Space Inertialization automatically on bypass/combat transition edges
		// (eliminating simultaneous cross-fades).
		boolean curBypassElytra = renderState.isFallFlying;
		boolean transitionEdge = (inWater != this.prevBypassInWater)
			|| (curBypassElytra != this.prevBypassElytra)
			|| (isClimbing != this.prevBypassClimbing)
			|| (isMounted != this.prevBypassMounted)
			|| bcFullBodyJustEnded;
		if (transitionEdge) {
			this.poseInertializer.triggerTransition(PoseInertializer.DEFAULT_TRANSITION_DURATION);
		}
		this.prevBypassInWater = inWater;
		this.prevBypassElytra = curBypassElytra;
		this.prevBypassClimbing = isClimbing;
		this.prevBypassMounted = isMounted;

		// Pass instantaneous tick velocity (rawVelX/Z) and true scalar tangential acceleration to footStepper
		// so launches (0 -> +), cuts (- -> +), and braking (+ -> -) trigger cleanly without centripetal turn false positives!
		float extraStepLiftBlocks = wadeFactor * 0.16f * clamp(ctxScale, 0.0f, 1.2f);
		this.footStepper.step(
			avatar.level(),
			curX,
			curY,
			curZ,
			bodyRotDeg,
			rawVelX,
			rawVelY,
			rawVelZ,
			rawHorizSpeed,
			tangentialAcc,
			footGroundActive,
			justLanded || justResumedFootGround || bcFullBodyJustEnded,
			this.jumpLeadRight,
			renderState.isCrouching,
			gaitSprintBlend,
			config.gaitSnappiness,
			extraStepLiftBlocks,
			clampedDt
		);

		float walkSpeed = renderState.walkAnimationSpeed;
		float speedValue = safeSpeedValue(renderState);
		float walkPhase = renderState.walkAnimationPos * 0.6662f;
		float vanillaRightLegXRot = computeVanillaLegXRot(walkPhase, walkSpeed, speedValue);
		float vanillaLeftLegXRot = -vanillaRightLegXRot;
		this.lastVanillaRightLegXRot = vanillaRightLegXRot;
		this.lastVanillaLeftLegXRot = vanillaLeftLegXRot;
		float vanillaRightArmXRot = computeVanillaArmXRot(walkPhase, walkSpeed, speedValue, true);
		float vanillaLeftArmXRot = computeVanillaArmXRot(walkPhase, walkSpeed, speedValue, false);

		double effRightFootX = this.footStepper.rightWorldX;
		double effRightFootY = this.footStepper.rightWorldY;
		double effRightFootZ = this.footStepper.rightWorldZ;
		double effLeftFootX = this.footStepper.leftWorldX;
		double effLeftFootY = this.footStepper.leftWorldY;
		double effLeftFootZ = this.footStepper.leftWorldZ;

		float rightLocalFwdBlocks = (float) ((effRightFootX - curX) * forwardX + (effRightFootZ - curZ) * forwardZ);
		float rightLocalRightBlocks = (float) ((effRightFootX - curX) * rightX + (effRightFootZ - curZ) * rightZ);
		float rightRelUpBlocks = (float) (effRightFootY - curY);

		float leftLocalFwdBlocks = (float) ((effLeftFootX - curX) * forwardX + (effLeftFootZ - curZ) * forwardZ);
		float leftLocalRightBlocks = (float) ((effLeftFootX - curX) * rightX + (effLeftFootZ - curZ) * rightZ);
		float leftRelUpBlocks = (float) (effLeftFootY - curY);

		float gb = this.groundedLegBlend;
		float ab = this.airborneLegBlend;
		float footExprScale = clamp(config.footAdaptationIntensity, 0.0f, 1.35f) * gb;
		float k = config.stiffness;
		float c = config.damping;

		// 2A. GROUNDED GAIT CHOREOGRAPHY & PELVIS SOLVE (STRICTLY BEFORE LEG IK)
		this.gaitChoreographer.evaluate(
			this.footStepper,
			rightLocalFwdBlocks,
			leftLocalFwdBlocks,
			rightLocalRightBlocks,
			leftLocalRightBlocks,
			horizSpeed,
			localVelFwd,
			gaitWalkBlend,
			gaitSprintBlend,
			gb,
			renderState.isCrouching,
			config.gaitSnappiness,
			config.pelvisRecoilIntensity,
			config.kneeTuckIntensity,
			config.elbowCheatIntensity,
			config.armPhaseLag,
			clampedDt
		);

		float parkourLegFree = 1.0f - clamp(this.parkourSolver.getLegOverrideWeight(), 0.0f, 1.0f);
		if (footSystemActive && onGround && parkourLegFree > 0.05f && (this.footStepper.rightJustPlanted || this.footStepper.leftJustPlanted)) {
			float stepBoost = clamp(config.footAdaptationIntensity, 0.5f, 1.4f);
			float impact = this.footStepper.lastPlantImpact * stepBoost * g * parkourLegFree;
			this.torsoPitch.addImpulse(0.22f * impact);
			if (this.gaitChoreographer.recoilImpactImpulse > 0.01f && landingScale > 1.0e-4f) {
				this.landingSquash.addImpulse(this.gaitChoreographer.recoilImpactImpulse * landingScale * parkourLegFree);
			}
		}

		// Resolve pelvis Y & lateral shift BEFORE analytic leg IK so stance legs compress cleanly under Recoil
		float stanceTerrainDropBlocks;
		if (this.footStepper.rightSwinging && !this.footStepper.leftSwinging) {
			stanceTerrainDropBlocks = Math.max(0.0f, -leftRelUpBlocks);
		} else if (this.footStepper.leftSwinging && !this.footStepper.rightSwinging) {
			stanceTerrainDropBlocks = Math.max(0.0f, -rightRelUpBlocks);
		} else {
			stanceTerrainDropBlocks = Math.max(0.0f, Math.max(-rightRelUpBlocks, -leftRelUpBlocks));
		}
		float geometricHipDropPx = clamp(stanceTerrainDropBlocks * BLOCKS_TO_MODEL_PX * 0.72f, 0.0f, 3.0f);
		float maxFrontReachBlocks = Math.max(0.0f, Math.max(rightLocalFwdBlocks, leftLocalFwdBlocks));
		// In sprint, let the stride apex lift the body cleanly (Image 1) rather than dragging hips down on forward reach
		float reachHipDropPx = renderState.isCrouching ? 0.0f : clamp(maxFrontReachBlocks * 1.15f, 0.0f, 0.85f) * gaitWalkBlend * (1.0f - gaitSprintBlend);
		this.currentHipStaticYPx = (geometricHipDropPx * 0.55f + reachHipDropPx * 0.45f) * footExprScale;

		float hipYTargetPx = (renderState.isCrouching
			? clamp((0.35f + this.gaitChoreographer.pelvisBouncePx * 0.35f) * footExprScale, -0.4f, 1.2f)
			: clamp((geometricHipDropPx + reachHipDropPx + this.gaitChoreographer.pelvisBouncePx) * footExprScale, -2.8f, 3.2f)) * parkourLegFree;
		this.hipYOffset.step(hipYTargetPx, k * 1.35f, c * 2.05f, clampedDt);

		float effectiveHipYOffsetPx = GroundedGaitChoreographer.softClamp(
			(this.verticalSquash.value() + this.landingSquash.value() + this.hipYOffset.value() + this.contextTorsoYOff.value()) * this.poseWeight,
			MAX_VISUAL_OFFSET_PX
		);
		float effectiveHipShiftXPx = this.gaitChoreographer.pelvisShiftXPx * footExprScale * parkourLegFree;

		// 2B. ANALYTIC LEG IK SOLVED FROM THE SHIFTED PELVIS + VIRTUAL KNEE TUCK
		float crouchHipZPx = renderState.isCrouching ? 4.0f : 0.0f;
		// Vanilla AvatarRenderer#getRenderOffset shifts crouching models down by 0.125 blocks (+2.0px) and leg.y to 12.2px
		float crouchModelYOffsetPx = renderState.isCrouching ? 2.2f : 0.0f;
		this.lastIsCrouching = renderState.isCrouching;
		float sprintPivotFactor = onGround ? gaitSprintBlend : 0.0f;
		float moveScoopWeight = (onGround && !renderState.isCrouching) ? clamp((horizSpeed - 0.35f) / 2.2f, 0.0f, 1.0f) : 0.0f;
		float fwdPivotShare = 0.34f + 0.08f * sprintPivotFactor;
		float backPivotShare = 0.12f;
		// Additive landing, recoil & low-ceiling knee-bend projection: projects upper leg pivot forward (-Z)
		// whenever the pelvis drops so planted feet stay strictly ABOVE the floor.
		float totalHipCompressionPx = clamp(Math.max(0.0f, effectiveHipYOffsetPx), 0.0f, MAX_VISUAL_OFFSET_PX);
		float landingKneeFwdPx = renderState.isCrouching ? 0.0f : clamp(totalHipCompressionPx * 0.85f, 0.0f, 3.45f);
		float landingKneeOutYRot = renderState.isCrouching ? 0.0f : clamp(totalHipCompressionPx * 0.060f, 0.0f, 0.24f);
		float maxLegZFwdPivot = renderState.isCrouching
			? MAX_VISUAL_OFFSET_PX
			: clamp(2.45f + 0.65f * sprintPivotFactor + landingKneeFwdPx * 0.65f, 2.45f, MAX_VISUAL_OFFSET_PX);
		float maxLegZBackPivot = 1.15f;

		// Pawback / "scoop" forward drive on the upper leg joint (-Z) as the leg reaches out to pull the body
		float rightScoopLeadPx = 0.0f;
		if (moveScoopWeight > 0.01f) {
			float rSwingReach = this.footStepper.rightSwinging ? Mth.sin(this.footStepper.rightSwingProgress * Mth.PI) : 0.0f;
			float rFrontPull = clamp(rightLocalFwdBlocks / 0.38f, 0.0f, 1.0f);
			rightScoopLeadPx = -(0.85f + 0.65f * sprintPivotFactor) * Math.max(rSwingReach * 0.85f, rFrontPull) * moveScoopWeight;
		}
		float leftScoopLeadPx = 0.0f;
		if (moveScoopWeight > 0.01f) {
			float lSwingReach = this.footStepper.leftSwinging ? Mth.sin(this.footStepper.leftSwingProgress * Mth.PI) : 0.0f;
			float lFrontPull = clamp(leftLocalFwdBlocks / 0.38f, 0.0f, 1.0f);
			leftScoopLeadPx = -(0.85f + 0.65f * sprintPivotFactor) * Math.max(lSwingReach * 0.85f, lFrontPull) * moveScoopWeight;
		}

		float latMoveRatio = horizSpeed > 0.34f ? clamp(Math.abs(localVelRight) / horizSpeed, 0.0f, 1.0f) : 0.0f;
		float legXPivotShare = renderState.isCrouching ? 0.45f : Mth.lerp(latMoveRatio, 0.18f, 0.38f);
		float maxLegXPivot = renderState.isCrouching ? MAX_LEG_X_PIVOT_PX : Mth.lerp(latMoveRatio, MAX_LEG_X_PIVOT_PX, 2.25f);
		float maxLegZRotAsin = renderState.isCrouching ? 0.26f : Mth.lerp(latMoveRatio, 0.60f, 0.78f);
		float maxLegXRotAsin = Mth.lerp(sprintPivotFactor, 0.86f, 0.92f);

		this.limbIkSolver.solveGroundedLegIk(
			-HIP_HALF_WIDTH_PX, rightLocalRightBlocks, rightLocalFwdBlocks, rightRelUpBlocks,
			crouchModelYOffsetPx, effectiveHipShiftXPx, crouchHipZPx, renderState.isCrouching,
			legXPivotShare, maxLegXPivot, fwdPivotShare, backPivotShare,
			rightScoopLeadPx, landingKneeFwdPx, this.gaitChoreographer.rightKneeTuckZPx, this.gaitChoreographer.rightKneeTuckYPx,
			maxLegZFwdPivot, maxLegZBackPivot, maxLegXRotAsin, maxLegZRotAsin
		);
		float rLegXOff = this.limbIkSolver.legIkOutXOff;
		float rLegYOff = this.limbIkSolver.legIkOutYOff;
		float rLegZOff = this.limbIkSolver.legIkOutZOff;
		float rLegXRot = this.limbIkSolver.legIkOutXRot;
		float rLegZRot = this.limbIkSolver.legIkOutZRot;

		this.limbIkSolver.solveGroundedLegIk(
			HIP_HALF_WIDTH_PX, leftLocalRightBlocks, leftLocalFwdBlocks, leftRelUpBlocks,
			crouchModelYOffsetPx, effectiveHipShiftXPx, crouchHipZPx, renderState.isCrouching,
			legXPivotShare, maxLegXPivot, fwdPivotShare, backPivotShare,
			leftScoopLeadPx, landingKneeFwdPx, this.gaitChoreographer.leftKneeTuckZPx, this.gaitChoreographer.leftKneeTuckYPx,
			maxLegZFwdPivot, maxLegZBackPivot, maxLegXRotAsin, maxLegZRotAsin
		);
		float lLegXOff = this.limbIkSolver.legIkOutXOff;
		float lLegYOff = this.limbIkSolver.legIkOutYOff;
		float lLegZOff = this.limbIkSolver.legIkOutZOff;
		float lLegXRot = this.limbIkSolver.legIkOutXRot;
		float lLegZRot = this.limbIkSolver.legIkOutZRot;

		float airRightYTarget = 0.0f;
		float airRightZTarget = 0.0f;
		float airRightXRotTarget = 0.0f;
		float airRightZRotTarget = 0.0f;
		float airLeftYTarget = 0.0f;
		float airLeftZTarget = 0.0f;
		float airLeftXRotTarget = 0.0f;
		float airLeftZRotTarget = 0.0f;
		float airTorsoPitchBonus = 0.0f;
		float airLandingPrepWeight = 0.0f;

		if (elytraBlend > 0.01f) {
			airRightXRotTarget = this.elytraChoreographer.rightLegXRot;
			airRightZRotTarget = this.elytraChoreographer.rightLegZRot;
			airRightYTarget = this.elytraChoreographer.rightLegYOff;
			airRightZTarget = this.elytraChoreographer.rightLegZOff;
			airLeftXRotTarget = this.elytraChoreographer.leftLegXRot;
			airLeftZRotTarget = this.elytraChoreographer.leftLegZRot;
			airLeftYTarget = this.elytraChoreographer.leftLegYOff;
			airLeftZTarget = this.elytraChoreographer.leftLegZOff;
			airTorsoPitchBonus = this.elytraChoreographer.torsoPitchRad;
		} else if (this.climbBlend > 0.01f) {
			// True 3D world-space wall-anchored climbing legs with floor anti-clipping at the base,
			// mantle step-up at an open top ledge, and upright balance perching when a wall blocks the top.
			float cb = this.climbBlend;
			float topOut = this.climbTopOutBlend;
			float topBal = this.climbTopBalanceBlend;
			float singleStep = this.climbSingleStepBlend;
			float stepUpBlend = Math.max(topOut, singleStep);

			float rStepArc = this.climbRungSolver.rightFootStepping ? Mth.sin(this.climbRungSolver.rightFootProg * Mth.PI) : 0.0f;
			float lStepArc = this.climbRungSolver.leftFootStepping ? Mth.sin(this.climbRungSolver.leftFootProg * Mth.PI) : 0.0f;

			// Prevent feet from ever poking below a solid floor at the base of a ladder
			// (skip inside scaffolding columns so passing through scaffolding top slabs never teleports the lower foot!)
			double baseFloorY = (!inScaffolding && avatar.level() != null)
				? this.footProbe.sampleGroundY(avatar.level(), curX, curY, curZ, 0.20, 0.45)
				: Double.NaN;
			double safeRFootY = !Double.isNaN(baseFloorY) ? Math.max(this.climbRungSolver.rightFootY, baseFloorY) : this.climbRungSolver.rightFootY;
			double safeLFootY = !Double.isNaN(baseFloorY) ? Math.max(this.climbRungSolver.leftFootY, baseFloorY) : this.climbRungSolver.leftFootY;
			float maxFootDownY = (!Double.isNaN(baseFloorY) && (curY - baseFloorY) < 0.25) ? 0.0f : 1.5f;

			this.climbRungSolver.solveClimbLegIk(this.climbRungSolver.rightFootX, safeRFootY, this.climbRungSolver.rightFootZ, curX, curY, curZ, climbFwdX, climbFwdZ, climbRightX, climbRightZ, 1.0f, rStepArc, maxFootDownY);
			float rZOff = this.climbRungSolver.legOutZOff;
			float rXRot = this.climbRungSolver.legOutXRot;
			float rZRot = this.climbRungSolver.legOutZRot;
			float rYOff = this.climbRungSolver.legOutYOff;

			this.climbRungSolver.solveClimbLegIk(this.climbRungSolver.leftFootX, safeLFootY, this.climbRungSolver.leftFootZ, curX, curY, curZ, climbFwdX, climbFwdZ, climbRightX, climbRightZ, -1.0f, lStepArc, maxFootDownY);
			float lZOff = this.climbRungSolver.legOutZOff;
			float lXRot = this.climbRungSolver.legOutXRot;
			float lZRot = this.climbRungSolver.legOutZRot;
			float lYOff = this.climbRungSolver.legOutYOff;

			// Open top ledge (tall mantle OR 1-block ladder step-up): alternate lead leg cleanly on each climb-out
			if (stepUpBlend > 0.01f) {
				if (this.climbTopStepRightLead) {
					rXRot = Mth.lerp(stepUpBlend, rXRot, -0.84f);
					rYOff = Mth.lerp(stepUpBlend, rYOff, -2.4f);
					rZOff = Mth.lerp(stepUpBlend, rZOff, -2.2f);
					lXRot = Mth.lerp(stepUpBlend, lXRot, 0.26f);
					lYOff = Mth.lerp(stepUpBlend, lYOff, 0.35f);
					lZOff = Mth.lerp(stepUpBlend, lZOff, 0.8f);
				} else {
					lXRot = Mth.lerp(stepUpBlend, lXRot, -0.84f);
					lYOff = Mth.lerp(stepUpBlend, lYOff, -2.4f);
					lZOff = Mth.lerp(stepUpBlend, lZOff, -2.2f);
					rXRot = Mth.lerp(stepUpBlend, rXRot, 0.26f);
					rYOff = Mth.lerp(stepUpBlend, rYOff, 0.35f);
					rZOff = Mth.lerp(stepUpBlend, rZOff, 0.8f);
				}
			}

			// Blocked top (wall continues above ladder): only gather feet once stationary on top; while still rising, let legs step up!
			float balStillWeight = topBal * (1.0f - smoothstep(0.35f, 1.35f, Math.abs(this.filteredVelY)));
			if (balStillWeight > 0.01f) {
				rXRot = Mth.lerp(balStillWeight, rXRot, -0.18f);
				lXRot = Mth.lerp(balStillWeight, lXRot, -0.14f);
				rYOff = Mth.lerp(balStillWeight, rYOff, -0.45f);
				lYOff = Mth.lerp(balStillWeight, lYOff, -0.45f);
				rZOff = Mth.lerp(balStillWeight, rZOff, -0.55f);
				lZOff = Mth.lerp(balStillWeight, lZOff, -0.55f);
				rZRot = Mth.lerp(balStillWeight, rZRot, 0.06f);
				lZRot = Mth.lerp(balStillWeight, lZRot, -0.06f);
			}

			airRightXRotTarget = rXRot * cb;
			airLeftXRotTarget = lXRot * cb;
			airRightYTarget = rYOff * cb;
			airLeftYTarget = lYOff * cb;
			airRightZTarget = rZOff * cb;
			airLeftZTarget = lZOff * cb;
			airRightZRotTarget = rZRot * cb;
			airLeftZRotTarget = lZRot * cb;
			// Steady slight lean toward wall; strong forward drape on tall top-out; athletic step-up lean on 1-block ladder; lean back balancing on wall
			airTorsoPitchBonus = (0.12f * (1.0f - topBal) + 0.44f * topOut + 0.18f * singleStep - 0.14f * topBal) * cb;
		} else if (!onGround && !inWater && footSystemActive) {
			float leadSign = this.jumpLeadRight ? 1.0f : -1.0f;

			float takeoffWeight = 0.0f;
			float depRightXRot = 0.0f;
			float depRightY = 0.0f;
			float depRightZ = 0.0f;
			float depLeftXRot = 0.0f;
			float depLeftY = 0.0f;
			float depLeftZ = 0.0f;

			if (this.wasJumpTakeoff && this.hasTakeoffPoint && this.airborneTime < 0.34f) {
				double tdx = this.takeoffWorldX - curX;
				double tdy = this.takeoffWorldY - curY;
				double tdz = this.takeoffWorldZ - curZ;
				float distFromTakeoff = (float) Math.sqrt(tdx * tdx + tdy * tdy + tdz * tdz);
				float velGate = smoothstep(-0.4f, 3.2f, this.filteredVelY);
				float distGate = clamp((1.75f - distFromTakeoff) / 1.25f, 0.0f, 1.0f);
				float timeGate = clamp((0.34f - this.airborneTime) / 0.14f, 0.0f, 1.0f);
				takeoffWeight = velGate * distGate * timeGate;

				if (takeoffWeight > 1.0e-3f) {
					float depFwdBlocks = (float) (tdx * forwardX + tdz * forwardZ);
					float pushBackRot = clamp(-depFwdBlocks * 0.90f + 0.36f, 0.18f, 0.86f);
					float pushBackZ = clamp(-depFwdBlocks * 4.6f + 1.15f, 0.8f, 3.0f);
					float pushDownY = clamp((float) (-tdy * 4.8) + 1.35f, 0.7f, 2.8f);

					if (leadSign > 0.0f) {
						depLeftXRot = pushBackRot;
						depLeftY = pushDownY;
						depLeftZ = pushBackZ;
						depRightXRot = -0.76f;
						depRightY = -2.4f;
						depRightZ = -2.4f;
					} else {
						depRightXRot = pushBackRot;
						depRightY = pushDownY;
						depRightZ = pushBackZ;
						depLeftXRot = -0.76f;
						depLeftY = -2.4f;
						depLeftZ = -2.4f;
					}
				}
			}

			float landingWeight = 0.0f;
			float landRightXRot = 0.0f;
			float landRightY = 0.0f;
			float landRightZ = 0.0f;
			float landLeftXRot = 0.0f;
			float landLeftY = 0.0f;
			float landLeftZ = 0.0f;

			// Smoothly-ramped parabolic landing anticipation: only gather legs back together close to touchdown
			// so mid-air jumps & bunny-hops hold their full long-jump stride through the apex first.
			float fallAnticipationGate = smoothstep(-2.4f, -5.2f, this.filteredVelY) * smoothstep(0.10f, 0.22f, this.airborneTime);
			if (fallAnticipationGate > 1.0e-3f && avatar.level() != null) {
				double hitLandX = Double.NaN;
				double hitLandY = Double.NaN;
				double hitLandZ = Double.NaN;
				float hitTime = 1.0f;
				for (int stepIdx = 1; stepIdx <= 3; stepIdx++) {
					float tProbe = stepIdx * 0.075f;
					double px = curX + this.filteredVelX * tProbe;
					double py = curY + this.filteredVelY * tProbe - 14.0 * tProbe * tProbe;
					double pz = curZ + this.filteredVelZ * tProbe;
					double gy = this.footProbe.sampleGroundY(avatar.level(), px, py, pz, 0.45, 0.95);
					if (!Double.isNaN(gy) && gy <= curY + 0.35) {
						hitLandX = px;
						hitLandY = gy;
						hitLandZ = pz;
						hitTime = tProbe;
						break;
					}
				}

				if (!Double.isNaN(hitLandY)) {
					float distToLand = (float) Math.max(0.0, curY - hitLandY);
					landingWeight = clamp((1.35f - distToLand) / 1.05f, 0.0f, 1.0f)
						* clamp((0.26f - hitTime) / 0.20f, 0.25f, 1.0f)
						* fallAnticipationGate;

					// Gather both legs together under the center of mass to absorb touchdown cleanly
					float landFwdBlocks = (float) ((hitLandX - curX) * forwardX + (hitLandZ - curZ) * forwardZ);
					float gatherLeadRot = clamp(-landFwdBlocks * 0.55f - 0.18f, -0.46f, -0.10f);
					float gatherTrailRot = clamp(gatherLeadRot * 0.35f + 0.10f, -0.12f, 0.18f);
					float gatherLeadZ = clamp(-landFwdBlocks * 2.8f - 0.65f, -1.6f, -0.25f);
					float gatherTrailZ = clamp(gatherLeadZ * 0.25f + 0.35f, -0.35f, 0.75f);
					float reachDownY = clamp(1.8f - distToLand * 0.55f, 0.4f, 2.2f);

					if (leadSign > 0.0f) {
						landRightXRot = gatherLeadRot;
						landRightY = reachDownY;
						landRightZ = gatherLeadZ;
						landLeftXRot = gatherTrailRot;
						landLeftY = reachDownY * 0.80f;
						landLeftZ = gatherTrailZ;
					} else {
						landLeftXRot = gatherLeadRot;
						landLeftY = reachDownY;
						landLeftZ = gatherLeadZ;
						landRightXRot = gatherTrailRot;
						landRightY = reachDownY * 0.80f;
						landRightZ = gatherTrailZ;
					}
				}
			}

			// Pelvis-led airborne physics + bold long-jump mid-air stride reach (legs open wide in mid-air,
			// then gather back together on landing approach).
			float riseRatio = smoothstep(-1.2f, 5.2f, this.filteredVelY);
			float fallRatio = smoothstep(0.8f, 10.5f, -this.filteredVelY);
			float apexTuck = (1.0f - riseRatio) * (1.0f - smoothstep(1.6f, 6.2f, -this.filteredVelY));
			float pureAirWeight = clamp(1.0f - Math.max(takeoffWeight, landingWeight), 0.0f, 1.0f);

			// Long-jump reach split scaled by BOTH horizontal speed AND height above ground (airGroundDist):
			// the higher off the floor during a jump/bunny-hop, the wider the athletic mid-air stride opens
			// (smoothly capped at anatomical limits, and closing back together on extended freefall or landing).
			float speedReach = smoothstep(0.35f, 4.6f, horizSpeed);
			float heightSpread = smoothstep(0.18f, 1.35f, airGroundDist);
			float jumpStrideFade = (1.0f - smoothstep(0.42f, 0.98f, this.airborneTime))
				* (1.0f - smoothstep(6.5f, 12.0f, -this.filteredVelY) * 0.75f)
				* (this.wasJumpTakeoff ? 1.0f : 0.45f);
			float baseStrideRad = Mth.lerp(speedReach, 0.24f, 0.56f) + Mth.lerp(speedReach, 0.16f, 0.36f) * heightSpread;
			float baseStrideZ = Mth.lerp(speedReach, 0.75f, 1.75f) + Mth.lerp(speedReach, 0.45f, 1.15f) * heightSpread;
			float midAirStrideHalf = Mth.lerp(jumpStrideFade, 0.08f, clamp(baseStrideRad, 0.0f, 0.92f));
			float midAirZSplit = Mth.lerp(jumpStrideFade, 0.25f, clamp(baseStrideZ, 0.0f, 2.90f));
			// Consistent sign across rise, apex, and descent: lead leg reaches FORWARD (-xRot, -Z), trail leg extends BACK (+xRot, +Z)
			float leadSplitXRot = -midAirStrideHalf * leadSign;
			float leadSplitZ = -midAirZSplit * leadSign;

			// Forward/backward & lateral velocity + acceleration trail behind the pelvis
			float inertiaTrailXRot = clamp(localVelFwd * 0.075f + localAccFwd * 0.026f, -0.48f, 0.54f);
			float inertiaTrailZ = clamp(localVelFwd * 0.24f + localAccFwd * 0.075f, -1.6f, 1.9f);
			// Positive Y = DOWN, Negative Y = UP: rising hips drag legs DOWN (+Y); falling hips drag legs UP (-Y)
			float pelvisDragLegY = clamp(this.filteredVelY * 0.24f + accY * 0.045f, -2.5f, 2.2f);
			float apexLiftY = -1.05f * apexTuck;
			float pureBaseY = pelvisDragLegY + apexLiftY;

			float highFallSubtleWave = smoothstep(7.5f, 14.0f, -this.filteredVelY) * Mth.sin(this.simTime * 5.5f) * 0.055f;
			// zRot > 0 moves foot RIGHT; moving RIGHT (+localVelRight) drags feet LEFT (-zRot)
			float spinFlareZRot = clamp(-localVelRight * 0.078f - localAccRight * 0.026f + yawRateRad * 0.085f, -0.50f, 0.50f);

			float pureRightXRot = inertiaTrailXRot + leadSplitXRot + highFallSubtleWave;
			float pureLeftXRot = inertiaTrailXRot - leadSplitXRot - highFallSubtleWave;
			float pureRightY = pureBaseY + (leadSign > 0.0f ? -0.75f : 0.45f) * (0.45f + 0.55f * apexTuck);
			float pureLeftY = pureBaseY + (leadSign > 0.0f ? 0.45f : -0.75f) * (0.45f + 0.55f * apexTuck);
			float pureRightZ = inertiaTrailZ + leadSplitZ;
			float pureLeftZ = inertiaTrailZ - leadSplitZ;
			float pureRightZRot = spinFlareZRot + 0.15f * fallRatio;
			float pureLeftZRot = spinFlareZRot - 0.15f * fallRatio;

			float sumW = takeoffWeight + landingWeight + pureAirWeight;
			float invSum = sumW > 1.0e-4f ? (1.0f / sumW) : 1.0f;
			float wDep = takeoffWeight * invSum;
			float wLand = landingWeight * invSum;
			float wPure = pureAirWeight * invSum;
			airLandingPrepWeight = wLand;

			// Carry a fraction of horizontal/lateral pelvis-led inertia even through takeoff and landing reach
			float sharedTrailXRot = inertiaTrailXRot * 0.35f * (1.0f - wPure);
			float sharedTrailZRot = spinFlareZRot * 0.55f * (1.0f - wPure);

			airRightXRotTarget = depRightXRot * wDep + landRightXRot * wLand + pureRightXRot * wPure + sharedTrailXRot;
			airRightYTarget = depRightY * wDep + landRightY * wLand + pureRightY * wPure;
			airRightZTarget = depRightZ * wDep + landRightZ * wLand + pureRightZ * wPure;
			airRightZRotTarget = pureRightZRot * wPure + sharedTrailZRot;

			airLeftXRotTarget = depLeftXRot * wDep + landLeftXRot * wLand + pureLeftXRot * wPure + sharedTrailXRot;
			airLeftYTarget = depLeftY * wDep + landLeftY * wLand + pureLeftY * wPure;
			airLeftZTarget = depLeftZ * wDep + landLeftZ * wLand + pureLeftZ * wPure;
			airLeftZRotTarget = pureLeftZRot * wPure + sharedTrailZRot;

			airTorsoPitchBonus = 0.16f * wDep + 0.19f * wLand + (0.08f * apexTuck + clamp(-this.filteredVelY * 0.011f, -0.12f, 0.10f)) * wPure;
		} else if (this.waterTreadBlend > 0.01f) {
			// Procedural underwater treading/kicking & pelvis-led water drag
			float wt = this.waterTreadBlend;
			float effort = clamp(horizSpeed * 0.45f + Math.max(0.0f, this.filteredVelY) * 0.35f, 0.25f, 1.0f);
			float treadFreq = 3.2f + effort * 2.4f;
			float kickPhase = this.simTime * treadFreq;
			float kickR = Mth.sin(kickPhase);
			float kickL = -kickR;
			float kickAmp = 0.26f + 0.32f * effort;

			float waterTrailXRot = clamp(localVelFwd * 0.12f, -0.45f, 0.55f);
			float waterLatZRot = clamp(-localVelRight * 0.08f + yawRateRad * 0.06f, -0.35f, 0.35f);
			float buoyancyLegY = clamp(this.filteredVelY * 0.35f - 0.55f - swimMid * 1.4f, -2.2f, 1.8f);
			float swimTuckXRot = -0.22f * swimMid;

			airRightXRotTarget = (waterTrailXRot + kickR * kickAmp + swimTuckXRot) * wt;
			airLeftXRotTarget = (waterTrailXRot + kickL * kickAmp + swimTuckXRot) * wt;
			airRightYTarget = (buoyancyLegY - Math.max(0.0f, kickR) * 1.15f) * wt;
			airLeftYTarget = (buoyancyLegY - Math.max(0.0f, kickL) * 1.15f) * wt;
			airRightZTarget = (kickR * 1.1f + waterTrailXRot * 1.8f) * wt;
			airLeftZTarget = (kickL * 1.1f + waterTrailXRot * 1.8f) * wt;
			airRightZRotTarget = (waterLatZRot + 0.12f + 0.06f * Mth.cos(kickPhase)) * wt;
			airLeftZRotTarget = (waterLatZRot - 0.12f - 0.06f * Mth.cos(kickPhase)) * wt;

			airTorsoPitchBonus = clamp(localVelFwd * 0.07f - this.filteredVelY * 0.05f, -0.20f, 0.26f) * wt;
		} else if (crawlBlend > 0.01f) {
			// Procedural prone belly-crawl legs: contralateral frog/army-crawl stride with virtual knee tuck (-Y = forward when prone)
			float cb = crawlBlend;
			float crawlSin = Mth.sin(this.crawlPhase);
			float crawlCos = Mth.cos(this.crawlPhase);
			float rightLegDraw = clamp(-crawlSin, 0.0f, 1.0f) * crawlMove;
			float leftLegDraw = clamp(crawlSin, 0.0f, 1.0f) * crawlMove;
			float rightLegLift = clamp(-crawlCos, 0.0f, 1.0f) * crawlMove;
			float leftLegLift = clamp(crawlCos, 0.0f, 1.0f) * crawlMove;
			float idleSplay = 0.09f;

			airRightZRotTarget = (idleSplay + rightLegDraw * 0.44f) * cb;
			airLeftZRotTarget = -(idleSplay + leftLegDraw * 0.44f) * cb;
			airRightXRotTarget = (-0.08f + rightLegLift * 0.22f) * cb;
			airLeftXRotTarget = (-0.08f + leftLegLift * 0.22f) * cb;
			airRightYTarget = (-rightLegDraw * 1.35f) * cb;
			airLeftYTarget = (-leftLegDraw * 1.35f) * cb;
			airRightZTarget = (rightLegLift * 0.55f - 0.15f) * cb;
			airLeftZTarget = (leftLegLift * 0.55f - 0.15f) * cb;
			airTorsoPitchBonus = 0.0f;
		} else if (waterSwimBlend > 0.01f) {
			// Additive procedural swimming leg flutter/dolphin undulation, turn tail-drag,
			// and upright ready-to-swim stance when facing a solid wall underwater (no ball-curl!)
			float sb = waterSwimBlend;
			float wallUp = this.swimWallUpright;
			float freeSwim = sb * (1.0f - wallUp * 0.80f);
			float swimEffort = clamp(swimSpeed3D / 4.2f, 0.20f, 1.0f);
			float flutterR = Mth.sin(this.swimStrokePhase * 1.6f) * (0.18f + 0.16f * swimEffort);
			float flutterL = -flutterR;
			float readyKickR = Mth.sin(this.simTime * 3.4f) * 0.14f * wallUp;
			float readyKickL = -readyKickR;
			float turnTailDrag = clamp(yawRateRad * 0.14f, -0.35f, 0.35f);
			float diveLagXRot = clamp(-accY * 0.014f, -0.22f, 0.22f);

			airRightXRotTarget = (flutterR + diveLagXRot) * freeSwim + (0.08f + readyKickR) * wallUp;
			airLeftXRotTarget = (flutterL + diveLagXRot) * freeSwim + (-0.06f + readyKickL) * wallUp;
			airRightYTarget = (-0.35f * swimEffort) * freeSwim - 0.35f * wallUp;
			airLeftYTarget = (-0.35f * swimEffort) * freeSwim - 0.35f * wallUp;
			airRightZTarget = (flutterR * 1.2f) * freeSwim + 0.35f * wallUp;
			airLeftZTarget = (flutterL * 1.2f) * freeSwim + 0.35f * wallUp;
			airRightZRotTarget = (turnTailDrag + 0.06f) * freeSwim + 0.10f * wallUp;
			airLeftZRotTarget = (turnTailDrag - 0.06f) * freeSwim - 0.10f * wallUp;
			airTorsoPitchBonus = clamp(-accY * 0.010f, -0.14f, 0.14f) * freeSwim;
		}

		// Softer pelvis-led spring while airborne or in water; crisp ground contact while crawling; aerodynamic during Elytra; Mirror's Edge hold-coupling while climbing
		float airK = this.climbBlend > 0.25f
			? (k * 3.40f)
			: (crawlBlend > 0.25f
				? (k * 1.65f)
				: (elytraBlend > 0.25f
					? (k * 1.45f)
					: ((this.waterTreadBlend > 0.25f || waterSwimBlend > 0.25f) ? (k * 0.48f) : (k * 0.56f))));
		float airC = this.climbBlend > 0.25f
			? (c * 2.30f)
			: (crawlBlend > 0.25f
				? (c * 1.45f)
				: (elytraBlend > 0.25f
					? (c * 1.35f)
					: ((this.waterTreadBlend > 0.25f || waterSwimBlend > 0.25f) ? (c * 1.05f) : (c * 0.90f))));
		this.airRightLegY.step(airRightYTarget, airK, airC, clampedDt);
		this.airRightLegZ.step(airRightZTarget, airK, airC, clampedDt);
		this.airRightLegXRot.step(airRightXRotTarget, airK, airC, clampedDt);
		this.airRightLegZRot.step(airRightZRotTarget, airK, airC, clampedDt);
		this.airLeftLegY.step(airLeftYTarget, airK, airC, clampedDt);
		this.airLeftLegZ.step(airLeftZTarget, airK, airC, clampedDt);
		this.airLeftLegXRot.step(airLeftXRotTarget, airK, airC, clampedDt);
		this.airLeftLegZRot.step(airLeftZRotTarget, airK, airC, clampedDt);

		// Cancel Vanilla walk-cycle leg swing when ground/air/treading/climbing/elytra/crawling; keep Vanilla swim legs intact during underwater swim
		// Apply universal Better Combat per-leg mask law: both procedural output and Vanilla cancellation go strictly to 0 when w == 1.0f
		float totalLegCancel = clamp(Math.max(gb + ab * nonWaterSwimWeight, Math.max(legMasterWeight, Math.max(elytraLegWeight, Math.max(waterTreadLegWeight, climbLegWeight)))), 0.0f, 1.0f);
		float totalLegCancelRight = BetterCombatBlendMath.applyVanillaCancelMask(totalLegCancel, Math.max(this.bcRightLegWeight, this.bcFullBodyBlend));
		float totalLegCancelLeft = BetterCombatBlendMath.applyVanillaCancelMask(totalLegCancel, Math.max(this.bcLeftLegWeight, this.bcFullBodyBlend));
		float rightLegMask = Math.min(bcRightLegFree, bcFullBodyFree);
		float leftLegMask = Math.min(bcLeftLegFree, bcFullBodyFree);

		float desiredRightLegXRot = clamp(rLegXRot * gb + this.airRightLegXRot.value() * ab, -MAX_TOTAL_LEG_XROT, MAX_TOTAL_LEG_XROT) * rightLegMask;
		float desiredLeftLegXRot = clamp(lLegXRot * gb + this.airLeftLegXRot.value() * ab, -MAX_TOTAL_LEG_XROT, MAX_TOTAL_LEG_XROT) * leftLegMask;
		this.lastTotalLegCancelRight = totalLegCancelRight;
		this.lastTotalLegCancelLeft = totalLegCancelLeft;
		this.lastDesiredRightLegXRot = desiredRightLegXRot;
		this.lastDesiredLeftLegXRot = desiredLeftLegXRot;

		this.solvedRightLegXOff = rLegXOff * gb * rightLegMask;
		this.solvedRightLegYOff = (rLegYOff * gb + this.airRightLegY.value() * ab) * rightLegMask;
		this.solvedRightLegZOff = (rLegZOff * gb + this.airRightLegZ.value() * ab) * rightLegMask;
		this.solvedRightLegXRotDelta = desiredRightLegXRot - vanillaRightLegXRot * totalLegCancelRight;
		this.solvedRightLegZRotDelta = (rLegZRot * gb + this.airRightLegZRot.value() * ab) * rightLegMask;
		float crouchKneeOutYRot = renderState.isCrouching ? 0.24f : landingKneeOutYRot;
		this.solvedRightLegYRotDelta = clamp(-rLegZRot * 0.25f + crouchKneeOutYRot, -MAX_LEG_YROT, MAX_LEG_YROT) * gb * rightLegMask;

		this.solvedLeftLegXOff = lLegXOff * gb * leftLegMask;
		this.solvedLeftLegYOff = (lLegYOff * gb + this.airLeftLegY.value() * ab) * leftLegMask;
		this.solvedLeftLegZOff = (lLegZOff * gb + this.airLeftLegZ.value() * ab) * leftLegMask;
		this.solvedLeftLegXRotDelta = desiredLeftLegXRot - vanillaLeftLegXRot * totalLegCancelLeft;
		this.solvedLeftLegZRotDelta = (lLegZRot * gb + this.airLeftLegZRot.value() * ab) * leftLegMask;
		this.solvedLeftLegYRotDelta = clamp(-lLegZRot * 0.25f - crouchKneeOutYRot, -MAX_LEG_YROT, MAX_LEG_YROT) * gb * leftLegMask;

		float footHeightDiff = clamp(leftRelUpBlocks - rightRelUpBlocks, -0.60f, 0.60f);
		float sprintFactor = onGround ? gaitSprintBlend : 0.0f;
		this.lastSprintFactor = sprintFactor;
		float runEnergy = (onGround && !renderState.isCrouching) ? clamp((horizSpeed - 1.6f) / 4.0f, 0.0f, 1.0f) : 0.0f;

		// Pelvis & torso gait targets delegated to GroundedGaitChoreographer (shoulder-led horizontal rotation, zero hip wiggle)
		// Yield torso yaw smoothly during 2H poses (~45%) and upper-body attacks (~85%) so weapon grips never twist or fight windups
		float bcPoseYawMask = 1.0f - 0.45f * this.bcTwoHandedPoseBlend;
		float bcAttackYawMask = 1.0f - 0.85f * this.bcAttackingBlend;
		float strideTorsoYaw = this.gaitChoreographer.torsoYawRad * footExprScale * bcPoseYawMask * bcAttackYawMask * bcBodyFree;
		float sprintLateralDamp = 1.0f - sprintFactor;
		float strideHipPullZPx = renderState.isCrouching
			? (0.65f * footExprScale * gb)
			: clamp((rLegZOff + lLegZOff) * 0.45f + this.gaitChoreographer.torsoForwardDriveZPx * footExprScale, -2.5f, 1.8f) * gb;
		float strideHipPullXPx = clamp(effectiveHipShiftXPx, -2.0f, 2.0f) * gb;

		float hipRollTarget = clamp(-footHeightDiff * 0.24f * sprintLateralDamp + this.gaitChoreographer.torsoRollRad * footExprScale, -MAX_HIP_ROLL, MAX_HIP_ROLL) * footExprScale;
		float climbLeanPitch = 0.0f;
		float frontFootRelUp = rightLocalFwdBlocks >= leftLocalFwdBlocks ? rightRelUpBlocks : leftRelUpBlocks;
		float backFootRelUp = rightLocalFwdBlocks >= leftLocalFwdBlocks ? leftRelUpBlocks : rightRelUpBlocks;
		if (horizSpeed > 0.45f && (frontFootRelUp - backFootRelUp) > 0.10f) {
			climbLeanPitch = clamp((frontFootRelUp - backFootRelUp) * 0.35f, 0.0f, 0.20f) * footExprScale;
		}
		// Dedicated stair/slab slope posture: athletic forward drive when ascending 2-4 steps,
		// and slight backward balance lean when descending stairs.
		float stairUp = Math.max(0.0f, this.footStepper.stairSlopeBlend);
		float stairDown = Math.max(0.0f, -this.footStepper.stairSlopeBlend);
		climbLeanPitch += (stairUp * (0.16f + 0.08f * sprintFactor) - stairDown * 0.09f) * footExprScale;

		// 3. UPPER-BODY INERTIA, ANATOMICAL SPRINT LEAN, BRAKING & SUBTLE LIVING IDLE BREATH
		float headRelYawRad = clamp(renderState.yRot * DEG_TO_RAD, -1.2f, 1.2f);
		float headRelPitchRad = clamp(renderState.xRot * DEG_TO_RAD, -1.3f, 1.3f);
		float idleWeight = (1.0f - clamp(horizSpeed / 1.4f, 0.0f, 1.0f)) * g * crouchDamp * (onGround ? 1.0f : 0.0f) * nonSwimWeight * (1.0f - this.climbBlend);

		// Organic idle breathing: calm chest rise/fall (~3.4s cycle), subtle shoulder breath, and micro posture sway
		float breathWave = Mth.sin(this.simTime * 1.85f);
		float breathArmLag = Mth.sin(this.simTime * 1.85f - 0.55f);
		float idleSlowSway = Mth.sin(this.simTime * 0.62f);
		float idleBreathPitch = breathWave * 0.024f * idleWeight;
		float idleBreathY = -breathWave * 0.28f * idleWeight;
		float idleBreathRoll = idleSlowSway * 0.014f * idleWeight;
		float idleHeadBreathPitch = -breathWave * 0.012f * idleWeight;

		float spineFollowYaw = headRelYawRad * 0.24f * idleWeight;
		float spineFollowPitch = headRelPitchRad * 0.12f * idleWeight;

		float anatomicalSprintLean = (0.06f * runEnergy + 0.13f * sprintFactor) * accelScale
			+ this.gaitChoreographer.torsoPitchBonusRad * footExprScale;
		float fwdBrakeAcc = localVelFwd >= 0.0f ? tangentialAcc : localAccFwd;
		float brakeLeanPitch = fwdBrakeAcc < -5.5f ? clamp((fwdBrakeAcc + 5.5f) * 0.018f, -0.18f, 0.0f) * accelScale : 0.0f;

		// Delayed edge-teetering balance pose: only engages after standing/perching on a block tip for > 0.38s
		// so simply stepping down a block never triggers a false balance wobble.
		if (onGround && this.footStepper.isOnEdgeLip && horizSpeed < 1.2f && footSystemActive) {
			this.edgeTeeterTime = Math.min(2.0f, this.edgeTeeterTime + clampedDt);
		} else {
			this.edgeTeeterTime = Math.max(0.0f, this.edgeTeeterTime - clampedDt * 4.5f);
		}
		float edgeTeeterBlend = clamp((this.edgeTeeterTime - 0.38f) / 0.45f, 0.0f, 1.0f) * g * bcFullBodyFree;
		float teeterPitch = 0.0f;
		float teeterRoll = 0.0f;
		float teeterBackZPx = 0.0f;
		if (edgeTeeterBlend > 0.005f) {
			float ovFwd = this.footStepper.edgeOverhangWorldX * forwardX + this.footStepper.edgeOverhangWorldZ * forwardZ;
			float ovRight = this.footStepper.edgeOverhangWorldX * rightX + this.footStepper.edgeOverhangWorldZ * rightZ;
			float teeterWobble = Mth.sin(this.simTime * 4.2f) * 0.045f;
			// Lean upper torso BACK away from the void (negative xRot leans back when void is ahead)
			teeterPitch = (clamp(-ovFwd * 1.15f, -0.26f, 0.22f) + teeterWobble) * edgeTeeterBlend;
			teeterRoll = clamp(-ovRight * 0.85f, -0.20f, 0.20f) * edgeTeeterBlend;
			teeterBackZPx = clamp(ovFwd * 5.0f, -1.6f, 1.8f) * edgeTeeterBlend;
		}

		float bcAttackPitchMask = 1.0f - 0.70f * this.bcAttackingBlend;
		float crouchTorsoPitch = renderState.isCrouching ? (-0.08f * footExprScale) : 0.0f;
		float torsoPitchTarget = ((localAccFwd * 0.018f + clamp(localVelFwd, -6.0f, 6.0f) * 0.014f) * accelScale
			+ anatomicalSprintLean * bcAttackPitchMask
			+ climbLeanPitch
			+ crouchTorsoPitch
			+ teeterPitch
			+ spineFollowPitch
			+ idleBreathPitch
			+ brakeLeanPitch
			+ airTorsoPitchBonus * g) * bcBodyFree;
		float torsoRollTarget = ((-yawRateRad * 0.052f - localAccRight * 0.015f - clamp(localVelRight, -6.0f, 6.0f) * 0.015f) * turnScale + teeterRoll + idleBreathRoll) * bcBodyFree;
		float torsoYawTarget = ((-yawRateRad * 0.030f) * turnScale * bcPoseYawMask * bcAttackYawMask + strideTorsoYaw + spineFollowYaw * bcAttackYawMask
			+ (climbRightArmRelease - climbLeftArmRelease) * 0.44f) * bcBodyFree;

		// Head is a SIBLING of body in PlayerModel (does NOT inherit body rotations!).
		// Keep head steady & locked to the player's look direction, with only subtle yaw drag on turns and gentle idle breath.
		float headYawTarget = (-yawRateRad * 0.018f) * turnScale;
		float headPitchTarget = idleHeadBreathPitch;

		float armPitchTarget = (localAccFwd * 0.022f) * armScale;
		float armRollTarget = (Math.abs(yawRateRad) * 0.030f + airArmFlare) * armScale;

		// 4. AGGRESSIVE "RIGIDBODY" ENVIRONMENT MOLDING + ANATOMICAL 3D ARM ARC
		// Subtle inertial body lag on acceleration changes: accelerating forward (+localAccFwd) lags torso slightly back (+Z)
		// while the foot launches ahead; braking (-localAccFwd) carries torso slightly forward (-Z) over the bracing foot.
		float inertialLagZPx = onGround ? clamp(localAccFwd * 0.065f, -0.95f, 0.95f) * accelScale : 0.0f;
		float inertialLagXPx = onGround ? clamp(localAccRight * 0.055f, -0.80f, 0.80f) * turnScale : 0.0f;
		float ctxTorsoXOffTarget = strideHipPullXPx + inertialLagXPx;
		float ctxTorsoYOffTarget = idleBreathY;
		float ctxTorsoZOffTarget = strideHipPullZPx + teeterBackZPx + inertialLagZPx;
		float ctxTorsoPitchTarget = 0.0f;
		float ctxTorsoRollTarget = 0.0f;
		float ctxHeadPitchTarget = 0.0f;
		this.maxAllowedForwardPitch = MAX_TORSO_PITCH;
		this.maxAllowedBackwardPitch = -MAX_TORSO_PITCH;

		HumanoidArm usingArm = resolveUsingArm(renderState);
		HumanoidArm swingArm = resolveSwingArm(renderState);
		int rightItemCat = HeldToolChoreographer.classifyArm(avatar, renderState.rightArmPose, renderState.leftArmPose, renderState.mainArm, usingArm, swingArm, HumanoidArm.RIGHT);
		int leftItemCat = HeldToolChoreographer.classifyArm(avatar, renderState.leftArmPose, renderState.rightArmPose, renderState.mainArm, usingArm, swingArm, HumanoidArm.LEFT);
		ItemStack rightRawStack = avatar != null ? (renderState.mainArm == HumanoidArm.RIGHT ? avatar.getMainHandItem() : avatar.getOffhandItem()) : null;
		ItemStack leftRawStack = avatar != null ? (renderState.mainArm == HumanoidArm.LEFT ? avatar.getMainHandItem() : avatar.getOffhandItem()) : null;
		int rightRawItemCat = HeldToolChoreographer.classifyItemStack(rightRawStack);
		int leftRawItemCat = HeldToolChoreographer.classifyItemStack(leftRawStack);

		float targetRightFree = BetterCombatBlendMath.applyBoneMask(HeldToolChoreographer.getProceduralWeight(rightItemCat), this.bcRightArmWeight);
		float targetLeftFree = BetterCombatBlendMath.applyBoneMask(HeldToolChoreographer.getProceduralWeight(leftItemCat), this.bcLeftArmWeight);
		float targetRightInertia = BetterCombatBlendMath.applyBoneMask(HeldToolChoreographer.getInertiaWeight(rightItemCat, swingArm == HumanoidArm.RIGHT), this.bcRightArmWeight)
			* (1.0f - crawlBlend * 0.85f)
			* (1.0f - this.bcTwoHandedPoseBlend);
		float targetLeftInertia = BetterCombatBlendMath.applyBoneMask(HeldToolChoreographer.getInertiaWeight(leftItemCat, swingArm == HumanoidArm.LEFT), this.bcLeftArmWeight)
			* (1.0f - crawlBlend * 0.85f)
			* (1.0f - this.bcTwoHandedPoseBlend);

		// Asymmetric per-arm smoothing: release quickly when attacking/aiming/using (~35ms)
		// and ease back smoothly when returning to idle/walk (~95ms), eliminating Vanilla-cancel pops.
		float rightFreeRate = targetRightFree < this.rightArmFreeBlend ? 28.0f : 10.5f;
		float leftFreeRate = targetLeftFree < this.leftArmFreeBlend ? 28.0f : 10.5f;
		float rightInertiaRate = targetRightInertia < this.rightArmInertiaBlend ? 24.0f : 9.5f;
		float leftInertiaRate = targetLeftInertia < this.leftArmInertiaBlend ? 24.0f : 9.5f;
		this.rightArmFreeBlend += (targetRightFree - this.rightArmFreeBlend) * clamp(clampedDt * rightFreeRate, 0.0f, 1.0f);
		this.leftArmFreeBlend += (targetLeftFree - this.leftArmFreeBlend) * clamp(clampedDt * leftFreeRate, 0.0f, 1.0f);
		this.rightArmInertiaBlend += (targetRightInertia - this.rightArmInertiaBlend) * clamp(clampedDt * rightInertiaRate, 0.0f, 1.0f);
		this.leftArmInertiaBlend += (targetLeftInertia - this.leftArmInertiaBlend) * clamp(clampedDt * leftInertiaRate, 0.0f, 1.0f);

		float rightFreeWeight = this.rightArmFreeBlend * bcRightArmFree;
		float leftFreeWeight = this.leftArmFreeBlend * bcLeftArmFree;
		boolean rightEmptyFree = rightItemCat == HeldToolChoreographer.CAT_NONE && this.rightArmFreeBlend > 0.75f && this.bcRightArmWeight < 0.15f;
		boolean leftEmptyFree = leftItemCat == HeldToolChoreographer.CAT_NONE && this.leftArmFreeBlend > 0.75f && this.bcLeftArmWeight < 0.15f;

		// Pose-aware torso & shoulder coordination for locked aim/block poses (bow, crossbow, shield, trident, spear, spyglass)
		float itemPoseScale = g * nonSwimWeight * (1.0f - this.climbBlend);
		float itemTorsoPitch = 0.0f;
		float itemTorsoYaw = 0.0f;
		float itemTorsoRoll = 0.0f;
		if (itemPoseScale > 0.01f) {
			for (int armIdx = 0; armIdx < 2; armIdx++) {
				HumanoidModel.ArmPose armPose = armIdx == 0 ? renderState.rightArmPose : renderState.leftArmPose;
				if (armPose == null || armPose == HumanoidModel.ArmPose.EMPTY || armPose == HumanoidModel.ArmPose.ITEM) {
					continue;
				}
				// Positive body.yRot pulls right shoulder back (+Z) and pushes left shoulder forward (-Z).
				float side = armIdx == 0 ? 1.0f : -1.0f;
				switch (armPose) {
					case BOW_AND_ARROW -> {
						itemTorsoYaw += 0.18f * side;
						itemTorsoPitch += -0.04f;
						itemTorsoRoll += 0.04f * side;
					}
					case THROW_TRIDENT, SPEAR -> {
						itemTorsoYaw += 0.22f * side;
						itemTorsoPitch += -0.07f;
						itemTorsoRoll += 0.06f * side;
					}
					case CROSSBOW_HOLD -> {
						itemTorsoYaw += 0.10f * side;
						itemTorsoPitch += -0.02f;
					}
					case CROSSBOW_CHARGE -> itemTorsoPitch += 0.10f;
					case BLOCK -> {
						// Shield shoulder projects forward (-Z) while weapon shoulder draws back (+Z)
						itemTorsoYaw += -0.18f * side;
						itemTorsoPitch += 0.06f;
						itemTorsoRoll += -0.03f * side;
					}
					case SPYGLASS, TOOT_HORN -> itemTorsoPitch += -0.03f;
					case BRUSH -> {
						itemTorsoPitch += 0.08f;
						itemTorsoYaw += -0.08f * side;
					}
					default -> {
					}
				}
			}
		}

		float targetArmBlend = (footSystemActive || canContextAware || this.waterTreadBlend > 0.01f || this.climbBlend > 0.01f)
			? clamp(config.globalIntensity, 0.0f, 1.0f) * this.poseWeight
			: 0.0f;
		this.proceduralArmBlend += (targetArmBlend - this.proceduralArmBlend) * clamp(clampedDt * 12.0f, 0.0f, 1.0f);

		// Grounded arm swing delegated to GroundedGaitChoreographer, then refined by HeldToolChoreographer
		// for physical tool weight, sprint trailing blades/axes/polearms, fishing rod casting, torches, and weighty swings.
		float crouchArmFwdPose = renderState.isCrouching ? (-0.82f * gb) : 0.0f;
		float crouchArmOutZ = renderState.isCrouching ? (0.28f * gb) : 0.0f;

		float idleArmPitch = breathArmLag * 0.024f * idleWeight;
		float baseRightArmXRot = ((this.gaitChoreographer.rightArmXRot + crouchArmFwdPose) * gb + idleArmPitch) * rightFreeWeight;
		float baseLeftArmXRot = ((this.gaitChoreographer.leftArmXRot + crouchArmFwdPose) * gb + idleArmPitch) * leftFreeWeight;
		float rightCircZ = this.gaitChoreographer.rightArmZRot * gb + crouchArmOutZ;
		float leftCircZ = this.gaitChoreographer.leftArmZRot * gb - crouchArmOutZ;
		float baseRightArmZRot = (0.04f + breathWave * 0.026f * idleWeight + rightCircZ) * rightFreeWeight;
		float baseLeftArmZRot = (-0.04f - breathWave * 0.026f * idleWeight + leftCircZ) * leftFreeWeight;
		float baseRightArmYRot = this.gaitChoreographer.rightArmYRot * rightFreeWeight * gb;
		float baseLeftArmYRot = this.gaitChoreographer.leftArmYRot * leftFreeWeight * gb;

		float baseRightArmXOff = this.gaitChoreographer.rightArmXOff * rightFreeWeight * gb;
		float baseRightArmZOff = this.gaitChoreographer.rightArmZOff * rightFreeWeight * gb;
		float baseLeftArmXOff = this.gaitChoreographer.leftArmXOff * leftFreeWeight * gb;
		float baseLeftArmZOff = this.gaitChoreographer.leftArmZOff * leftFreeWeight * gb;

		float swing = clamp(renderState.swingAnimation, 0.0f, 1.0f);
		SwingAnimationType swingType = renderState.currentSwing != null && renderState.currentSwing.animation() != null
			? renderState.currentSwing.animation().type()
			: SwingAnimationType.WHACK;
		boolean isNewSwing = swingArm != null && swing > 0.01f
			&& (this.prevSwingAnimation <= 0.01f || swing < this.prevSwingAnimation - 0.25f);
		this.prevSwingAnimation = swing;

		// Direct content-aware interaction with targeted blocks (real block hardness) and mobs
		// Works for both LocalPlayer (via Minecraft#hitResult) and RemotePlayer in multiplayer (via zero-alloc gaze probe)
		float targetImpactWeight = 1.0f;
		boolean targetingMob = false;
		boolean targetingBlock = false;
		if (isLocalPlayer && localHitResult != null) {
			HitResult hr = localHitResult;
			if (hr.getType() == HitResult.Type.ENTITY && hr instanceof EntityHitResult entityHit && entityHit.getEntity() != null) {
				targetingMob = true;
				targetImpactWeight = 1.15f;
			} else if (hr.getType() == HitResult.Type.BLOCK && hr instanceof BlockHitResult blockHit && avatar.level() != null) {
				targetingBlock = true;
				targetImpactWeight = computeBlockImpactWeight(avatar.level(), blockHit.getBlockPos());
			}
		} else if (!isLocalPlayer && isNewSwing && avatar.level() != null) {
			// Lightweight zero-allocation gaze probe along remote player's look vector (1.1..4.1 blocks)
			float lookYawRad = (bodyRotDeg + renderState.yRot) * DEG_TO_RAD;
			float lookPitchRad = renderState.xRot * DEG_TO_RAD;
			float cosP = Mth.cos(lookPitchRad);
			float dirX = -Mth.sin(lookYawRad) * cosP;
			float dirY = -Mth.sin(lookPitchRad);
			float dirZ = Mth.cos(lookYawRad) * cosP;
			double eyeY = curY + (renderState.isCrouching ? 1.27 : 1.62);
			for (int step = 1; step <= 4; step++) {
				double dist = 0.2 + step * 0.95;
				double px = curX + dirX * dist;
				double py = eyeY + dirY * dist;
				double pz = curZ + dirZ * dist;
				if (this.envProbe.isPointInsideSolid(avatar.level(), px, py, pz)) {
					targetingBlock = true;
					this.scratchBlockPos.set(Mth.floor(px), Mth.floor(py), Mth.floor(pz));
					targetImpactWeight = computeBlockImpactWeight(avatar.level(), this.scratchBlockPos);
					break;
				}
			}
		}

		ItemUseAnimation activeUseAnim = (usingArm != null && avatar.isUsingItem() && !avatar.getUseItem().isEmpty())
			? avatar.getUseItem().getUseAnimation()
			: ItemUseAnimation.NONE;
		float activeUseTicks = (usingArm != null && avatar.isUsingItem()) ? avatar.getTicksUsingItem(partialTick) : 0.0f;

		float toolGroundedActive = gb * (1.0f - this.climbBlend) * nonSwimWeight * nonMountWeight;
		boolean rightIsItemPose = renderState.rightArmPose == HumanoidModel.ArmPose.ITEM;
		boolean leftIsItemPose = renderState.leftArmPose == HumanoidModel.ArmPose.ITEM;
		this.toolChoreographer.evaluate(
			rightItemCat, leftItemCat,
			rightRawItemCat, leftRawItemCat,
			rightIsItemPose, leftIsItemPose,
			rightFreeWeight, leftFreeWeight,
			baseRightArmXRot, baseRightArmYRot, baseRightArmZRot, baseRightArmXOff, baseRightArmZOff,
			baseLeftArmXRot, baseLeftArmYRot, baseLeftArmZRot, baseLeftArmXOff, baseLeftArmZOff,
			gaitWalkBlend, sprintFactor, idleWeight, toolGroundedActive,
			this.simTime, this.gaitChoreographer.masterPhaseRad,
			HeldToolChoreographer.isFishingActive(avatar),
			renderState.mainArm, swingArm, isNewSwing, swingType,
			usingArm, activeUseAnim, activeUseTicks, targetImpactWeight, targetingMob, targetingBlock,
			headRelPitchRad, headRelYawRad, clampedDt
		);

		float rightArmTargetXRot = this.toolChoreographer.rightArmXRot;
		float rightArmTargetYRot = this.toolChoreographer.rightArmYRot;
		float rightArmTargetZRot = this.toolChoreographer.rightArmZRot;
		float rightArmTargetXOff = this.toolChoreographer.rightArmXOff;
		float rightArmTargetZOff = this.toolChoreographer.rightArmZOff;

		float leftArmTargetXRot = this.toolChoreographer.leftArmXRot;
		float leftArmTargetYRot = this.toolChoreographer.leftArmYRot;
		float leftArmTargetZRot = this.toolChoreographer.leftArmZRot;
		float leftArmTargetXOff = this.toolChoreographer.leftArmXOff;
		float leftArmTargetZOff = this.toolChoreographer.leftArmZOff;

		float actionHeadRollTarget = 0.0f;
		if (itemPoseScale > 0.01f) {
			itemTorsoPitch = clamp(itemTorsoPitch + this.toolChoreographer.torsoPitchBonus, -0.26f, 0.32f) * itemPoseScale;
			itemTorsoYaw = clamp(itemTorsoYaw + this.toolChoreographer.torsoYawBonus, -0.36f, 0.36f) * itemPoseScale;
			itemTorsoRoll = clamp(itemTorsoRoll + this.toolChoreographer.torsoRollBonus, -0.20f, 0.20f) * itemPoseScale;
			torsoPitchTarget += itemTorsoPitch * bcBodyFree;
			torsoYawTarget += itemTorsoYaw * bcBodyFree;
			torsoRollTarget += itemTorsoRoll * bcBodyFree;
			squashTarget += this.toolChoreographer.torsoSquashBonus * itemPoseScale;
			ctxTorsoZOffTarget += this.toolChoreographer.torsoZOffBonus * itemPoseScale;
			headPitchTarget += this.toolChoreographer.headPitchBonus * itemPoseScale;
			actionHeadRollTarget = this.toolChoreographer.headRollBonus * itemPoseScale;

			if (Math.abs(this.toolChoreographer.swingPitchImpulse) > 1.0e-4f
				|| Math.abs(this.toolChoreographer.swingYawImpulse) > 1.0e-4f
				|| Math.abs(this.toolChoreographer.swingRollImpulse) > 1.0e-4f) {
				float impScale = itemPoseScale * (1.0f - this.mountedBlend * 0.35f);
				this.torsoPitch.addImpulse(this.toolChoreographer.swingPitchImpulse * impScale);
				this.torsoYawDrag.addImpulse(this.toolChoreographer.swingYawImpulse * impScale);
				this.torsoRoll.addImpulse(this.toolChoreographer.swingRollImpulse * impScale);
			}
		}

		if (edgeTeeterBlend > 0.005f) {
			float teeterWaveR = Mth.sin(this.simTime * 5.2f);
			float teeterWaveL = Mth.sin(this.simTime * 5.2f + 1.25f);
			float teeterPitchR = Mth.cos(this.simTime * 4.6f);
			float teeterPitchL = Mth.cos(this.simTime * 4.6f + 1.40f);
			float tbR = edgeTeeterBlend * rightFreeWeight;
			float tbL = edgeTeeterBlend * leftFreeWeight;
			rightArmTargetXRot = Mth.lerp(tbR, rightArmTargetXRot, -0.45f + teeterPitchR * 0.18f);
			leftArmTargetXRot = Mth.lerp(tbL, leftArmTargetXRot, -0.45f + teeterPitchL * 0.18f);
			rightArmTargetZRot = Mth.lerp(tbR, rightArmTargetZRot, 0.72f + teeterWaveR * 0.15f);
			leftArmTargetZRot = Mth.lerp(tbL, leftArmTargetZRot, -0.72f + teeterWaveL * 0.15f);
		}

		// Additive landing brace on arms (decays smoothly while walking/sprinting continues)
		float landArm = Math.max(0.0f, this.landingArmBrace.value()) * gb;
		if (landArm > 1.0e-3f) {
			rightArmTargetXRot += 0.42f * landArm * rightFreeWeight;
			leftArmTargetXRot += 0.42f * landArm * leftFreeWeight;
			rightArmTargetZRot += 0.68f * landArm * rightFreeWeight;
			leftArmTargetZRot += -0.68f * landArm * leftFreeWeight;
		}

		// Pelvis-led 4-phase airborne arm motion, Elytra wingsuit choreography, 3D wall-anchored climbing, or in-water sculling
		if (elytraBlend > 0.01f) {
			float eb = elytraBlend;
			float ebR = eb * rightFreeWeight;
			float ebL = eb * leftFreeWeight;

			rightArmTargetXRot = Mth.lerp(ebR, rightArmTargetXRot, this.elytraChoreographer.rightArmXRot);
			rightArmTargetYRot = Mth.lerp(ebR, rightArmTargetYRot, this.elytraChoreographer.rightArmYRot);
			rightArmTargetZRot = Mth.lerp(ebR, rightArmTargetZRot, this.elytraChoreographer.rightArmZRot);
			rightArmTargetXOff = Mth.lerp(ebR, rightArmTargetXOff, 0.0f);
			rightArmTargetZOff = Mth.lerp(ebR, rightArmTargetZOff, 0.0f);

			leftArmTargetXRot = Mth.lerp(ebL, leftArmTargetXRot, this.elytraChoreographer.leftArmXRot);
			leftArmTargetYRot = Mth.lerp(ebL, leftArmTargetYRot, this.elytraChoreographer.leftArmYRot);
			leftArmTargetZRot = Mth.lerp(ebL, leftArmTargetZRot, this.elytraChoreographer.leftArmZRot);
			leftArmTargetXOff = Mth.lerp(ebL, leftArmTargetXOff, 0.0f);
			leftArmTargetZOff = Mth.lerp(ebL, leftArmTargetZOff, 0.0f);

			ctxTorsoRollTarget += this.elytraChoreographer.torsoRollRad * eb * bcBodyFree;
			torsoYawTarget += this.elytraChoreographer.torsoYawRad * eb * bcBodyFree;
			ctxTorsoYOffTarget += this.elytraChoreographer.torsoYOffPx * eb;
			headPitchTarget += this.elytraChoreographer.headPitchRad * eb;
			actionHeadRollTarget += this.elytraChoreographer.headRollRad * eb;
		} else if (this.climbBlend > 0.01f) {
			// True 3D world-space wall-anchored hands:
			// - Open top ledge: upper body drapes forward over the block ahead while hands press down on the block top.
			// - Blocked top (wall continues): player balances upright on top of the ladder with arms out for stability.
			float cb = this.climbBlend;
			float topOut = this.climbTopOutBlend;
			float topBal = this.climbTopBalanceBlend;
			float singleStep = this.climbSingleStepBlend;

			double rShX = curX + climbRightX * (SHOULDER_X_PX / BLOCKS_TO_MODEL_PX);
			double rShY = curY + SHOULDER_HEIGHT_BLOCKS;
			double rShZ = curZ + climbRightZ * (SHOULDER_X_PX / BLOCKS_TO_MODEL_PX);
			double lShX = curX - climbRightX * (SHOULDER_X_PX / BLOCKS_TO_MODEL_PX);
			double lShZ = curZ - climbRightZ * (SHOULDER_X_PX / BLOCKS_TO_MODEL_PX);

			float rHandArc = this.climbRungSolver.rightHandStepping ? Mth.sin(this.climbRungSolver.rightHandProg * Mth.PI) : 0.0f;
			float lHandArc = this.climbRungSolver.leftHandStepping ? Mth.sin(this.climbRungSolver.leftHandProg * Mth.PI) : 0.0f;

			// Shared 3D spherical shoulder-to-hold solver (identical math for ladders & Parcours CAT)
			ClimbPoseHelper.solveSphericalArmToHold(
				rShX, rShY, rShZ,
				this.climbRungSolver.rightHandX, this.climbRungSolver.rightHandY, this.climbRungSolver.rightHandZ,
				climbFwdX, climbFwdZ, climbRightX, climbRightZ, 1.0f, rHandArc,
				this.ladderArmIkOut
			);
			float armXR = this.ladderArmIkOut.xRot;
			float armZR = this.ladderArmIkOut.zRot;
			float rArmZOffIk = this.ladderArmIkOut.zOffPx;

			ClimbPoseHelper.solveSphericalArmToHold(
				lShX, rShY, lShZ,
				this.climbRungSolver.leftHandX, this.climbRungSolver.leftHandY, this.climbRungSolver.leftHandZ,
				climbFwdX, climbFwdZ, climbRightX, climbRightZ, -1.0f, lHandArc,
				this.ladderArmIkOut
			);
			float armXL = this.ladderArmIkOut.xRot;
			float armZL = this.ladderArmIkOut.zRot;
			float lArmZOffIk = this.ladderArmIkOut.zOffPx;

			// 3-point climbing when looking far behind over a shoulder: lean torso back/out from the ladder
			// and throw the released arm back & out so the player visibly looks over their shoulder behind them
			float backLook = Math.max(climbRightArmRelease, climbLeftArmRelease);
			if (climbRightArmRelease > 0.01f) {
				armXR = Mth.lerp(climbRightArmRelease, armXR, 0.62f);
				armZR = Mth.lerp(climbRightArmRelease, armZR, 0.92f);
				rightArmTargetZOff += 1.40f * climbRightArmRelease * rightFreeWeight;
				ctxTorsoRollTarget += -0.18f * climbRightArmRelease;
			}
			if (climbLeftArmRelease > 0.01f) {
				armXL = Mth.lerp(climbLeftArmRelease, armXL, 0.62f);
				armZL = Mth.lerp(climbLeftArmRelease, armZL, -0.92f);
				leftArmTargetZOff += 1.40f * climbLeftArmRelease * leftFreeWeight;
				ctxTorsoRollTarget += 0.18f * climbLeftArmRelease;
			}
			if (backLook > 0.01f) {
				ctxTorsoPitchTarget += -0.24f * backLook;
				ctxTorsoZOffTarget += 1.55f * backLook;
			}

			// Case A — Open platform at top of tall ladder: drape forward over the block ahead, palms pressing down
			if (topOut > 0.01f) {
				armXR = Mth.lerp(topOut, armXR, -0.88f);
				armXL = Mth.lerp(topOut, armXL, -0.88f);
				armZR = Mth.lerp(topOut, armZR, 0.26f);
				armZL = Mth.lerp(topOut, armZL, -0.26f);
			}
			// Case B — 1-block ladder without continuing wall: step up onto the block while hands stay out for balance
			if (singleStep > 0.01f) {
				armXR = Mth.lerp(singleStep, armXR, -0.26f);
				armXL = Mth.lerp(singleStep, armXL, -0.26f);
				armZR = Mth.lerp(singleStep, armZR, 0.48f);
				armZL = Mth.lerp(singleStep, armZL, -0.48f);
			}
			// Case C — Solid wall continues above ladder: climb with legs only and balance upright with arms out
			if (topBal > 0.01f) {
				float balWaveR = Mth.sin(this.simTime * 4.2f) * 0.12f;
				float balWaveL = Mth.sin(this.simTime * 4.2f + 1.3f) * 0.12f;
				armXR = Mth.lerp(topBal, armXR, -0.32f + balWaveR * 0.6f);
				armXL = Mth.lerp(topBal, armXL, -0.32f + balWaveL * 0.6f);
				armZR = Mth.lerp(topBal, armZR, 0.64f + balWaveR);
				armZL = Mth.lerp(topBal, armZL, -0.64f + balWaveL);
			}

			float cbR = cb * rightFreeWeight;
			float cbL = cb * leftFreeWeight;
			rightArmTargetXRot = Mth.lerp(cbR, rightArmTargetXRot, armXR);
			leftArmTargetXRot = Mth.lerp(cbL, leftArmTargetXRot, armXL);
			rightArmTargetZRot = Mth.lerp(cbR, rightArmTargetZRot, armZR);
			leftArmTargetZRot = Mth.lerp(cbL, leftArmTargetZRot, armZL);
			rightArmTargetZOff += clamp(rArmZOffIk - topOut * 1.15f + topBal * 0.95f, -2.2f, 0.8f) * cbR;
			leftArmTargetZOff += clamp(lArmZOffIk - topOut * 1.15f + topBal * 0.95f, -2.2f, 0.8f) * cbL;

			// Upper body drapes forward over open top block; pulls back & sways gently when balancing against a wall
			float balSway = Mth.sin(this.simTime * 3.8f) * 0.065f * topBal;
			ctxTorsoZOffTarget += (0.45f - 2.35f * topOut + 1.25f * topBal) * cb;
			ctxTorsoYOffTarget += (1.15f * topOut) * cb;
			ctxTorsoRollTarget += balSway * cb;
			ctxHeadPitchTarget += (-0.06f - 0.20f * topOut + 0.08f * topBal) * cb;
		} else if (!onGround && !inWater && footSystemActive) {
			float abRight = ab * rightFreeWeight;
			float abLeft = ab * leftFreeWeight;
			float leadSign = this.jumpLeadRight ? 1.0f : -1.0f;

			float riseArmW = smoothstep(-0.8f, 4.5f, this.filteredVelY);
			float fallArmW = smoothstep(0.6f, 8.0f, -this.filteredVelY);
			float apexArmW = clamp(1.0f - riseArmW - fallArmW, 0.0f, 1.0f);

			float highFall = smoothstep(1.3f, 3.6f, airGroundDist) * smoothstep(5.5f, 11.0f, -this.filteredVelY);
			float windmill = Mth.sin(this.simTime * 5.8f) * 0.14f * highFall;

			// Horizontal & lateral pelvis-led arm trail (hands arrive after the torso/hips)
			float armFwdTrail = clamp(localVelFwd * 0.068f + localAccFwd * 0.022f, -0.42f, 0.48f);
			float armLatTrail = clamp(-localVelRight * 0.060f - localAccRight * 0.020f + yawRateRad * 0.065f, -0.38f, 0.38f);
			float armVertLag = clamp(this.filteredVelY * 0.045f + accY * 0.010f, -0.35f, 0.35f);

			// Opposite arm leads slightly higher during jump rise for natural athletic takeoff
			float riseXRight = -0.48f + 0.16f * leadSign + armVertLag;
			float riseXLeft = -0.48f - 0.16f * leadSign + armVertLag;
			float riseZOut = 0.24f;

			float apexX = -0.36f + armVertLag * 0.6f;
			float apexZOut = 0.44f;

			float fallXRight = -0.52f - 0.38f * highFall + windmill + armVertLag;
			float fallXLeft = -0.52f - 0.38f * highFall - windmill + armVertLag;
			float fallZOut = 0.56f + 0.56f * highFall;

			float airArmXRight = riseXRight * riseArmW + apexX * apexArmW + fallXRight * fallArmW + armFwdTrail;
			float airArmXLeft = riseXLeft * riseArmW + apexX * apexArmW + fallXLeft * fallArmW + armFwdTrail;
			float airArmZOut = riseZOut * riseArmW + apexZOut * apexArmW + fallZOut * fallArmW;

			// Ease arms slightly forward-down during landing anticipation to brace for impact
			if (airLandingPrepWeight > 1.0e-3f) {
				airArmXRight = Mth.lerp(airLandingPrepWeight * 0.65f, airArmXRight, -0.22f + armFwdTrail * 0.35f);
				airArmXLeft = Mth.lerp(airLandingPrepWeight * 0.65f, airArmXLeft, -0.22f + armFwdTrail * 0.35f);
				airArmZOut = Mth.lerp(airLandingPrepWeight * 0.55f, airArmZOut, 0.38f);
			}

			rightArmTargetXRot += airArmXRight * abRight;
			leftArmTargetXRot += airArmXLeft * abLeft;
			rightArmTargetZRot += (airArmZOut + armLatTrail) * abRight;
			leftArmTargetZRot += (-airArmZOut + armLatTrail) * abLeft;
		} else if (this.waterTreadBlend > 0.01f) {
			// Procedural in-water sculling, buoyancy reach, and eager reaching toward nearby shore/walls
			float wt = this.waterTreadBlend;
			float wtR = wt * rightFreeWeight;
			float wtL = wt * leftFreeWeight;
			float effort = clamp(horizSpeed * 0.45f + Math.max(0.0f, this.filteredVelY) * 0.35f, 0.25f, 1.0f);
			float strokePhase = this.simTime * (3.2f + effort * 2.4f);
			float strokeSinR = Mth.sin(strokePhase);
			float strokeSinL = -strokeSinR;
			float strokeCosR = Mth.cos(strokePhase);
			float strokeCosL = -strokeCosR;

			// Buoyancy: sinking floats hands UP toward surface (-xRot); rising presses water down (+xRot, wider zRot)
			float buoyancyArmX = clamp(this.filteredVelY * 0.16f - 0.58f, -1.25f, 0.15f);
			float reachMove = clamp(localVelFwd * 0.28f, 0.0f, 0.85f);
			float strokeXAmp = 0.22f + 0.46f * reachMove;
			float strokeZAmp = 0.18f + 0.22f * effort;

			float waterArmXR = buoyancyArmX - 0.32f * reachMove + strokeSinR * strokeXAmp;
			float waterArmXL = buoyancyArmX - 0.32f * reachMove + strokeSinL * strokeXAmp;
			float waterArmZR = 0.52f + Math.max(0.0f, this.filteredVelY) * 0.12f + strokeCosR * strokeZAmp;
			float waterArmZL = -0.52f - Math.max(0.0f, this.filteredVelY) * 0.12f - strokeCosL * strokeZAmp;
			float waterArmYR = -0.25f * strokeSinR * reachMove;
			float waterArmYL = 0.25f * strokeSinL * reachMove;

			// Eagerly reach forward & up toward a nearby shoreline/block ledge when swimming up to it
			float shoreReach = (canContextAware && this.envProbe.hasFrontWall)
				? clamp(this.envProbe.frontWallProximity * 1.15f, 0.0f, 1.0f) * wt
				: 0.0f;
			if (shoreReach > 0.02f) {
				float grabWave = Mth.sin(this.simTime * 4.5f) * 0.16f;
				waterArmXR = Mth.lerp(shoreReach, waterArmXR, -1.32f + grabWave);
				waterArmXL = Mth.lerp(shoreReach, waterArmXL, -1.32f - grabWave);
				waterArmZR = Mth.lerp(shoreReach, waterArmZR, 0.26f);
				waterArmZL = Mth.lerp(shoreReach, waterArmZL, -0.26f);
				rightArmTargetZOff += -1.45f * shoreReach * rightFreeWeight;
				leftArmTargetZOff += -1.45f * shoreReach * leftFreeWeight;
				ctxTorsoPitchTarget += 0.16f * shoreReach;
			}

			rightArmTargetXRot += waterArmXR * wtR;
			leftArmTargetXRot += waterArmXL * wtL;
			rightArmTargetZRot += waterArmZR * wtR;
			leftArmTargetZRot += waterArmZL * wtL;
			rightArmTargetYRot += waterArmYR * wtR;
			leftArmTargetYRot += waterArmYL * wtL;
		}

		// Procedural active-swimming strokes, torso roll/undulation & upright wall-ready posture (in water only)
		if (waterSwimBlend > 0.01f) {
			float sb = waterSwimBlend;
			float wallUp = this.swimWallUpright;
			float openSwim = sb * (1.0f - wallUp * 0.80f);
			float swimEffort = clamp(swimSpeed3D / 4.2f, 0.20f, 1.0f);
			float strokeSin = Mth.sin(this.swimStrokePhase);
			float strokeCos = Mth.cos(this.swimStrokePhase);

			// Freestyle shoulder roll & gentle dolphin spine undulation (calms down when standing ready near wall)
			ctxTorsoRollTarget += strokeSin * 0.14f * swimEffort * openSwim;
			ctxTorsoYOffTarget += Mth.cos(this.swimStrokePhase * 2.0f) * 0.55f * swimEffort * openSwim;

			// Gently pull torso back from the wall face while remaining upright and ready to push off & swim
			if (wallUp > 0.01f) {
				ctxTorsoZOffTarget += 1.45f * wallUp;
				ctxTorsoPitchTarget += 0.12f * wallUp;
			}

			float sbR = openSwim * rightFreeWeight;
			float sbL = openSwim * leftFreeWeight;
			float reachWaveR = (-0.22f + strokeSin * 0.28f * swimEffort);
			float reachWaveL = (-0.22f - strokeSin * 0.28f * swimEffort);
			float sweepZR = (0.14f + strokeCos * 0.18f * swimEffort);
			float sweepZL = (-0.14f - strokeCos * 0.18f * swimEffort);
			float readyWave = Mth.sin(this.simTime * 3.0f) * 0.10f * wallUp;

			rightArmTargetXRot += reachWaveR * sbR + (-0.58f + readyWave) * wallUp * rightFreeWeight;
			leftArmTargetXRot += reachWaveL * sbL + (-0.58f - readyWave) * wallUp * leftFreeWeight;
			rightArmTargetZRot += sweepZR * sbR + 0.44f * wallUp * rightFreeWeight;
			leftArmTargetZRot += sweepZL * sbL - 0.44f * wallUp * leftFreeWeight;
			rightArmTargetZOff += (-0.75f * swimEffort) * sbR - 0.55f * wallUp * rightFreeWeight;
			leftArmTargetZOff += (-0.75f * swimEffort) * sbL - 0.55f * wallUp * leftFreeWeight;
		}

		// Procedural prone belly-crawl (out of water): alternating reach-and-pull arms, lateral spine wiggle & subtle heave
		if (crawlBlend > 0.01f) {
			float cb = crawlBlend;
			float crawlSin = Mth.sin(this.crawlPhase);
			float crawlCos = Mth.cos(this.crawlPhase);
			float armReachR = crawlSin * crawlMove;
			float armReachL = -armReachR;
			float armLiftR = clamp(crawlCos, 0.0f, 1.0f) * crawlMove;
			float armLiftL = clamp(-crawlCos, 0.0f, 1.0f) * crawlMove;
			float armPlantR = clamp(-crawlCos, 0.0f, 1.0f) * crawlMove;
			float armPlantL = clamp(crawlCos, 0.0f, 1.0f) * crawlMove;
			float idleBreath = Mth.sin(this.simTime * 2.1f) * (1.0f - crawlMove);

			// In prone (-90 deg XP) space: +Z is world UP, so body.zRot is horizontal shoulder wiggle and body.yRot is shoulder roll
			ctxTorsoRollTarget += (-crawlSin * 0.14f * crawlMove) * cb;
			torsoYawTarget += (-crawlSin * 0.16f * crawlMove) * cb;
			ctxTorsoZOffTarget += (Mth.cos(this.crawlPhase * 2.0f) * 0.35f * crawlMove + idleBreath * 0.18f) * cb;

			float cbR = cb * rightFreeWeight;
			float cbL = cb * leftFreeWeight;
			float crawlRightZ = 2.02f + armReachR * 0.62f + idleBreath * 0.03f;
			float crawlLeftZ = -(2.02f + armReachL * 0.62f + idleBreath * 0.03f);
			float crawlRightX = -0.18f + armLiftR * 0.42f - armPlantR * 0.12f;
			float crawlLeftX = -0.18f + armLiftL * 0.42f - armPlantL * 0.12f;
			float crawlRightY = -0.18f - armReachR * 0.20f;
			float crawlLeftY = 0.18f + armReachL * 0.20f;

			rightArmTargetXRot += crawlRightX * cbR;
			leftArmTargetXRot += crawlLeftX * cbL;
			rightArmTargetYRot += crawlRightY * cbR;
			leftArmTargetYRot += crawlLeftY * cbL;
			rightArmTargetZRot += crawlRightZ * cbR;
			leftArmTargetZRot += crawlLeftZ * cbL;
			rightArmTargetZOff += (armLiftR * 0.45f - 0.20f) * cbR;
			leftArmTargetZOff += (armLiftL * 0.45f - 0.20f) * cbL;
		}

		// Subtle waist-centered tuck compensation during standing <-> swimming transition
		if (swimMid > 0.01f) {
			ctxTorsoPitchTarget += -0.10f * swimMid;
		}

		float rightActionCancel = this.toolChoreographer.isActionActive(HumanoidArm.RIGHT) ? 1.0f : 0.0f;
		float leftActionCancel = this.toolChoreographer.isActionActive(HumanoidArm.LEFT) ? 1.0f : 0.0f;
		float rightCancelFactor = Math.max(Math.max(Math.max(this.proceduralArmBlend, elytraBlend), crawlBlend) * rightFreeWeight, rightActionCancel) * nonWaterSwimWeight;
		float leftCancelFactor = Math.max(Math.max(Math.max(this.proceduralArmBlend, elytraBlend), crawlBlend) * leftFreeWeight, leftActionCancel) * nonWaterSwimWeight;
		float rightWallBlend = 0.0f;
		float leftWallBlend = 0.0f;

		if (canContextAware) {
			float repulseScale = ctxScale * (1.0f - this.climbBlend) * bcFullBodyFree;
			float headFrontPen = clamp((0.46f - this.envProbe.headFrontDist) / 0.24f, 0.0f, 1.0f) * repulseScale;
			float headBackPen = clamp((0.46f - this.envProbe.headBackDist) / 0.24f, 0.0f, 1.0f) * repulseScale;
			float headRightPen = clamp((0.48f - this.envProbe.headRightDist) / 0.24f, 0.0f, 1.0f) * repulseScale;
			float headLeftPen = clamp((0.48f - this.envProbe.headLeftDist) / 0.24f, 0.0f, 1.0f) * repulseScale;

			// Gentle, smooth rhythmic torso sway + smooth centering pull ONLY when climbing vertically
			// inside an isolated scaffolding tower (never snaps to random neighboring scaffoldings!)
			float targetScaffPullFwd = 0.0f;
			float targetScaffPullRight = 0.0f;
			if (inScaffolding && this.climbBlend > 0.10f && avatar.level() != null) {
				float scaffWave = Mth.sin((float) (curY * Mth.TWO_PI));
				float scaffMove = smoothstep(0.15f, 1.2f, Math.abs(this.filteredVelY)) * this.climbBlend;
				ctxTorsoZOffTarget += scaffWave * 0.45f * scaffMove;
				ctxTorsoPitchTarget += -scaffWave * 0.055f * scaffMove;

				if (Math.abs(this.filteredVelY) > 0.30f && horizSpeed < 1.6f) {
					int sBx = Mth.floor(curX);
					int sBy = Mth.floor(curY + 0.5);
					int sBz = Mth.floor(curZ);
					boolean sPosX = avatar.level().getBlockState(this.scratchBlockPos.set(sBx + 1, sBy, sBz)).is(Blocks.SCAFFOLDING);
					boolean sNegX = avatar.level().getBlockState(this.scratchBlockPos.set(sBx - 1, sBy, sBz)).is(Blocks.SCAFFOLDING);
					boolean sPosZ = avatar.level().getBlockState(this.scratchBlockPos.set(sBx, sBy, sBz + 1)).is(Blocks.SCAFFOLDING);
					boolean sNegZ = avatar.level().getBlockState(this.scratchBlockPos.set(sBx, sBy, sBz - 1)).is(Blocks.SCAFFOLDING);

					if (!sPosX && !sNegX && !sPosZ && !sNegZ) {
						float pullWX = (float) ((sBx + 0.5) - curX);
						float pullWZ = (float) ((sBz + 0.5) - curZ);
						targetScaffPullFwd = (pullWX * forwardX + pullWZ * forwardZ) * BLOCKS_TO_MODEL_PX;
						targetScaffPullRight = (pullWX * rightX + pullWZ * rightZ) * BLOCKS_TO_MODEL_PX;
					}
				}
			}
			this.scaffPullFwdPx += (targetScaffPullFwd - this.scaffPullFwdPx) * clamp(clampedDt * 5.0f, 0.0f, 1.0f);
			this.scaffPullRightPx += (targetScaffPullRight - this.scaffPullRightPx) * clamp(clampedDt * 5.0f, 0.0f, 1.0f);
			if (Math.abs(this.scaffPullFwdPx) > 0.01f || Math.abs(this.scaffPullRightPx) > 0.01f) {
				ctxTorsoXOffTarget += clamp(-this.scaffPullRightPx * 0.50f, -2.2f, 2.2f);
				ctxTorsoZOffTarget += clamp(-this.scaffPullFwdPx * 0.50f, -2.2f, 2.2f);
				ctxTorsoRollTarget += clamp(-this.scaffPullRightPx * 0.028f, -0.16f, 0.16f);
				ctxTorsoPitchTarget += clamp(this.scaffPullFwdPx * 0.026f, -0.14f, 0.14f);
			}

			if (headFrontPen > 0.01f) {
				ctxTorsoZOffTarget += 2.6f * headFrontPen;
				ctxTorsoPitchTarget += -0.18f * headFrontPen;
				this.maxAllowedForwardPitch = Mth.lerp(clamp(headFrontPen, 0.0f, 1.0f), MAX_TORSO_PITCH, 0.04f);
			}
			if (headBackPen > 0.01f) {
				ctxTorsoZOffTarget += -2.4f * headBackPen;
				ctxTorsoPitchTarget += 0.14f * headBackPen;
				this.maxAllowedBackwardPitch = Mth.lerp(clamp(headBackPen, 0.0f, 1.0f), -MAX_TORSO_PITCH, -0.04f);
			}
			float lateralPush = (headRightPen - headLeftPen);
			if (Math.abs(lateralPush) > 0.01f) {
				ctxTorsoXOffTarget += clamp(lateralPush * 2.5f, -3.0f, 3.0f);
				ctxTorsoRollTarget += clamp(lateralPush * 0.18f, -0.24f, 0.24f);
			}

			if (!renderState.isCrouching && this.envProbe.lowCeilingFactor > 0.01f) {
				float ceil = this.envProbe.lowCeilingFactor * ctxScale;
				ctxTorsoYOffTarget += clamp(3.45f * ceil, 0.0f, 3.6f);
				ctxTorsoPitchTarget += clamp(0.44f * ceil, 0.0f, 0.48f);
				ctxHeadPitchTarget += clamp(-0.26f * ceil, -0.28f, 0.0f);
				if (this.envProbe.ceilingClearanceBlocks < 2.05f) {
					float tight = clamp((2.05f - this.envProbe.ceilingClearanceBlocks) / 0.25f, 0.0f, 1.0f) * ctxScale;
					if (rightEmptyFree) {
						rightArmTargetXRot += -0.45f * tight;
						rightArmTargetZRot += 0.22f * tight;
					}
					if (leftEmptyFree) {
						leftArmTargetXRot += -0.45f * tight;
						leftArmTargetZRot += -0.22f * tight;
					}
				}
			}

			if (onGround) {
				float frontCliff = clamp((this.envProbe.frontDropDepth - 1.55f) / 1.45f, 0.0f, 1.0f);
				float rightCliff = clamp((this.envProbe.rightDropDepth - 1.55f) / 1.45f, 0.0f, 1.0f);
				float leftCliff = clamp((this.envProbe.leftDropDepth - 1.55f) / 1.45f, 0.0f, 1.0f);
				float slowBias = 1.0f - clamp(horizSpeed / 4.4f, 0.0f, 0.70f);
				float balanceSway = Mth.sin(this.simTime * 2.4f) * 0.075f;

				float tightrope = Math.min(rightCliff, leftCliff) * ctxScale;
				if (tightrope > 0.05f) {
					float armOpen = (0.76f + Math.abs(yawRateRad) * 0.08f) * tightrope;
					if (rightEmptyFree) {
						rightArmTargetZRot = Mth.lerp(tightrope, rightArmTargetZRot, armOpen + balanceSway);
						rightArmTargetXRot = Mth.lerp(tightrope, rightArmTargetXRot, -0.10f * tightrope);
					}
					if (leftEmptyFree) {
						leftArmTargetZRot = Mth.lerp(tightrope, leftArmTargetZRot, -armOpen + balanceSway);
						leftArmTargetXRot = Mth.lerp(tightrope, leftArmTargetXRot, -0.10f * tightrope);
					}
					ctxTorsoRollTarget += (balanceSway * 0.65f - clamp(localVelRight * 0.05f, -0.14f, 0.14f)) * tightrope;
				} else {
					float sideDiff = (rightCliff - leftCliff) * slowBias * ctxScale;
					if (Math.abs(sideDiff) > 0.05f) {
						ctxTorsoRollTarget += clamp(sideDiff * 0.18f, -0.22f, 0.22f);
						if (sideDiff > 0.0f) {
							if (leftEmptyFree) {
								leftArmTargetZRot -= 0.48f * sideDiff;
							}
							if (rightEmptyFree) {
								rightArmTargetZRot += 0.26f * sideDiff;
							}
						} else {
							float mag = -sideDiff;
							if (rightEmptyFree) {
								rightArmTargetZRot += 0.48f * mag;
							}
							if (leftEmptyFree) {
								leftArmTargetZRot -= 0.26f * mag;
							}
						}
					}
				}

				if (frontCliff > 0.05f) {
					float fc = frontCliff * slowBias * ctxScale;
					boolean peeringDown = renderState.xRot > 22.0f;
					if (peeringDown) {
						ctxTorsoPitchTarget += 0.20f * fc;
						ctxTorsoZOffTarget += 1.75f * fc;
					} else {
						ctxTorsoPitchTarget += -0.16f * fc;
						ctxTorsoZOffTarget += 1.25f * fc;
					}
					if (rightEmptyFree) {
						rightArmTargetZRot += (0.52f + balanceSway) * fc;
						rightArmTargetXRot += 0.18f * fc;
					}
					if (leftEmptyFree) {
						leftArmTargetZRot += (-0.52f + balanceSway) * fc;
						leftArmTargetXRot += 0.18f * fc;
					}
				}

				if (this.footStepper.isSneakEdgePerched) {
					float ovFwd = this.footStepper.sneakOverhangWorldX * forwardX + this.footStepper.sneakOverhangWorldZ * forwardZ;
					float ovRight = this.footStepper.sneakOverhangWorldX * rightX + this.footStepper.sneakOverhangWorldZ * rightZ;
					float ovMag = clamp(Mth.sqrt(ovFwd * ovFwd + ovRight * ovRight) / 0.28f, 0.25f, 1.0f) * ctxScale;
					ctxTorsoPitchTarget += clamp(-ovFwd * 0.55f, -0.22f, 0.22f) * ctxScale;
					ctxTorsoRollTarget += clamp(-ovRight * 0.55f, -0.22f, 0.22f) * ctxScale;
					if (rightEmptyFree) {
						rightArmTargetZRot += (0.62f + balanceSway) * ovMag;
						rightArmTargetXRot += -0.14f * ovMag;
					}
					if (leftEmptyFree) {
						leftArmTargetZRot += (-0.62f + balanceSway) * ovMag;
						leftArmTargetXRot += -0.14f * ovMag;
					}
				}
			}

			if (wadeFactor > 0.01f) {
				float ws = wadeFactor * ctxScale;
				boolean waistDeep = isShallowWater && this.envProbe.deepWaistWater;
				ctxTorsoYOffTarget += 0.85f * ws;
				ctxTorsoPitchTarget += clamp(horizSpeed * 0.055f, 0.0f, 0.22f) * ws;

				float armLiftZ = waistDeep ? 0.65f : 0.36f;
				float armLiftX = waistDeep ? -0.34f : -0.14f;
				if (rightEmptyFree) {
					rightArmTargetZRot += armLiftZ * ws;
					rightArmTargetXRot += armLiftX * ws;
				}
				if (leftEmptyFree) {
					leftArmTargetZRot += -armLiftZ * ws;
					leftArmTargetXRot += armLiftX * ws;
				}
			}

			rightWallBlend = this.limbIkSolver.solveWallHandIk(
				this.envProbe, true, nonSwimWeight, this.climbBlend, rightEmptyFree, horizSpeed, ctxScale,
				curX, curY, curZ, forwardX, forwardZ, rightX, rightZ,
				rightArmTargetXRot, rightArmTargetZRot, rightArmTargetXOff, rightArmTargetZOff
			);
			rightArmTargetXRot = this.limbIkSolver.wallIkOutXRot;
			rightArmTargetZRot = this.limbIkSolver.wallIkOutZRot;
			rightArmTargetXOff = this.limbIkSolver.wallIkOutXOff;
			rightArmTargetZOff = this.limbIkSolver.wallIkOutZOff;

			leftWallBlend = this.limbIkSolver.solveWallHandIk(
				this.envProbe, false, nonSwimWeight, this.climbBlend, leftEmptyFree, horizSpeed, ctxScale,
				curX, curY, curZ, forwardX, forwardZ, rightX, rightZ,
				leftArmTargetXRot, leftArmTargetZRot, leftArmTargetXOff, leftArmTargetZOff
			);
			leftArmTargetXRot = this.limbIkSolver.wallIkOutXRot;
			leftArmTargetZRot = this.limbIkSolver.wallIkOutZRot;
			leftArmTargetXOff = this.limbIkSolver.wallIkOutXOff;
			leftArmTargetZOff = this.limbIkSolver.wallIkOutZOff;

			if (nonSwimWeight > 0.40f && this.climbBlend < 0.20f && rightEmptyFree) {
				this.limbIkSolver.projectArmOutOfBlocks(
					this.envProbe, avatar.level(),
					curX + rightX * (SHOULDER_X_PX / BLOCKS_TO_MODEL_PX),
					curY + SHOULDER_HEIGHT_BLOCKS,
					curZ + rightZ * (SHOULDER_X_PX / BLOCKS_TO_MODEL_PX),
					forwardX, forwardZ, rightX, rightZ,
					rightArmTargetXRot, rightArmTargetZRot,
					true
				);
				rightArmTargetXRot = this.limbIkSolver.antiClipOutXRot;
				rightArmTargetZRot = this.limbIkSolver.antiClipOutZRot;
			}
			if (nonSwimWeight > 0.40f && this.climbBlend < 0.20f && leftEmptyFree) {
				this.limbIkSolver.projectArmOutOfBlocks(
					this.envProbe, avatar.level(),
					curX - rightX * (SHOULDER_X_PX / BLOCKS_TO_MODEL_PX),
					curY + SHOULDER_HEIGHT_BLOCKS,
					curZ - rightZ * (SHOULDER_X_PX / BLOCKS_TO_MODEL_PX),
					forwardX, forwardZ, rightX, rightZ,
					leftArmTargetXRot, leftArmTargetZRot,
					false
				);
				leftArmTargetXRot = this.limbIkSolver.antiClipOutXRot;
				leftArmTargetZRot = this.limbIkSolver.antiClipOutZRot;
			}
		}

		// Reset direct phase-locked boat rowing outputs when not actively rowing a boat
		this.mountVehicleSolver.decayBoatRowingIfNotBoat(isMounted, vehicle, clampedDt);

		// Mounted upper-body hydrostatic inertia (horses, boats, minecarts, camels, striders, etc.)
		// Body stays locked to the mount/vehicle's forward heading; looking back twists torso & arm like climbing.
		if (this.mountedBlend > 0.005f) {
			float mb = this.mountedBlend;
			this.mountVehicleSolver.evaluateMountedKinematics(
				vehicle, this.wasMounted, vehicleOnGround, mb, this.poseWeight,
				bodyRotDeg, this.climbBodyYawDeltaDeg, mountLookAwayDeg,
				this.filteredVelX, this.filteredVelY, this.filteredVelZ, horizSpeed,
				accX, accY, accZ, yawRateRad,
				accelScale, turnScale, armScale, g,
				idleBreathPitch, spineFollowPitch, spineFollowYaw,
				rightFreeWeight, leftFreeWeight, this.simTime, partialTick, clampedDt
			);
			if (this.mountVehicleSolver.outCartBrakeJolt) {
				float joltSign = this.mountVehicleSolver.outCartBrakeJoltSign;
				float joltStrength = this.mountVehicleSolver.outCartBrakeJoltStrength;
				this.torsoPitch.addImpulse(joltSign * 5.8f * joltStrength);
				this.headPitchDrag.addImpulse(-joltSign * 2.1f * joltStrength);
				this.armPitchInertia.addImpulse(joltSign * 3.4f * joltStrength);
			}
			ctxTorsoZOffTarget += this.mountVehicleSolver.outCtxTorsoZOffAdd;
			ctxTorsoYOffTarget += this.mountVehicleSolver.outCtxTorsoYOffAdd;

			torsoPitchTarget = Mth.lerp(mb, torsoPitchTarget, this.mountVehicleSolver.outTorsoPitch + itemTorsoPitch * 0.65f);
			torsoRollTarget = Mth.lerp(mb, torsoRollTarget, this.mountVehicleSolver.outTorsoRoll + itemTorsoRoll * 0.65f);
			torsoYawTarget = Mth.lerp(mb, torsoYawTarget, this.mountVehicleSolver.outTorsoYaw + itemTorsoYaw * 0.65f);
			headPitchTarget = Mth.lerp(mb, headPitchTarget, this.mountVehicleSolver.outHeadPitch);
			armPitchTarget = Mth.lerp(mb, armPitchTarget, this.mountVehicleSolver.outArmPitch);
			armRollTarget = Mth.lerp(mb, armRollTarget, this.mountVehicleSolver.outArmRoll);
			squashTarget += this.mountVehicleSolver.outSquashExtra * mb;

			rightArmTargetXRot = Mth.lerp(mb, rightArmTargetXRot, this.mountVehicleSolver.outRightArmX);
			leftArmTargetXRot = Mth.lerp(mb, leftArmTargetXRot, this.mountVehicleSolver.outLeftArmX);
			rightArmTargetYRot = Mth.lerp(mb, rightArmTargetYRot, this.mountVehicleSolver.outRightArmY);
			leftArmTargetYRot = Mth.lerp(mb, leftArmTargetYRot, this.mountVehicleSolver.outLeftArmY);
			rightArmTargetZRot = Mth.lerp(mb, rightArmTargetZRot, this.mountVehicleSolver.outRightArmZ);
			leftArmTargetZRot = Mth.lerp(mb, leftArmTargetZRot, this.mountVehicleSolver.outLeftArmZ);
			rightArmTargetXOff *= nonMountWeight;
			leftArmTargetXOff *= nonMountWeight;
			rightArmTargetZOff = Mth.lerp(mb, rightArmTargetZOff, this.mountVehicleSolver.outRightArmZOff);
			leftArmTargetZOff = Mth.lerp(mb, leftArmTargetZOff, this.mountVehicleSolver.outLeftArmZOff);

			this.solvedRightLegXOff += this.mountVehicleSolver.outRightLegXOffAdd;
			this.solvedLeftLegXOff += this.mountVehicleSolver.outLeftLegXOffAdd;
			this.solvedRightLegYOff += this.mountVehicleSolver.outRightLegYOffAdd;
			this.solvedLeftLegYOff += this.mountVehicleSolver.outLeftLegYOffAdd;
			this.solvedRightLegZOff += this.mountVehicleSolver.outRightLegZOffAdd;
			this.solvedLeftLegZOff += this.mountVehicleSolver.outLeftLegZOffAdd;
			this.solvedRightLegXRotDelta += this.mountVehicleSolver.outRightLegXRotAdd;
			this.solvedLeftLegXRotDelta += this.mountVehicleSolver.outLeftLegXRotAdd;
			this.solvedRightLegYRotDelta += this.mountVehicleSolver.outRightLegYRotAdd;
			this.solvedLeftLegYRotDelta += this.mountVehicleSolver.outLeftLegYRotAdd;
			this.solvedRightLegZRotDelta += this.mountVehicleSolver.outRightLegZRotAdd;
			this.solvedLeftLegZRotDelta += this.mountVehicleSolver.outLeftLegZRotAdd;
		}

		// Exact Vanilla arm cancellation (verified in 26.3 bytecode):
		// HumanoidModel#poseRightArm/poseLeftArm scales walk swing by 0.5f and subtracts PI/10 (~0.314 rad) for ArmPose.ITEM!
		// Mask strictly by (1 - bcArmWeight) so externally controlled Better Combat arms never receive phantom inverted swing.
		float rightVanillaSwingScale = rightIsItemPose ? 0.5f : 1.0f;
		float leftVanillaSwingScale = leftIsItemPose ? 0.5f : 1.0f;
		float rightVanillaArmFactor = BetterCombatBlendMath.applyVanillaCancelMask(
			Math.max(totalLegCancel, rightWallBlend) * rightCancelFactor * nonMountWeight * rightVanillaSwingScale,
			this.bcRightArmWeight
		);
		float leftVanillaArmFactor = BetterCombatBlendMath.applyVanillaCancelMask(
			Math.max(totalLegCancel, leftWallBlend) * leftCancelFactor * nonMountWeight * leftVanillaSwingScale,
			this.bcLeftArmWeight
		);
		float liftMask = nonMountWeight * nonSwimWeight * (1.0f - this.climbBlend);
		float rightItemLiftCancel = BetterCombatBlendMath.applyVanillaCancelMask(this.toolChoreographer.rightLiftCancel * liftMask, this.bcRightArmWeight);
		float leftItemLiftCancel = BetterCombatBlendMath.applyVanillaCancelMask(this.toolChoreographer.leftLiftCancel * liftMask, this.bcLeftArmWeight);
		this.lastRightVanillaArmFactor = rightVanillaArmFactor;
		this.lastLeftVanillaArmFactor = leftVanillaArmFactor;
		this.lastRightItemLiftCancel = rightItemLiftCancel;
		this.lastLeftItemLiftCancel = leftItemLiftCancel;
		this.rightArmVanillaCancelXRot = -vanillaRightArmXRot * rightVanillaArmFactor + rightItemLiftCancel;
		this.leftArmVanillaCancelXRot = -vanillaLeftArmXRot * leftVanillaArmFactor + leftItemLiftCancel;

		// 4B. BETTER COMBAT METADATA-DRIVEN FOLLOW-THROUGH IMPULSE & LIGHTWEIGHT FOOT BRACING
		boolean bcAttackNow = this.bcSnapshot.attackActive;
		boolean bcUpswingNow = this.bcSnapshot.inUpswing;
		boolean bcJustReleasedSwing = (this.prevBcInUpswing && !bcUpswingNow && bcAttackNow)
			|| (!this.prevBcAttackActive && bcAttackNow && !bcUpswingNow && this.bcSnapshot.attackUpswingRate <= 0.08f);
		this.prevBcInUpswing = bcUpswingNow;
		this.prevBcAttackActive = bcAttackNow;

		if (bcJustReleasedSwing && config.betterCombatCompatEnabled && config.combatImpulseIntensity > 1.0e-4f && g > 1.0e-4f && this.bcFullBodyBlend < 0.35f) {
			float weaponMass = BetterCombatBlendMath.inferWeaponMass(
				this.bcSnapshot.attackIsTwoHanded,
				this.bcSnapshot.attackDurationSeconds,
				this.bcSnapshot.attackUpswingRate
			);
			float impulseScale = config.combatImpulseIntensity * g * weaponMass * bcFullBodyFree * (1.0f - this.mountedBlend * 0.35f);
			boolean rightHandSwing = (renderState.mainArm == HumanoidArm.RIGHT) ^ this.bcSnapshot.attackIsOffHand;
			if (this.bcSnapshot.attackMirrored) {
				rightHandSwing = !rightHandSwing;
			}
			float sideSign = rightHandSwing ? 1.0f : -1.0f;

			switch (this.bcSnapshot.attackHitboxShape) {
				case BetterCombatSnapshot.HITBOX_HORIZONTAL -> {
					this.torsoYawDrag.addImpulse(sideSign * 3.8f * impulseScale);
					this.torsoRoll.addImpulse(sideSign * 1.4f * impulseScale);
				}
				case BetterCombatSnapshot.HITBOX_VERTICAL -> {
					this.torsoPitch.addImpulse(2.6f * impulseScale);
					this.verticalSquash.addImpulse(5.5f * impulseScale);
				}
				case BetterCombatSnapshot.HITBOX_FORWARD -> {
					this.torsoPitch.addImpulse(2.2f * impulseScale);
				}
				default -> {
					this.torsoYawDrag.addImpulse(sideSign * 2.4f * impulseScale);
				}
			}

			// Gentle stance-widening foot brace for heavy grounded swings while stationary/slow
			if (onGround
				&& !isMounted
				&& !renderState.isCrouching
				&& horizSpeed < 1.2f
				&& this.bcFullBodyBlend < 0.25f
				&& (this.bcSnapshot.attackIsTwoHanded || this.bcSnapshot.attackDurationSeconds >= 0.65f)) {
				this.footStepper.applyCombatBraceBias(sideSign, clamp(weaponMass * 0.55f * config.combatImpulseIntensity, 0.0f, 1.0f));
			}
		}

		// 4C. SIMPLE ORGANIC PROCEDURAL DAMAGE REACTION (INDEPENDENT OF BETTER COMBAT)
		float dvWorldX = rawVelX - this.prevRawVelX;
		float dvWorldZ = rawVelZ - this.prevRawVelZ;
		this.prevRawVelX = rawVelX;
		this.prevRawVelZ = rawVelZ;
		float dvLocalFwd = dvWorldX * forwardX + dvWorldZ * forwardZ;
		float dvLocalRight = dvWorldX * rightX + dvWorldZ * rightZ;
		boolean validHurtContext = this.poseWeight > 1.0e-4f
			&& renderState.deathTime <= 0.0f
			&& !renderState.isSpectator
			&& !avatar.isSleeping()
			&& !renderState.hasPose(Pose.SLEEPING);
		this.hurtReaction.evaluate(
			avatar.hurtTime,
			avatar.getHurtDir(),
			dvLocalFwd,
			dvLocalRight,
			config.hurtReactionIntensity,
			this.poseWeight,
			validHurtContext,
			clampedDt
		);
		if (this.hurtReaction.triggered) {
			float hurtBodyMask = bcFullBodyFree;
			this.torsoPitch.addImpulse(this.hurtReaction.torsoPitchImpulse * hurtBodyMask);
			this.torsoRoll.addImpulse(this.hurtReaction.torsoRollImpulse * hurtBodyMask);
			this.torsoYawDrag.addImpulse(this.hurtReaction.torsoYawImpulse * hurtBodyMask);
			this.verticalSquash.addImpulse(this.hurtReaction.squashImpulse * hurtBodyMask);
			this.headPitchDrag.addImpulse(this.hurtReaction.headPitchImpulse * bcHeadFree);
			this.headYawDrag.addImpulse(this.hurtReaction.headYawImpulse * bcHeadFree);

			float combatArmLock = (1.0f - this.bcAttackingBlend) * (1.0f - this.bcTwoHandedPoseBlend);
			float rArmHurtMask = this.rightArmFreeBlend * bcRightArmFree * combatArmLock;
			float lArmHurtMask = this.leftArmFreeBlend * bcLeftArmFree * combatArmLock;
			if (rArmHurtMask > 1.0e-3f) {
				this.rightArmProcXRot.addImpulse(this.hurtReaction.armPitchImpulse * rArmHurtMask);
				this.rightArmProcZRot.addImpulse(this.hurtReaction.armRollImpulse * rArmHurtMask);
			}
			if (lArmHurtMask > 1.0e-3f) {
				this.leftArmProcXRot.addImpulse(this.hurtReaction.armPitchImpulse * lArmHurtMask);
				this.leftArmProcZRot.addImpulse(-this.hurtReaction.armRollImpulse * lArmHurtMask);
			}
		}

		// 5. STEP ALL HYDROSTATIC MUSCLE JOINTS
		// Keep arm XRot and torso yaw stiff enough to stay strictly in-phase (anti-phase with legs!)
		// at sprint cadence (~2.4 Hz) so the forward arm is ALWAYS opposite the forward leg at every apex,
		// while preserving a crisp ~20ms overlapping-action trail so feet still lead departures and landings.
		boolean isRowingBoat = isMounted && vehicle instanceof AbstractBoat rowingBoat
			&& (rowingBoat.getPaddleState(AbstractBoat.PADDLE_LEFT) || rowingBoat.getPaddleState(AbstractBoat.PADDLE_RIGHT));
		float torsoPitchK = isRowingBoat ? (k * 2.20f) : (k * 0.95f);
		float torsoPitchC = isRowingBoat ? (c * 1.65f) : (c * 1.05f);
		this.torsoPitch.step(torsoPitchTarget, torsoPitchK, torsoPitchC, clampedDt);
		this.torsoRoll.step(torsoRollTarget, k * 0.95f, c * 1.05f, clampedDt);
		// Keep grounded torso yaw responsive without snapping
		float torsoYawK = Mth.lerp(gb, k * 2.15f, k * 3.10f);
		float torsoYawC = Mth.lerp(gb, c * 1.65f, c * 2.25f);
		this.torsoYawDrag.step(torsoYawTarget, torsoYawK, torsoYawC, clampedDt);
		this.headYawDrag.step(headYawTarget, k * 1.15f, c * 1.05f, clampedDt);
		this.headPitchDrag.step(headPitchTarget, k * 1.15f, c * 1.05f, clampedDt);
		this.armPitchInertia.step(armPitchTarget, k * 0.90f, c * 0.95f, clampedDt);
		this.armRollInertia.step(armRollTarget, k * 0.90f, c * 0.95f, clampedDt);
		this.verticalSquash.step(squashTarget, k * 1.25f, c * 1.10f, clampedDt);

		// Additive landing absorption & recovery: critically damped for punchy compression and smooth non-bouncy rise
		// while walking/sprinting, with faster release if the player immediately jumps again (bunny-hop).
		float landRecScale = onGround ? 1.0f : 1.85f;
		this.landingSquash.step(0.0f, k * 0.62f * landRecScale, c * 1.12f * landRecScale, clampedDt);
		this.landingLean.step(0.0f, k * 0.60f * landRecScale, c * 1.10f * landRecScale, clampedDt);
		this.landingArmBrace.step(0.0f, k * 0.68f * landRecScale, c * 1.08f * landRecScale, clampedDt);

		// hipYOffset was already stepped in Stage 2A before analytic leg IK
		this.hipRoll.step(hipRollTarget, k * 1.15f, c * 1.25f, clampedDt);

		// Smooth, organic arm spring on ground (tracks leg opposition cleanly without robotic snapping);
		// softer pelvis-led feel in air; crisp hold-coupling on ladders; phase-locked when rowing boats;
		// snappy biomechanical response on the actively swinging/placing arm.
		float armProcK = this.climbBlend > 0.25f ? (k * 3.40f) : (crawlBlend > 0.25f ? (k * 2.20f) : (isRowingBoat ? (k * 2.60f) : Mth.lerp(ab, k * 2.55f, k * 0.68f)));
		float armProcC = this.climbBlend > 0.25f ? (c * 2.30f) : (crawlBlend > 0.25f ? (c * 1.65f) : (isRowingBoat ? (c * 1.85f) : Mth.lerp(ab, c * 1.65f, c * 0.94f)));
		float armProcZK = this.climbBlend > 0.25f ? (k * 3.20f) : (crawlBlend > 0.25f ? (k * 2.10f) : (isRowingBoat ? (k * 2.40f) : Mth.lerp(ab, k * 2.15f, k * 0.66f)));
		float armProcZC = this.climbBlend > 0.25f ? (c * 2.20f) : (crawlBlend > 0.25f ? (c * 1.60f) : (isRowingBoat ? (c * 1.75f) : Mth.lerp(ab, c * 1.50f, c * 0.92f)));

		boolean rightSwinging = this.toolChoreographer.isActionActive(HumanoidArm.RIGHT) || (swingArm == HumanoidArm.RIGHT && swing > 0.005f);
		boolean leftSwinging = this.toolChoreographer.isActionActive(HumanoidArm.LEFT) || (swingArm == HumanoidArm.LEFT && swing > 0.005f);
		float rArmK = rightSwinging ? (k * 3.80f) : armProcK;
		float rArmC = rightSwinging ? (c * 2.50f) : armProcC;
		float rArmZK = rightSwinging ? (k * 3.60f) : armProcZK;
		float rArmZC = rightSwinging ? (c * 2.40f) : armProcZC;
		float lArmK = leftSwinging ? (k * 3.80f) : armProcK;
		float lArmC = leftSwinging ? (c * 2.50f) : armProcC;
		float lArmZK = leftSwinging ? (k * 3.60f) : armProcZK;
		float lArmZC = leftSwinging ? (c * 2.40f) : armProcZC;

		this.rightArmProcXRot.step(rightArmTargetXRot, rArmK, rArmC, clampedDt);
		this.rightArmProcYRot.step(rightArmTargetYRot, rightSwinging ? (k * 3.40f) : (k * 1.65f), rightSwinging ? (c * 2.30f) : (c * 1.40f), clampedDt);
		this.rightArmProcZRot.step(rightArmTargetZRot, rArmZK, rArmZC, clampedDt);
		this.rightArmProcXOff.step(rightArmTargetXOff, rightSwinging ? (k * 2.80f) : (k * 1.45f), rightSwinging ? (c * 2.10f) : (c * 1.30f), clampedDt);
		this.rightArmProcZOff.step(rightArmTargetZOff, rightSwinging ? (k * 2.80f) : (k * 1.15f), rightSwinging ? (c * 2.10f) : (c * 1.15f), clampedDt);

		this.leftArmProcXRot.step(leftArmTargetXRot, lArmK, lArmC, clampedDt);
		this.leftArmProcYRot.step(leftArmTargetYRot, leftSwinging ? (k * 3.40f) : (k * 1.65f), leftSwinging ? (c * 2.30f) : (c * 1.40f), clampedDt);
		this.leftArmProcZRot.step(leftArmTargetZRot, lArmZK, lArmZC, clampedDt);
		this.leftArmProcXOff.step(leftArmTargetXOff, leftSwinging ? (k * 2.80f) : (k * 1.45f), leftSwinging ? (c * 2.10f) : (c * 1.30f), clampedDt);
		this.leftArmProcZOff.step(leftArmTargetZOff, leftSwinging ? (k * 2.80f) : (k * 1.15f), leftSwinging ? (c * 2.10f) : (c * 1.15f), clampedDt);

		this.contextTorsoXOff.step(ctxTorsoXOffTarget, k * 1.35f, c * 1.35f, clampedDt);
		this.contextTorsoYOff.step(ctxTorsoYOffTarget, k * 1.30f, c * 1.30f, clampedDt);
		this.contextTorsoZOff.step(ctxTorsoZOffTarget, k * 1.30f, c * 1.30f, clampedDt);
		this.contextTorsoPitch.step(ctxTorsoPitchTarget, k * 1.25f, c * 1.25f, clampedDt);
		this.contextTorsoRoll.step(ctxTorsoRollTarget, k * 1.25f, c * 1.25f, clampedDt);
		this.contextHeadPitch.step(ctxHeadPitchTarget, k * 1.25f, c * 1.25f, clampedDt);
		this.actionHeadRoll.step(actionHeadRollTarget, k * 1.35f, c * 1.30f, clampedDt);

		// Smoothly decay universal ArmPose transition offsets (eliminates instant Vanilla snaps on spyglass, spear, shield, bow, item switch)
		float transK = 260.0f;
		float transC = 30.0f;
		this.rightPoseTransX.step(0.0f, transK, transC, clampedDt);
		this.rightPoseTransY.step(0.0f, transK, transC, clampedDt);
		this.rightPoseTransZ.step(0.0f, transK, transC, clampedDt);
		this.leftPoseTransX.step(0.0f, transK, transC, clampedDt);
		this.leftPoseTransY.step(0.0f, transK, transC, clampedDt);
		this.leftPoseTransZ.step(0.0f, transK, transC, clampedDt);

		// Step live-signal reactive parkour solver (Flow lean, step-up absorption, hand-pivot IK, Cat spotting, Wall Kick)
		boolean parkourBypassed = inWater || avatar.isInLava() || avatar.onClimbable() || isMounted
			|| renderState.isFallFlying || renderState.isVisuallySwimming;
		float catRelHeadYawDeg = 0.0f;
		float pkFwdX = forwardX;
		float pkFwdZ = forwardZ;
		float pkRightX = rightX;
		float pkRightZ = rightZ;
		if (this.parkourSolver.isCatActive() && this.parkourSolver.hasValidCatNormal()) {
			float catWallYawDeg = ClimbPoseHelper.computeWallFacingYawDeg(
				this.parkourSolver.getCatFaceNormalX(), this.parkourSolver.getCatFaceNormalZ()
			);
			catRelHeadYawDeg = Mth.wrapDegrees((bodyRotDeg + renderState.yRot) - catWallYawDeg);
			// Use effective wall-aligned basis (matching climbBodyYawDeltaDeg applied in AvatarRendererMixin)
			float effYawRad = (bodyRotDeg + this.climbBodyYawDeltaDeg) * DEG_TO_RAD;
			pkFwdX = -Mth.sin(effYawRad);
			pkFwdZ = Mth.cos(effYawRad);
			pkRightX = -Mth.cos(effYawRad);
			pkRightZ = -Mth.sin(effYawRad);
		}
		if (this.parkourSolver.isSlideActiveOrBlending() && avatar.level() != null) {
			double frontGroundY = this.footProbe.sampleGroundY(avatar.level(), curX + pkFwdX * 0.55, curY, curZ + pkFwdZ * 0.55, 0.55, 0.90);
			double backGroundY = this.footProbe.sampleGroundY(avatar.level(), curX - pkFwdX * 0.45, curY, curZ - pkFwdZ * 0.45, 0.55, 0.90);
			float frontRelY = Double.isNaN(frontGroundY) ? 0.0f : (float) (frontGroundY - curY);
			float backRelY = Double.isNaN(backGroundY) ? 0.0f : (float) (backGroundY - curY);
			this.parkourSolver.submitSlideEnvironment(frontRelY, backRelY, this.envProbe.ceilingClearanceBlocks);
		}
		this.parkourSolver.setVanillaHeadPitchRad(renderState.xRot * DEG_TO_RAD);
		this.parkourSolver.setVanillaLimbXRot(vanillaRightArmXRot, vanillaLeftArmXRot, vanillaRightLegXRot, vanillaLeftLegXRot);
		float effectiveCeil = this.envProbe.ceilingClearanceBlocks;
		if (avatar.level() != null && (avatar.getBbHeight() <= 1.15f || this.parkourSolver.isProneOrCompact())) {
			effectiveCeil = Math.min(
				effectiveCeil,
				this.envProbe.measureSwimCeilingClearance(avatar.level(), curX, curY, curZ, pkFwdX, pkFwdZ)
			);
		}
		this.parkourSolver.setLiveCeilingClearance(effectiveCeil);
		this.parkourSolver.step(
			clampedDt, curX, curY, curZ, pkFwdX, pkFwdZ, pkRightX, pkRightZ,
			localVelFwd, avatar.onGround(), parkourBypassed,
			catRelHeadYawDeg, vanillaHeadYRad, renderState.isCrouching,
			renderState.mainArm == HumanoidArm.RIGHT,
			avatar.getBbHeight() <= 1.05f,
			avatar.level(), bodyRotDeg, lookYawRateRad
		);
		boolean nowParkourLegOverride = this.parkourSolver.getLegOverrideWeight() > 0.35f;
		if (this.wasParkourLegOverride && !nowParkourLegOverride && avatar.onGround()) {
			this.footStepper.seedLandingStance(
				avatar.level(), curX, curY, curZ, bodyRotDeg, rawVelX, rawVelZ, rawHorizSpeed, this.jumpLeadRight, renderState.isCrouching
			);
		}
		this.wasParkourLegOverride = nowParkourLegOverride;
		if (this.parkourSolver.transitionTriggered && this.parkourSolver.transitionDuration > 0.0f) {
			this.poseInertializer.triggerTransition(this.parkourSolver.transitionDuration);
		}

		bakeDeltas(config, clampedDt);
	}

	void bakeDeltas(HydrostatConfig config, float dt) {
		float w = this.poseWeight;
		if (!config.enabled || config.globalIntensity <= 1.0e-4f || w <= 1.0e-4f) {
			clearDeltas();
			return;
		}

		float bcFullBodyFree = 1.0f - this.bcFullBodyBlend;
		float bcHeadFree = 1.0f - this.bcHeadWeight;
		float bcRightArmFree = 1.0f - this.bcRightArmWeight;
		float bcLeftArmFree = 1.0f - this.bcLeftArmWeight;
		float twoHandedGrip = clamp(Math.max(this.bcTwoHandedPoseBlend, this.bcSnapshot.attackIsTwoHanded ? this.bcAttackingBlend : 0.0f), 0.0f, 1.0f);
		float gripRotInherit = BetterCombatBlendMath.twoHandedRotInheritance(twoHandedGrip);

		float landingLeanRad = this.landingLean.value() * w;
		float flowLeanRad = this.parkourSolver.getFlow() * this.lastSprintFactor * 0.14f * w * bcFullBodyFree
			* (1.0f - clamp(this.parkourSolver.getLegOverrideWeight(), 0.0f, 1.0f));
		float bXRot = clamp((this.torsoPitch.value() + this.contextTorsoPitch.value()) * w + landingLeanRad + flowLeanRad + this.mountVehicleSolver.boatRowTorsoPitch * w, this.maxAllowedBackwardPitch, this.maxAllowedForwardPitch) * bcFullBodyFree;
		float bYRot = clamp((this.torsoYawDrag.value() + this.mountVehicleSolver.boatRowTorsoYaw) * w, -MAX_TORSO_YAW, MAX_TORSO_YAW) * bcFullBodyFree;
		float hipZRot = clamp(this.hipRoll.value() * w, -MAX_HIP_ROLL, MAX_HIP_ROLL);
		float bZRot = clamp((this.torsoRoll.value() + this.contextTorsoRoll.value()) * w + hipZRot, -MAX_TORSO_ROLL, MAX_TORSO_ROLL) * bcFullBodyFree;
		float squashPx = clamp((this.verticalSquash.value() + this.landingSquash.value()) * w, MIN_SQUASH_PX, MAX_SQUASH_PX);
		float hipYPx = clamp(this.hipYOffset.value() * w, -MAX_VISUAL_OFFSET_PX, MAX_VISUAL_OFFSET_PX);
		float ctxXPx = this.contextTorsoXOff.value() * w * bcFullBodyFree;
		float ctxYPx = this.contextTorsoYOff.value() * w;
		float ctxZPx = this.contextTorsoZOff.value() * w * bcFullBodyFree;

		float sinX = safeSin(bXRot);
		float cosX = safeCos(bXRot);
		float sinY = safeSin(bYRot);
		float cosY = safeCos(bYRot);
		float sinZ = safeSin(bZRot);
		float cosZ = safeCos(bZRot);

		float bXOff = GroundedGaitChoreographer.softClamp(TORSO_HEIGHT_PX * sinZ + ctxXPx, MAX_VISUAL_OFFSET_PX);
		float bZOff = GroundedGaitChoreographer.softClamp(-TORSO_HEIGHT_PX * sinX + ctxZPx, MAX_VISUAL_OFFSET_PX);
		float tiltYDrop = TORSO_HEIGHT_PX * (1.0f - cosX * cosZ);
		float bYOff = GroundedGaitChoreographer.softClamp((squashPx + tiltYDrop + hipYPx + ctxYPx) * bcFullBodyFree, MAX_VISUAL_OFFSET_PX);

		this.bodyXRot = bXRot;
		this.bodyYRot = bYRot;
		this.bodyZRot = bZRot;
		this.bodyXOffset = bXOff;
		this.bodyYOffset = bYOff;
		this.bodyZOffset = bZOff;
		this.bodyPoseQuat.rotationZYX(bZRot, bYRot, bXRot);

		// Head stays level, steady, and vertically stabilized (no per-step yaw/roll tremor since head is a sibling of body)
		float gb = this.groundedLegBlend;
		float inPhaseGaitBouncePx = hipYPx - this.currentHipStaticYPx * w;
		float cervicalStabilizePx = clamp(inPhaseGaitBouncePx * 0.65f, -0.85f, 0.85f) * bcHeadFree;
		this.headXRot = clamp((this.headPitchDrag.value() + this.contextHeadPitch.value()) * w - landingLeanRad * 0.52f, -MAX_HEAD_PITCH, MAX_HEAD_PITCH) * bcHeadFree;
		this.headYRot = (clamp(this.headYawDrag.value() * w, -MAX_HEAD_YAW, MAX_HEAD_YAW) + this.climbHeadYawCompRad) * bcHeadFree;
		this.headZRot = clamp(this.actionHeadRoll.value() * w, -0.18f, 0.18f) * bcHeadFree;
		this.headXOffset = bXOff;
		this.headYOffset = GroundedGaitChoreographer.softClamp(bYOff - cervicalStabilizePx, MAX_VISUAL_OFFSET_PX);
		this.headZOffset = bZOff;

		this.rightArmPoseTransX = this.rightPoseTransX.value() * w * bcRightArmFree;
		this.rightArmPoseTransY = this.rightPoseTransY.value() * w * bcRightArmFree;
		this.rightArmPoseTransZ = this.rightPoseTransZ.value() * w * bcRightArmFree;
		this.leftArmPoseTransX = this.leftPoseTransX.value() * w * bcLeftArmFree;
		this.leftArmPoseTransY = this.leftPoseTransY.value() * w * bcLeftArmFree;
		this.leftArmPoseTransZ = this.leftPoseTransZ.value() * w * bcLeftArmFree;

		float armPitch = clamp(this.armPitchInertia.value() * w, -MAX_ARM_PITCH, MAX_ARM_PITCH);
		float armFlare = clamp(this.armRollInertia.value() * w, 0.0f, MAX_ARM_ROLL);
		float rInert = this.rightArmInertiaBlend * bcRightArmFree * gripRotInherit;
		float lInert = this.leftArmInertiaBlend * bcLeftArmFree * gripRotInherit;

		// Exact ZYX shoulder compensation matching ModelPart#translateAndRotate (including bXRot on SHOULDER_Y_PX).
		// During two-handed poses/attacks, rotational shoulder offsets scale by (1 - twoHandedGrip) while rigid
		// torso translation (bXOff, bYOff, bZOff) applies equally to both arms so the off-hand never detaches from the hilt.
		float rx = -SHOULDER_X_PX;
		float ry = SHOULDER_Y_PX;
		float rShDx = GroundedGaitChoreographer.shoulderDeltaX(rx, ry, sinX, cosX, sinY, cosY, sinZ, cosZ);
		float rShDy = GroundedGaitChoreographer.shoulderDeltaY(rx, ry, sinX, cosX, sinY, cosY, sinZ, cosZ);
		float rShDz = GroundedGaitChoreographer.shoulderDeltaZ(rx, ry, sinX, sinY, cosY);
		this.rightArmXOffset = BetterCombatBlendMath.bakeShoulderOffsetX(bXOff, rShDx, this.rightArmProcXOff.value() * w, bcRightArmFree, twoHandedGrip, MAX_VISUAL_OFFSET_PX);
		this.rightArmYOffset = BetterCombatBlendMath.bakeShoulderOffsetY(bYOff, rShDy, twoHandedGrip, MAX_VISUAL_OFFSET_PX);
		this.rightArmZOffset = BetterCombatBlendMath.bakeShoulderOffsetZ(bZOff, rShDz, (this.rightArmProcZOff.value() + this.mountVehicleSolver.boatRowRightArmZOff) * w, bcRightArmFree, twoHandedGrip, MAX_VISUAL_OFFSET_PX);
		this.rightArmXRot = (armPitch + bXRot * 0.25f) * rInert + (this.rightArmProcXRot.value() + this.mountVehicleSolver.boatRowRightArmXRot) * w * bcRightArmFree + this.rightArmVanillaCancelXRot;
		this.rightArmYRot = (bYRot * 0.55f) * rInert + (this.rightArmProcYRot.value() + this.mountVehicleSolver.boatRowRightArmYRot) * w * bcRightArmFree;
		this.rightArmZRot = (bZRot * 0.40f + armFlare) * rInert + (this.rightArmProcZRot.value() + this.mountVehicleSolver.boatRowRightArmZRot) * w * bcRightArmFree;

		float lx = SHOULDER_X_PX;
		float ly = SHOULDER_Y_PX;
		float lShDx = GroundedGaitChoreographer.shoulderDeltaX(lx, ly, sinX, cosX, sinY, cosY, sinZ, cosZ);
		float lShDy = GroundedGaitChoreographer.shoulderDeltaY(lx, ly, sinX, cosX, sinY, cosY, sinZ, cosZ);
		float lShDz = GroundedGaitChoreographer.shoulderDeltaZ(lx, ly, sinX, sinY, cosY);
		this.leftArmXOffset = BetterCombatBlendMath.bakeShoulderOffsetX(bXOff, lShDx, this.leftArmProcXOff.value() * w, bcLeftArmFree, twoHandedGrip, MAX_VISUAL_OFFSET_PX);
		this.leftArmYOffset = BetterCombatBlendMath.bakeShoulderOffsetY(bYOff, lShDy, twoHandedGrip, MAX_VISUAL_OFFSET_PX);
		this.leftArmZOffset = BetterCombatBlendMath.bakeShoulderOffsetZ(bZOff, lShDz, (this.leftArmProcZOff.value() + this.mountVehicleSolver.boatRowLeftArmZOff) * w, bcLeftArmFree, twoHandedGrip, MAX_VISUAL_OFFSET_PX);
		this.leftArmXRot = (armPitch + bXRot * 0.25f) * lInert + (this.leftArmProcXRot.value() + this.mountVehicleSolver.boatRowLeftArmXRot) * w * bcLeftArmFree + this.leftArmVanillaCancelXRot;
		this.leftArmYRot = (bYRot * 0.55f) * lInert + (this.leftArmProcYRot.value() + this.mountVehicleSolver.boatRowLeftArmYRot) * w * bcLeftArmFree;
		this.leftArmZRot = (bZRot * 0.40f - armFlare) * lInert + (this.leftArmProcZRot.value() + this.mountVehicleSolver.boatRowLeftArmZRot) * w * bcLeftArmFree;

		// Planted legs stay anchored to hip Y (bYOff) so thighs never sink inside the torso;
		// swinging legs get full clearance for both flight arc and virtual knee tuck.
		float finalRightLegY;
		float finalLeftLegY;
		if (this.lastIsCrouching) {
			finalRightLegY = clamp(this.solvedRightLegYOff, -MAX_VISUAL_OFFSET_PX, 1.8f);
			finalLeftLegY = clamp(this.solvedLeftLegYOff, -MAX_VISUAL_OFFSET_PX, 1.8f);
		} else {
			float rightSwingFlightLift = this.footStepper.rightSwinging
				? Mth.sin(this.footStepper.rightSwingProgress * Mth.PI) * (2.2f + 1.0f * this.lastSprintFactor)
				: 0.0f;
			float leftSwingFlightLift = this.footStepper.leftSwinging
				? Mth.sin(this.footStepper.leftSwingProgress * Mth.PI) * (2.2f + 1.0f * this.lastSprintFactor)
				: 0.0f;
			float minRelRightY = -0.65f - rightSwingFlightLift + Math.min(0.0f, this.gaitChoreographer.rightKneeTuckYPx);
			float minRelLeftY = -0.65f - leftSwingFlightLift + Math.min(0.0f, this.gaitChoreographer.leftKneeTuckYPx);
			float anchoredRightY = bYOff + clamp(this.solvedRightLegYOff - bYOff, minRelRightY, 1.15f);
			float anchoredLeftY = bYOff + clamp(this.solvedLeftLegYOff - bYOff, minRelLeftY, 1.15f);
			finalRightLegY = Mth.lerp(gb, this.solvedRightLegYOff, anchoredRightY);
			finalLeftLegY = Mth.lerp(gb, this.solvedLeftLegYOff, anchoredLeftY);
		}

		this.rightLegXOffset = GroundedGaitChoreographer.softClamp(this.solvedRightLegXOff, MAX_VISUAL_OFFSET_PX);
		this.rightLegYOffset = GroundedGaitChoreographer.softClamp(finalRightLegY, MAX_VISUAL_OFFSET_PX);
		this.rightLegZOffset = GroundedGaitChoreographer.softClamp(this.solvedRightLegZOff, MAX_VISUAL_OFFSET_PX);
		this.rightLegXRot = this.solvedRightLegXRotDelta;
		this.rightLegYRot = clamp(this.solvedRightLegYRotDelta, -MAX_LEG_YROT, MAX_LEG_YROT);
		this.rightLegZRot = clamp(this.solvedRightLegZRotDelta, -MAX_TOTAL_LEG_ZROT, MAX_TOTAL_LEG_ZROT);

		this.leftLegXOffset = GroundedGaitChoreographer.softClamp(this.solvedLeftLegXOff, MAX_VISUAL_OFFSET_PX);
		this.leftLegYOffset = GroundedGaitChoreographer.softClamp(finalLeftLegY, MAX_VISUAL_OFFSET_PX);
		this.leftLegZOffset = GroundedGaitChoreographer.softClamp(this.solvedLeftLegZOff, MAX_VISUAL_OFFSET_PX);
		this.leftLegXRot = this.solvedLeftLegXRotDelta;
		this.leftLegYRot = clamp(this.solvedLeftLegYRotDelta, -MAX_LEG_YROT, MAX_LEG_YROT);
		this.leftLegZRot = clamp(this.solvedLeftLegZRotDelta, -MAX_TOTAL_LEG_ZROT, MAX_TOTAL_LEG_ZROT);

		// Reactive Parkours live-signal overlay (hand-pivot IK on VoxelShape, clearance-driven torso/legs)
		float pkW = this.parkourSolver.activeWeight * w;
		if (pkW > 1.0e-4f) {
			float bcRightLegFree = 1.0f - this.bcRightLegWeight;
			float bcLeftLegFree = 1.0f - this.bcLeftLegWeight;
			float pkBodyAtten = 1.0f - clamp(this.parkourSolver.legOverrideWeight * w, 0.0f, 1.0f) * 0.85f;

			this.bodyXRot = this.bodyXRot * pkBodyAtten + this.parkourSolver.bodyXRot * w * bcFullBodyFree;
			this.bodyYRot = this.bodyYRot * pkBodyAtten + this.parkourSolver.bodyYRot * w * bcFullBodyFree;
			this.bodyZRot = this.bodyZRot * pkBodyAtten + this.parkourSolver.bodyZRot * w * bcFullBodyFree;
			this.bodyXOffset = this.bodyXOffset * pkBodyAtten + this.parkourSolver.bodyXOffsetPx * w * bcFullBodyFree;
			this.bodyYOffset = this.bodyYOffset * pkBodyAtten + this.parkourSolver.bodyYOffsetPx * w * bcFullBodyFree;
			this.bodyZOffset = this.bodyZOffset * pkBodyAtten + this.parkourSolver.bodyZOffsetPx * w * bcFullBodyFree;

			// Recompute exact ZYX shoulder deltas from the final parkour-blended torso orientation
			float pkSinX = safeSin(this.bodyXRot);
			float pkCosX = safeCos(this.bodyXRot);
			float pkSinY = safeSin(this.bodyYRot);
			float pkCosY = safeCos(this.bodyYRot);
			float pkSinZ = safeSin(this.bodyZRot);
			float pkCosZ = safeCos(this.bodyZRot);
			float pkRShDx = GroundedGaitChoreographer.shoulderDeltaX(-SHOULDER_X_PX, SHOULDER_Y_PX, pkSinX, pkCosX, pkSinY, pkCosY, pkSinZ, pkCosZ);
			float pkRShDy = GroundedGaitChoreographer.shoulderDeltaY(-SHOULDER_X_PX, SHOULDER_Y_PX, pkSinX, pkCosX, pkSinY, pkCosY, pkSinZ, pkCosZ);
			float pkRShDz = GroundedGaitChoreographer.shoulderDeltaZ(-SHOULDER_X_PX, SHOULDER_Y_PX, pkSinX, pkSinY, pkCosY);
			float pkLShDx = GroundedGaitChoreographer.shoulderDeltaX(SHOULDER_X_PX, SHOULDER_Y_PX, pkSinX, pkCosX, pkSinY, pkCosY, pkSinZ, pkCosZ);
			float pkLShDy = GroundedGaitChoreographer.shoulderDeltaY(SHOULDER_X_PX, SHOULDER_Y_PX, pkSinX, pkCosX, pkSinY, pkCosY, pkSinZ, pkCosZ);
			float pkLShDz = GroundedGaitChoreographer.shoulderDeltaZ(SHOULDER_X_PX, SHOULDER_Y_PX, pkSinX, pkSinY, pkCosY);

			this.headXRot = this.headXRot * pkBodyAtten + this.parkourSolver.headXRot * w * bcHeadFree;
			this.headYRot = this.headYRot * pkBodyAtten + this.parkourSolver.headYRot * w * bcHeadFree;
			this.headZRot = this.headZRot * pkBodyAtten + this.parkourSolver.headZRot * w * bcHeadFree;
			boolean hasExplicitHeadOff = Math.abs(this.parkourSolver.headYOffsetPx) > 1.0e-4f
				|| Math.abs(this.parkourSolver.headZOffsetPx) > 1.0e-4f
				|| Math.abs(this.parkourSolver.headXOffsetPx) > 1.0e-4f;
			if (hasExplicitHeadOff) {
				this.headXOffset = this.headXOffset * pkBodyAtten + this.parkourSolver.headXOffsetPx * w * bcHeadFree;
				this.headYOffset = this.headYOffset * pkBodyAtten + this.parkourSolver.headYOffsetPx * w * bcHeadFree;
				this.headZOffset = this.headZOffset * pkBodyAtten + this.parkourSolver.headZOffsetPx * w * bcHeadFree;
			} else {
				this.headXOffset = this.bodyXOffset;
				this.headYOffset = this.bodyYOffset;
				this.headZOffset = this.bodyZOffset;
			}

			boolean pkExplicitArms = this.parkourSolver.hasExplicitArmOffsets;
			boolean pkPreCancelled = this.parkourSolver.preCancelledVanilla;

			float rArmPk = this.parkourSolver.rightArmOverrideWeight * w * bcRightArmFree * this.rightArmFreeBlend;
			if (rArmPk > 1.0e-4f) {
				float targetRArmX = pkPreCancelled ? this.parkourSolver.rightArmXRot : (this.parkourSolver.rightArmXRot + this.rightArmVanillaCancelXRot);
				this.rightArmXRot = Mth.lerp(rArmPk, this.rightArmXRot, targetRArmX);
				this.rightArmZRot = Mth.lerp(rArmPk, this.rightArmZRot, this.parkourSolver.rightArmZRot);
				if (pkExplicitArms) {
					this.rightArmXOffset = Mth.lerp(rArmPk, this.rightArmXOffset, this.parkourSolver.rightArmXOffsetPx);
					this.rightArmYOffset = Mth.lerp(rArmPk, this.rightArmYOffset, this.parkourSolver.rightArmYOffsetPx);
					this.rightArmZOffset = Mth.lerp(rArmPk, this.rightArmZOffset, this.parkourSolver.rightArmZOffsetPx);
				} else {
					this.rightArmXOffset = Mth.lerp(rArmPk, this.rightArmXOffset, this.bodyXOffset + pkRShDx * gripRotInherit);
					this.rightArmYOffset = Mth.lerp(rArmPk, this.rightArmYOffset, this.bodyYOffset + pkRShDy * gripRotInherit);
					this.rightArmZOffset = Mth.lerp(rArmPk, this.rightArmZOffset, this.bodyZOffset + pkRShDz * gripRotInherit + this.parkourSolver.rightArmZOffsetPx);
				}
			}
			float lArmPk = this.parkourSolver.leftArmOverrideWeight * w * bcLeftArmFree * this.leftArmFreeBlend;
			if (lArmPk > 1.0e-4f) {
				float targetLArmX = pkPreCancelled ? this.parkourSolver.leftArmXRot : (this.parkourSolver.leftArmXRot + this.leftArmVanillaCancelXRot);
				this.leftArmXRot = Mth.lerp(lArmPk, this.leftArmXRot, targetLArmX);
				this.leftArmZRot = Mth.lerp(lArmPk, this.leftArmZRot, this.parkourSolver.leftArmZRot);
				if (pkExplicitArms) {
					this.leftArmXOffset = Mth.lerp(lArmPk, this.leftArmXOffset, this.parkourSolver.leftArmXOffsetPx);
					this.leftArmYOffset = Mth.lerp(lArmPk, this.leftArmYOffset, this.parkourSolver.leftArmYOffsetPx);
					this.leftArmZOffset = Mth.lerp(lArmPk, this.leftArmZOffset, this.parkourSolver.leftArmZOffsetPx);
				} else {
					this.leftArmXOffset = Mth.lerp(lArmPk, this.leftArmXOffset, this.bodyXOffset + pkLShDx * gripRotInherit);
					this.leftArmYOffset = Mth.lerp(lArmPk, this.leftArmYOffset, this.bodyYOffset + pkLShDy * gripRotInherit);
					this.leftArmZOffset = Mth.lerp(lArmPk, this.leftArmZOffset, this.bodyZOffset + pkLShDz * gripRotInherit + this.parkourSolver.leftArmZOffsetPx);
				}
			}

			float rLegPk = this.parkourSolver.legOverrideWeight * w * bcRightLegFree;
			if (rLegPk > 1.0e-4f) {
				float targetRLegX = pkPreCancelled ? this.parkourSolver.rightLegXRot : (this.parkourSolver.rightLegXRot - this.lastVanillaRightLegXRot * this.lastTotalLegCancelRight);
				this.rightLegXRot = Mth.lerp(rLegPk, this.rightLegXRot, targetRLegX);
				this.rightLegYRot = Mth.lerp(rLegPk, this.rightLegYRot, this.parkourSolver.rightLegYRot);
				this.rightLegZRot = Mth.lerp(rLegPk, this.rightLegZRot, this.parkourSolver.rightLegZRot);
				this.rightLegXOffset = Mth.lerp(rLegPk, this.rightLegXOffset, this.parkourSolver.rightLegXOffsetPx);
				this.rightLegYOffset = Mth.lerp(rLegPk, this.rightLegYOffset, this.parkourSolver.rightLegYOffsetPx);
				this.rightLegZOffset = Mth.lerp(rLegPk, this.rightLegZOffset, this.parkourSolver.rightLegZOffsetPx);
			}
			float lLegPk = this.parkourSolver.legOverrideWeight * w * bcLeftLegFree;
			if (lLegPk > 1.0e-4f) {
				float targetLLegX = pkPreCancelled ? this.parkourSolver.leftLegXRot : (this.parkourSolver.leftLegXRot - this.lastVanillaLeftLegXRot * this.lastTotalLegCancelLeft);
				this.leftLegXRot = Mth.lerp(lLegPk, this.leftLegXRot, targetLLegX);
				this.leftLegYRot = Mth.lerp(lLegPk, this.leftLegYRot, this.parkourSolver.leftLegYRot);
				this.leftLegZRot = Mth.lerp(lLegPk, this.leftLegZRot, this.parkourSolver.leftLegZRot);
				this.leftLegXOffset = Mth.lerp(lLegPk, this.leftLegXOffset, this.parkourSolver.leftLegXOffsetPx);
				this.leftLegYOffset = Mth.lerp(lLegPk, this.leftLegYOffset, this.parkourSolver.leftLegYOffsetPx);
				this.leftLegZOffset = Mth.lerp(lLegPk, this.leftLegZOffset, this.parkourSolver.leftLegZOffsetPx);
			}

			// Dynamic softClamp release for ground/bar maneuvers (strictly 4.0px when parkourTransWeight == 0)
			float parkourTransWeight = Math.max(
				Math.max(this.parkourSolver.getProneGroundWeight(), this.parkourSolver.getSlideRollWeight()),
				this.parkourSolver.getBarPoleWeight()
			);
			float maxPx = Mth.lerp(parkourTransWeight, MAX_VISUAL_OFFSET_PX, 22.0f);
			this.bodyXOffset = GroundedGaitChoreographer.softClamp(this.bodyXOffset, maxPx);
			this.bodyYOffset = GroundedGaitChoreographer.softClamp(this.bodyYOffset, maxPx);
			this.bodyZOffset = GroundedGaitChoreographer.softClamp(this.bodyZOffset, maxPx);
			this.headXOffset = GroundedGaitChoreographer.softClamp(this.headXOffset, maxPx);
			this.headYOffset = GroundedGaitChoreographer.softClamp(this.headYOffset, maxPx);
			this.headZOffset = GroundedGaitChoreographer.softClamp(this.headZOffset, maxPx);
			this.rightArmXOffset = GroundedGaitChoreographer.softClamp(this.rightArmXOffset, maxPx);
			this.rightArmYOffset = GroundedGaitChoreographer.softClamp(this.rightArmYOffset, maxPx);
			this.rightArmZOffset = GroundedGaitChoreographer.softClamp(this.rightArmZOffset, maxPx);
			this.leftArmXOffset = GroundedGaitChoreographer.softClamp(this.leftArmXOffset, maxPx);
			this.leftArmYOffset = GroundedGaitChoreographer.softClamp(this.leftArmYOffset, maxPx);
			this.leftArmZOffset = GroundedGaitChoreographer.softClamp(this.leftArmZOffset, maxPx);
			this.rightLegXOffset = GroundedGaitChoreographer.softClamp(this.rightLegXOffset, maxPx);
			this.rightLegYOffset = GroundedGaitChoreographer.softClamp(this.rightLegYOffset, maxPx);
			this.rightLegZOffset = GroundedGaitChoreographer.softClamp(this.rightLegZOffset, maxPx);
			this.leftLegXOffset = GroundedGaitChoreographer.softClamp(this.leftLegXOffset, maxPx);
			this.leftLegYOffset = GroundedGaitChoreographer.softClamp(this.leftLegYOffset, maxPx);
			this.leftLegZOffset = GroundedGaitChoreographer.softClamp(this.leftLegZOffset, maxPx);
		}

		// Pose-Space Inertialization (David Bollo, GDC 2018): smooth C^2 decay of discontinuities
		// across all 36 channels (6 ModelParts x 6 channels) with zero allocation and zero overshoot.
		this.poseInertializer.setPartTarget(
			PoseInertializer.BODY,
			this.bodyXOffset, this.bodyYOffset, this.bodyZOffset,
			this.bodyXRot, this.bodyYRot, this.bodyZRot
		);
		this.poseInertializer.setPartTarget(
			PoseInertializer.HEAD,
			this.headXOffset, this.headYOffset, this.headZOffset,
			this.headXRot, this.headYRot, this.headZRot
		);
		this.poseInertializer.setPartTarget(
			PoseInertializer.RIGHT_ARM,
			this.rightArmXOffset, this.rightArmYOffset, this.rightArmZOffset,
			this.rightArmXRot, this.rightArmYRot, this.rightArmZRot
		);
		this.poseInertializer.setPartTarget(
			PoseInertializer.LEFT_ARM,
			this.leftArmXOffset, this.leftArmYOffset, this.leftArmZOffset,
			this.leftArmXRot, this.leftArmYRot, this.leftArmZRot
		);
		this.poseInertializer.setPartTarget(
			PoseInertializer.RIGHT_LEG,
			this.rightLegXOffset, this.rightLegYOffset, this.rightLegZOffset,
			this.rightLegXRot, this.rightLegYRot, this.rightLegZRot
		);
		this.poseInertializer.setPartTarget(
			PoseInertializer.LEFT_LEG,
			this.leftLegXOffset, this.leftLegYOffset, this.leftLegZOffset,
			this.leftLegXRot, this.leftLegYRot, this.leftLegZRot
		);
		this.poseInertializer.step(dt);

		this.bodyXOffset = this.poseInertializer.getOut(PoseInertializer.BODY + PoseInertializer.CH_X);
		this.bodyYOffset = this.poseInertializer.getOut(PoseInertializer.BODY + PoseInertializer.CH_Y);
		this.bodyZOffset = this.poseInertializer.getOut(PoseInertializer.BODY + PoseInertializer.CH_Z);
		this.bodyXRot = this.poseInertializer.getOut(PoseInertializer.BODY + PoseInertializer.CH_XROT);
		this.bodyYRot = this.poseInertializer.getOut(PoseInertializer.BODY + PoseInertializer.CH_YROT);
		this.bodyZRot = this.poseInertializer.getOut(PoseInertializer.BODY + PoseInertializer.CH_ZROT);
		this.bodyPoseQuat.rotationZYX(this.bodyZRot, this.bodyYRot, this.bodyXRot);

		this.headXOffset = this.poseInertializer.getOut(PoseInertializer.HEAD + PoseInertializer.CH_X);
		this.headYOffset = this.poseInertializer.getOut(PoseInertializer.HEAD + PoseInertializer.CH_Y);
		this.headZOffset = this.poseInertializer.getOut(PoseInertializer.HEAD + PoseInertializer.CH_Z);
		this.headXRot = this.poseInertializer.getOut(PoseInertializer.HEAD + PoseInertializer.CH_XROT);
		this.headYRot = this.poseInertializer.getOut(PoseInertializer.HEAD + PoseInertializer.CH_YROT);
		this.headZRot = this.poseInertializer.getOut(PoseInertializer.HEAD + PoseInertializer.CH_ZROT);

		this.rightArmXOffset = this.poseInertializer.getOut(PoseInertializer.RIGHT_ARM + PoseInertializer.CH_X);
		this.rightArmYOffset = this.poseInertializer.getOut(PoseInertializer.RIGHT_ARM + PoseInertializer.CH_Y);
		this.rightArmZOffset = this.poseInertializer.getOut(PoseInertializer.RIGHT_ARM + PoseInertializer.CH_Z);
		this.rightArmXRot = this.poseInertializer.getOut(PoseInertializer.RIGHT_ARM + PoseInertializer.CH_XROT);
		this.rightArmYRot = this.poseInertializer.getOut(PoseInertializer.RIGHT_ARM + PoseInertializer.CH_YROT);
		this.rightArmZRot = this.poseInertializer.getOut(PoseInertializer.RIGHT_ARM + PoseInertializer.CH_ZROT);

		this.leftArmXOffset = this.poseInertializer.getOut(PoseInertializer.LEFT_ARM + PoseInertializer.CH_X);
		this.leftArmYOffset = this.poseInertializer.getOut(PoseInertializer.LEFT_ARM + PoseInertializer.CH_Y);
		this.leftArmZOffset = this.poseInertializer.getOut(PoseInertializer.LEFT_ARM + PoseInertializer.CH_Z);
		this.leftArmXRot = this.poseInertializer.getOut(PoseInertializer.LEFT_ARM + PoseInertializer.CH_XROT);
		this.leftArmYRot = this.poseInertializer.getOut(PoseInertializer.LEFT_ARM + PoseInertializer.CH_YROT);
		this.leftArmZRot = this.poseInertializer.getOut(PoseInertializer.LEFT_ARM + PoseInertializer.CH_ZROT);

		this.rightLegXOffset = this.poseInertializer.getOut(PoseInertializer.RIGHT_LEG + PoseInertializer.CH_X);
		this.rightLegYOffset = this.poseInertializer.getOut(PoseInertializer.RIGHT_LEG + PoseInertializer.CH_Y);
		this.rightLegZOffset = this.poseInertializer.getOut(PoseInertializer.RIGHT_LEG + PoseInertializer.CH_Z);
		this.rightLegXRot = this.poseInertializer.getOut(PoseInertializer.RIGHT_LEG + PoseInertializer.CH_XROT);
		this.rightLegYRot = this.poseInertializer.getOut(PoseInertializer.RIGHT_LEG + PoseInertializer.CH_YROT);
		this.rightLegZRot = this.poseInertializer.getOut(PoseInertializer.RIGHT_LEG + PoseInertializer.CH_ZROT);

		this.leftLegXOffset = this.poseInertializer.getOut(PoseInertializer.LEFT_LEG + PoseInertializer.CH_X);
		this.leftLegYOffset = this.poseInertializer.getOut(PoseInertializer.LEFT_LEG + PoseInertializer.CH_Y);
		this.leftLegZOffset = this.poseInertializer.getOut(PoseInertializer.LEFT_LEG + PoseInertializer.CH_Z);
		this.leftLegXRot = this.poseInertializer.getOut(PoseInertializer.LEFT_LEG + PoseInertializer.CH_XROT);
		this.leftLegYRot = this.poseInertializer.getOut(PoseInertializer.LEFT_LEG + PoseInertializer.CH_YROT);
		this.leftLegZRot = this.poseInertializer.getOut(PoseInertializer.LEFT_LEG + PoseInertializer.CH_ZROT);

		// Instantaneous step-up vertical absorption applied across the whole body (bypassing the 4px grounded cap
		// because Parcours legitimately lifted the entity hitbox via maxUpStep).
		float stepAbsorbYPx = this.parkourSolver.stepAbsorbYPx * w;
		if (Math.abs(stepAbsorbYPx) > 1.0e-3f) {
			this.bodyYOffset += stepAbsorbYPx;
			this.headYOffset += stepAbsorbYPx;
			this.rightArmYOffset += stepAbsorbYPx;
			this.leftArmYOffset += stepAbsorbYPx;
			this.rightLegYOffset += stepAbsorbYPx;
			this.leftLegYOffset += stepAbsorbYPx;
		}

		this.hasActiveDeltas = true;
	}

	public void submitFlowState(float flow, boolean compactPosture) {
		this.parkourSolver.submitFlowState(flow, compactPosture);
	}

	public void submitStepAbsorption(float stepDeltaY) {
		this.parkourSolver.submitStepAbsorption(stepDeltaY);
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
		this.parkourSolver.submitHandAnchor(
			active, handSide, anchorX, anchorY, anchorZ, obstacleTopY, passThrough, vaultTypeOrdinal, faceNormalX, faceNormalZ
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
		this.parkourSolver.submitWallHangState(
			catStateOrdinal, impactIntensity, anchorX, anchorY, anchorZ, faceNormalX, faceNormalZ, traverseSpeed
		);
	}

	public void submitWallKick(float normalX, float normalZ, int kickLegSide) {
		this.parkourSolver.submitWallKick(normalX, normalZ, kickLegSide);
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
		this.parkourSolver.submitParkourManeuver(
			modeOrdinal, flags, paramA, paramB, dirX, dirZ, anchorX, anchorY, anchorZ
		);
	}

	private static HumanoidArm resolveSwingArm(AvatarRenderState renderState) {
		if (renderState.swingAnimation <= 0.005f) {
			return null;
		}
		if (renderState.currentSwing != null && renderState.currentSwing.hand() != null) {
			return renderState.currentSwing.hand().asArm(renderState.mainArm);
		}
		return renderState.mainArm;
	}

	private static HumanoidArm resolveUsingArm(AvatarRenderState renderState) {
		if (!renderState.isUsingItem || renderState.useItemHand == null) {
			return null;
		}
		return renderState.useItemHand.asArm(renderState.mainArm);
	}

	private static float safeSpeedValue(AvatarRenderState renderState) {
		return renderState.speedValue > 1.0e-4f ? renderState.speedValue : 1.0f;
	}

	private static float computeVanillaLegXRot(float walkPhase, float walkSpeed, float speedValue) {
		return Mth.cos(walkPhase) * 1.4f * walkSpeed / speedValue;
	}

	private static float computeVanillaArmXRot(float walkPhase, float walkSpeed, float speedValue, boolean isRight) {
		return Mth.cos(isRight ? walkPhase + Mth.PI : walkPhase) * walkSpeed / speedValue;
	}

	private static float computeBlockImpactWeight(net.minecraft.world.level.BlockGetter level, BlockPos pos) {
		float destroySpeed = level.getBlockState(pos).getDestroySpeed(level, pos);
		if (destroySpeed < 0.0f) {
			return 1.55f;
		}
		return clamp(0.55f + (float) Math.log1p(destroySpeed) * 0.28f, 0.55f, 1.60f);
	}

	private static float computePoseWeight(
		Avatar avatar,
		AvatarRenderState renderState,
		boolean isShallowWater,
		boolean onGround,
		float swimBlend
	) {
		if (renderState.isSpectator
			|| renderState.isAutoSpinAttack
			|| renderState.deathTime > 0.0f
			|| renderState.hasPose(Pose.SLEEPING)
			|| avatar.isSleeping()) {
			return 0.0f;
		}
		if (renderState.isInWater && !isShallowWater && !onGround && swimBlend < 0.1f) {
			return 0.85f;
		}
		return 1.0f;
	}

	private MuscleJoint registerJoint(float minLimit, float maxLimit) {
		MuscleJoint joint = new MuscleJoint(minLimit, maxLimit);
		this.allJoints[this.registeredJointCount++] = joint;
		return joint;
	}

	private void resetHistory(
		Avatar avatar,
		AvatarRenderState renderState,
		HydrostatConfig config,
		double x,
		double y,
		double z,
		float bodyRotDeg,
		boolean onGround
	) {
		this.prevX = x;
		this.prevY = y;
		this.prevZ = z;
		this.filteredVelX = 0.0f;
		this.filteredVelY = 0.0f;
		this.filteredVelZ = 0.0f;
		this.prevFilteredVelX = 0.0f;
		this.prevFilteredVelY = 0.0f;
		this.prevFilteredVelZ = 0.0f;
		this.filteredHorizSpeed = 0.0f;
		this.prevFilteredHorizSpeed = 0.0f;
		this.prevBodyRotDeg = bodyRotDeg;
		this.prevLookYawDeg = bodyRotDeg + renderState.yRot;
		this.wasOnGround = onGround;
		this.wasInWater = avatar.isInWater();
		this.wasClimbing = false;
		this.wasMounted = avatar.isPassenger();
		this.wasVehicleOnGround = true;
		this.mountedBlend = this.wasMounted ? 1.0f : 0.0f;
		this.mountVehicleSolver.reset(bodyRotDeg);
		this.wasFootGroundActive = onGround && !this.wasInWater && !this.wasMounted;
		this.wasJumpTakeoff = false;
		this.hasTakeoffPoint = false;
		this.peakFallDistance = 0.0f;
		this.peakFallSpeed = 0.0f;
		this.airborneTime = 0.0f;
		this.groundedTime = 1.0f;
		this.edgeTeeterTime = 0.0f;
		this.waterFootBlend = this.wasInWater ? 0.0f : 1.0f;
		this.waterTreadBlend = 0.0f;
		this.wadeBlend = 0.0f;
		this.swimCrawlSolver.reset();
		this.smoothSwimBlend = 0.0f;
		this.smoothSwimPitchDeg = 0.0f;
		this.swimBankRollDeg = 0.0f;
		this.swimStrokePhase = 0.0f;
		this.swimWallUpright = 0.0f;
		this.swimCeilingDropBlocks = 0.0f;
		this.activeCrawlBlend = 0.0f;
		this.crawlPhase = 0.0f;
		this.climbBlend = 0.0f;
		this.climbTopOutBlend = 0.0f;
		this.climbTopBalanceBlend = 0.0f;
		this.climbSingleStepBlend = 0.0f;
		this.scaffPullFwdPx = 0.0f;
		this.scaffPullRightPx = 0.0f;
		this.wasClimbTopStep = false;
		this.climbBodyYawDeltaDeg = 0.0f;
		this.climbHeadYawCompRad = 0.0f;
		this.smoothClimbHeadYawRad = 0.0f;
		this.climbRungSolver.reset();
		this.groundedLegBlend = 0.0f;
		this.airborneLegBlend = 0.0f;
		this.proceduralArmBlend = 0.0f;
		HumanoidArm initUsing = resolveUsingArm(renderState);
		HumanoidArm initSwing = resolveSwingArm(renderState);
		int initRightCat = HeldToolChoreographer.classifyArm(avatar, renderState.rightArmPose, renderState.leftArmPose, renderState.mainArm, initUsing, initSwing, HumanoidArm.RIGHT);
		int initLeftCat = HeldToolChoreographer.classifyArm(avatar, renderState.leftArmPose, renderState.rightArmPose, renderState.mainArm, initUsing, initSwing, HumanoidArm.LEFT);
		this.rightArmFreeBlend = HeldToolChoreographer.getProceduralWeight(initRightCat);
		this.leftArmFreeBlend = HeldToolChoreographer.getProceduralWeight(initLeftCat);
		this.rightArmInertiaBlend = HeldToolChoreographer.getInertiaWeight(initRightCat, initSwing == HumanoidArm.RIGHT);
		this.leftArmInertiaBlend = HeldToolChoreographer.getInertiaWeight(initLeftCat, initSwing == HumanoidArm.LEFT);
		this.prevSwingAnimation = renderState.swingAnimation;
		this.limbIkSolver.reset();
		this.rightArmVanillaCancelXRot = 0.0f;
		this.leftArmVanillaCancelXRot = 0.0f;
		this.rightArmPoseTransX = 0.0f;
		this.rightArmPoseTransY = 0.0f;
		this.rightArmPoseTransZ = 0.0f;
		this.leftArmPoseTransX = 0.0f;
		this.leftArmPoseTransY = 0.0f;
		this.leftArmPoseTransZ = 0.0f;
		this.lastTotalLegCancelRight = 0.0f;
		this.lastTotalLegCancelLeft = 0.0f;
		this.lastVanillaRightLegXRot = 0.0f;
		this.lastVanillaLeftLegXRot = 0.0f;
		this.wasParkourLegOverride = false;
		this.lastDesiredRightLegXRot = 0.0f;
		this.lastDesiredLeftLegXRot = 0.0f;
		this.lastRightVanillaArmFactor = 0.0f;
		this.lastLeftVanillaArmFactor = 0.0f;
		this.lastRightItemLiftCancel = 0.0f;
		this.lastLeftItemLiftCancel = 0.0f;
		this.bcSnapshot.clear();
		this.bcRightArmWeight = 0.0f;
		this.bcLeftArmWeight = 0.0f;
		this.bcBodyWeight = 0.0f;
		this.bcHeadWeight = 0.0f;
		this.bcRightLegWeight = 0.0f;
		this.bcLeftLegWeight = 0.0f;
		this.bcTwoHandedPoseBlend = 0.0f;
		this.bcAttackingBlend = 0.0f;
		this.bcFullBodyBlend = 0.0f;
		this.prevBcInUpswing = false;
		this.prevBcAttackActive = false;
		this.wasBcFullBodyActive = false;
		this.hurtReaction.reset(avatar.hurtTime);
		this.prevRawVelX = 0.0f;
		this.prevRawVelZ = 0.0f;
		this.footStepper.reset(avatar.level(), x, y, z, bodyRotDeg);
		this.gaitChoreographer.reset();
		this.toolChoreographer.reset();
		this.hasVanillaArmCapture = false;
		this.lastArmCaptureFrame = -1L;

		float initPoseWeight = computePoseWeight(avatar, renderState, false, onGround, 0.0f);
		resetJointsAndPoseBaselines(renderState.isCrouching, initPoseWeight);

		if (renderState.isFallFlying && !renderState.isAutoSpinAttack && !renderState.isPassenger) {
			// Preserve active Elytra flight posture across chunk-load hitches or teleports while flying
			float walkPhase = renderState.walkAnimationPos * 0.6662f;
			float vanillaRightLegXRot = computeVanillaLegXRot(walkPhase, renderState.walkAnimationSpeed, safeSpeedValue(renderState));
			seedElytraFlightSnapshot(config, renderState.xRot, vanillaRightLegXRot);
		} else {
			this.elytraChoreographer.reset();
			this.smoothElytraBlend = 0.0f;
			this.smoothElytraPitchDeg = 0.0f;
		}
		this.elytraBankRollDeg = 0.0f;
		this.elytraWallSplatBlend = 0.0f;
		this.elytraWallSplatPushX = 0.0f;
		this.elytraWallSplatPushZ = 0.0f;
		this.elytraWallSplatYawDeltaDeg = 0.0f;
		this.elytraLandingFlareBlend = 0.0f;
		this.elytraAvoidShiftX = 0.0f;
		this.elytraAvoidShiftY = 0.0f;
		this.elytraAvoidShiftZ = 0.0f;
		this.envProbe.invalidateCache();
		this.poseInertializer.reset();
		this.parkourSolver.reset();
		this.prevBypassInWater = this.wasInWater;
		this.prevBypassElytra = renderState.isFallFlying;
		this.prevBypassClimbing = false;
		this.prevBypassMounted = this.wasMounted;
		this.hasHistory = true;
	}

	/**
	 * Resets all registered {@link MuscleJoint}s (position and velocity), hip/pitch baselines,
	 * and solved analytic leg IK caches so {@link #bakeDeltas(HydrostatConfig, float)} never
	 * bakes stale pre-teleport state into {@link PoseInertializer}.
	 */
	void resetJointsAndPoseBaselines(boolean isCrouching, float poseWeight) {
		for (int i = 0; i < this.registeredJointCount; i++) {
			this.allJoints[i].reset();
		}
		this.currentHipStaticYPx = 0.0f;
		this.filteredHorizSpeed = 0.0f;
		this.prevFilteredHorizSpeed = 0.0f;
		this.lastIsCrouching = isCrouching;
		this.lastSprintFactor = 0.0f;
		this.poseWeight = poseWeight;
		this.maxAllowedForwardPitch = MAX_TORSO_PITCH;
		this.maxAllowedBackwardPitch = -MAX_TORSO_PITCH;
		this.solvedRightLegXOff = 0.0f;
		this.solvedRightLegYOff = 0.0f;
		this.solvedRightLegZOff = 0.0f;
		this.solvedRightLegXRotDelta = 0.0f;
		this.solvedRightLegYRotDelta = 0.0f;
		this.solvedRightLegZRotDelta = 0.0f;
		this.solvedLeftLegXOff = 0.0f;
		this.solvedLeftLegYOff = 0.0f;
		this.solvedLeftLegZOff = 0.0f;
		this.solvedLeftLegXRotDelta = 0.0f;
		this.solvedLeftLegYRotDelta = 0.0f;
		this.solvedLeftLegZRotDelta = 0.0f;
		this.elytraChoreographer.zeroVelocities();
	}

	/**
	 * Seeds the steady-state Elytra wingsuit flight joints directly from {@link ElytraWingsuitChoreographer#snapToFlight(float)}
	 * so chunk-generation hitches, F5 camera toggles, or mid-flight teleports keep a continuous wingsuit pose without a 1-frame plank pop.
	 */
	void seedElytraFlightSnapshot(HydrostatConfig config, float lookPitchDeg, float vanillaRightLegXRot) {
		this.elytraChoreographer.snapToFlight(lookPitchDeg);
		this.smoothElytraBlend = this.elytraChoreographer.smoothElytraBlend;
		this.smoothElytraPitchDeg = this.elytraChoreographer.smoothElytraPitchDeg;

		float g = config.globalIntensity * this.poseWeight;
		this.torsoPitch.snapTo(this.elytraChoreographer.torsoPitchRad * g);
		this.headPitchDrag.snapTo(this.elytraChoreographer.headPitchRad);

		this.rightArmProcXRot.snapTo(this.elytraChoreographer.rightArmXRot * this.rightArmFreeBlend);
		this.rightArmProcYRot.snapTo(this.elytraChoreographer.rightArmYRot * this.rightArmFreeBlend);
		this.rightArmProcZRot.snapTo(this.elytraChoreographer.rightArmZRot * this.rightArmFreeBlend);
		this.leftArmProcXRot.snapTo(this.elytraChoreographer.leftArmXRot * this.leftArmFreeBlend);
		this.leftArmProcYRot.snapTo(this.elytraChoreographer.leftArmYRot * this.leftArmFreeBlend);
		this.leftArmProcZRot.snapTo(this.elytraChoreographer.leftArmZRot * this.leftArmFreeBlend);

		float baseLegWeight = (config.footAdaptationEnabled && config.footAdaptationIntensity > 1.0e-4f)
			? clamp(config.footAdaptationIntensity, 0.0f, 1.0f)
				* clamp(config.globalIntensity, 0.0f, 1.0f)
				* this.poseWeight
			: 0.0f;
		float ab = baseLegWeight * this.smoothElytraBlend;
		this.airborneLegBlend = ab;

		this.airRightLegXRot.snapTo(this.elytraChoreographer.rightLegXRot);
		this.airRightLegZRot.snapTo(this.elytraChoreographer.rightLegZRot);
		this.airRightLegY.snapTo(this.elytraChoreographer.rightLegYOff);
		this.airRightLegZ.snapTo(this.elytraChoreographer.rightLegZOff);
		this.airLeftLegXRot.snapTo(this.elytraChoreographer.leftLegXRot);
		this.airLeftLegZRot.snapTo(this.elytraChoreographer.leftLegZRot);
		this.airLeftLegY.snapTo(this.elytraChoreographer.leftLegYOff);
		this.airLeftLegZ.snapTo(this.elytraChoreographer.leftLegZOff);

		float desiredRightLegXRot = clamp(this.airRightLegXRot.value() * ab, -MAX_TOTAL_LEG_XROT, MAX_TOTAL_LEG_XROT);
		float desiredLeftLegXRot = clamp(this.airLeftLegXRot.value() * ab, -MAX_TOTAL_LEG_XROT, MAX_TOTAL_LEG_XROT);
		this.lastTotalLegCancelRight = ab;
		this.lastTotalLegCancelLeft = ab;
		this.lastDesiredRightLegXRot = desiredRightLegXRot;
		this.lastDesiredLeftLegXRot = desiredLeftLegXRot;

		this.solvedRightLegYOff = this.airRightLegY.value() * ab;
		this.solvedRightLegZOff = this.airRightLegZ.value() * ab;
		this.solvedRightLegXRotDelta = desiredRightLegXRot - vanillaRightLegXRot * ab;
		this.solvedRightLegZRotDelta = this.airRightLegZRot.value() * ab;

		this.solvedLeftLegYOff = this.airLeftLegY.value() * ab;
		this.solvedLeftLegZOff = this.airLeftLegZ.value() * ab;
		this.solvedLeftLegXRotDelta = desiredLeftLegXRot + vanillaRightLegXRot * ab;
		this.solvedLeftLegZRotDelta = this.airLeftLegZRot.value() * ab;
	}

	int registeredJointCount() {
		return this.registeredJointCount;
	}

	MuscleJoint[] registeredJoints() {
		return this.allJoints;
	}

	void resetPoseInertializer() {
		this.poseInertializer.reset();
	}

	void zeroAllJointVelocities() {
		for (int i = 0; i < this.registeredJointCount; i++) {
			this.allJoints[i].zeroVelocity();
		}
		this.elytraChoreographer.zeroVelocities();
	}

	private void clearDeltas() {
		this.hasActiveDeltas = false;
		this.swimCrawlSolver.reset();
		this.smoothSwimBlend = 0.0f;
		this.smoothSwimPitchDeg = 0.0f;
		this.swimBankRollDeg = 0.0f;
		this.swimWallUpright = 0.0f;
		this.swimCeilingDropBlocks = 0.0f;
		this.activeCrawlBlend = 0.0f;
		this.smoothElytraBlend = 0.0f;
		this.smoothElytraPitchDeg = 0.0f;
		this.elytraBankRollDeg = 0.0f;
		this.elytraWallSplatBlend = 0.0f;
		this.elytraWallSplatPushX = 0.0f;
		this.elytraWallSplatPushZ = 0.0f;
		this.elytraWallSplatYawDeltaDeg = 0.0f;
		this.elytraLandingFlareBlend = 0.0f;
		this.elytraAvoidShiftX = 0.0f;
		this.elytraAvoidShiftY = 0.0f;
		this.elytraAvoidShiftZ = 0.0f;
		this.climbBodyYawDeltaDeg = 0.0f;
		this.climbHeadYawCompRad = 0.0f;
		this.smoothClimbHeadYawRad = 0.0f;
		this.rightArmVanillaCancelXRot = 0.0f;
		this.leftArmVanillaCancelXRot = 0.0f;
		this.rightArmPoseTransX = 0.0f;
		this.rightArmPoseTransY = 0.0f;
		this.rightArmPoseTransZ = 0.0f;
		this.leftArmPoseTransX = 0.0f;
		this.leftArmPoseTransY = 0.0f;
		this.leftArmPoseTransZ = 0.0f;
		this.bodyPoseQuat.identity();
		this.bodyXRot = 0.0f;
		this.bodyYRot = 0.0f;
		this.bodyZRot = 0.0f;
		this.bodyXOffset = 0.0f;
		this.bodyYOffset = 0.0f;
		this.bodyZOffset = 0.0f;
		this.headXRot = 0.0f;
		this.headYRot = 0.0f;
		this.headZRot = 0.0f;
		this.headXOffset = 0.0f;
		this.headYOffset = 0.0f;
		this.headZOffset = 0.0f;
		this.rightArmXRot = 0.0f;
		this.rightArmYRot = 0.0f;
		this.rightArmZRot = 0.0f;
		this.rightArmXOffset = 0.0f;
		this.rightArmYOffset = 0.0f;
		this.rightArmZOffset = 0.0f;
		this.leftArmXRot = 0.0f;
		this.leftArmYRot = 0.0f;
		this.leftArmZRot = 0.0f;
		this.leftArmXOffset = 0.0f;
		this.leftArmYOffset = 0.0f;
		this.leftArmZOffset = 0.0f;
		this.rightLegXOffset = 0.0f;
		this.rightLegYOffset = 0.0f;
		this.rightLegZOffset = 0.0f;
		this.rightLegXRot = 0.0f;
		this.rightLegYRot = 0.0f;
		this.rightLegZRot = 0.0f;
		this.leftLegXOffset = 0.0f;
		this.leftLegYOffset = 0.0f;
		this.leftLegZOffset = 0.0f;
		this.leftLegXRot = 0.0f;
		this.leftLegYRot = 0.0f;
		this.leftLegZRot = 0.0f;
	}

	private static float safeSin(float rad) {
		return Math.abs(rad) < ANGLE_EPSILON ? 0.0f : Mth.sin(rad);
	}

	private static float safeCos(float rad) {
		return Math.abs(rad) < ANGLE_EPSILON ? 1.0f : Mth.cos(rad);
	}

	private static float smoothstep(float edge0, float edge1, float x) {
		return HydrostatMath.smoothstep(edge0, edge1, x);
	}

	private static float smoothBcWeight(float current, float target, float dt) {
		float clampedTarget = clamp(target, 0.0f, 1.0f);
		float rate = clampedTarget > current ? 32.0f : 14.0f;
		float next = current + (clampedTarget - current) * clamp(dt * rate, 0.0f, 1.0f);
		if (clampedTarget <= 1.0e-4f && next < 0.003f) {
			return 0.0f;
		}
		if (clampedTarget >= 0.999f && next > 0.997f) {
			return 1.0f;
		}
		return next;
	}

	private static float clamp(float value, float min, float max) {
		return HydrostatMath.clampFiniteZero(value, min, max);
	}
}
