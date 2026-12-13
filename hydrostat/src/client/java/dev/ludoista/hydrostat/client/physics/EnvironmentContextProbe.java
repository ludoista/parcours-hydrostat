package dev.ludoista.hydrostat.client.physics;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Zero-allocation 3D spatial contact, clearance, and rigid-body repulsion probe.
 * Computes continuous wall distances and exact 3D contact coordinates, head/shoulder repulsion
 * distances, predictive overhead ceiling clearance, 4-way precipice drop depths, airborne ground
 * proximity, and fast point-in-voxel collision checks for limb anti-clipping.
 */
public final class EnvironmentContextProbe {
	private static final double WALL_MIN_DIST = 0.28;
	private static final double WALL_MAX_DIST = 0.88;
	private static final int WALL_RAY_STEPS = 7;
	private static final double WALL_HIGH_PROBE_Y = 1.24;
	private static final double WALL_MID_PROBE_Y = 0.96;

	private static final double HEAD_REPULSE_Y = 1.56;
	private static final double HEAD_MIN_DIST = 0.22;
	private static final double HEAD_MAX_DIST = 0.50;
	private static final int HEAD_RAY_STEPS = 5;

	private static final double CEILING_MIN_CLEARANCE = 1.60;
	private static final double CEILING_TIGHT_CLEARANCE = 1.86;
	private static final double CEILING_MAX_CLEARANCE = 2.42;

	private static final double LEDGE_FRONT_OFFSET = 0.56;
	private static final double LEDGE_BACK_OFFSET = 0.48;
	private static final double LEDGE_SIDE_OFFSET = 0.40;
	private static final double MAX_DROP_SCAN = 3.25;
	private static final double MAX_AIR_GROUND_SCAN = 4.50;

	private static final double LOCAL_COORD_EPSILON = 1.0e-4;
	private static final double POS_QUANT_SCALE = 12.0;
	private static final float YAW_QUANT_DEG = 5.0f;
	private static final long CACHE_REFRESH_FRAMES = 4L;

	private final HorizontalBasis basis = new HorizontalBasis();

	private final BlockPos.MutableBlockPos mutablePos = new BlockPos.MutableBlockPos();

	private int lastQx = Integer.MIN_VALUE;
	private int lastQy = Integer.MIN_VALUE;
	private int lastQz = Integer.MIN_VALUE;
	private int lastQYaw = Integer.MIN_VALUE;
	private long lastProbeFrame = -1000L;

	public boolean hasRightWall;
	public float rightWallDist = 10.0f;
	public float rightWallProximity;
	public double rightWallHitX;
	public double rightWallHitY;
	public double rightWallHitZ;

	public boolean hasLeftWall;
	public float leftWallDist = 10.0f;
	public float leftWallProximity;
	public double leftWallHitX;
	public double leftWallHitY;
	public double leftWallHitZ;

	public boolean hasFrontWall;
	public float frontWallDist = 10.0f;
	public float frontWallProximity;
	public double frontWallHitX;
	public double frontWallHitY;
	public double frontWallHitZ;

	public float headFrontDist = 10.0f;
	public float headBackDist = 10.0f;
	public float headRightDist = 10.0f;
	public float headLeftDist = 10.0f;

	public float ceilingClearanceBlocks = 10.0f;
	public float lowCeilingFactor;

	public float frontDropDepth;
	public float backDropDepth;
	public float rightDropDepth;
	public float leftDropDepth;

	public boolean deepWaistWater;

