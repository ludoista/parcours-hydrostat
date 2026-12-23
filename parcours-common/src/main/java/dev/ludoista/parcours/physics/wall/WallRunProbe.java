package dev.ludoista.parcours.physics.wall;

import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.BlockGetter;
import dev.ludoista.parcours.physics.VoxelColumnProbe;

/**
 * Zero-allocation lateral wall detector for biomechanical Horizontal Wall-Run.
 * Validates continuous solid wall support at hip ({@code y + 0.45}) and chest ({@code y + 1.25})
 * within {@code <= 0.48} blocks of the player's {@code AABB} side, enforces the oblique approach
 * angle window ({@code [12°, 44°]}), and rejects the same wall normal within a single flight.
 */
public final class WallRunProbe {
	public static final double PLAYER_HALF_WIDTH = 0.30;
	public static final double MAX_LATERAL_GAP = 0.48;
	public static final double MAX_CENTER_DIST = PLAYER_HALF_WIDTH + MAX_LATERAL_GAP; // 0.78 blocks
	public static final double MIN_SCAN_DIST = 0.28;
	public static final double PROBE_HIP_Y_OFFSET = 0.45;
	public static final double PROBE_CHEST_Y_OFFSET = 1.25;
	public static final double MIN_APPROACH_ANGLE_DEG = 12.0;
	public static final double MAX_APPROACH_ANGLE_DEG = 44.0;
	public static final double SAME_WALL_NORMAL_DOT = 0.35;
	private static final int RADIAL_STEPS = 5;

	private WallRunProbe() {
	}

	/** Pre-allocated result & scratch buffer owned by {@code ParkourState} (zero heap allocation). */
	public static final class Result {
		public boolean found;
		public float wallNormalX, wallNormalZ, wallTangentX, wallTangentZ;
		public int wallSide = 1; // +1 = right wall, -1 = left wall
		public double distToWall, contactX, contactY, contactZ;

		final BlockPos.MutableBlockPos scratchPos = new BlockPos.MutableBlockPos();
		final WallProbe.BlockGetterWallSampler sampler = new WallProbe.BlockGetterWallSampler(this.scratchPos);

		public void clear() {
			this.found = false;
			this.wallNormalX = this.wallNormalZ = this.wallTangentX = this.wallTangentZ = 0.0f;
			this.wallSide = 1;
			this.distToWall = this.contactX = this.contactY = this.contactZ = 0.0;
		}
	}

	/** Returns {@code true} iff the inward approach angle to the wall tangent plane is within {@code [12°, 44°]}. */
	public static boolean isValidApproachAngle(double moveDirX, double moveDirZ, float wallNormalX, float wallNormalZ) {
		double moveLenSq = moveDirX * moveDirX + moveDirZ * moveDirZ;
		double normLenSq = wallNormalX * wallNormalX + wallNormalZ * wallNormalZ;
		if (moveLenSq < 1.0e-6 || normLenSq < 1.0e-6) {
			return false;
		}
		double invMove = 1.0 / Math.sqrt(moveLenSq), invNorm = 1.0 / Math.sqrt(normLenSq);
		double inward = -((moveDirX * invMove) * (wallNormalX * invNorm) + (moveDirZ * invMove) * (wallNormalZ * invNorm));
		if (inward <= 0.0 || inward >= 1.0) {
			return false;
		}
		double angleDeg = Math.toDegrees(Math.asin(Mth.clamp(inward, -1.0, 1.0)));
		return angleDeg >= MIN_APPROACH_ANGLE_DEG && angleDeg <= MAX_APPROACH_ANGLE_DEG;
	}

	/** Pure anti-infinite normal check: allows a second Wall-Run in flight only on a different wall face. */
	public static boolean isWallNormalAllowed(
		boolean hasLastWallNormal, float lastNormalX, float lastNormalZ, float candNormalX, float candNormalZ
	) {
		return !hasLastWallNormal || (candNormalX * lastNormalX + candNormalZ * lastNormalZ) < SAME_WALL_NORMAL_DOT;
	}

	/** Runtime zero-allocation wrapper probing for a valid Horizontal Wall-Run entry face. */
	public static boolean probe(
		BlockGetter level, double feetX, double feetY, double feetZ,
		double moveDirX, double moveDirZ, boolean hasLastWallNormal, float lastNormalX, float lastNormalZ, Result out
	) {
		out.clear();
		if (level == null) {
			return false;
		}
		out.sampler.level = level;
		try {
			return probe(out.sampler, feetX, feetY, feetZ, moveDirX, moveDirZ, hasLastWallNormal, lastNormalX, lastNormalZ, out);
		} finally {
			out.sampler.level = null;
		}
	}

