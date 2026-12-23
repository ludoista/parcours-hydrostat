package dev.ludoista.parcours.physics.ground;

import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import dev.ludoista.parcours.physics.VoxelColumnProbe;

/**
 * Zero-allocation AABB-footprint surface and continuous-slope sampler for {@link SlideAction}.
 * Evaluates the full {@code 0.6 x 0.6} compact player footprint ({@code ±0.299}) via a single
 * pre-allocated {@link Shapes.DoubleLineConsumer} so ground-snap never buries the rear of the
 * hitbox inside an upper stair/block edge, while preserving continuous descent on 45° stairs
 * even at Over-Flow speeds ({@code >= 0.50} blocks/tick).
 */
public final class SlopeProbe {
	public static final double MIN_SLOPE_DELTA = 0.03;
	public static final double MAX_SLOPE_DROP = 0.75;
	public static final double MAX_FAST_STAIR_DROP = 1.15;
	public static final double MAX_SLIDE_STEP_UP = 0.50;
	public static final double FOOTPRINT_HALF_WIDTH = 0.299;
	public static final double COMPACT_HEIGHT = 0.85;

	public enum Kind {
		FLAT,
		DOWNHILL_SLOPE,
		UPHILL_STEP,
		WALL_BLOCK,
		DROP_OFF
	}

	/** Pre-allocated mutable probe result and zero-alloc VoxelShape box scanner. */
	public static final class Result {
		public Kind kind = Kind.FLAT;
		public double floorTopY;
		public double dropY;
		public double riseY;
		public float friction = 0.6f;
		public float speedFactor = 1.0f;
		final BlockPos.MutableBlockPos scratchPos = new BlockPos.MutableBlockPos();
		final BoxScanner scanner = new BoxScanner();

		public void reset() {
			this.kind = Kind.FLAT;
			this.floorTopY = 0.0;
			this.dropY = 0.0;
			this.riseY = 0.0;
			this.friction = 0.6f;
			this.speedFactor = 1.0f;
		}
	}

	/** Zero-allocation {@link Shapes.DoubleLineConsumer} reused across all support & clearance scans. */
	static final class BoxScanner implements Shapes.DoubleLineConsumer {
		double footMinX;
		double footMaxX;
		double footMinZ;
		double footMaxZ;
		double minY;
		double maxY;
		int curBx;
		int curBy;
		int curBz;
		boolean clearanceMode;
		double maxSupportY;
		boolean clearanceBlocked;

		void beginSupport(double cx, double cz, double minY, double maxY) {
			this.footMinX = cx - FOOTPRINT_HALF_WIDTH;
			this.footMaxX = cx + FOOTPRINT_HALF_WIDTH;
			this.footMinZ = cz - FOOTPRINT_HALF_WIDTH;
			this.footMaxZ = cz + FOOTPRINT_HALF_WIDTH;
			this.minY = minY;
			this.maxY = maxY;
			this.clearanceMode = false;
			this.maxSupportY = Double.NEGATIVE_INFINITY;
		}

		void beginClearance(double cx, double cz, double bottomY, double topY) {
			this.footMinX = cx - FOOTPRINT_HALF_WIDTH;
			this.footMaxX = cx + FOOTPRINT_HALF_WIDTH;
			this.footMinZ = cz - FOOTPRINT_HALF_WIDTH;
			this.footMaxZ = cz + FOOTPRINT_HALF_WIDTH;
			this.minY = bottomY;
			this.maxY = topY;
			this.clearanceMode = true;
			this.clearanceBlocked = false;
		}

		@Override
		public void consume(double x0, double y0, double z0, double x1, double y1, double z1) {
			double wx0 = this.curBx + x0;
			double wx1 = this.curBx + x1;
			if (wx1 <= this.footMinX || wx0 >= this.footMaxX) {
				return;
			}
			double wz0 = this.curBz + z0;
			double wz1 = this.curBz + z1;
			if (wz1 <= this.footMinZ || wz0 >= this.footMaxZ) {
				return;
			}
			double wy0 = this.curBy + y0;
			double wy1 = this.curBy + y1;
			if (this.clearanceMode) {
				if (wy1 > this.minY && wy0 < this.maxY) {
					this.clearanceBlocked = true;
				}
			} else {
				if (wy1 <= this.maxY && wy1 >= this.minY && wy1 > this.maxSupportY) {
					this.maxSupportY = wy1;
				}
			}
		}
	}

	private SlopeProbe() {
	}