	public void probe(
		Level level,
		double entityX,
		double entityY,
		double entityZ,
		float bodyRotDeg,
		float velX,
		float velZ,
		long worldFrameId
	) {
		if (level == null) {
			clear();
			return;
		}

		int qx = Mth.floor(entityX * POS_QUANT_SCALE);
		int qy = Mth.floor(entityY * POS_QUANT_SCALE);
		int qz = Mth.floor(entityZ * POS_QUANT_SCALE);
		int qYaw = Mth.floor(Mth.wrapDegrees(bodyRotDeg) / YAW_QUANT_DEG);

		if (qx == this.lastQx
			&& qy == this.lastQy
			&& qz == this.lastQz
			&& qYaw == this.lastQYaw
			&& (worldFrameId - this.lastProbeFrame) < CACHE_REFRESH_FRAMES) {
			return;
		}

		this.lastQx = qx;
		this.lastQy = qy;
		this.lastQz = qz;
		this.lastQYaw = qYaw;
		this.lastProbeFrame = worldFrameId;

		this.basis.setFromYawDeg(bodyRotDeg);
		float forwardX = this.basis.forwardX;
		float forwardZ = this.basis.forwardZ;
		float rightX = this.basis.rightX;
		float rightZ = this.basis.rightZ;

		float rightRayX = rightX * 0.92f + forwardX * 0.28f;
		float rightRayZ = rightZ * 0.92f + forwardZ * 0.28f;
		float rightRayInvLen = Mth.invSqrt(rightRayX * rightRayX + rightRayZ * rightRayZ);
		rightRayX *= rightRayInvLen;
		rightRayZ *= rightRayInvLen;

		float leftRayX = -rightX * 0.92f + forwardX * 0.28f;
		float leftRayZ = -rightZ * 0.92f + forwardZ * 0.28f;
		float leftRayInvLen = Mth.invSqrt(leftRayX * leftRayX + leftRayZ * leftRayZ);
		leftRayX *= leftRayInvLen;
		leftRayZ *= leftRayInvLen;

		probeWallRay(level, entityX, entityY, entityZ, rightRayX, rightRayZ, 0);
		probeWallRay(level, entityX, entityY, entityZ, leftRayX, leftRayZ, 1);
		probeWallRay(level, entityX, entityY, entityZ, forwardX, forwardZ, 2);

		double headY = entityY + HEAD_REPULSE_Y;
		this.headFrontDist = probeCloseDist(level, entityX, headY, entityZ, forwardX, forwardZ);
		this.headBackDist = probeCloseDist(level, entityX, headY, entityZ, -forwardX, -forwardZ);
		this.headRightDist = probeCloseDist(level, entityX, headY, entityZ, rightX, rightZ);
		this.headLeftDist = probeCloseDist(level, entityX, headY, entityZ, -rightX, -rightZ);

		double minCeil = probeCeilingColumn(level, entityX, entityY, entityZ);
		float lookX = forwardX * 0.36f + clamp(velX * 0.08f, -0.30f, 0.30f);
		float lookZ = forwardZ * 0.36f + clamp(velZ * 0.08f, -0.30f, 0.30f);
		double aheadCeil = probeCeilingColumn(level, entityX + lookX, entityY, entityZ + lookZ);
		if (aheadCeil < minCeil) {
			minCeil = aheadCeil;
		}

		if (minCeil == Double.POSITIVE_INFINITY) {
			this.ceilingClearanceBlocks = 10.0f;
			this.lowCeilingFactor = 0.0f;
		} else {
			this.ceilingClearanceBlocks = (float) minCeil;
			float t = (float) ((CEILING_MAX_CLEARANCE - minCeil) / (CEILING_MAX_CLEARANCE - CEILING_TIGHT_CLEARANCE));
			this.lowCeilingFactor = clamp(t, 0.0f, 1.0f);
		}

		this.frontDropDepth = measureDropDepth(level, entityX + forwardX * LEDGE_FRONT_OFFSET, entityY, entityZ + forwardZ * LEDGE_FRONT_OFFSET, MAX_DROP_SCAN);
		this.backDropDepth = measureDropDepth(level, entityX - forwardX * LEDGE_BACK_OFFSET, entityY, entityZ - forwardZ * LEDGE_BACK_OFFSET, MAX_DROP_SCAN);
		this.rightDropDepth = measureDropDepth(level, entityX + rightX * LEDGE_SIDE_OFFSET, entityY, entityZ + rightZ * LEDGE_SIDE_OFFSET, MAX_DROP_SCAN);
		this.leftDropDepth = measureDropDepth(level, entityX - rightX * LEDGE_SIDE_OFFSET, entityY, entityZ - rightZ * LEDGE_SIDE_OFFSET, MAX_DROP_SCAN);

		this.mutablePos.set(Mth.floor(entityX), Mth.floor(entityY + 0.68), Mth.floor(entityZ));
		BlockState waistState = level.getBlockState(this.mutablePos);
		this.deepWaistWater = waistState.is(Blocks.WATER);
	}

