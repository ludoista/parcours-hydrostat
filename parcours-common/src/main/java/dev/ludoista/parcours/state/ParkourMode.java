package dev.ludoista.parcours.state;

/**
 * Active high-level parkour maneuver mode shared across physics, networking, and Hydrostat visualization.
 * Ordinals are transmitted over {@code ParkourManeuverSyncPayload} and {@code HydrostatApi#submitParkourManeuver}.
 */
public enum ParkourMode {
	NONE,
	SLIDE,
	ROLL,
	UNDERBAR,
	POLE_SPIN,
	POLE_HOLD,
	CEILING_GRIP,
	WALL_RUN,
	DIVE_VAULT;

	private static final ParkourMode[] VALUES = values();

	public static ParkourMode fromOrdinal(int ordinal) {
		return (ordinal >= 0 && ordinal < VALUES.length) ? VALUES[ordinal] : NONE;
	}
}