	/** Pure deterministic lateral wall probe across the 4 cardinal voxel faces. */
	public static boolean probe(
		WallProbe.WallVolumeSampler sampler, double feetX, double feetY, double feetZ,
		double moveDirX, double moveDirZ, boolean hasLastWallNormal, float lastNormalX, float lastNormalZ, Result out
	) {
		out.clear();
		double moveLenSq = moveDirX * moveDirX + moveDirZ * moveDirZ;
		if (sampler == null || moveLenSq < 1.0e-6) {
			return false;
		}
		double invMove = 1.0 / Math.sqrt(moveLenSq);
		double mx = moveDirX * invMove, mz = moveDirZ * invMove;
		double hipY = feetY + PROBE_HIP_Y_OFFSET, chestY = feetY + PROBE_CHEST_Y_OFFSET;
		double bestDist = Double.POSITIVE_INFINITY;

		for (int dirIdx = 0; dirIdx < 4; dirIdx++) {
			float rx = dirIdx == 0 ? 1.0f : (dirIdx == 1 ? -1.0f : 0.0f);
			float rz = dirIdx == 2 ? 1.0f : (dirIdx == 3 ? -1.0f : 0.0f);
			float fnX = -rx, fnZ = -rz;
			if (!isWallNormalAllowed(hasLastWallNormal, lastNormalX, lastNormalZ, fnX, fnZ)
				|| !isValidApproachAngle(mx, mz, fnX, fnZ)) {
				continue;
			}
			double hitDist = scanWallColumn(sampler, feetX, hipY, chestY, feetZ, rx, rz, MAX_CENTER_DIST);
			if (Double.isNaN(hitDist) || hitDist >= bestDist) {
				continue;
			}
			double dotN = mx * fnX + mz * fnZ;
			double tx = mx - dotN * fnX, tz = mz - dotN * fnZ;
			double tLen = Math.hypot(tx, tz);
			if (tLen < 1.0e-4) {
				continue;
			}
			tx /= tLen;
			tz /= tLen;
			double aheadX = feetX + tx * 0.25 + rx * (hitDist + 0.04);
			double aheadZ = feetZ + tz * 0.25 + rz * (hitDist + 0.04);
			if (!sampler.isSolidAt(aheadX, hipY, aheadZ) || !sampler.isSolidAt(aheadX, chestY, aheadZ)) {
				continue;
			}
			bestDist = hitDist;
			out.found = true;
			out.wallNormalX = fnX;
			out.wallNormalZ = fnZ;
			out.wallTangentX = (float) tx;
			out.wallTangentZ = (float) tz;
			out.wallSide = (fnX * tz - fnZ * tx) >= 0.0 ? 1 : -1;
			out.distToWall = hitDist;
			out.contactX = feetX + rx * hitDist;
			out.contactY = feetY + 0.85;
			out.contactZ = feetZ + rz * hitDist;
		}
		return out.found;
	}

	/** Verifies that continuous hip + chest wall support still exists along {@code -wallNormal}. */
	public static boolean hasWallSupport(
		BlockGetter level, BlockPos.MutableBlockPos scratchPos,
		double feetX, double feetY, double feetZ, float wallNormalX, float wallNormalZ
	) {
		if (level == null) {
			return false;
		}
		double hipY = feetY + PROBE_HIP_Y_OFFSET, chestY = feetY + PROBE_CHEST_Y_OFFSET;
		double rx = -wallNormalX, rz = -wallNormalZ, maxDist = MAX_CENTER_DIST + 0.08;
		for (int s = 0; s < RADIAL_STEPS; s++) {
			double dist = Mth.lerp((double) s / (double) (RADIAL_STEPS - 1), MIN_SCAN_DIST, maxDist);
			double sx = feetX + rx * dist, sz = feetZ + rz * dist;
			if (VoxelColumnProbe.isPointSolidAt(level, scratchPos, sx, hipY, sz)
				&& VoxelColumnProbe.isPointSolidAt(level, scratchPos, sx, chestY, sz)) {
				return true;
			}
		}
		return false;
	}

	private static double scanWallColumn(
		WallProbe.WallVolumeSampler sampler, double feetX, double hipY, double chestY,
		double feetZ, double rx, double rz, double maxDist
	) {
		double prevDist = MIN_SCAN_DIST;
		for (int s = 0; s < RADIAL_STEPS; s++) {
			double dist = Mth.lerp((double) s / (double) (RADIAL_STEPS - 1), MIN_SCAN_DIST, maxDist);
			double sx = feetX + rx * dist, sz = feetZ + rz * dist;
			if (sampler.isSolidAt(sx, hipY, sz) && sampler.isSolidAt(sx, chestY, sz)) {
				double lo = s == 0 ? 0.0 : prevDist, hi = dist;
				for (int b = 0; b < 4; b++) {
					double mid = 0.5 * (lo + hi);
					if (sampler.isSolidAt(feetX + rx * mid, hipY, feetZ + rz * mid)
						&& sampler.isSolidAt(feetX + rx * mid, chestY, feetZ + rz * mid)) {
						hi = mid;
					} else {
						lo = mid;
					}
				}
				return hi;
			}
			prevDist = dist;
		}
		return Double.NaN;
	}
}
