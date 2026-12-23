package dev.ludoista.parcours.physics.wall;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.VoxelShape;
import dev.ludoista.parcours.physics.VoxelColumnProbe;

/**
 * Zero-allocation airborne wall detector for {@code WALL KICK} (Tic-Tac).
 * Probes solid {@code VoxelShape} faces around the player at torso/knee height
 * ({@code y + 0.40 .. y + 1.50}) within {@code <= 0.65} blocks, rejecting faces matching
 * the previous Wall Kick normal so players cannot climb a single flat wall infinitely.
 */
public final class WallProbe {
	public static final double MAX_WALL_DIST = 0.65;
	public static final double MIN_SCAN_DIST = 0.30;
	public static final double PROBE_LOW_Y_OFFSET = 0.55;
	public static final double PROBE_HIGH_Y_OFFSET = 1.15;
	public static final double SAME_FACE_NORMAL_DOT = 0.75;
	private static final int RADIAL_STEPS = 4;

	private WallProbe() {
	}

	/**
	 * Minimal zero-allocation volume sampler so runtime calls and pure unit tests execute
	 * the exact same Wall Kick geometry.
	 */
	public interface WallVolumeSampler {
		boolean isSolidAt(double wx, double wy, double wz);
	}

	static final class BlockGetterWallSampler implements WallVolumeSampler {
		private final BlockPos.MutableBlockPos pos;
		BlockGetter level;

		BlockGetterWallSampler(BlockPos.MutableBlockPos pos) {
			this.pos = pos;
		}

		@Override
		public boolean isSolidAt(double wx, double wy, double wz) {
			return WallProbe.isSolidAt(this.level, this.pos, wx, wy, wz);
		}
	}

	/**
	 * Pre-allocated result & scratch buffer owned by {@code ParkourState} (zero heap allocation).
	 */
	public static final class Result {
		public boolean found;
		public float wallNormalX;
		public float wallNormalZ;
		public double distToWall;
		public double contactX;
		public double contactY;
		public double contactZ;
		public int kickLegSide = 1; // +1 = right leg against wall, -1 = left leg

		final BlockPos.MutableBlockPos scratchPos = new BlockPos.MutableBlockPos();
		final BlockGetterWallSampler sampler = new BlockGetterWallSampler(this.scratchPos);

		public void clear() {
			this.found = false;
			this.wallNormalX = 0.0f;
			this.wallNormalZ = 0.0f;
			this.distToWall = 0.0;
			this.contactX = 0.0;
			this.contactY = 0.0;
			this.contactZ = 0.0;
			this.kickLegSide = 1;
		}
	}

	/**
	 * Runtime zero-allocation wrapper probing adjacent solid walls for a valid Wall Kick.
	 */
	public static boolean probe(
		BlockGetter level,
		double feetX,
		double feetY,
		double feetZ,
		double lookDirX,
		double lookDirZ,
		int wallKickCount,
		float lastWallNormalX,
		float lastWallNormalZ,
		Result out
	) {
		out.clear();
		if (level == null) {
			return false;
		}
		out.sampler.level = level;
		try {
			return probe(
				out.sampler, feetX, feetY, feetZ, lookDirX, lookDirZ,
				wallKickCount, lastWallNormalX, lastWallNormalZ, out
			);
		} finally {
			out.sampler.level = null;
		}
	}

