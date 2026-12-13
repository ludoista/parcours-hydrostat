package dev.ludoista.parcours.physics;

/**
 * Pure zero-allocation 2D horizontal vector math helpers shared across Parcours physics solvers and probes.
 */
public final class ParkourMath2D {
	private static final double EPS = 1.0e-5;

	private ParkourMath2D() {
	}

	/**
	 * Normalizes {@code (x, z)} into {@code out[0..1]}, falling back to {@code (fallbackX, fallbackZ)}
	 * when the input length is near zero.
	 */
	public static void normalizeOrDefault(double x, double z, double fallbackX, double fallbackZ, double[] out) {
		double len = Math.hypot(x, z);
		if (len > EPS) {
			out[0] = x / len;
			out[1] = z / len;
		} else {
			out[0] = fallbackX;
			out[1] = fallbackZ;
		}
	}

	/**
	 * Computes unit tangent {@code wallRight = (+fnZ, -fnX)} pointing right when facing into the wall
	 * ({@code -faceNormal}). Returns {@code false} if the normal is degenerate.
	 */
	public static boolean wallRight(double fnX, double fnZ, double[] out) {
		double lenSq = fnX * fnX + fnZ * fnZ;
		if (lenSq < 1.0e-4) {
			return false;
		}
		double inv = 1.0 / Math.sqrt(lenSq);
		out[0] = fnZ * inv;
		out[1] = -fnX * inv;
		return true;
	}

	/**
	 * Enforces a minimum outward component {@code minOutDot} along unit normal {@code (fnX, fnZ)}
	 * on a unit direction {@code (dirX, dirZ)}, writing the re-normalized result into {@code out[0..1]}.
	 */
	public static void clampOutwardDirection(
		double dirX,
		double dirZ,
		double fnX,
		double fnZ,
		double minOutDot,
		double[] out
	) {
		double outDot = dirX * fnX + dirZ * fnZ;
		if (outDot < minOutDot) {
			dirX += fnX * (minOutDot - outDot);
			dirZ += fnZ * (minOutDot - outDot);
		}
		normalizeOrDefault(dirX, dirZ, fnX, fnZ, out);
	}
}
