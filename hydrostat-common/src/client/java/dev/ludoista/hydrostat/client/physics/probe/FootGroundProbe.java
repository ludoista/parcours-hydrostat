package dev.ludoista.hydrostat.client.physics.probe;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Avatar;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ScaffoldingBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Zero-allocation exact voxel surface sampler using {@link VoxelShape#max(Direction.Axis, double, double)}.
 * Resolves exact collision heights on stairs, slabs, snow layers, paths, trapdoors, full blocks,
 * and walkable solid-collision entities (shulkers, boats, happy ghasts, etc.).
 */
public final class FootGroundProbe {
	private static final double SURFACE_EPSILON = 1.0e-3;
	private static final double LOCAL_COORD_EPSILON = 1.0e-4;
	private static final int MAX_PLATFORM_ENTITIES = 6;

	private final BlockPos.MutableBlockPos mutablePos = new BlockPos.MutableBlockPos();
	private final BlockPos.MutableBlockPos lipPos = new BlockPos.MutableBlockPos();

	// Pre-allocated cache of nearby solid-collision entities (shulkers, boats, happy ghasts) refreshed once per frame
	private final double[] platMinX = new double[MAX_PLATFORM_ENTITIES];
	private final double[] platMaxX = new double[MAX_PLATFORM_ENTITIES];
	private final double[] platMinZ = new double[MAX_PLATFORM_ENTITIES];
	private final double[] platMaxZ = new double[MAX_PLATFORM_ENTITIES];
	private final double[] platTopY = new double[MAX_PLATFORM_ENTITIES];
	private final double[] platDistSq = new double[MAX_PLATFORM_ENTITIES];
	private int platCount;

	public double foundPlatX;
	public double foundPlatY;
	public double foundPlatZ;
	public double foundPlatDistSq;

	public double foundEdgeX;
	public double foundEdgeY;
	public double foundEdgeZ;

	/**
	 * Caches nearby walkable solid-collision entities (shulkers, boats, happy ghasts, etc.)
	 * once per render frame with zero heap allocations, interpolated by {@code partialTick}.
	 */
	public void refreshSolidEntityPlatforms(Avatar avatar, double curX, double curY, double curZ, float partialTick) {
		this.platCount = 0;
		if (avatar == null || !(avatar.level() instanceof ClientLevel clientLevel)) {
			return;
		}
		double interpBack = partialTick - 1.0;
		for (Entity entity : clientLevel.entitiesForRendering()) {
			if (entity == avatar || !entity.isAlive() || entity.isRemoved() || !entity.canBeCollidedWith(avatar)) {
				continue;
			}
			AABB box = entity.getBoundingBox();
			double dx = (entity.getX() - entity.xo) * interpBack;
			double dy = (entity.getY() - entity.yo) * interpBack;
			double dz = (entity.getZ() - entity.zo) * interpBack;
			double minX = box.minX + dx;
			double maxX = box.maxX + dx;
			double minY = box.minY + dy;
			double maxY = box.maxY + dy;
			double minZ = box.minZ + dz;
			double maxZ = box.maxZ + dz;
			if (maxY < curY - 1.5 || minY > curY + 1.2) {
				continue;
			}
			if (curX < minX - 1.6 || curX > maxX + 1.6 || curZ < minZ - 1.6 || curZ > maxZ + 1.6) {
				continue;
			}
			double clampedX = curX < minX ? minX : (curX > maxX ? maxX : curX);
			double clampedZ = curZ < minZ ? minZ : (curZ > maxZ ? maxZ : curZ);
			double ddx = clampedX - curX;
			double ddz = clampedZ - curZ;
			double distSq = ddx * ddx + ddz * ddz;

			int idx;
			if (this.platCount < MAX_PLATFORM_ENTITIES) {
				idx = this.platCount++;
			} else {
				int farthestIdx = 0;
				double farthestDistSq = this.platDistSq[0];
				for (int i = 1; i < MAX_PLATFORM_ENTITIES; i++) {
					if (this.platDistSq[i] > farthestDistSq) {
						farthestDistSq = this.platDistSq[i];
						farthestIdx = i;
					}
				}
				if (distSq >= farthestDistSq) {
					continue;
				}
				idx = farthestIdx;
			}
			this.platMinX[idx] = minX;
			this.platMaxX[idx] = maxX;
			this.platMinZ[idx] = minZ;
			this.platMaxZ[idx] = maxZ;
			this.platTopY[idx] = maxY;
			this.platDistSq[idx] = distSq;
		}
	}

	/**
	 * Returns true if the avatar's hitbox (radius ~0.30) is resting directly on top of a cached
	 * solid-collision entity platform (boat, shulker, happy ghast), preventing tick-level onGround
	 * and water-contact flicker while walking on floating/moving entity platforms.
	 */
	public boolean isStandingOnEntityPlatform(double curX, double curY, double curZ) {
		for (int i = 0; i < this.platCount; i++) {
			if (curX >= this.platMinX[i] - 0.30 && curX <= this.platMaxX[i] + 0.30
				&& curZ >= this.platMinZ[i] - 0.30 && curZ <= this.platMaxZ[i] + 0.30) {
				double dy = curY - this.platTopY[i];
				if (dy >= -0.18 && dy <= 0.22) {
					return true;
				}
			}
		}
		return false;
	}

	/**
	 * Finds the closest continuous point on the top surface of any cached solid-collision entity
	 * within {@code maxRadiusSq} of {@code (originX, originZ)}.
	 */
	public boolean findClosestEntityPlatformPoint(
		double originX,
		double entityY,
		double originZ,
		double maxStepUp,
		double maxStepDown,
		double maxRadiusSq
	) {
		if (this.platCount <= 0) {
			return false;
		}
		double bestDistSq = Double.POSITIVE_INFINITY;
		boolean found = false;
		for (int i = 0; i < this.platCount; i++) {
			double topY = this.platTopY[i];
			if (topY < entityY - maxStepDown - SURFACE_EPSILON || topY > entityY + maxStepUp + SURFACE_EPSILON) {
				continue;
			}
			double minX = this.platMinX[i];
			double maxX = this.platMaxX[i];
			double minZ = this.platMinZ[i];
			double maxZ = this.platMaxZ[i];
			double padX = Math.min(0.06, (maxX - minX) * 0.25);
			double padZ = Math.min(0.06, (maxZ - minZ) * 0.25);

			double cx = originX < (minX + padX) ? (minX + padX) : (originX > (maxX - padX) ? (maxX - padX) : originX);
			double cz = originZ < (minZ + padZ) ? (minZ + padZ) : (originZ > (maxZ - padZ) ? (maxZ - padZ) : originZ);
			double dx = cx - originX;
			double dz = cz - originZ;
			double distSq = dx * dx + dz * dz;
			if (distSq <= maxRadiusSq && distSq < bestDistSq) {
				bestDistSq = distSq;
				this.foundPlatX = cx;
				this.foundPlatY = topY;
				this.foundPlatZ = cz;
				this.foundPlatDistSq = distSq;
				found = true;
			}
		}
		return found;
	}

	/**
	 * Samples the highest valid collision surface Y near {@code refY} within {@code [refY - maxDrop, refY + maxStepUp]}
	 * that also has headroom above it (not buried inside a solid 2-block wall).
	 *
	 * @return exact world surface Y, or {@link Double#NaN} if no valid footing exists in range.
	 */
	public double sampleGroundY(
		Level level,
		double worldX,
		double refY,
		double worldZ,
		double maxStepUp,
		double maxDrop
	) {
		if (level == null) {
			return Double.NaN;
		}

		double topY = refY + maxStepUp;
		double bottomY = refY - maxDrop;

		int blockX = Mth.floor(worldX);
		int blockZ = Mth.floor(worldZ);
		int startBlockY = Mth.floor(topY);
		int endBlockY = Mth.floor(bottomY);

		double localX = clampLocalCoord(worldX - blockX);
		double localZ = clampLocalCoord(worldZ - blockZ);

		double blockSurfaceY = Double.NaN;
		for (int by = startBlockY; by >= endBlockY; by--) {
			this.mutablePos.set(blockX, by, blockZ);
			BlockState blockState = level.getBlockState(this.mutablePos);
			if (blockState.isAir()) {
				continue;
			}

			if (blockState.is(Blocks.SCAFFOLDING)) {
				double scaffY = resolveScaffoldingTopY(blockState, by, refY, bottomY);
				if (!Double.isNaN(scaffY)
					&& (scaffY < by + 0.5 || !isPointInsideCollision(level, blockX, blockZ, localX, localZ, scaffY + 0.20))) {
					blockSurfaceY = scaffY;
					break;
				}
				continue;
			}

			VoxelShape shape = blockState.getCollisionShape(level, this.mutablePos);
			if (shape.isEmpty()) {
				continue;
			}

			// AxisCycle.FORWARD(Y) = Z, AxisCycle.BACKWARD(Y) = X (verified in 26.3 bytecode)
			double localTop = shape.max(Direction.Axis.Y, localZ, localX);
			if (localTop == Double.NEGATIVE_INFINITY) {
				continue;
			}

			double surfaceY = by + localTop;
			if (blockState.is(Blocks.POWDER_SNOW) && surfaceY > refY + 0.12) {
				continue;
			}
			if (surfaceY <= topY + SURFACE_EPSILON && surfaceY >= bottomY - SURFACE_EPSILON) {
				// Reject surfaces that are actually inside a solid wall column (headroom check 0.25 blocks above surface)
				if (isPointInsideCollision(level, blockX, blockZ, localX, localZ, surfaceY + 0.20)) {
					continue;
				}
				blockSurfaceY = surfaceY;
				break;
			}
		}

		// Also check walkable solid-collision entities (shulkers, boats, happy ghasts, etc.)
		double bestY = blockSurfaceY;
		for (int i = 0; i < this.platCount; i++) {
			if (worldX >= this.platMinX[i] && worldX <= this.platMaxX[i]
				&& worldZ >= this.platMinZ[i] && worldZ <= this.platMaxZ[i]) {
				double pTop = this.platTopY[i];
				if (pTop <= topY + SURFACE_EPSILON && pTop >= bottomY - SURFACE_EPSILON) {
					if (Double.isNaN(bestY) || pTop > bestY) {
						if (!isPointInsideCollision(level, blockX, blockZ, localX, localZ, pTop + 0.20)) {
							bestY = pTop;
						}
					}
				}
			}
		}

		return bestY;
	}

	/**
	 * Finds the nearest continuous walkable solid block lip or entity platform edge within {@code maxRadius}
	 * of {@code (originX, originZ)}, reusing this probe's scaffolding and headroom rules with zero allocations.
	 */
	public boolean findNearestSolidBlockLip(
		Level level,
		double originX,
		double entityY,
		double originZ,
		double maxRadius,
		double maxStepUp,
		double maxStepDown
	) {
		if (level == null) {
			return false;
		}
		int centerBx = Mth.floor(originX);
		int centerBz = Mth.floor(originZ);
		int baseBy = Mth.floor(entityY - 0.05);
		double bottomY = entityY - maxStepDown;
		double maxRadiusSq = maxRadius * maxRadius;
		double bestDistSq = Double.POSITIVE_INFINITY;
		boolean found = false;

		for (int ox = -1; ox <= 1; ox++) {
			int bx = centerBx + ox;
			for (int oz = -1; oz <= 1; oz++) {
				int bz = centerBz + oz;
				for (int oy = 1; oy >= -1; oy--) {
					int by = baseBy + oy;
					this.lipPos.set(bx, by, bz);
					BlockState state = level.getBlockState(this.lipPos);
					if (state.isAir()) {
						continue;
					}
					double topY;
					double sMinX;
					double sMaxX;
					double sMinZ;
					double sMaxZ;
					if (state.is(Blocks.SCAFFOLDING)) {
						topY = resolveScaffoldingTopY(state, by, entityY, bottomY);
						if (Double.isNaN(topY)) {
							continue;
						}
						sMinX = bx;
						sMaxX = bx + 1.0;
						sMinZ = bz;
						sMaxZ = bz + 1.0;
					} else {
						VoxelShape shape = state.getCollisionShape(level, this.lipPos);
						if (shape.isEmpty()) {
							continue;
						}
						topY = by + shape.max(Direction.Axis.Y);
						if (topY < bottomY || topY > entityY + maxStepUp) {
							continue;
						}
						sMinX = bx + shape.min(Direction.Axis.X);
						sMaxX = bx + shape.max(Direction.Axis.X);
						sMinZ = bz + shape.min(Direction.Axis.Z);
						sMaxZ = bz + shape.max(Direction.Axis.Z);
					}

					double padX = Math.min(0.05, (sMaxX - sMinX) * 0.25);
					double padZ = Math.min(0.05, (sMaxZ - sMinZ) * 0.25);
					double cx = originX < (sMinX + padX) ? (sMinX + padX) : (originX > (sMaxX - padX) ? (sMaxX - padX) : originX);
					double cz = originZ < (sMinZ + padZ) ? (sMinZ + padZ) : (originZ > (sMaxZ - padZ) ? (sMaxZ - padZ) : originZ);

					double dx = cx - originX;
					double dz = cz - originZ;
					double distSq = dx * dx + dz * dz;
					if (distSq > maxRadiusSq || distSq >= bestDistSq) {
						continue;
					}

					double localX = clampLocalCoord(cx - bx);
					double localZ = clampLocalCoord(cz - bz);
					if (isPointInsideCollision(level, bx, bz, localX, localZ, topY + 0.20)) {
						continue;
					}

					double exactY = sampleGroundY(level, cx, entityY, cz, maxStepUp, maxStepDown);
					if (!Double.isNaN(exactY)) {
						bestDistSq = distSq;
						this.foundEdgeX = cx;
						this.foundEdgeY = exactY;
						this.foundEdgeZ = cz;
						found = true;
						break;
					}
				}
			}
		}

		if (findClosestEntityPlatformPoint(originX, entityY, originZ, maxStepUp, maxStepDown, maxRadiusSq)
			&& this.foundPlatDistSq < bestDistSq) {
			this.foundEdgeX = this.foundPlatX;
			this.foundEdgeY = this.foundPlatY;
			this.foundEdgeZ = this.foundPlatZ;
			found = true;
		}
		return found;
	}

	private static double resolveScaffoldingTopY(BlockState blockState, int by, double refY, double bottomY) {
		double scaffTop = by + 1.0;
		if (scaffTop <= refY + 0.12 && scaffTop >= bottomY - SURFACE_EPSILON) {
			return scaffTop;
		}
		if (blockState.getValue(ScaffoldingBlock.BOTTOM)) {
			double scaffBottom = by + 0.125;
			if (scaffBottom <= refY + 0.15 && scaffBottom >= bottomY - SURFACE_EPSILON) {
				return scaffBottom;
			}
		}
		return Double.NaN;
	}

	private boolean isPointInsideCollision(
		Level level,
		int blockX,
		int blockZ,
		double localX,
		double localZ,
		double checkWorldY
	) {
		int checkBy = Mth.floor(checkWorldY);
		this.mutablePos.set(blockX, checkBy, blockZ);
		BlockState aboveState = level.getBlockState(this.mutablePos);
		if (aboveState.isAir()
			|| aboveState.is(Blocks.SCAFFOLDING)
			|| aboveState.is(Blocks.POWDER_SNOW)
			|| aboveState.is(Blocks.COBWEB)
			|| aboveState.is(BlockTags.CLIMBABLE)) {
			return false;
		}
		return isPointInsideBlockShape(level, this.mutablePos, aboveState, localX, checkWorldY - checkBy, localZ, -SURFACE_EPSILON);
	}

	static boolean isPointInsideSolidBlock(
		Level level,
		BlockPos.MutableBlockPos pos,
		double worldX,
		double worldY,
		double worldZ,
		double yTolerance
	) {
		int bx = Mth.floor(worldX);
		int by = Mth.floor(worldY);
		int bz = Mth.floor(worldZ);
		pos.set(bx, by, bz);
		BlockState state = level.getBlockState(pos);
		if (state.isAir()) {
			return false;
		}
		return isPointInsideBlockShape(
			level,
			pos,
			state,
			clampLocalCoord(worldX - bx),
			worldY - by,
			clampLocalCoord(worldZ - bz),
			yTolerance
		);
	}

	private static boolean isPointInsideBlockShape(
		Level level,
		BlockPos pos,
		BlockState state,
		double localX,
		double localY,
		double localZ,
		double yTolerance
	) {
		VoxelShape shape = state.getCollisionShape(level, pos);
		if (shape.isEmpty()) {
			return false;
		}
		double minY = shape.min(Direction.Axis.Y, localZ, localX);
		if (minY == Double.POSITIVE_INFINITY) {
			return false;
		}
		double maxY = shape.max(Direction.Axis.Y, localZ, localX);
		return localY >= minY - yTolerance && localY <= maxY + yTolerance;
	}

	static double sampleBlockTopY(Level level, BlockPos.MutableBlockPos pos, int bx, int by, int bz, double localX, double localZ) {
		pos.set(bx, by, bz);
		BlockState state = level.getBlockState(pos);
		if (state.isAir()) {
			return Double.NaN;
		}
		VoxelShape shape = state.getCollisionShape(level, pos);
		if (shape.isEmpty()) {
			return Double.NaN;
		}
		double maxY = shape.max(Direction.Axis.Y, localZ, localX);
		return maxY == Double.NEGATIVE_INFINITY ? Double.NaN : (by + maxY);
	}

	static double clampLocalCoord(double value) {
		if (value < LOCAL_COORD_EPSILON) {
			return LOCAL_COORD_EPSILON;
		}
		if (value > 1.0 - LOCAL_COORD_EPSILON) {
			return 1.0 - LOCAL_COORD_EPSILON;
		}
		return value;
	}
}