	public boolean isPointInsideSolid(Level level, double worldX, double worldY, double worldZ) {
		if (level == null) {
			return false;
		}
		return hasSolidCollisionAt(level, worldX, worldY, worldZ);
	}

	public double sampleSolidTopY(Level level, double worldX, double worldY, double worldZ) {
		if (level == null) {
			return Double.NaN;
		}
		int bx = Mth.floor(worldX);
		int by = Mth.floor(worldY);
		int bz = Mth.floor(worldZ);

		this.mutablePos.set(bx, by, bz);
		BlockState blockState = level.getBlockState(this.mutablePos);
		if (blockState.isAir()) {
			return Double.NaN;
		}

		VoxelShape shape = blockState.getCollisionShape(level, this.mutablePos);
		if (shape.isEmpty()) {
			return Double.NaN;
		}

		double localX = clampLocalCoord(worldX - bx);
		double localZ = clampLocalCoord(worldZ - bz);
		double maxY = shape.max(Direction.Axis.Y, localZ, localX);
		return maxY == Double.NEGATIVE_INFINITY ? Double.NaN : (by + maxY);
	}

	public float measureAirborneGroundDist(Level level, double entityX, double entityY, double entityZ) {
		return measureAirborneGroundDist(level, entityX, entityY, entityZ, MAX_AIR_GROUND_SCAN);
	}

	public float measureAirborneGroundDist(Level level, double entityX, double entityY, double entityZ, double maxScan) {
		if (level == null) {
			return (float) maxScan;
		}
		return measureDropDepth(level, entityX, entityY, entityZ, maxScan);
	}

	/**
	 * Measures vertical clearance from {@code entityY} to the lowest solid ceiling above a swimming
	 * or prone avatar ({@code 0.35 .. 1.55} blocks), returning {@code 10.0f} when open above.
	 */
	public float measureSwimCeilingClearance(Level level, double entityX, double entityY, double entityZ, float forwardX, float forwardZ) {
		if (level == null) {
			return 10.0f;
		}
		double c0 = probeCeilingRange(level, entityX, entityY, entityZ, 0.35, 1.55);
		double cFwd = probeCeilingRange(level, entityX + forwardX * 0.42, entityY, entityZ + forwardZ * 0.42, 0.35, 1.55);
		double cBack = probeCeilingRange(level, entityX - forwardX * 0.36, entityY, entityZ - forwardZ * 0.36, 0.35, 1.55);
		double minC = Math.min(c0, Math.min(cFwd, cBack));
		return minC == Double.POSITIVE_INFINITY ? 10.0f : (float) minC;
	}

	public void clear() {
		this.hasRightWall = false;
		this.rightWallDist = 10.0f;
		this.rightWallProximity = 0.0f;
		this.hasLeftWall = false;
		this.leftWallDist = 10.0f;
		this.leftWallProximity = 0.0f;
		this.hasFrontWall = false;
		this.frontWallDist = 10.0f;
		this.frontWallProximity = 0.0f;
		this.headFrontDist = 10.0f;
		this.headBackDist = 10.0f;
		this.headRightDist = 10.0f;
		this.headLeftDist = 10.0f;
		this.ceilingClearanceBlocks = 10.0f;
		this.lowCeilingFactor = 0.0f;
		this.frontDropDepth = 0.0f;
		this.backDropDepth = 0.0f;
		this.rightDropDepth = 0.0f;
		this.leftDropDepth = 0.0f;
		this.deepWaistWater = false;
		invalidateCache();
	}

