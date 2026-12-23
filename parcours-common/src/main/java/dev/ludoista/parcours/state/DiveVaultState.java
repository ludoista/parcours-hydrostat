package dev.ludoista.parcours.state;

/**
 * Compact, zero-allocation per-player state for precision 1-block window Dive-Vault ({@code DIVE_VAULT})
 * and post-dive angular commitment ({@code diveCommitted -> Dive Roll / Pitch-Debt Stumble}).
 * Holds primitives only.
 */
public final class DiveVaultState {
	public boolean active;
	public int diveTicks;
	public int cooldownTicks;

	/** True after a precision Dive-Vault until landing, aerial chain (Cat/WallKick/Pole/WallRun/Under), or timeout. */
	public boolean diveCommitted;
	public int diveCommitAirTicks;

	public float dirX;
	public float dirZ;
	public float diveSpeedBpt;
	/** {@code +1} = right-shoulder lead, {@code -1} = left-shoulder lead. */
	public int dominantSide = 1;

	public double originX;
	public double originZ;
	public double diveSillTopY;
	public double diveLintelBottomY;
	public double diveEndDist;
	public double anchorX;
	public double anchorY;
	public double anchorZ;

	public boolean diveStartEventPending;
	public boolean stumbleEventPending;

	public void clearCommitment() {
		this.diveCommitted = false;
		this.diveCommitAirTicks = 0;
	}

	public void reset() {
		this.active = false;
		this.diveTicks = 0;
		this.cooldownTicks = 0;
		this.diveCommitted = false;
		this.diveCommitAirTicks = 0;
		this.dirX = 0.0f;
		this.dirZ = 0.0f;
		this.diveSpeedBpt = 0.0f;
		this.dominantSide = 1;
		this.originX = 0.0;
		this.originZ = 0.0;
		this.diveSillTopY = 0.0;
		this.diveLintelBottomY = 0.0;
		this.diveEndDist = 0.0;
		this.anchorX = 0.0;
		this.anchorY = 0.0;
		this.anchorZ = 0.0;
		this.diveStartEventPending = false;
		this.stumbleEventPending = false;
	}
}
