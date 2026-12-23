package dev.ludoista.parcours.state;

/**
 * Compact, zero-allocation per-player state for Airborne Wall Kick (Tic-Tac).
 * Holds primitives only.
 */
public final class WallKickState {
	public int count;
	public int cooldownTicks;
	public float lastNormalX;
	public float lastNormalZ;
	public int legSide = 1;
	public double contactX;
	public double contactY;
	public double contactZ;
	public boolean eventPending;

	public void reset() {
		this.count = 0;
		this.cooldownTicks = 0;
		this.lastNormalX = 0.0f;
		this.lastNormalZ = 0.0f;
		this.legSide = 1;
		this.contactX = 0.0;
		this.contactY = 0.0;
		this.contactZ = 0.0;
		this.eventPending = false;
	}
}