	public void invalidateCache() {
		this.lastQx = Integer.MIN_VALUE;
		this.lastQy = Integer.MIN_VALUE;
		this.lastQz = Integer.MIN_VALUE;
		this.lastQYaw = Integer.MIN_VALUE;
		this.lastProbeFrame = -1000L;
	}

	private float probeCloseDist(Level level, double originX, double probeY, double originZ, float dirX, float dirZ) {
		double stepSpan = (HEAD_MAX_DIST - HEAD_MIN_DIST) / (HEAD_RAY_STEPS - 1);
		for (int i = 0; i < HEAD_RAY_STEPS; i++) {
			double dist = HEAD_MIN_DIST + stepSpan * i;
			if (hasSolidCollisionAt(level, originX + dirX * dist, probeY, originZ + dirZ * dist)) {
				return (float) (i > 0 ? (dist - stepSpan * 0.45) : dist);
			}
		}
		return 10.0f;
	}

	private void probeWallRay(Level level, double originX, double entityY, double originZ, float dirX, float dirZ, int slot) {
		double highY = entityY + WALL_HIGH_PROBE_Y;
		double midY = entityY + WALL_MID_PROBE_Y;
		double stepSpan = (WALL_MAX_DIST - WALL_MIN_DIST) / (WALL_RAY_STEPS - 1);

		for (int i = 0; i < WALL_RAY_STEPS; i++) {
			double dist = WALL_MIN_DIST + stepSpan * i;
			double sx = originX + dirX * dist;
			double sz = originZ + dirZ * dist;

			double hitY = Double.NaN;
			if (hasSolidCollisionAt(level, sx, highY, sz)) {
				hitY = highY;
			} else if (hasSolidCollisionAt(level, sx, midY, sz)) {
				hitY = midY;
			}

			if (!Double.isNaN(hitY)) {
				double refinedDist = i > 0 ? (dist - stepSpan * 0.45) : dist;
				double hx = originX + dirX * refinedDist;
				double hz = originZ + dirZ * refinedDist;
				float prox = clamp((float) ((WALL_MAX_DIST - refinedDist) / (WALL_MAX_DIST - 0.34)), 0.0f, 1.0f);
				storeWallHit(slot, true, (float) refinedDist, prox, hx, hitY, hz);
				return;
			}
		}

		storeWallHit(slot, false, 10.0f, 0.0f, 0.0, 0.0, 0.0);
	}

	private void storeWallHit(int slot, boolean hit, float dist, float proximity, double hx, double hy, double hz) {
		if (slot == 0) {
			this.hasRightWall = hit;
			this.rightWallDist = dist;
			this.rightWallProximity = proximity;
			this.rightWallHitX = hx;
			this.rightWallHitY = hy;
			this.rightWallHitZ = hz;
		} else if (slot == 1) {
			this.hasLeftWall = hit;
			this.leftWallDist = dist;
			this.leftWallProximity = proximity;
			this.leftWallHitX = hx;
			this.leftWallHitY = hy;
			this.leftWallHitZ = hz;
		} else {
			this.hasFrontWall = hit;
			this.frontWallDist = dist;
			this.frontWallProximity = proximity;
			this.frontWallHitX = hx;
			this.frontWallHitY = hy;
			this.frontWallHitZ = hz;
		}
	}

