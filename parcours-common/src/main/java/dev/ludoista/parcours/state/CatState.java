package dev.ludoista.parcours.state;

/**
 * Cat Hang / Cat Leap / Climb-Up state machine.
 * Ordinal values match {@code HydrostatApi#submitWallHangState} ({@code 0=NONE, 1=HANGING, 2=CLIMBING}).
 */
public enum CatState {
	NONE,
	HANGING,
	CLIMBING;

	private static final CatState[] VALUES = values();

	public static CatState fromOrdinal(int ordinal) {
		if (ordinal < 0 || ordinal >= VALUES.length) {
			return NONE;
		}
		return VALUES[ordinal];
	}
}
