package dev.ludoista.parcours.state;

/**
 * Compact, zero-allocation per-player state for vertical Pole maneuvers
 * ({@code POLE_SPIN}, {@code POLE_HOLD}, Fireman Slide) and overhead {@code CEILING_GRIP} traverse.
 * Holds primitives only.
 */
public final class BarPoleState {
	// Active maneuver flags
	public boolean poleSpinActive;
	public boolean poleHoldActive;
	public boolean ceilingGripActive;
	public boolean firemanSliding;

	// Cooldowns & gating
	public int poleCooldownTicks;
	public int ceilingCooldownTicks;
	public int spinTicks;
	public boolean requireSpaceRelease;

	// Vertical pole geometry & orbital kinematics
	public int poleBlockX;
	public int poleBlockZ;
	public double poleX;
	public double poleZ;
	public double poleTopY;
	public double poleBottomY;
	public double orbitTheta;
	public double orbitOmega;
	public float whipCharge;
	public double dynamicOrbitRadius = 0.58;
	public float climbInput;
	public float holdTurnInput;
	public double holdAngularVel;
	public boolean spinBoostInput;
	public double firemanSlideDist;
	public double lastFiremanSoundDist;
	public int poleSlingshotCarryTicks;
	public double poleSlingshotHorizBpt;

	// Ceiling grip geometry & 360-degree traverse
	public double ceilingGripY;
	public double ceilingRailX;
	public double ceilingRailZ;
	public byte ceilingRailAxisMask;
	public float ceilingMoveX;
	public float ceilingMoveZ;
	public float ceilingSpeedBps;
	public float ceilingTraverseDist;
	public float ceilingLastSoundDist;
	public boolean ceilingSoundAlt;

	// Periodic C2S input sync throttle
	public int inputSyncTicks;
	public float lastSentInputX;
	public float lastSentInputZ;
	public boolean lastSentBool;

	// Transient client camera/audio event flags
	public boolean poleSpinEjectEventPending;
	public boolean ceilingLacheEventPending;

	public boolean isAnyActive() {
		return this.poleSpinActive || this.poleHoldActive || this.ceilingGripActive;
	}

	public void reset() {
		this.poleSpinActive = false;
		this.poleHoldActive = false;
		this.ceilingGripActive = false;
		this.firemanSliding = false;
		this.poleCooldownTicks = 0;
		this.ceilingCooldownTicks = 0;
		this.spinTicks = 0;
		this.requireSpaceRelease = false;
		this.poleBlockX = 0;
		this.poleBlockZ = 0;
		this.poleX = 0.0;
		this.poleZ = 0.0;
		this.poleTopY = 0.0;
		this.poleBottomY = 0.0;
		this.orbitTheta = 0.0;
		this.orbitOmega = 0.0;
		this.whipCharge = 0.0f;
		this.dynamicOrbitRadius = 0.58;
		this.climbInput = 0.0f;
		this.holdTurnInput = 0.0f;
		this.holdAngularVel = 0.0;
		this.spinBoostInput = false;
		this.firemanSlideDist = 0.0;
		this.lastFiremanSoundDist = 0.0;
		this.poleSlingshotCarryTicks = 0;
		this.poleSlingshotHorizBpt = 0.0;
		this.ceilingGripY = 0.0;
		this.ceilingRailX = 0.0;
		this.ceilingRailZ = 0.0;
		this.ceilingRailAxisMask = 0;
		this.ceilingMoveX = 0.0f;
		this.ceilingMoveZ = 0.0f;
		this.ceilingSpeedBps = 0.0f;
		this.ceilingTraverseDist = 0.0f;
		this.ceilingLastSoundDist = 0.0f;
		this.ceilingSoundAlt = false;
		this.inputSyncTicks = 0;
		this.lastSentInputX = 0.0f;
		this.lastSentInputZ = 0.0f;
		this.lastSentBool = false;
		this.poleSpinEjectEventPending = false;
		this.ceilingLacheEventPending = false;
	}
}
