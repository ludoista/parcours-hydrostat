package dev.ludoista.parcours.physics;

import dev.ludoista.parcours.state.VaultType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Zero-allocation on-demand voxel probe and deterministic vault classifier.
 * Runs exclusively on explicit jump input while moving forward; never predicts or auto-triggers.
 * Measures real obstacle height, approximate face normal & approach alignment, obstacle depth /
 * pass-through drop-off, and distance to face using Minecraft 26.3
 * {@code VoxelShape#max/min(Direction.Axis.Y, localZ, localX)} parameter order.
 */
public final class ObstacleProbe {
	public static final double MIN_SCAN_DIST = 0.18;
	public static final double MAX_SCAN_DIST = 1.58;
	public static final double MIN_OBSTACLE_HEIGHT = 0.55;
	public static final double MAX_OBSTACLE_HEIGHT = 1.55;
	public static final double VANILLA_JUMP_HEIGHT_CAP = 1.05;
	public static final double REQUIRED_COMPACT_CLEARANCE = 0.90;
	public static final double REQUIRED_STANDING_CLEARANCE = 1.80;
	public static final float MIN_SPRINT_SPEED_BPS = 4.6f;

	private static final int FRONT_SCAN_STEPS = 15;
	private static final int BINARY_REFINE_STEPS = 3;
	private static final double DEPTH_MARCH_STEP = 0.35;
	private static final double MAX_DEPTH_MARCH = 2.50;
	private static final double PASS_THROUGH_DROP = 0.45;
	private static final double NORMAL_SAMPLE_EPS = 0.14;

	private ObstacleProbe() {
	}

	/**
	 * Pre-allocated result & scratch buffer owned by {@code ParkourState} (zero heap allocation).
	 */
	public static final class Result {
		public boolean found;
		public VaultType vaultType = VaultType.NONE;
		public double obstacleTopY;
		public double obstacleHeight;
		public double distToFace;
		public double obstacleDepth;
		public double approachDot;
		public float faceNormalX;
		public float faceNormalZ;
		public double anchorX;
		public double anchorY;
		public double anchorZ;
		public boolean passThrough;
		public boolean hasStandingClearance;
		public int handSide = 1;

		final BlockPos.MutableBlockPos scratchPos = new BlockPos.MutableBlockPos();

		public void clear() {
			this.found = false;
			this.vaultType = VaultType.NONE;
			this.obstacleTopY = 0.0;
			this.obstacleHeight = 0.0;
			this.distToFace = 0.0;
			this.obstacleDepth = 0.0;
			this.approachDot = 0.0;
			this.faceNormalX = 0.0f;
			this.faceNormalZ = 0.0f;
			this.anchorX = 0.0;
			this.anchorY = 0.0;
			this.anchorZ = 0.0;
			this.passThrough = false;
			this.hasStandingClearance = false;
			this.handSide = 1;
		}
	}

	/**
	 * Pure deterministic vault classifier from measured geometric and kinematic variables.
	 * Evaluates in strict priority order: global rejections ({@code NONE}) -> {@code KONG} ->
	 * {@code LAZY} -> {@code SPEED} -> {@code STEP} -> {@code NONE}.
	 */
	public static VaultType classifyVault(
		double obstacleHeight,
		double distToFace,
		double obstacleDepth,
		boolean passThrough,
		double approachDot,
		boolean hasCompactClearance,
		boolean sprinting,
		float horizontalSpeed,
		float flow
	) {
		// Global rejections (100% vanilla jump preserved)
		if (!hasCompactClearance) {
			return VaultType.NONE;
		}
		if (obstacleHeight < MIN_OBSTACLE_HEIGHT || obstacleHeight > MAX_OBSTACLE_HEIGHT) {
			return VaultType.NONE;
		}
		boolean runningFast = sprinting && horizontalSpeed >= MIN_SPRINT_SPEED_BPS;
		if (!runningFast && obstacleHeight <= VANILLA_JUMP_HEIGHT_CAP) {
			return VaultType.NONE;
		}
		if (obstacleHeight <= VANILLA_JUMP_HEIGHT_CAP && !passThrough) {
			return VaultType.NONE;
		}

		// 1. KONG (Case A: wide 2-block obstacle; Case B: early dive for reach / future Kong-Pre)
		if (passThrough && runningFast) {
			if (obstacleDepth >= 1.30 && obstacleDepth <= 2.35
				&& approachDot >= 0.80
				&& distToFace >= 0.25 && distToFace <= 1.15) {
				return VaultType.KONG;
			}
			if (obstacleDepth <= 1.25
				&& distToFace >= 0.85 && distToFace <= 1.55
				&& approachDot >= 0.82
				&& flow >= 0.35f) {
				return VaultType.KONG;
			}
		}

		// 2. LAZY (oblique/diagonal cut over thin obstacle)
		if (passThrough && obstacleDepth <= 1.25
			&& approachDot >= 0.32 && approachDot <= 0.78
			&& distToFace >= 0.20 && distToFace <= 0.85
			&& (sprinting || horizontalSpeed >= MIN_SPRINT_SPEED_BPS)) {
			return VaultType.LAZY;
		}

		// 3. SPEED (frontal high-flow skim over thin obstacle)
		if (passThrough && obstacleDepth <= 1.25
			&& approachDot >= 0.78
			&& distToFace >= 0.20 && distToFace <= 0.80
			&& sprinting
			&& flow >= 0.25f) {
			return VaultType.SPEED;
		}

		// 4. STEP (Case A: tall barrier 1.06..1.55 with solid ground behind; Case B: low-flow thin barrier)
		if (!passThrough
			&& obstacleHeight >= 1.06 && obstacleHeight <= MAX_OBSTACLE_HEIGHT
			&& approachDot >= 0.65
			&& distToFace >= 0.20 && distToFace <= 0.80) {
			return VaultType.STEP;
		}
		if (passThrough && obstacleDepth <= 1.25
			&& approachDot >= 0.65
			&& distToFace >= 0.20 && distToFace <= 0.80
			&& sprinting
			&& flow < 0.25f) {
			return VaultType.STEP;
		}

		return VaultType.NONE;
	}

	/**
	 * Computes the inner hand side ({@code -1} left, {@code +1} right) closest to the obstacle face
	 * for a {@link VaultType#LAZY} vault via the cross product {@code moveDir × (-faceNormal)}.
	 */
	public static int resolveLazyInnerHand(
		double moveDirX,
		double moveDirZ,
		double faceNormalX,
		double faceNormalZ
	) {
		double inwardX = -faceNormalX;
		double inwardZ = -faceNormalZ;
		double crossY = moveDirX * inwardZ - moveDirZ * inwardX;
		return crossY >= 0.0 ? 1 : -1;
	}

	/**
	 * Probes ahead of {@code (feetX, feetY, feetZ)} along horizontal direction {@code (dirX, dirZ)}
	 * and classifies the vault into {@link VaultType}.
	 *
	 * @return {@code true} if a valid vault ({@code vaultType != NONE}) was classified
	 */
	public static boolean probe(
		BlockGetter level,
		double feetX,
		double feetY,
		double feetZ,
		double dirX,
		double dirZ,
		int preferredHandSide,
		boolean sprinting,
		float horizontalSpeed,
		float flow,
		Result out
	) {
		out.clear();
		if (level == null) {
			return false;
		}
		double dirLenSq = dirX * dirX + dirZ * dirZ;
		if (dirLenSq < 1.0e-5) {
			return false;
		}
		double invLen = 1.0 / Math.sqrt(dirLenSq);
		double nx = dirX * invLen;
		double nz = dirZ * invLen;
		// Right-hand perpendicular vector in world XZ (matches (-nz, nx) for Y-up right-handed basis)
		double rightX = -nz;
		double rightZ = nx;

		BlockPos.MutableBlockPos pos = out.scratchPos;
		double prevDist = 0.0;
		double hitDist = Double.NaN;
		double hitTopY = Double.NaN;

		for (int i = 0; i < FRONT_SCAN_STEPS; i++) {
			double t = (double) i / (double) (FRONT_SCAN_STEPS - 1);
			double dist = Mth.lerp(t, MIN_SCAN_DIST, MAX_SCAN_DIST);
			double sx = feetX + nx * dist;
			double sz = feetZ + nz * dist;

			double topY = sampleColumnTopY(level, pos, sx, feetY, sz, feetY + MAX_OBSTACLE_HEIGHT + 0.05);
			if (Double.isNaN(topY)) {
				prevDist = dist;
				continue;
			}

			double height = topY - feetY;
			if (height < MIN_OBSTACLE_HEIGHT) {
				prevDist = dist;
				continue;
			}
			if (height > MAX_OBSTACLE_HEIGHT) {
				// Tall wall (> 1.55) blocks our path: abort immediately so we never probe through walls
				return false;
			}
			hitDist = dist;
			hitTopY = topY;
			break;
		}
		if (Double.isNaN(hitDist)) {
			return false;
		}

		// 1. Refine front face distance via 3-step binary search between prevDist and hitDist
		double lo = prevDist;
		double hi = hitDist;
		double refinedTopY = hitTopY;
		for (int b = 0; b < BINARY_REFINE_STEPS; b++) {
			double mid = 0.5 * (lo + hi);
			double mx = feetX + nx * mid;
			double mz = feetZ + nz * mid;
			double midTop = sampleColumnTopY(level, pos, mx, feetY, mz, feetY + MAX_OBSTACLE_HEIGHT + 0.05);
			if (!Double.isNaN(midTop) && (midTop - feetY) >= MIN_OBSTACLE_HEIGHT && (midTop - feetY) <= MAX_OBSTACLE_HEIGHT) {
				hi = mid;
				refinedTopY = midTop;
			} else {
				lo = mid;
			}
		}

		double distToFace = hi;
		double obstacleTopY = refinedTopY;
		double obstacleHeight = obstacleTopY - feetY;
		double faceX = feetX + nx * distToFace;
		double faceZ = feetZ + nz * distToFace;

		// 2. Verify minimum COMPACT overhead clearance (>= 0.90 blocks) above obstacleTopY
		boolean compactClear = hasClearance(level, pos, faceX + nx * 0.08, obstacleTopY, faceZ + nz * 0.08, rightX, rightZ, REQUIRED_COMPACT_CLEARANCE);
		if (!compactClear) {
			return false;
		}

		// 3. Estimate outward horizontal face normal & approach alignment
		double interiorX = faceX + nx * 0.04;
		double interiorZ = faceZ + nz * 0.04;
		boolean solidPosX = isObstacleSolidAt(level, pos, interiorX + NORMAL_SAMPLE_EPS, interiorZ, feetY, obstacleTopY);
		boolean solidNegX = isObstacleSolidAt(level, pos, interiorX - NORMAL_SAMPLE_EPS, interiorZ, feetY, obstacleTopY);
		boolean solidPosZ = isObstacleSolidAt(level, pos, interiorX, interiorZ + NORMAL_SAMPLE_EPS, feetY, obstacleTopY);
		boolean solidNegZ = isObstacleSolidAt(level, pos, interiorX, interiorZ - NORMAL_SAMPLE_EPS, feetY, obstacleTopY);

		double fnX = (solidPosX ? -1.0 : 0.0) + (solidNegX ? 1.0 : 0.0);
		double fnZ = (solidPosZ ? -1.0 : 0.0) + (solidNegZ ? 1.0 : 0.0);
		double fnLenSq = fnX * fnX + fnZ * fnZ;
		if (fnLenSq > 1.0e-5) {
			double invFn = 1.0 / Math.sqrt(fnLenSq);
			fnX *= invFn;
			fnZ *= invFn;
		} else {
			// Symmetric narrow post/pillar: treat as purely frontal
			fnX = -nx;
			fnZ = -nz;
		}

		double approachDot = nx * (-fnX) + nz * (-fnZ);
		if (approachDot < 0.05) {
			fnX = -nx;
			fnZ = -nz;
			approachDot = 1.0;
		}

		double inwardX = -fnX;
		double inwardZ = -fnZ;

		// 4. March discrete steps (~0.35 blocks up to 2.50) along inward normal to measure depth & passThrough
		boolean passThrough = false;
		double obstacleDepth = MAX_DEPTH_MARCH;
		double prevMarch = 0.0;
		for (double d = DEPTH_MARCH_STEP; d <= MAX_DEPTH_MARCH + 1.0e-4; d += DEPTH_MARCH_STEP) {
			double sampleDist = Math.min(d, MAX_DEPTH_MARCH);
			double px = faceX + inwardX * sampleDist;
			double pz = faceZ + inwardZ * sampleDist;

			// Check for a taller wall blocking overhead on top of the obstacle
			if (!isVerticalBandClear(level, pos, px, obstacleTopY + 0.05, obstacleTopY + REQUIRED_COMPACT_CLEARANCE, pz)) {
				passThrough = false;
				obstacleDepth = sampleDist;
				break;
			}

			double behindTop = sampleColumnTopY(level, pos, px, feetY - 1.0, pz, obstacleTopY + 0.25);
			if (Double.isNaN(behindTop) || (obstacleTopY - behindTop) >= PASS_THROUGH_DROP) {
				// Refine exact drop-off distance between prevMarch and sampleDist
				double dLo = prevMarch;
				double dHi = sampleDist;
				for (int b = 0; b < 2; b++) {
					double dMid = 0.5 * (dLo + dHi);
					double mx = faceX + inwardX * dMid;
					double mz = faceZ + inwardZ * dMid;
					double midTop = sampleColumnTopY(level, pos, mx, feetY - 1.0, mz, obstacleTopY + 0.25);
					if (Double.isNaN(midTop) || (obstacleTopY - midTop) >= PASS_THROUGH_DROP) {
						dHi = dMid;
					} else {
						dLo = dMid;
					}
				}
				obstacleDepth = dHi;
				// Ensure clearance right past the far edge so we don't vault directly into a wall
				double exitX = faceX + inwardX * (obstacleDepth + 0.18);
				double exitZ = faceZ + inwardZ * (obstacleDepth + 0.18);
				passThrough = hasClearance(level, pos, exitX, obstacleTopY, exitZ, rightX, rightZ, REQUIRED_COMPACT_CLEARANCE);
				break;
			}
			prevMarch = sampleDist;
		}

		// 5. Classify vault type deterministically
		VaultType vaultType = classifyVault(
			obstacleHeight,
			distToFace,
			obstacleDepth,
			passThrough,
			approachDot,
			compactClear,
			sprinting,
			horizontalSpeed,
			flow
		);
		if (vaultType == VaultType.NONE) {
			// Frontmost obstacle is not vaultable (e.g. 1-block platform or walking): let vanilla jump run
			return false;
		}

		// 6. Determine hand side and world-space anchor on real VoxelShape
		int handSide;
		if (vaultType == VaultType.KONG) {
			handSide = 0; // Bilateral symmetric two-hand plant
		} else if (vaultType == VaultType.LAZY) {
			handSide = resolveLazyInnerHand(nx, nz, fnX, fnZ);
		} else {
			handSide = preferredHandSide < 0 ? -1 : 1;
		}

		double ax = faceX + inwardX * 0.08;
		double az = faceZ + inwardZ * 0.08;
		double anchorTopY = obstacleTopY;
		if (handSide != 0) {
			double latOffset = handSide * 0.22;
			double candX = ax + rightX * latOffset;
			double candZ = az + rightZ * latOffset;
			double sideTopY = sampleColumnTopY(level, pos, candX, feetY, candZ, obstacleTopY + 0.15);
			if (!Double.isNaN(sideTopY) && Math.abs(sideTopY - obstacleTopY) <= 0.25) {
				ax = candX;
				az = candZ;
				anchorTopY = sideTopY;
			}
		}

		boolean standingClear = hasClearance(
			level, pos, faceX + inwardX * 0.15, obstacleTopY, faceZ + inwardZ * 0.15, rightX, rightZ, REQUIRED_STANDING_CLEARANCE
		);

		out.found = true;
		out.vaultType = vaultType;
		out.obstacleTopY = obstacleTopY;
		out.obstacleHeight = obstacleHeight;
		out.distToFace = distToFace;
		out.obstacleDepth = obstacleDepth;
		out.approachDot = approachDot;
		out.faceNormalX = (float) fnX;
		out.faceNormalZ = (float) fnZ;
		out.anchorX = ax;
		out.anchorY = anchorTopY;
		out.anchorZ = az;
		out.passThrough = passThrough;
		out.hasStandingClearance = standingClear;
		out.handSide = handSide;
		return true;
	}

	private static boolean isObstacleSolidAt(
		BlockGetter level,
		BlockPos.MutableBlockPos pos,
		double wx,
		double wz,
		double feetY,
		double obstacleTopY
	) {
		double top = sampleColumnTopY(level, pos, wx, feetY, wz, obstacleTopY + 0.20);
		return !Double.isNaN(top) && top >= obstacleTopY - 0.35;
	}

	/**
	 * Finds the highest solid collision top Y at {@code (wx, wz)} between {@code minY} and {@code searchCeilingY}.
	 * Returns {@code Double.NaN} if no solid surface exists in that vertical band.
	 */
	private static double sampleColumnTopY(
		BlockGetter level,
		BlockPos.MutableBlockPos pos,
		double wx,
		double minY,
		double wz,
		double searchCeilingY
	) {
		int bx = Mth.floor(wx);
		int bz = Mth.floor(wz);
		double localX = wx - bx;
		double localZ = wz - bz;
		int minBy = Mth.floor(minY);
		int maxBy = Mth.floor(searchCeilingY);

		double bestTopY = Double.NaN;
		for (int by = maxBy; by >= minBy; by--) {
			pos.set(bx, by, bz);
			BlockState state = level.getBlockState(pos);
			if (state.isAir()) {
				continue;
			}
			VoxelShape shape = state.getCollisionShape(level, pos);
			if (shape.isEmpty()) {
				continue;
			}
			// Minecraft 26.3 AxisCycle order: Direction.Axis.Y -> d1 = localZ, d2 = localX
			double localTop = shape.max(Direction.Axis.Y, localZ, localX);
			if (localTop == Double.NEGATIVE_INFINITY) {
				continue;
			}
			double worldTop = by + localTop;
			if (worldTop >= minY - 0.05 && worldTop <= searchCeilingY + 0.05) {
				if (Double.isNaN(bestTopY) || worldTop > bestTopY) {
					bestTopY = worldTop;
				}
				break;
			}
		}
		return bestTopY;
	}

	private static boolean hasClearance(
		BlockGetter level,
		BlockPos.MutableBlockPos pos,
		double wx,
		double surfaceY,
		double wz,
		double rightX,
		double rightZ,
		double requiredHeight
	) {
		return isVerticalBandClear(level, pos, wx, surfaceY + 0.04, surfaceY + requiredHeight, wz)
			&& isVerticalBandClear(level, pos, wx + rightX * 0.18, surfaceY + 0.04, surfaceY + requiredHeight, wz + rightZ * 0.18)
			&& isVerticalBandClear(level, pos, wx - rightX * 0.18, surfaceY + 0.04, surfaceY + requiredHeight, wz - rightZ * 0.18);
	}

	private static boolean isVerticalBandClear(
		BlockGetter level,
		BlockPos.MutableBlockPos pos,
		double wx,
		double bandMinY,
		double bandMaxY,
		double wz
	) {
		int bx = Mth.floor(wx);
		int bz = Mth.floor(wz);
		double localX = wx - bx;
		double localZ = wz - bz;
		int minBy = Mth.floor(bandMinY);
		int maxBy = Mth.floor(bandMaxY);

		for (int by = minBy; by <= maxBy; by++) {
			pos.set(bx, by, bz);
			BlockState state = level.getBlockState(pos);
			if (state.isAir()) {
				continue;
			}
			VoxelShape shape = state.getCollisionShape(level, pos);
			if (shape.isEmpty()) {
				continue;
			}
			double localMin = shape.min(Direction.Axis.Y, localZ, localX);
			double localMax = shape.max(Direction.Axis.Y, localZ, localX);
			if (localMin == Double.POSITIVE_INFINITY || localMax == Double.NEGATIVE_INFINITY) {
				continue;
			}
			double worldMin = by + localMin;
			double worldMax = by + localMax;
			if (worldMax > bandMinY && worldMin < bandMaxY) {
				return false;
			}
		}
		return true;
	}
}
