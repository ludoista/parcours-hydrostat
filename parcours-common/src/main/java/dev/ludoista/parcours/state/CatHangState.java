package dev.ludoista.parcours.state;

/**
 * Compact, zero-allocation per-player state for Cat Hang, Cat Leap, Climb-Up, Ledge Traverse,
 * corner turning, and Cat-to-Cat origin-wall anti-regrab guard.
 */
public final class CatHangState {
	public CatState state = CatState.NONE;
	public int cooldownTicks;
	public int climbTicks;
	public boolean requireSpaceRelease;
	public boolean requireBackwardRelease;
	public int sneakDropArmedTicks;
	public int sneakDropWindowTicks;
	public boolean climbForwardIntent;
	public double ledgeAnchorX;
	public double ledgeAnchorY;
	public double ledgeAnchorZ;
	public double ledgeTopY;
	public double hangX;
	public double hangY;
	public double hangZ;
	public float wallNormalX;
	public float wallNormalZ;
	public float impactIntensity;
	public float elasticDropOffset;
	public int elasticTicks;
	public boolean standingClearance;
	public float traverseInput;
	public float traverseSpeed;
	public float traverseDistance;
	public float lastSoundDistance;
	public boolean traverseSoundAlt;
	public float lastSentTraverseInput;
	public float lastSyncedTraverseSpeed;
	public int traverseSyncTicks;

	// Smooth corner turning during Ledge Traverse (outer & inner corners, 4-5 ticks)
	public final CornerTurnState corner = new CornerTurnState();

	// Cat-to-Cat origin-wall anti-regrab guard (blocks re-grabbing origin face while allowing opposite wall)
	public int ignoreWallTicks;
	public float ignoreWallNormalX;
	public float ignoreWallNormalZ;
	public int ignoreBlockX;
	public int ignoreBlockZ;

	public void reset() {
		this.state = CatState.NONE;
		this.cooldownTicks = 0;
		this.climbTicks = 0;
		this.requireSpaceRelease = false;
		this.requireBackwardRelease = false;
		this.sneakDropArmedTicks = 0;
		this.sneakDropWindowTicks = 0;
		this.climbForwardIntent = false;
		this.ledgeAnchorX = 0.0;
		this.ledgeAnchorY = 0.0;
		this.ledgeAnchorZ = 0.0;
		this.ledgeTopY = 0.0;
		this.hangX = 0.0;
		this.hangY = 0.0;
		this.hangZ = 0.0;
		this.wallNormalX = 0.0f;
		this.wallNormalZ = 0.0f;
		this.impactIntensity = 0.0f;
		this.elasticDropOffset = 0.0f;
		this.elasticTicks = 0;
		this.standingClearance = false;
		this.traverseInput = 0.0f;
		this.traverseSpeed = 0.0f;
		this.traverseDistance = 0.0f;
		this.lastSoundDistance = 0.0f;
		this.traverseSoundAlt = false;
		this.lastSentTraverseInput = 0.0f;
		this.lastSyncedTraverseSpeed = 0.0f;
		this.traverseSyncTicks = 0;
		this.corner.reset();
		this.ignoreWallTicks = 0;
		this.ignoreWallNormalX = 0.0f;
		this.ignoreWallNormalZ = 0.0f;
		this.ignoreBlockX = 0;
		this.ignoreBlockZ = 0;
	}
}
