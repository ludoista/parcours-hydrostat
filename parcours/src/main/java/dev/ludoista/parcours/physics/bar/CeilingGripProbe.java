package dev.ludoista.parcours.physics.bar;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.VoxelShape;
import dev.ludoista.parcours.registry.ParcoursBlockTags;

/**
 * Zero-allocation probe for overhead traversable ceiling grids ({@code parcours:ceiling_grips})
 * with strict solid-ceiling rejection and {@code >= 1.9} blocks hang-clearance verification.
 */
public final class CeilingGripProbe {
	public static final double MIN_HEAD_GAP = 0.08;
	public static final double MAX_HEAD_GAP = 0.60;
	public static final double MIN_HANG_CLEARANCE = 1.90;
	public static final double HAND_ENVELOPE_HALF_WIDTH = 0.14;
	private static final double BODY_HALF_WIDTH = 0.26;
	private static final double[] OFF_X = {0.0, 0.22, -0.22, 0.0, 0.0};
	private static final double[] OFF_Z = {0.0, 0.0, 0.0, 0.22, -0.22};
	private static final int[] CARDINAL_DX = {1, -1, 0, 0};
	private static final int[] CARDINAL_DZ = {0, 0, 1, -1};

	private CeilingGripProbe() {
	}

	/** Pre-allocated probe output buffer (stored once per {@code ParkourState}). */
	public static final class Result {
		public boolean found;
		public int blockX, blockY, blockZ;
		public double gripBottomY, anchorX, anchorZ;
		public double railCenterX, railCenterZ;
		public byte axisMask;
		public final BlockPos.MutableBlockPos mpos = new BlockPos.MutableBlockPos();
		public final BlockPos.MutableBlockPos scratchPos = new BlockPos.MutableBlockPos();

		public void clear() {
			this.found = false;
			this.blockX = 0;
			this.blockY = 0;
			this.blockZ = 0;
			this.gripBottomY = 0.0;
			this.anchorX = 0.0;
			this.anchorZ = 0.0;
			this.railCenterX = 0.0;
			this.railCenterZ = 0.0;
			this.axisMask = 0;
		}
	}

	public static boolean isValidHeadGap(double gripBottomY, double headTopY) {
		double gap = gripBottomY - headTopY;
		return gap >= MIN_HEAD_GAP && gap <= MAX_HEAD_GAP;
	}

	public static boolean isValidHangClearance(double freeDepthBlocks) {
		return freeDepthBlocks >= MIN_HANG_CLEARANCE;
	}

	/**
	 * Pure horizontal footprint check: the hand envelope {@code [px ± 0.14, pz ± 0.14]} must intersect
	 * the real X/Z bounds of the overhead block's {@code VoxelShape}.
	 */
	public static boolean intersectsHorizontalFootprint(
		double px, double pz, int bx, int bz,
		double shapeMinX, double shapeMaxX, double shapeMinZ, double shapeMaxZ
	) {
		return (bx + shapeMinX <= px + HAND_ENVELOPE_HALF_WIDTH)
			&& (bx + shapeMaxX >= px - HAND_ENVELOPE_HALF_WIDTH)
			&& (bz + shapeMinZ <= pz + HAND_ENVELOPE_HALF_WIDTH)
			&& (bz + shapeMaxZ >= pz - HAND_ENVELOPE_HALF_WIDTH);
	}

	/**
	 * Pure semantic gate: rejects isolated vertical poles (standalone fence/bar/rod column without
	 * horizontal monkey-bar continuity) so vertical poles are never grabbed as overhead ceiling grids.
	 */
	public static boolean isIsolatedVerticalPole(boolean isAxialPole, boolean hasHorizontalContinuity) {
		return isAxialPole && !hasHorizontalContinuity;
	}

	/** Probes directly overhead for a {@code parcours:ceiling_grips} block within {@code 0.08..0.60} blocks. */
	public static boolean probe(Level level, double px, double py, double pz, double bodyHeight, Result out) {
		out.clear();
		double headTopY = py + bodyHeight;
		int yMin = Mth.floor(headTopY + MIN_HEAD_GAP);
		int yMax = Mth.floor(headTopY + MAX_HEAD_GAP + 0.5);
		return scanOverhead(level, px, pz, yMin, yMax, headTopY, Double.NaN, MIN_HANG_CLEARANCE, out);
	}

