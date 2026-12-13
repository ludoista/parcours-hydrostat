package dev.ludoista.hydrostat.client.physics;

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

	// Pre-allocated cache of nearby solid-collision entities (shulkers, boats, happy ghasts) refreshed once per frame
	private final double[] platMinX = new double[MAX_PLATFORM_ENTITIES];
	private final double[] platMaxX = new double[MAX_PLATFORM_ENTITIES];
	private final double[] platMinZ = new double[MAX_PLATFORM_ENTITIES];
	private final double[] platMaxZ = new double[MAX_PLATFORM_ENTITIES];
	private final double[] platTopY = new double[MAX_PLATFORM_ENTITIES];
	private int platCount;

	public double foundPlatX;
	public double foundPlatY;
	public double foundPlatZ;
	public double foundPlatDistSq;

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
			int idx = this.platCount++;
			this.platMinX[idx] = minX;
			this.platMaxX[idx] = maxX;
			this.platMinZ[idx] = minZ;
			this.platMaxZ[idx] = maxZ;
			this.platTopY[idx] = maxY;
			if (this.platCount >= MAX_PLATFORM_ENTITIES) {
				break;
			}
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

			// Scaffolding returns Shapes.empty() under CollisionContext.empty() because its top collision
			// depends on CollisionContext#isAbove(). Handle it explicitly: walkable at by + 1.0 when feet
			// are at or above its top, and passable when feet are inside it!
			if (blockState.is(Blocks.SCAFFOLDING)) {
				double scaffTop = by + 1.0;
				if (scaffTop <= refY + 0.12 && scaffTop >= bottomY - SURFACE_EPSILON) {
					if (!isPointInsideCollision(level, blockX, blockZ, localX, localZ, scaffTop + 0.20)) {
						blockSurfaceY = scaffTop;
						break;
					}
				}
				if (blockState.getValue(ScaffoldingBlock.BOTTOM)) {
					double scaffBottom = by + 0.125;
					if (scaffBottom <= refY + 0.15 && scaffBottom >= bottomY - SURFACE_EPSILON) {
						blockSurfaceY = scaffBottom;
						break;
					}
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
		VoxelShape aboveShape = aboveState.getCollisionShape(level, this.mutablePos);
		if (aboveShape.isEmpty()) {
			return false;
		}
		double minY = aboveShape.min(Direction.Axis.Y, localZ, localX);
		if (minY == Double.POSITIVE_INFINITY) {
			return false;
		}
		double maxY = aboveShape.max(Direction.Axis.Y, localZ, localX);
		double localY = checkWorldY - checkBy;
		return localY > minY + SURFACE_EPSILON && localY < maxY - SURFACE_EPSILON;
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
}
