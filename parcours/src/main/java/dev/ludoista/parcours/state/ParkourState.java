package dev.ludoista.parcours.state;

import dev.ludoista.parcours.bar.CeilingGripProbe;
import dev.ludoista.parcours.bar.PoleProbe;
import dev.ludoista.parcours.impact.ImpactBreachDetector;
import dev.ludoista.parcours.physics.DiveVaultProbe;
import dev.ludoista.parcours.physics.LedgeProbe;
import dev.ludoista.parcours.physics.ObstacleProbe;
import dev.ludoista.parcours.physics.SlopeProbe;
import dev.ludoista.parcours.physics.UnderApertureProbe;
import dev.ludoista.parcours.physics.WallProbe;
import dev.ludoista.parcours.physics.WallRunProbe;

/**
 * Compact, zero-allocation per-player parkour state attached via {@link ParkourActor}.
 * Holds only primitives, enum references, and pre-allocated probe buffers.
 */
public final class ParkourState {
	// Flow momentum (0..1) and horizontal velocity tracking
	public float flow;
	public float currentHorizontalSpeed;
	public float smoothedDirX;
	public float smoothedDirZ;
	public double prevTickX;
	public double prevTickZ;
	public boolean hasPrevTickPos;

	// Decoupled posture & modular maneuver state
	public Posture posture = Posture.STANDING;
	public int compactMinTicks;
	public ParkourMode activeMode = ParkourMode.NONE;
	public final SlideState slide = new SlideState();
	public final RollUnderState rollUnder = new RollUnderState();
	public final BarPoleState bar = new BarPoleState();
	public final WallRunState wallRun = new WallRunState();
	public final DiveVaultState dive = new DiveVaultState();

	// Ground / coyote-time & landing momentum conservation
	public boolean wasOnGround = true;
	public int coyoteTicks;
	public double preLandingHorizSpeed;
	public int landingPreserveTicks;

	// Vault transient state (impulses inside Flow, never rigid rails)
	public VaultType activeVaultType = VaultType.NONE;
	public VaultType lastVaultType = VaultType.NONE;
	public boolean airborneFromVault;
	public int vaultAirTicks;

	public int stepHeightTicks;
	public float tempStepHeight;
	public int suppressJumpTicks;
	public int vaultActiveTicks;
	public int vaultCooldownTicks;
	public boolean vaultStepConsumed;
	public int handSide = 1; // -1 = left, +1 = right, 0 = bilateral (KONG)
	public int nextHandSide = 1;
	public double anchorX;
	public double anchorY;
	public double anchorZ;
	public double obstacleTopY;
	public boolean passThrough;
	public float faceNormalX;
	public float faceNormalZ;

	// Deterministic Kong push-off & Space-hold effort state
	public boolean kongPushPending;
	public boolean vaultEffortEligible;
	public boolean vaultEffortApplied;
	public int vaultJumpHoldTicks;
	public float kongObstacleDepth;
	public float kongDirX;
	public float kongDirZ;
	public float kongLaunchFlow;

	// Cat Hang / Cat Leap / Climb-Up state
	public CatState catState = CatState.NONE;
	public int catCooldownTicks;
	public int catClimbTicks;
	public boolean catRequireSpaceRelease;
	public boolean catRequireBackwardRelease;
	public int sneakDropArmedTicks;
	public int sneakDropWindowTicks;
	public boolean catClimbForwardIntent;
	public double ledgeAnchorX;
	public double ledgeAnchorY;
	public double ledgeAnchorZ;
	public double ledgeTopY;
	public double catHangX;
	public double catHangY;
	public double catHangZ;
	public float catWallNormalX;
	public float catWallNormalZ;
	public float catImpactIntensity;
	public float catElasticDropOffset;
	public int catElasticTicks;
	public boolean catStandingClearance;
	public float catTraverseInput;
	public float catTraverseSpeed;
	public float catTraverseDistance;
	public float catLastSoundDistance;
	public boolean catTraverseSoundAlt;
	public float lastSentTraverseInput;
	public float lastSyncedTraverseSpeed;
	public int catTraverseSyncTicks;

