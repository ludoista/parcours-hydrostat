package dev.ludoista.parcours.state;

/**
 * Real parkour vault taxonomy classified automatically from obstacle geometry and approach kinematics.
 * Ordinal values match the primitive contract in {@code HydrostatApi} ({@code 0=NONE..4=KONG}).
 */
public enum VaultType {
	NONE,
	STEP,
	SPEED,
	LAZY,
	KONG;

	private static final VaultType[] VALUES = values();

	public static VaultType fromOrdinal(int ordinal) {
		if (ordinal < 0 || ordinal >= VALUES.length) {
			return NONE;
		}
		return VALUES[ordinal];
	}
}
