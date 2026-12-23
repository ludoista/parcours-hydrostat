package dev.ludoista.parcours.state;

import dev.ludoista.parcours.physics.bar.CeilingGripProbe;
import dev.ludoista.parcours.physics.bar.PoleProbe;
import dev.ludoista.parcours.physics.ground.SlopeProbe;
import dev.ludoista.parcours.physics.ground.UnderApertureProbe;
import dev.ludoista.parcours.physics.impact.ImpactBreachDetector;
import dev.ludoista.parcours.physics.ledge.LedgeProbe;
import dev.ludoista.parcours.physics.vault.DiveVaultProbe;
import dev.ludoista.parcours.physics.vault.ObstacleProbe;
import dev.ludoista.parcours.physics.wall.WallProbe;
import dev.ludoista.parcours.physics.wall.WallRunProbe;

/**
 * Compact, zero-allocation per-player parkour state attached via {@link ParkourActor}.
 * Holds only primitives, enum references, pre-allocated maneuver sub-states, and pre-allocated probe buffers.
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
	public final VaultState vault = new VaultState();
	public final CatHangState cat = new CatHangState();
	public final WallKickState wallKick = new WallKickState();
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
		this.vault.reset();
		this.cat.reset();
		this.wallKick.reset();
		this.slide.reset();
		this.rollUnder.reset();
		this.bar.reset();
		this.wallRun.reset();
		this.dive.reset();
		this.wasOnGround = true;
		this.coyoteTicks = 0;
		this.preLandingHorizSpeed = 0.0;
		this.landingPreserveTicks = 0;
		this.preMoveY = 0.0;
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
		this.probeResult.clear();
		this.ledgeProbeResult.clear();
		this.wallProbeResult.clear();
		this.slopeProbeResult.reset();
		this.underProbeResult.clear();
		this.impactProbeResult.clear();
		this.poleProbeResult.clear();
		this.ceilingProbeResult.clear();
		this.wallRunProbeResult.clear();
		this.diveProbeResult.clear();
		this.scratchVel3[0] = 0.0;
		this.scratchVel3[1] = 0.0;
		this.scratchVel3[2] = 0.0;
		this.scratchSteer2[0] = 0.0f;
		this.scratchSteer2[1] = 0.0f;
		this.moveValidationGraceTicks = 0;
		this.syncDirty = false;
		this.maneuverSyncDirty = false;
		this.lastSyncedFlow = 0.0f;
		this.lastSyncedPosture = Posture.STANDING;
	}
}