	// Smooth corner turning during Ledge Traverse (outer & inner corners, 4-5 ticks)
	public boolean catCornerTurning;
	public int catCornerTicks;
	public int catCornerTotalTicks;
	public double catCornerStartHangX;
	public double catCornerStartHangY;
	public double catCornerStartHangZ;
	public double catCornerMidHangX;
	public double catCornerMidHangY;
	public double catCornerMidHangZ;
	public double catCornerEndHangX;
	public double catCornerEndHangY;
	public double catCornerEndHangZ;
	public double catCornerStartAnchorX;
	public double catCornerStartAnchorY;
	public double catCornerStartAnchorZ;
	public double catCornerEndAnchorX;
	public double catCornerEndAnchorY;
	public double catCornerEndAnchorZ;
	public float catCornerStartNormalX;
	public float catCornerStartNormalZ;
	public float catCornerEndNormalX;
	public float catCornerEndNormalZ;
	public float catCornerDirSign;

	// Cat-to-Cat origin-wall anti-regrab guard (blocks re-grabbing origin face while allowing opposite wall)
	public int catIgnoreWallTicks;
	public float catIgnoreWallNormalX;
	public float catIgnoreWallNormalZ;
	public int catIgnoreBlockX;
	public int catIgnoreBlockZ;

	// Airborne Wall Kick (Tic-Tac) state
	public int wallKickCount;
	public int wallKickCooldownTicks;
	public float lastWallKickNormalX;
	public float lastWallKickNormalZ;
	public int wallKickLegSide = 1;
	public double wallKickContactX;
	public double wallKickContactY;
	public double wallKickContactZ;
	public boolean wallKickEventPending;

	// Step-up & transient visual/camera event flags
	public double preMoveY;
	public float lastStepUpDeltaY;
	public boolean stepUpEventPending;
	public boolean kongPushOffEventPending;
	public boolean kongEffortEventPending;
	public boolean catEngageEventPending;
	public boolean catClimbEventPending;

	// Kinetic impact breach (doors / gates / glass) cooldown & client sync/camera flags
	public int impactBreachCooldownTicks;
	public boolean impactBreachEventPending;
	public boolean impactBreachWasGlass;
	public boolean impactBreachSyncPending;
	public float impactBreachDirX;
	public float impactBreachDirZ;

	// Server move-validation grace window (only active during Vault, Cat, or legitimate high Flow)
	public int moveValidationGraceTicks;

	// Network sync tracking (server -> tracking clients)
	public boolean syncDirty;
	public boolean maneuverSyncDirty;
	public float lastSyncedFlow;
	public Posture lastSyncedPosture = Posture.STANDING;

	// Pre-allocated probe buffers (zero allocation in hot loops)
	public final ObstacleProbe.Result probeResult = new ObstacleProbe.Result();
	public final LedgeProbe.Result ledgeProbeResult = new LedgeProbe.Result();
	public final WallProbe.Result wallProbeResult = new WallProbe.Result();
	public final SlopeProbe.Result slopeProbeResult = new SlopeProbe.Result();
	public final UnderApertureProbe.Result underProbeResult = new UnderApertureProbe.Result();
	public final ImpactBreachDetector.Result impactProbeResult = new ImpactBreachDetector.Result();
	public final PoleProbe.Result poleProbeResult = new PoleProbe.Result();
	public final CeilingGripProbe.Result ceilingProbeResult = new CeilingGripProbe.Result();
	public final WallRunProbe.Result wallRunProbeResult = new WallRunProbe.Result();
	public final DiveVaultProbe.Result diveProbeResult = new DiveVaultProbe.Result();
	public final double[] scratchVel3 = new double[3];
	public final float[] scratchSteer2 = new float[2];