	/**
	 * Pure classification helper for vertical elevation delta between previous Y and sampled floor top Y.
	 */
	public static Kind classifyDeltaY(double prevY, double floorTopY) {
		if (Double.isNaN(floorTopY)) {
			return Kind.DROP_OFF;
		}
		double drop = prevY - floorTopY;
		if (drop > MAX_SLOPE_DROP) {
			return Kind.DROP_OFF;
		}
		if (drop >= MIN_SLOPE_DELTA) {
			return Kind.DOWNHILL_SLOPE;
		}
		double rise = floorTopY - prevY;
		if (rise > MAX_SLIDE_STEP_UP) {
			return Kind.WALL_BLOCK;
		}
		if (rise > MIN_SLOPE_DELTA) {
			return Kind.UPHILL_STEP;
		}
		return Kind.FLAT;
	}

	/**
	 * Pure continuity classifier for high-speed ({@code >= 0.50} b/tick) 45° stair descents where
	 * a single tick can cross two 0.50-block treads ({@code drop in (0.75, 1.15]}): requires an
	 * intermediate tread at the tick midpoint so sheer {@code 1+}-block cliffs still launch into {@link Kind#DROP_OFF}.
	 */
	public static Kind classifyFootprintStep(double prevY, double midSupportY, double endSupportY) {
		if (Double.isNaN(endSupportY)) {
			return Kind.DROP_OFF;
		}
		double drop = prevY - endSupportY;
		if (drop >= MIN_SLOPE_DELTA && drop <= MAX_SLOPE_DROP) {
			return Kind.DOWNHILL_SLOPE;
		}
		if (drop > MAX_SLOPE_DROP && drop <= MAX_FAST_STAIR_DROP) {
			if (!Double.isNaN(midSupportY)
				&& (prevY - midSupportY) <= MAX_SLOPE_DROP
				&& (midSupportY - endSupportY) <= MAX_SLOPE_DROP) {
				return Kind.DOWNHILL_SLOPE;
			}
			return Kind.DROP_OFF;
		}
		if (drop > MAX_FAST_STAIR_DROP) {
			return Kind.DROP_OFF;
		}
		return classifyDeltaY(prevY, endSupportY);
	}

	/**
	 * Computes the highest solid supporting {@code worldMaxY} under the full {@code 0.6 x 0.6}
	 * footprint {@code [cx ± 0.299] x [cz ± 0.299]} within {@code [minSearchY, maxSearchY]}.
	 */
	public static double sampleFootprintSupportY(
		BlockGetter level,
		Result out,
		double cx,
		double cz,
		double minSearchY,
		double maxSearchY
	) {
		BoxScanner sc = out.scanner;
		sc.beginSupport(cx, cz, minSearchY, maxSearchY);
		BlockPos.MutableBlockPos pos = out.scratchPos;

		int minBx = Mth.floor(sc.footMinX);
		int maxBx = Mth.floor(sc.footMaxX);
		int minBz = Mth.floor(sc.footMinZ);
		int maxBz = Mth.floor(sc.footMaxZ);
		// Include by - 1 because tall VoxelShapes (fences, walls: height 1.50) protrude 0.50 blocks above their cell
		int minBy = Mth.floor(minSearchY) - 1;
		int maxBy = Mth.floor(maxSearchY);

		for (int bx = minBx; bx <= maxBx; bx++) {
			for (int bz = minBz; bz <= maxBz; bz++) {
				for (int by = maxBy; by >= minBy; by--) {
					if (by + 1.55 <= sc.maxSupportY) {
						break;
					}
					pos.set(bx, by, bz);
					BlockState state = level.getBlockState(pos);
					if (state.isAir()) {
						continue;
					}
					VoxelShape shape = state.getCollisionShape(level, pos);
					if (shape.isEmpty()) {
						continue;
					}
					sc.curBx = bx;
					sc.curBy = by;
					sc.curBz = bz;
					if (shape == Shapes.block()) {
						sc.consume(0.0, 0.0, 0.0, 1.0, 1.0, 1.0);
					} else {
						shape.forAllBoxes(sc);
					}
				}
			}
		}
		return sc.maxSupportY == Double.NEGATIVE_INFINITY ? Double.NaN : sc.maxSupportY;
	}