	/** Validates continuous {@code parcours:ceiling_grips} coverage near {@code currentGripY} (±0.35) during traverse. */
	public static boolean probeTraversePosition(Level level, double targetX, double targetZ, double currentGripY, Result out) {
		int yLow = Mth.floor(currentGripY - 0.35);
		int yHigh = Mth.floor(currentGripY + 0.35);
		return scanOverhead(level, targetX, targetZ, yLow, yHigh, Double.NaN, currentGripY, 1.85, out);
	}

	/**
	 * Probes cardinal neighbors of a pole junction {@code (poleBx, topBy/topBy-1, poleBz)} for a valid
	 * {@code parcours:ceiling_grips} block prioritized by {@code dx * dirX + dz * dirZ} with {@code >= 1.82m}
	 * vertical hang clearance underneath (ignoring the pole column itself).
	 */
	public static boolean probeFromPoleJunction(
		Level level, int poleBx, int topBy, int poleBz, double dirX, double dirZ, Result out
	) {
		out.clear();
		BlockPos.MutableBlockPos mpos = out.mpos;
		int visitedMask = 0;
		for (int rank = 0; rank < 4; rank++) {
			int bestIdx = -1;
			double bestDot = Double.NEGATIVE_INFINITY;
			for (int i = 0; i < 4; i++) {
				if ((visitedMask & (1 << i)) != 0) {
					continue;
				}
				double dot = CARDINAL_DX[i] * dirX + CARDINAL_DZ[i] * dirZ;
				if (dot > bestDot) {
					bestDot = dot;
					bestIdx = i;
				}
			}
			if (bestIdx < 0) {
				break;
			}
			visitedMask |= (1 << bestIdx);
			int bx = poleBx + CARDINAL_DX[bestIdx];
			int bz = poleBz + CARDINAL_DZ[bestIdx];
			for (int yOff = 0; yOff >= -1; yOff--) {
				int by = topBy + yOff;
				mpos.set(bx, by, bz);
				BlockState bs = level.getBlockState(mpos);
				if (!bs.is(ParcoursBlockTags.CEILING_GRIPS)) {
					continue;
				}
				VoxelShape shape = bs.getCollisionShape(level, mpos);
				if (shape.isEmpty()) {
					continue;
				}
				double gripBottomY = by + shape.min(Direction.Axis.Y);
				double minX = shape.min(Direction.Axis.X);
				double maxX = shape.max(Direction.Axis.X);
				double minZ = shape.min(Direction.Axis.Z);
				double maxZ = shape.max(Direction.Axis.Z);
				double railCenterX = bx + 0.5 * (minX + maxX);
				double railCenterZ = bz + 0.5 * (minZ + maxZ);
				if (!hasHangClearanceIgnoringColumn(level, railCenterX, railCenterZ, gripBottomY, 1.82, poleBx, poleBz, out.scratchPos)) {
					continue;
				}
				byte mask = (byte) (((maxX - minX > 0.65) ? 1 : 0) | ((maxZ - minZ > 0.65) ? 2 : 0));
				out.found = true;
				out.blockX = bx;
				out.blockY = by;
				out.blockZ = bz;
				out.gripBottomY = gripBottomY;
				out.anchorX = railCenterX;
				out.anchorZ = railCenterZ;
				out.railCenterX = railCenterX;
				out.railCenterZ = railCenterZ;
				out.axisMask = mask == 0 ? (byte) 3 : mask;
				return true;
			}
		}
		return false;
	}

