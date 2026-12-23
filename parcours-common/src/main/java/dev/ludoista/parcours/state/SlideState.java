package dev.ludoista.parcours.state;

/**
 * Compact, zero-allocation per-player state for the hybrid Shift Slide and continuous slope mechanics.
 * Holds primitives only.
 */
public final class SlideState {
	public boolean active;
	public int commitTicks;
	public int slideTicks;
	public int cooldownTicks;
	/** {@code +1} = right leg tucked in Figure-4, {@code -1} = left leg tucked. */
	public int tuckSide = 1;
	public int nextTuckSide = 1;
	public float dirX;
	public float dirZ;
	/** Current horizontal slide speed in blocks/tick. */
	public float speedBpt;
	/** Signed slope pitch in radians ({@code > 0} = descending slope, {@code < 0} = ascending step). */
	public float slopePitchRad;
	/** {@code true} while actively descending a continuous slope ({@code <= 0.75} blocks). */
	public boolean onDownhillSlope;
	public float lastSurfaceFriction = 0.6f;
	public float lastSyncedPitch;
	public boolean slideStartEventPending;
	public boolean slideStopEventPending;
	public boolean slideJumpEventPending;

	public void reset() {
		this.active = false;
		this.commitTicks = 0;
		this.slideTicks = 0;
		this.cooldownTicks = 0;
		this.tuckSide = 1;
		this.dirX = 0.0f;
		this.dirZ = 0.0f;
		this.speedBpt = 0.0f;
		this.slopePitchRad = 0.0f;
		this.onDownhillSlope = false;
		this.lastSurfaceFriction = 0.6f;
		this.lastSyncedPitch = 0.0f;
		this.slideStartEventPending = false;
		this.slideStopEventPending = false;
		this.slideJumpEventPending = false;
	}
}
