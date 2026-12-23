package dev.ludoista.parcours.physics.bar;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.shapes.VoxelShape;
import dev.ludoista.parcours.registry.ParcoursBlockTags;

/**
 * Zero-allocation geometric probe for vertical axial poles ({@code parcours:poles})
 * and cylindrical orbital clearance around the pole axis.
 */
public final class PoleProbe {
	public static final double ORBIT_RADIUS = 0.58;
	public static final double MIN_GRAB_DIST = 0.20;
	public static final double MAX_GRAB_DIST = 0.90;
	public static final double AXIAL_MIN_BOUND = 0.25;
	public static final double AXIAL_MAX_BOUND = 0.75;
	public static final double MIN_GROUNDED_POLE_HEIGHT = 2.0;
	public static final double MAX_LOW_FENCE_HEIGHT = 1.55;
	private static final double RING_HALF_WIDTH = 0.26;
	private static final int MAX_COLUMN_SCAN = 12;

	private static final double[] OCT_COS = {1.0, 0.70710678, 0.0, -0.70710678, -1.0, -0.70710678, 0.0, 0.70710678};
	private static final double[] OCT_SIN = {0.0, 0.70710678, 1.0, 0.70710678, 0.0, -0.70710678, -1.0, -0.70710678};

	private PoleProbe() {
	}

	/** Pre-allocated probe output buffer (stored once per {@code ParkourState}). */
	public static final class Result {
		public boolean found;
		public int blockX, blockY, blockZ;
		public double poleX, poleZ, dist, topY, bottomY;
		public boolean orbitalClearance;
		public final BlockPos.MutableBlockPos mpos = new BlockPos.MutableBlockPos();
		public final BlockPos.MutableBlockPos scratchPos = new BlockPos.MutableBlockPos();
		public final double[] scratchOrbit4 = new double[4];

		public void clear() {
			this.found = false;
			this.blockX = 0;
			this.blockY = 0;
			this.blockZ = 0;
			this.poleX = 0.0;
			this.poleZ = 0.0;
			this.dist = 0.0;
			this.topY = 0.0;
			this.bottomY = 0.0;
			this.orbitalClearance = false;
		}
	}

	/** Pure check: X/Z bounds must stay within {@code [0.25, 0.75]} (rejects flat bar walls / connected fences). */
	public static boolean isAxialPoleBounds(double minX, double maxX, double minZ, double maxZ) {
		return minX >= AXIAL_MIN_BOUND && maxX <= AXIAL_MAX_BOUND
			&& minZ >= AXIAL_MIN_BOUND && maxZ <= AXIAL_MAX_BOUND
			&& (maxX - minX) > 0.01 && (maxZ - minZ) > 0.01;
	}

	/** Validates {@code parcours:poles} tag, vertical axis/facing, and centered axial collision bounds. */
	public static boolean isAxialPoleBlock(Level level, BlockPos pos) {
		BlockState state = level.getBlockState(pos);
		if (!state.is(ParcoursBlockTags.POLES)) {
			return false;
		}
		if (state.hasProperty(BlockStateProperties.AXIS) && state.getValue(BlockStateProperties.AXIS) != Direction.Axis.Y) {
			return false;
		}
		if (state.hasProperty(BlockStateProperties.FACING) && state.getValue(BlockStateProperties.FACING).getAxis() != Direction.Axis.Y) {
			return false;
		}
		VoxelShape shape = state.getCollisionShape(level, pos);
		return !shape.isEmpty() && isAxialPoleBounds(
			shape.min(Direction.Axis.X), shape.max(Direction.Axis.X),
			shape.min(Direction.Axis.Z), shape.max(Direction.Axis.Z)
		);
	}

	/** Detects a pole-to-grid junction block that preserves a centered vertical core and connects to an axial pole. */
	public static boolean isPoleJunctionBlock(Level level, BlockPos pos, BlockPos.MutableBlockPos scratch) {
		BlockState state = level.getBlockState(pos);
		if (!state.is(ParcoursBlockTags.POLES)) return false;
		if (state.hasProperty(BlockStateProperties.AXIS) && state.getValue(BlockStateProperties.AXIS) != Direction.Axis.Y) return false;
		if (state.hasProperty(BlockStateProperties.FACING) && state.getValue(BlockStateProperties.FACING).getAxis() != Direction.Axis.Y) return false;
		VoxelShape shape = state.getCollisionShape(level, pos);
		if (shape.isEmpty()) return false;
		boolean hasCenterCore = shape.min(Direction.Axis.X) <= 0.44 && shape.max(Direction.Axis.X) >= 0.56
			&& shape.min(Direction.Axis.Z) <= 0.44 && shape.max(Direction.Axis.Z) >= 0.56;
		if (!hasCenterCore) return false;
		scratch.set(pos.getX(), pos.getY() - 1, pos.getZ());
		if (isAxialPoleBlock(level, scratch)) return true;
		scratch.set(pos.getX(), pos.getY() + 1, pos.getZ());
		return isAxialPoleBlock(level, scratch);
	}

	public static boolean isPoleColumnSegment(Level level, BlockPos pos, BlockPos.MutableBlockPos scratch) {
		return isAxialPoleBlock(level, pos) || isPoleJunctionBlock(level, pos, scratch);
	}