	/**
	 * Returns {@code true} when the compact volume {@code [cx ± 0.299] x [bottomY, topY] x [cz ± 0.299]}
	 * has zero intersection with any solid {@link VoxelShape} sub-box.
	 */
	public static boolean isFootprintVolumeClear(
		BlockGetter level,
		Result out,
		double cx,
		double cz,
		double bottomY,
		double topY
	) {
		BoxScanner sc = out.scanner;
		sc.beginClearance(cx, cz, bottomY, topY);
		BlockPos.MutableBlockPos pos = out.scratchPos;

		int minBx = Mth.floor(sc.footMinX);
		int maxBx = Mth.floor(sc.footMaxX);
		int minBz = Mth.floor(sc.footMinZ);
		int maxBz = Mth.floor(sc.footMaxZ);
		// Include by - 1 so tall VoxelShapes (fences/walls: height 1.50) protruding into bottomY are never missed
		int minBy = Mth.floor(bottomY) - 1;
		int maxBy = Mth.floor(topY);

		for (int bx = minBx; bx <= maxBx; bx++) {
			for (int bz = minBz; bz <= maxBz; bz++) {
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
					sc.curBx = bx;
					sc.curBy = by;
					sc.curBz = bz;
					if (shape == Shapes.block()) {
						sc.consume(0.0, 0.0, 0.0, 1.0, 1.0, 1.0);
					} else {
						shape.forAllBoxes(sc);
					}
					if (sc.clearanceBlocked) {
						return false;
					}
				}
			}
		}
		return true;
	}

	/**
	 * Probes the full AABB footprint after horizontal movement, guaranteeing zero burial on block edges
	 * and continuous high-speed descent on 45° stairs.
	 */
	public static void probe(
		BlockGetter level,
		double prevX,
		double prevY,
		double prevZ,
		double x,
		double z,
		float dirX,
		float dirZ,
		Result out
	) {
		out.reset();
		double supportY = sampleFootprintSupportY(level, out, x, z, prevY - 1.25, prevY + 0.04);
		double midSupportY = Double.NaN;
		if (!Double.isNaN(supportY)) {
			double drop = prevY - supportY;
			if (drop > MAX_SLOPE_DROP && drop <= MAX_FAST_STAIR_DROP) {
				midSupportY = sampleFootprintSupportY(
					level, out, (prevX + x) * 0.5, (prevZ + z) * 0.5, prevY - 1.25, prevY + 0.04
				);
			}
		}

		Kind kind = classifyFootprintStep(prevY, midSupportY, supportY);

		// Verify full compact hitbox clearance at the target snap height so we NEVER bury into a step
		if (kind == Kind.DOWNHILL_SLOPE
			&& !isFootprintVolumeClear(level, out, x, z, supportY + 1.0e-3, supportY + COMPACT_HEIGHT)) {
			kind = Kind.FLAT;
			supportY = prevY;
		}

		// When sliding flat, also peek slightly ahead for a rideable low uphill step (<= 0.50)
		if (kind == Kind.FLAT) {
			double aheadX = x + dirX * 0.36;
			double aheadZ = z + dirZ * 0.36;
			double aheadTopY = VoxelColumnProbe.sampleColumnTopY(
				level, out.scratchPos, aheadX, prevY - 0.10, aheadZ, prevY + 0.90
			);
			if (!Double.isNaN(aheadTopY)) {
				double aheadRise = aheadTopY - prevY;
				if (aheadRise > MIN_SLOPE_DELTA && aheadRise <= MAX_SLIDE_STEP_UP) {
					kind = Kind.UPHILL_STEP;
					supportY = aheadTopY;
				}
			}
		}

		out.kind = kind;
		out.floorTopY = Double.isNaN(supportY) ? prevY : supportY;
		out.dropY = (kind == Kind.DOWNHILL_SLOPE) ? (prevY - supportY) : 0.0;
		out.riseY = (kind == Kind.UPHILL_STEP) ? (supportY - prevY) : 0.0;

		if (!Double.isNaN(supportY)) {
			BlockPos.MutableBlockPos pos = out.scratchPos;
			pos.set(Mth.floor(x), Mth.floor(supportY - 0.05), Mth.floor(z));
			BlockState state = level.getBlockState(pos);
			if (state.isAir()) {
				pos.set(Mth.floor(x - dirX * 0.22), Mth.floor(supportY - 0.05), Mth.floor(z - dirZ * 0.22));
				state = level.getBlockState(pos);
			}
			if (!state.isAir()) {
				out.friction = state.getBlock().getFriction();
				out.speedFactor = state.getBlock().getSpeedFactor();
			}
		}
	}
}