	public void reset() {
		this.flow = 0.0f;
		this.currentHorizontalSpeed = 0.0f;
		this.smoothedDirX = 0.0f;
		this.smoothedDirZ = 0.0f;
		this.prevTickX = 0.0;
		this.prevTickZ = 0.0;
		this.hasPrevTickPos = false;
		this.posture = Posture.STANDING;
		this.compactMinTicks = 0;
		this.activeMode = ParkourMode.NONE;
		this.slide.reset();
		this.rollUnder.reset();
		this.bar.reset();
		this.wallRun.reset();
		this.dive.reset();
		this.wasOnGround = true;
		this.coyoteTicks = 0;
		this.preLandingHorizSpeed = 0.0;
		this.landingPreserveTicks = 0;
		this.activeVaultType = VaultType.NONE;
		this.lastVaultType = VaultType.NONE;
		this.airborneFromVault = false;
		this.vaultAirTicks = 0;
		this.stepHeightTicks = 0;
		this.tempStepHeight = 0.0f;
		this.suppressJumpTicks = 0;
		this.vaultActiveTicks = 0;
		this.vaultCooldownTicks = 0;
		this.vaultStepConsumed = false;
		this.handSide = 1;
		this.anchorX = 0.0;
		this.anchorY = 0.0;
		this.anchorZ = 0.0;
		this.obstacleTopY = 0.0;
		this.passThrough = false;
		this.faceNormalX = 0.0f;
		this.faceNormalZ = 0.0f;
		this.kongPushPending = false;
		this.vaultEffortEligible = false;
		this.vaultEffortApplied = false;
		this.vaultJumpHoldTicks = 0;
		this.kongObstacleDepth = 0.0f;
		this.kongDirX = 0.0f;
		this.kongDirZ = 0.0f;
		this.kongLaunchFlow = 0.0f;
		this.catState = CatState.NONE;
		this.catCooldownTicks = 0;
		this.catClimbTicks = 0;
		this.catRequireSpaceRelease = false;
		this.catRequireBackwardRelease = false;
		this.sneakDropArmedTicks = 0;
		this.sneakDropWindowTicks = 0;
		this.catClimbForwardIntent = false;
		this.ledgeAnchorX = 0.0;
		this.ledgeAnchorY = 0.0;
		this.ledgeAnchorZ = 0.0;
		this.ledgeTopY = 0.0;
		this.catHangX = 0.0;
		this.catHangY = 0.0;
		this.catHangZ = 0.0;
		this.catWallNormalX = 0.0f;
		this.catWallNormalZ = 0.0f;
		this.catImpactIntensity = 0.0f;
		this.catElasticDropOffset = 0.0f;
		this.catElasticTicks = 0;
		this.catStandingClearance = false;
		this.catTraverseInput = 0.0f;
		this.catTraverseSpeed = 0.0f;
		this.catTraverseDistance = 0.0f;
		this.catLastSoundDistance = 0.0f;
		this.catTraverseSoundAlt = false;
		this.lastSentTraverseInput = 0.0f;
		this.lastSyncedTraverseSpeed = 0.0f;
		this.catTraverseSyncTicks = 0;
		this.catCornerTurning = false;
		this.catCornerTicks = 0;
		this.catCornerTotalTicks = 0;
		this.catCornerDirSign = 0.0f;
		this.catIgnoreWallTicks = 0;
		this.catIgnoreWallNormalX = 0.0f;
		this.catIgnoreWallNormalZ = 0.0f;
		this.catIgnoreBlockX = 0;
		this.catIgnoreBlockZ = 0;
		this.wallKickCount = 0;
		this.wallKickCooldownTicks = 0;
		this.lastWallKickNormalX = 0.0f;
		this.lastWallKickNormalZ = 0.0f;
		this.wallKickLegSide = 1;
		this.wallKickContactX = 0.0;
		this.wallKickContactY = 0.0;
		this.wallKickContactZ = 0.0;
		this.wallKickEventPending = false;
		this.lastStepUpDeltaY = 0.0f;
		this.stepUpEventPending = false;
		this.kongPushOffEventPending = false;
		this.kongEffortEventPending = false;
		this.catEngageEventPending = false;
		this.catClimbEventPending = false;
		this.impactBreachCooldownTicks = 0;
		this.impactBreachEventPending = false;
		this.impactBreachWasGlass = false;
		this.impactBreachSyncPending = false;
		this.impactBreachDirX = 0.0f;
		this.impactBreachDirZ = 0.0f;
		this.impactProbeResult.clear();
		this.poleProbeResult.clear();
		this.ceilingProbeResult.clear();
		this.wallRunProbeResult.clear();
		this.diveProbeResult.clear();
		this.moveValidationGraceTicks = 0;
		this.syncDirty = false;
		this.maneuverSyncDirty = false;
		this.lastSyncedFlow = 0.0f;
		this.lastSyncedPosture = Posture.STANDING;
	}
}