	/**
	 * Pure height gate: rejects isolated low fences ({@code <= 1.55} blocks above ground) when the
	 * player is grounded or in coyote time so Vault / Speed Step takes priority. Tall poles
	 * ({@code >= 2.0} blocks) or truly airborne players remain eligible.
	 */
	public static boolean isTallEnoughPole(double poleHeightBlocks, boolean playerAirborneAboveGround) {
		if (poleHeightBlocks >= MIN_GROUNDED_POLE_HEIGHT - 1.0e-4) {
			return true;
		}
		if (!playerAirborneAboveGround && poleHeightBlocks <= MAX_LOW_FENCE_HEIGHT + 1.0e-4) {
			return false;
		}
		return playerAirborneAboveGround && poleHeightBlocks > 0.75;
	}

	/** Probes the 3x3 horizontal neighborhood for the closest grabable vertical axial pole. */
	public static boolean probe(Level level, double px, double py, double pz, double bodyHeight, Result out) {
		return probe(level, px, py, pz, bodyHeight, true, out);
	}

	/**
	 * Probes the 3x3 horizontal neighborhood for the closest grabable vertical axial pole,
	 * rejecting isolated low fences ({@code <= 1.55} blocks) when the player is grounded/coyote.
	 */
	public static boolean probe(
		Level level, double px, double py, double pz, double bodyHeight,
		boolean playerAirborneAboveGround, Result out
	) {
		out.clear();
		int baseX = Mth.floor(px), baseZ = Mth.floor(pz);
		int chestY = Mth.floor(py + bodyHeight * 0.58), waistY = Mth.floor(py + 0.35);
		double bestDist = Double.MAX_VALUE;
		int bestX = 0, bestY = 0, bestZ = 0;
		boolean any = false;
		BlockPos.MutableBlockPos mpos = out.mpos;

		for (int dx = -1; dx <= 1; dx++) {
			for (int dz = -1; dz <= 1; dz++) {
				int bx = baseX + dx, bz = baseZ + dz;
				double dist = Math.hypot(px - (bx + 0.5), pz - (bz + 0.5));
				if (dist < MIN_GRAB_DIST || dist > MAX_GRAB_DIST || dist >= bestDist) {
					continue;
				}
				mpos.set(bx, chestY, bz);
				int hitY = isAxialPoleBlock(level, mpos) ? chestY : Integer.MIN_VALUE;
				if (hitY == Integer.MIN_VALUE && waistY != chestY) {
					mpos.set(bx, waistY, bz);
					if (isAxialPoleBlock(level, mpos)) {
						hitY = waistY;
					}
				}
				if (hitY != Integer.MIN_VALUE) {
					bestDist = dist;
					bestX = bx;
					bestY = hitY;
					bestZ = bz;
					any = true;
				}
			}
		}
		if (!any) {
			return false;
		}

		int topBlockY = bestY;
		for (int dy = 1; dy <= MAX_COLUMN_SCAN; dy++) {
			mpos.set(bestX, bestY + dy, bestZ);
			if (isPoleColumnSegment(level, mpos, out.scratchPos)) topBlockY = bestY + dy; else break;
		}
		mpos.set(bestX, topBlockY, bestZ);
		VoxelShape topShape = level.getBlockState(mpos).getCollisionShape(level, mpos);
		double topY = topBlockY + (topShape.isEmpty() ? 1.0 : topShape.max(Direction.Axis.Y));

		double bottomY = bestY;
		for (int dy = 1; dy <= MAX_COLUMN_SCAN; dy++) {
			mpos.set(bestX, bestY - dy, bestZ);
			if (isPoleColumnSegment(level, mpos, out.scratchPos)) bottomY = bestY - dy; else break;
		}

		double poleHeight = topY - bottomY;
		if (!isTallEnoughPole(poleHeight, playerAirborneAboveGround)) {
			return false;
		}

		out.found = true;
		out.blockX = bestX;
		out.blockY = bestY;
		out.blockZ = bestZ;
		out.poleX = bestX + 0.5;
		out.poleZ = bestZ + 0.5;
		out.dist = bestDist;
		out.topY = topY;
		out.bottomY = bottomY;
		out.orbitalClearance = hasOrbitalClearance(level, bestX, bestZ, out.poleX, out.poleZ, py, bodyHeight, mpos);
		return true;
	}

	/** Checks whether the cylindrical orbital ring (R = 0.58) is free of solid neighbors across all 8 octants. */
	public static boolean hasOrbitalClearance(
		Level level, int poleBlockX, int poleBlockZ, double poleX, double poleZ,
		double bodyBottomY, double bodyHeight, BlockPos.MutableBlockPos mpos
	) {
		double minY = bodyBottomY + 0.10, maxY = bodyBottomY + bodyHeight - 0.05;
		int yStart = Mth.floor(minY), yEnd = Mth.floor(maxY);

		for (int i = 0; i < 8; i++) {
			double sx = poleX + OCT_COS[i] * ORBIT_RADIUS;
			double sz = poleZ + OCT_SIN[i] * ORBIT_RADIUS;
			double bMinX = sx - RING_HALF_WIDTH, bMaxX = sx + RING_HALF_WIDTH;
			double bMinZ = sz - RING_HALF_WIDTH, bMaxZ = sz + RING_HALF_WIDTH;

			for (int bx = Mth.floor(bMinX); bx <= Mth.floor(bMaxX); bx++) {
				for (int bz = Mth.floor(bMinZ); bz <= Mth.floor(bMaxZ); bz++) {
					if (bx == poleBlockX && bz == poleBlockZ) {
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
		}
		return true;
	}
}
