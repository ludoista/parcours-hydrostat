package dev.ludoista.parcours.state;

/**
 * Compact, zero-allocation per-player state for biomechanical Horizontal Wall-Run
 * (2 to 3 rapid parabolic strides, {@code MAX_WALL_RUN_TICKS = 12}).
 * Holds primitives only.
 */
public final class WallRunState {
	// Active maneuver state
	public boolean active;
	public int ticks;
	public int cooldownTicks;
	public boolean requireSpaceRelease;

	// Active wall geometry & tangential kinematics
	public float wallNormalX;
	public float wallNormalZ;
	public float wallTangentX;
	public float wallTangentZ;
	public int wallSide = 1; // +1 = wall on player's right, -1 = wall on player's left
	public double tangentialSpeed; // blocks/tick
	public double contactX;
	public double contactY;
	public double contactZ;

	// Anti-infinite rule: max 1 Wall-Run per wall normal per flight (reset on ground, Pole, or Cat Hang)
	public boolean hasLastWallNormal;
	public float lastWallNormalX;
	public float lastWallNormalZ;

	// Transient client camera/audio stride pulses (ticks 1, 5, 9) & kick-off event
	public boolean stepPulsePending;
	public int lastStepPulseIndex;
	public boolean kickOffEventPending;

	/**
	 * Resets airborne same-wall lockout when the player lands, grabs a Pole, or enters Cat Hang.
	 */
	public void resetAirborneHistory() {
		this.hasLastWallNormal = false;
		this.lastWallNormalX = 0.0f;
		this.lastWallNormalZ = 0.0f;
	}

	public void reset() {
		this.active = false;
		this.ticks = 0;
		this.cooldownTicks = 0;
		this.requireSpaceRelease = false;
		this.wallNormalX = 0.0f;
		this.wallNormalZ = 0.0f;
		this.wallTangentX = 0.0f;
		this.wallTangentZ = 0.0f;
		this.wallSide = 1;
		this.tangentialSpeed = 0.0;
		this.contactX = 0.0;
		this.contactY = 0.0;
		this.contactZ = 0.0;
		resetAirborneHistory();
		this.stepPulsePending = false;
		this.lastStepPulseIndex = 0;
		this.kickOffEventPending = false;
	}
}