	private static boolean scanOverhead(
		Level level, double px, double pz, int yMin, int yMax,
		double headTopY, double targetGripY, double clearance, Result out
	) {
		BlockPos.MutableBlockPos mpos = out.mpos;
		for (int i = 0; i < OFF_X.length; i++) {
			int bx = Mth.floor(px + OFF_X[i]), bz = Mth.floor(pz + OFF_Z[i]);
			for (int by = yMin; by <= yMax; by++) {
				mpos.set(bx, by, bz);
				BlockState bs = level.getBlockState(mpos);
				if (!bs.is(ParcoursBlockTags.CEILING_GRIPS)) {
					continue;
				}
				VoxelShape shape = bs.getCollisionShape(level, mpos);
				if (shape.isEmpty()) {
					continue;
				}
				if (!intersectsHorizontalFootprint(
					px, pz, bx, bz,
					shape.min(Direction.Axis.X), shape.max(Direction.Axis.X),
					shape.min(Direction.Axis.Z), shape.max(Direction.Axis.Z)
				)) {
					continue;
				}
				if (isIsolatedVerticalPole(
					PoleProbe.isAxialPoleBlock(level, mpos),
					hasHorizontalContinuity(level, bx, by, bz, out.scratchPos)
				)) {
					continue;
				}
				double gripBottomY = by + shape.min(Direction.Axis.Y);
				if (!Double.isNaN(headTopY) && !isValidHeadGap(gripBottomY, headTopY)) {
					continue;
				}
				if (!Double.isNaN(targetGripY) && Math.abs(gripBottomY - targetGripY) > 0.35) {
					continue;
				}
				if (!hasHangClearance(level, px, pz, gripBottomY, clearance, out.scratchPos)) {
					continue;
				}
				double minX = shape.min(Direction.Axis.X);
				double maxX = shape.max(Direction.Axis.X);
				double minZ = shape.min(Direction.Axis.Z);
				double maxZ = shape.max(Direction.Axis.Z);
				byte mask = (byte) (((maxX - minX > 0.65) ? 1 : 0) | ((maxZ - minZ > 0.65) ? 2 : 0));
				out.found = true;
				out.blockX = bx;
				out.blockY = by;
				out.blockZ = bz;
				out.gripBottomY = gripBottomY;
				out.anchorX = px;
				out.anchorZ = pz;
				out.railCenterX = bx + 0.5 * (minX + maxX);
				out.railCenterZ = bz + 0.5 * (minZ + maxZ);
				out.axisMask = mask == 0 ? (byte) 3 : mask;
				return true;
			}
		}
		return false;
	}

	/**
	 * Checks whether {@code (bx, by, bz)} has at least one horizontal cardinal neighbor belonging to
	 * {@code parcours:ceiling_grips} (connected monkey-bar span) rather than being an isolated vertical post.
	 */
	private static boolean hasHorizontalContinuity(Level level, int bx, int by, int bz, BlockPos.MutableBlockPos scratch) {
		for (int i = 0; i < 4; i++) {
			scratch.set(bx + CARDINAL_DX[i], by, bz + CARDINAL_DZ[i]);
			BlockState neighbor = level.getBlockState(scratch);
			if (neighbor.is(ParcoursBlockTags.CEILING_GRIPS)) {
				return true;
			}
		}
		return false;
	}

	/** Zero-allocation vertical clearance check underneath {@code gripBottomY}. */
	public static boolean hasHangClearance(
		Level level, double x, double z, double gripBottomY, double requiredClearance, BlockPos.MutableBlockPos mpos
	) {
		return hasHangClearanceIgnoringColumn(level, x, z, gripBottomY, requiredClearance, Integer.MIN_VALUE, Integer.MIN_VALUE, mpos);
	}

	private static boolean hasHangClearanceIgnoringColumn(
		Level level, double x, double z, double gripBottomY, double requiredClearance,
		int ignoreColX, int ignoreColZ, BlockPos.MutableBlockPos mpos
	) {
		double minY = gripBottomY - requiredClearance, maxY = gripBottomY - 0.04;
		double bMinX = x - BODY_HALF_WIDTH, bMaxX = x + BODY_HALF_WIDTH;
		double bMinZ = z - BODY_HALF_WIDTH, bMaxZ = z + BODY_HALF_WIDTH;
		int yStart = Mth.floor(minY), yEnd = Mth.floor(maxY);

		for (int bx = Mth.floor(bMinX); bx <= Mth.floor(bMaxX); bx++) {
			for (int bz = Mth.floor(bMinZ); bz <= Mth.floor(bMaxZ); bz++) {
				if (bx == ignoreColX && bz == ignoreColZ) {
					continue;
				}
				for (int by = yStart; by <= yEnd; by++) {
					mpos.set(bx, by, bz);
					VoxelShape s = level.getBlockState(mpos).getCollisionShape(level, mpos);
					if (!s.isEmpty()
						&& bx + s.max(Direction.Axis.X) > bMinX && bx + s.min(Direction.Axis.X) < bMaxX
						&& by + s.max(Direction.Axis.Y) > minY && by + s.min(Direction.Axis.Y) < maxY
						&& bz + s.max(Direction.Axis.Z) > bMinZ && bz + s.min(Direction.Axis.Z) < bMaxZ) {
						return false;
					}
				}
			}
		}
		return true;
	}
}