	/**
	 * Pure deterministic wall probe across cardinal + look-relative directions.
	 * Rejects walls whose outward normal matches {@code lastWallNormal} when {@code wallKickCount > 0}.
	 */
	public static boolean probe(
		WallVolumeSampler sampler,
		double feetX,
		double feetY,
		double feetZ,
		double lookDirX,
		double lookDirZ,
		int wallKickCount,
		float lastWallNormalX,
		float lastWallNormalZ,
		Result out
	) {
		out.clear();
		if (sampler == null) {
			return false;
		}

		double lookLenSq = lookDirX * lookDirX + lookDirZ * lookDirZ;
		double lx = lookLenSq > 1.0e-5 ? lookDirX / Math.sqrt(lookLenSq) : 0.0;
		double lz = lookLenSq > 1.0e-5 ? lookDirZ / Math.sqrt(lookLenSq) : 1.0;
		// Player right vector in Minecraft yaw convention: forward=(-sin,cos), right=(-cos,-sin) = (-lz, lx)
		double rightX = -lz;
		double rightZ = lx;

		double lowY = feetY + PROBE_LOW_Y_OFFSET;
		double highY = feetY + PROBE_HIGH_Y_OFFSET;

		double bestScore = Double.POSITIVE_INFINITY;
		boolean foundAny = false;
		float bestNormalX = 0.0f;
		float bestNormalZ = 0.0f;
		double bestDist = MAX_WALL_DIST;
		double bestContactX = feetX;
		double bestContactZ = feetZ;

		// Check 4 cardinal axes first (cleanest normals on voxel faces) + 4 look-relative directions
		for (int dirIdx = 0; dirIdx < 8; dirIdx++) {
			double rx;
			double rz;
			switch (dirIdx) {
				case 0 -> { rx = 1.0; rz = 0.0; }
				case 1 -> { rx = -1.0; rz = 0.0; }
				case 2 -> { rx = 0.0; rz = 1.0; }
				case 3 -> { rx = 0.0; rz = -1.0; }
				case 4 -> { rx = lx; rz = lz; }
				case 5 -> { rx = rightX; rz = rightZ; }
				case 6 -> { rx = -rightX; rz = -rightZ; }
				default -> { rx = -lx; rz = -lz; }
			}

			double hitDist = Double.NaN;
			double prevDist = MIN_SCAN_DIST;
			for (int s = 0; s < RADIAL_STEPS; s++) {
				double t = (double) s / (double) (RADIAL_STEPS - 1);
				double dist = Mth.lerp(t, MIN_SCAN_DIST, MAX_WALL_DIST);
				double sx = feetX + rx * dist;
				double sz = feetZ + rz * dist;
				if (sampler.isSolidAt(sx, lowY, sz) || sampler.isSolidAt(sx, highY, sz)) {
					// Binary refine contact distance between last clear step and first solid hit
					double lo = s == 0 ? 0.0 : prevDist;
					double hi = dist;
					for (int b = 0; b < 4; b++) {
						double mid = 0.5 * (lo + hi);
						double mx = feetX + rx * mid;
						double mz = feetZ + rz * mid;
						if (sampler.isSolidAt(mx, lowY, mz) || sampler.isSolidAt(mx, highY, mz)) {
							hi = mid;
						} else {
							lo = mid;
						}
					}
					hitDist = hi;
					break;
				}
				prevDist = dist;
			}
			if (Double.isNaN(hitDist)) {
				continue;
			}

			// Outward normal points from wall back toward player (-rayDir for cardinal hits, refined for diagonals)
			double fnX;
			double fnZ;
			boolean usedFallbackNormal = false;
			if (dirIdx < 4) {
				fnX = -rx;
				fnZ = -rz;
			} else {
				double cx = feetX + rx * (hitDist + 0.03);
				double cz = feetZ + rz * (hitDist + 0.03);
				boolean sPosX = sampler.isSolidAt(cx + 0.10, lowY, cz) || sampler.isSolidAt(cx + 0.10, highY, cz);
				boolean sNegX = sampler.isSolidAt(cx - 0.10, lowY, cz) || sampler.isSolidAt(cx - 0.10, highY, cz);
				boolean sPosZ = sampler.isSolidAt(cx, lowY, cz + 0.10) || sampler.isSolidAt(cx, highY, cz + 0.10);
				boolean sNegZ = sampler.isSolidAt(cx, lowY, cz - 0.10) || sampler.isSolidAt(cx, highY, cz - 0.10);
				fnX = (sPosX ? -1.0 : 0.0) + (sNegX ? 1.0 : 0.0);
				fnZ = (sPosZ ? -1.0 : 0.0) + (sNegZ ? 1.0 : 0.0);
				double fnLenSq = fnX * fnX + fnZ * fnZ;
				if (fnLenSq > 1.0e-4) {
					double inv = 1.0 / Math.sqrt(fnLenSq);
					fnX *= inv;
					fnZ *= inv;
				} else {
					// Snap fallback to dominant cardinal axis so thin walls never bypass SAME_FACE_NORMAL_DOT
					if (Math.abs(rx) >= Math.abs(rz)) {
						fnX = rx >= 0.0 ? -1.0 : 1.0;
						fnZ = 0.0;
					} else {
						fnX = 0.0;
						fnZ = rz >= 0.0 ? -1.0 : 1.0;
					}
					usedFallbackNormal = true;
				}
			}

			// Enforce anti-infinite-climb rule: never kick off the same wall face consecutively
			if (wallKickCount > 0) {
				double sameFaceDot = fnX * lastWallNormalX + fnZ * lastWallNormalZ;
				if (sameFaceDot > SAME_FACE_NORMAL_DOT) {
					continue;
				}
				if (usedFallbackNormal && ((-rx) * lastWallNormalX + (-rz) * lastWallNormalZ) > SAME_FACE_NORMAL_DOT) {
					continue;
				}
			}

			// Prefer closer walls (and slightly prefer walls in front/beside the player over directly behind)
			double behindPenalty = (rx * lx + rz * lz) < -0.35 ? 0.12 : 0.0;
			double score = hitDist + behindPenalty;
			if (score < bestScore) {
				bestScore = score;
				foundAny = true;
				bestNormalX = (float) fnX;
				bestNormalZ = (float) fnZ;
				bestDist = hitDist;
				bestContactX = feetX + rx * hitDist;
				bestContactZ = feetZ + rz * hitDist;
			}
		}

		if (!foundAny) {
			return false;
		}

		// Determine which leg is on the wall side: direction to wall is (-bestNormalX, -bestNormalZ)
		double sideDot = (-bestNormalX) * rightX + (-bestNormalZ) * rightZ;
		out.found = true;
		out.wallNormalX = bestNormalX;
		out.wallNormalZ = bestNormalZ;
		out.distToWall = bestDist;
		out.contactX = bestContactX;
		out.contactY = feetY + 0.85;
		out.contactZ = bestContactZ;
		out.kickLegSide = sideDot >= 0.0 ? 1 : -1;
		return true;
	}

	private static boolean isSolidAt(BlockGetter level, BlockPos.MutableBlockPos pos, double wx, double wy, double wz) {
		return VoxelColumnProbe.isPointSolidAt(level, pos, wx, wy, wz);
	}
}
