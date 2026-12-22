package dev.ludoista.parcours.state;

/**
 * Compact, zero-allocation per-player state for the airborne Under-bar / aperture tuck ({@code UNDER})
 * and landing Parkour Roll ({@code ROLL}) maneuvers. Holds primitives only.
 */
public final class RollUnderState {
	// Parkour Roll state
	public boolean rollActive;
	public int rollTicks;
	public int rollArmedTicks;
	public boolean rollArmHoldingForward;
	/** {@code +1} = right-shoulder diagonal roll, {@code -1} = left-shoulder diagonal roll. */
	public int rollSide = 1;
	public float rollDirX;
	public float rollDirZ;
	public float rollSpeedBpt;
	public double rollImpactFallDistance;
	public double peakAirFallDistance;
	public double peakDownwardVy;
	public boolean rollFromDive;
	public boolean rollStartEventPending;

	// Under-bar / aperture tuck state
	public boolean underActive;
	public int underTicks;
	public int underCooldownTicks;
	public float underDirX;
	public float underDirZ;
	public float underSpeedBpt;
	public double underLintelBottomY;
	public double underSillTopY;
	public double underOriginX;
	public double underOriginZ;
	public double underEndDist;
	public double underAnchorX;
	public double underAnchorZ;
	public boolean underHasSill;
	public boolean underStartEventPending;

	public void reset() {
		this.rollActive = false;
		this.rollTicks = 0;
		this.rollArmedTicks = 0;
		this.rollArmHoldingForward = false;
		this.rollSide = 1;
		this.rollDirX = 0.0f;
		this.rollDirZ = 0.0f;
		this.rollSpeedBpt = 0.0f;
		this.rollImpactFallDistance = 0.0;
		this.peakAirFallDistance = 0.0;
		this.peakDownwardVy = 0.0;
		this.rollFromDive = false;
		this.rollStartEventPending = false;

		this.underActive = false;
		this.underTicks = 0;
		this.underCooldownTicks = 0;
		this.underDirX = 0.0f;
		this.underDirZ = 0.0f;
		this.underSpeedBpt = 0.0f;
		this.underLintelBottomY = 0.0;
		this.underSillTopY = 0.0;
		this.underOriginX = 0.0;
		this.underOriginZ = 0.0;
		this.underEndDist = 0.0;
		this.underAnchorX = 0.0;
		this.underAnchorZ = 0.0;
		this.underHasSill = false;
		this.underStartEventPending = false;
	}
}