	private boolean hasSolidCollisionAt(Level level, double worldX, double worldY, double worldZ) {
		int bx = Mth.floor(worldX);
		int by = Mth.floor(worldY);
		int bz = Mth.floor(worldZ);

		this.mutablePos.set(bx, by, bz);
		BlockState blockState = level.getBlockState(this.mutablePos);
		if (blockState.isAir()) {
			return false;
		}

		VoxelShape shape = blockState.getCollisionShape(level, this.mutablePos);
		if (shape.isEmpty()) {
			return false;
		}

		double localX = clampLocalCoord(worldX - bx);
		double localZ = clampLocalCoord(worldZ - bz);
		double localY = worldY - by;

		double minY = shape.min(Direction.Axis.Y, localZ, localX);
		if (minY == Double.POSITIVE_INFINITY) {
			return false;
		}
		double maxY = shape.max(Direction.Axis.Y, localZ, localX);
		return localY >= minY - 0.04 && localY <= maxY + 0.04;
	}

	private double probeCeilingColumn(Level level, double worldX, double entityY, double worldZ) {
		return probeCeilingRange(level, worldX, entityY, worldZ, CEILING_MIN_CLEARANCE, CEILING_MAX_CLEARANCE);
	}

	private double probeCeilingRange(Level level, double worldX, double entityY, double worldZ, double minHeight, double maxHeight) {
		int bx = Mth.floor(worldX);
		int bz = Mth.floor(worldZ);
		int startY = Mth.floor(entityY + minHeight);
		int endY = Mth.floor(entityY + maxHeight);

		double localX = clampLocalCoord(worldX - bx);
		double localZ = clampLocalCoord(worldZ - bz);

		double closestClearance = Double.POSITIVE_INFINITY;

		for (int by = startY; by <= endY; by++) {
			this.mutablePos.set(bx, by, bz);
			BlockState blockState = level.getBlockState(this.mutablePos);
			if (blockState.isAir() || blockState.is(BlockTags.CLIMBABLE)) {
				continue;
			}

			VoxelShape shape = blockState.getCollisionShape(level, this.mutablePos);
			if (shape.isEmpty()) {
				continue;
			}

			double localBottom = shape.min(Direction.Axis.Y, localZ, localX);
			if (localBottom == Double.POSITIVE_INFINITY) {
				continue;
			}

			double clearance = (by + localBottom) - entityY;
			if (clearance >= minHeight && clearance <= maxHeight && clearance < closestClearance) {
				closestClearance = clearance;
			}
		}

		return closestClearance;
	}

	private float measureDropDepth(Level level, double probeX, double entityY, double probeZ, double maxScan) {
		int bx = Mth.floor(probeX);
		int bz = Mth.floor(probeZ);
		int startY = Mth.floor(entityY + 0.25);
		int endY = Mth.floor(entityY - maxScan);

		double localX = clampLocalCoord(probeX - bx);
		double localZ = clampLocalCoord(probeZ - bz);

		for (int by = startY; by >= endY; by--) {
			this.mutablePos.set(bx, by, bz);
			BlockState blockState = level.getBlockState(this.mutablePos);
			if (blockState.isAir()) {
				continue;
			}

			VoxelShape shape = blockState.getCollisionShape(level, this.mutablePos);
			if (shape.isEmpty()) {
				continue;
			}

			double localTop = shape.max(Direction.Axis.Y, localZ, localX);
			if (localTop == Double.NEGATIVE_INFINITY) {
				continue;
			}

			double surfaceY = by + localTop;
			if (surfaceY <= entityY + 0.55) {
				float drop = (float) (entityY - surfaceY);
				return drop < 0.0f ? 0.0f : drop;
			}
		}

		return (float) maxScan;
	}

	private static double clampLocalCoord(double value) {
		if (value < LOCAL_COORD_EPSILON) {
			return LOCAL_COORD_EPSILON;
		}
		if (value > 1.0 - LOCAL_COORD_EPSILON) {
			return 1.0 - LOCAL_COORD_EPSILON;
		}
		return value;
	}

	private static float clamp(float value, float min, float max) {
		return value < min ? min : (value > max ? max : value);
	}
}
