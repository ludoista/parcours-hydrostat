package dev.ludoista.parcours.physics;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Zero-allocation shared {@link VoxelShape} column, clearance, and point-solidity sampler
 * used across {@link ObstacleProbe}, {@link LedgeProbe}, and {@link WallProbe}.
 */
public final class VoxelColumnProbe {
	private VoxelColumnProbe() {
	}

	/**
	 * Returns {@code true} when {@code (wx, wz)} has a solid surface top near {@code expectedTopY}
	 * (within {@code [expectedTopY - 0.35, expectedTopY + 0.20]}).
	 */
	public static boolean isSolidSurfaceAt(
		BlockGetter level,
		BlockPos.MutableBlockPos pos,
		double wx,
		double wz,
		double minY,
		double expectedTopY
	) {
		double top = sampleColumnTopY(level, pos, wx, minY, wz, expectedTopY + 0.20);
		return !Double.isNaN(top) && top >= expectedTopY - 0.35;
	}

	/**
	 * Finds the highest unobstructed solid collision top Y at {@code (wx, wz)} within
	 * {@code [minY - 0.05, searchCeilingY + 0.05]}.
	 * Stops immediately and returns {@link Double#NaN} if a solid block extends above
	 * {@code searchCeilingY + 0.05} (preventing false internal seams inside solid walls).
	 */
	public static double sampleColumnTopY(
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
			if (worldTop > searchCeilingY + 0.05) {
				// Solid wall extends above the search ceiling: no open top surface in this column
				return Double.NaN;
			}
			if (worldTop >= minY - 0.05) {
				return worldTop;
			}
			return Double.NaN;
		}
		return Double.NaN;
	}

	/**
	 * Returns {@code true} if the 3D point {@code (wx, wy, wz)} lies inside a solid block's {@link VoxelShape}.
	 */
	public static boolean isPointSolidAt(
		BlockGetter level,
		BlockPos.MutableBlockPos pos,
		double wx,
		double wy,
		double wz
	) {
		int bx = Mth.floor(wx);
		int by = Mth.floor(wy);
		int bz = Mth.floor(wz);
		pos.set(bx, by, bz);
		BlockState state = level.getBlockState(pos);
		if (state.isAir()) {
			return false;
		}
		VoxelShape shape = state.getCollisionShape(level, pos);
		if (shape.isEmpty()) {
			return false;
		}
		double localX = wx - bx;
		double localY = wy - by;
		double localZ = wz - bz;
		// Minecraft 26.3 AxisCycle order: Direction.Axis.Y -> d1 = localZ, d2 = localX
		double minY = shape.min(Direction.Axis.Y, localZ, localX);
		double maxY = shape.max(Direction.Axis.Y, localZ, localX);
		return minY != Double.POSITIVE_INFINITY && maxY != Double.NEGATIVE_INFINITY
			&& localY >= minY && localY <= maxY;
	}

	/**
	 * Checks 3-column lateral clearance ({@code center}, {@code +0.18 * right}, {@code -0.18 * right})
	 * above {@code surfaceY} up to {@code surfaceY + requiredHeight}.
	 */
	public static boolean hasClearance(
		BlockGetter level,
		BlockPos.MutableBlockPos pos,
		double wx,
		double surfaceY,
		double wz,
		double rightX,
		double rightZ,
		double requiredHeight
	) {
		double minY = surfaceY + 0.04;
		double maxY = surfaceY + requiredHeight;
		return isVerticalBandClear(level, pos, wx, minY, maxY, wz)
			&& isVerticalBandClear(level, pos, wx + rightX * 0.18, minY, maxY, wz + rightZ * 0.18)
			&& isVerticalBandClear(level, pos, wx - rightX * 0.18, minY, maxY, wz - rightZ * 0.18);
	}

	/**
	 * Returns {@code true} when no solid {@link VoxelShape} intersects the vertical segment
	 * {@code [bandMinY, bandMaxY]} at {@code (wx, wz)}.
	 */
	public static boolean isVerticalBandClear(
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
