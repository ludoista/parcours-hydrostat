package dev.ludoista.parcours.physics.ground;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.VoxelShape;
import dev.ludoista.parcours.physics.VoxelColumnProbe;

/**
 * Zero-allocation forward aperture probe for {@code UNDER} maneuvers: detects a vertical
 * {@code [Block, Air, Block]} window or a suspended overhead bar approached from above.
 */
public final class UnderApertureProbe {
	public static final double MIN_SCAN_DIST = 0.15;
	public static final double MAX_SCAN_DIST = 1.35;
	public static final double MIN_LINTEL_REL_Y = 0.30;
	public static final double MAX_LINTEL_REL_Y = 1.90;
	public static final double MAX_BAR_THICKNESS = 1.35;
	public static final double MIN_WINDOW_HEIGHT = 0.90;
	public static final double MAX_WINDOW_HEIGHT = 1.75;
	public static final double MIN_SUSPENDED_AIR_BELOW = 0.95;
	public static final double MAX_AIR_SHIN_CLEAR = 0.62;
	public static final double MAX_GROUND_JUMP_SILL = 1.15;
	public static final double MIN_FEET_BELOW_LINTEL = 0.25;
	public static final double REQUIRED_EXIT_HEIGHT = 0.85;

	private static final int FRONT_SCAN_STEPS = 10;
	private static final double THICKNESS_STEP = 0.15;
	private static final double LATERAL_OFFSET = 0.18;

	private UnderApertureProbe() {
	}

	/** Column-query abstraction enabling zero-alloc runtime probing and pure JUnit 5 grid tests. */
	public interface ColumnSampler {
		double findLintelBottomY(double wx, double wz, double minY, double maxY);
		double findSillTopY(double wx, double wz, double minY, double maxY);
		boolean isBandClear(double wx, double wz, double minY, double maxY);
	}

	/** Pre-allocated result & scratch buffer owned by {@code ParkourState}. */
	public static final class Result {
		public boolean found;
		public double lintelBottomY;
		public double sillTopY;
		public boolean hasSill;
		public double windowHeight;
		public double barStartDist;
		public double barEndDist;
		public double anchorX;
		public double anchorY;
		public double anchorZ;
		public String diagReason = "";

		final BlockPos.MutableBlockPos scratchPos = new BlockPos.MutableBlockPos();
		final BlockGetterSampler scratchSampler = new BlockGetterSampler(this.scratchPos);

		public void clear() {
			this.found = false;
			this.hasSill = false;
			this.lintelBottomY = this.sillTopY = this.windowHeight = 0.0;
			this.barStartDist = this.barEndDist = 0.0;
			this.anchorX = this.anchorY = this.anchorZ = 0.0;
			this.diagReason = "";
		}
	}

	/** Pure geometric validation of a candidate aperture against all {@code UNDER} constraints. */
	public static boolean isValidAperture(
		double feetY, double lintelBottomY, boolean hasSill, double sillTopY,
		double barThickness, boolean windowClear, boolean exitClear, double maxShinClear
	) {
		if (!windowClear || !exitClear || barThickness < 0.0 || barThickness > MAX_BAR_THICKNESS + 1.0e-4) {
			return false;
		}
		if (lintelBottomY < feetY + MIN_LINTEL_REL_Y - 1.0e-4 || lintelBottomY > feetY + MAX_LINTEL_REL_Y + 1.0e-4) {
			return false;
		}
		if (feetY > lintelBottomY - MIN_FEET_BELOW_LINTEL + 1.0e-4) {
			return false;
		}
		if (hasSill) {
			double windowH = lintelBottomY - sillTopY;
			return windowH >= MIN_WINDOW_HEIGHT - 1.0e-4
				&& windowH <= MAX_WINDOW_HEIGHT + 1.0e-4
				&& feetY >= sillTopY - maxShinClear - 1.0e-4;
		}
		return (feetY + 1.80 > lintelBottomY + 0.05) && (feetY >= lintelBottomY - 1.55);
	}

	public static boolean probe(
		BlockGetter level, double px, double feetY, double pz,
		double fx, double fz, boolean allowGroundedSillJump, Result out
	) {
		return probe(level, px, feetY, pz, fx, fz, allowGroundedSillJump, MAX_SCAN_DIST, out);
	}

	public static boolean probe(
		BlockGetter level, double px, double feetY, double pz,
		double fx, double fz, boolean allowGroundedSillJump, double maxScanDist, Result out
	) {
		if (level == null) {
			out.clear();
			return false;
		}
		out.scratchSampler.level = level;
		boolean found = probe(out.scratchSampler, px, feetY, pz, fx, fz, allowGroundedSillJump, maxScanDist, out);
		out.scratchSampler.level = null;
		return found;
	}

	public static boolean probe(
		ColumnSampler sampler, double px, double feetY, double pz,
		double fx, double fz, boolean allowGroundedSillJump, Result out
	) {
		return probe(sampler, px, feetY, pz, fx, fz, allowGroundedSillJump, MAX_SCAN_DIST, out);
	}

	public static boolean probe(
		ColumnSampler sampler, double px, double feetY, double pz,
		double fx, double fz, boolean allowGroundedSillJump, double maxScanDist, Result out
	) {
		out.clear();
		double lenSq = fx * fx + fz * fz;
		if (sampler == null || lenSq < 1.0e-5) {
			return false;
		}
		double invLen = 1.0 / Math.sqrt(lenSq);
		double nx = fx * invLen, nz = fz * invLen;
		double rightX = -nz, rightZ = nx;
		double minLintelY = feetY + MIN_LINTEL_REL_Y, maxLintelY = feetY + MAX_LINTEL_REL_Y;
		double maxShinClear = allowGroundedSillJump ? MAX_GROUND_JUMP_SILL : MAX_AIR_SHIN_CLEAR;

		// Step A: Find upper bar / lintel bottom ahead in [0.15, maxScanDist]
		double barStartDist = Double.NaN;
		double lintelBottomY = Double.NaN;
		for (int i = 0; i < FRONT_SCAN_STEPS; i++) {
			double dist = Mth.lerp((double) i / (FRONT_SCAN_STEPS - 1), MIN_SCAN_DIST, maxScanDist);
			double candBottom = sampler.findLintelBottomY(px + nx * dist, pz + nz * dist, minLintelY, maxLintelY);
			if (!Double.isNaN(candBottom)) {
				barStartDist = dist;
				lintelBottomY = candBottom;
				break;
			}
		}
		if (Double.isNaN(lintelBottomY)) {
			out.diagReason = "NO_LINTEL";
			return false;
		}

		// Step A2: Validate front entry edge (reject if already underneath the same continuous low ceiling)
		if (!sampler.isBandClear(px, pz, lintelBottomY + 0.02, lintelBottomY + 0.30)) {
			out.lintelBottomY = lintelBottomY;
			out.barStartDist = barStartDist;
			out.diagReason = "ALREADY_UNDER_CEILING";
			return false;
		}

		// Step B: Probe sill at entry column and apply dual thickness rule (suspended bar vs. house/bridge window)
		double entryX = px + nx * (barStartDist + 0.08);
		double entryZ = pz + nz * (barStartDist + 0.08);
		double sillTopY = sampler.findSillTopY(entryX, entryZ, feetY - 0.85, lintelBottomY - 0.05);
		boolean hasSill = !Double.isNaN(sillTopY);
		if (hasSill) {
			double sampledSupportY = sampler.findSillTopY(px, pz, feetY - 1.65, feetY + 0.10);
			double supportFloorY = Double.isNaN(sampledSupportY) ? feetY : sampledSupportY;
			if (sillTopY > supportFloorY + 0.25 && feetY < sillTopY - 0.04) {
				out.lintelBottomY = lintelBottomY;
				out.sillTopY = sillTopY;
				out.hasSill = true;
				out.barStartDist = barStartDist;
				out.diagReason = "ELEVATED_SILL_WINDOW";
				return false;
			}
		}

		double barEndDist = Double.NaN;
		if (!hasSill) {
			// Suspended overhead bar without sill: require thin bar (<= 1.35 blocks; rejects thick cave ceilings)
			for (double d = barStartDist + THICKNESS_STEP; d <= barStartDist + MAX_BAR_THICKNESS + 0.08; d += THICKNESS_STEP) {
				if (sampler.isBandClear(px + nx * d, pz + nz * d, lintelBottomY + 0.02, lintelBottomY + 0.25)) {
					barEndDist = d;
					break;
				}
			}
			if (Double.isNaN(barEndDist)) {
				out.lintelBottomY = lintelBottomY;
				out.barStartDist = barStartDist;
				out.diagReason = "THICK_CEILING";
				return false;
			}
		} else {
			// Window [Block, Air, Block/Roof]: roof at Y+2 may continue into an indoor room/bridge.
			// Find where the lower sill ends, or confirm the window air band stays clear across a 1-2 block duct.
			double sillEndDist = Double.NaN;
			for (double d = barStartDist + THICKNESS_STEP; d <= barStartDist + MAX_BAR_THICKNESS + 0.15; d += THICKNESS_STEP) {
				if (Double.isNaN(sampler.findSillTopY(px + nx * d, pz + nz * d, sillTopY - 0.35, lintelBottomY - 0.05))) {
					sillEndDist = d;
					break;
				}
			}
			if (Double.isNaN(sillEndDist)) {
				double ductMinY = sillTopY + 0.03;
				double ductMaxY = lintelBottomY - 0.03;
				boolean ductClear = ductMaxY > ductMinY;
				for (double d = barStartDist + THICKNESS_STEP; ductClear && d <= barStartDist + 1.15 + 1.0e-4; d += THICKNESS_STEP) {
					if (!isThreeColClear(sampler, px + nx * d, pz + nz * d, rightX, rightZ, ductMinY, ductMaxY)) {
						ductClear = false;
					}
				}
				if (!ductClear) {
					out.lintelBottomY = lintelBottomY;
					out.sillTopY = sillTopY;
					out.hasSill = true;
					out.barStartDist = barStartDist;
					out.diagReason = "WINDOW_BLOCKED";
					return false;
				}
			}
			barEndDist = !Double.isNaN(sillEndDist) ? sillEndDist : (barStartDist + 1.00);
		}

		// Step C: Measure 3-column clear window band and exit clearance (below roof height)
		double barMidDist = Math.min(barStartDist + 0.05, 0.5 * (barStartDist + barEndDist));
		double sx = px + nx * barMidDist;
		double sz = pz + nz * barMidDist;

		double bandMinY = hasSill ? (sillTopY + 0.03) : (lintelBottomY - MIN_SUSPENDED_AIR_BELOW);
		double bandMaxY = lintelBottomY - 0.03;
		boolean windowClear = bandMaxY > bandMinY && isThreeColClear(sampler, sx, sz, rightX, rightZ, bandMinY, bandMaxY);

		double exitBaseY = hasSill ? (sillTopY + 0.03) : (lintelBottomY - 0.92);
		double exitTopY = exitBaseY + REQUIRED_EXIT_HEIGHT;
		boolean exitClear = isThreeColClear(sampler, px + nx * (barEndDist + 0.30), pz + nz * (barEndDist + 0.30), rightX, rightZ, exitBaseY, exitTopY)
			&& isThreeColClear(sampler, px + nx * (barEndDist + 0.80), pz + nz * (barEndDist + 0.80), rightX, rightZ, exitBaseY, exitTopY);

		// Step D: Validate full capture window
		if (!isValidAperture(feetY, lintelBottomY, hasSill, sillTopY, barEndDist - barStartDist, windowClear, exitClear, maxShinClear)) {
			out.lintelBottomY = lintelBottomY;
			out.sillTopY = sillTopY;
			out.hasSill = hasSill;
			out.barStartDist = barStartDist;
			out.barEndDist = barEndDist;
			out.diagReason = !windowClear ? "WINDOW_BLOCKED" : (!exitClear ? "EXIT_BLOCKED" : "INVALID_APERTURE");
			return false;
		}

		out.found = true;
		out.diagReason = "OK";
		out.lintelBottomY = lintelBottomY;
		out.sillTopY = hasSill ? sillTopY : (lintelBottomY - MIN_SUSPENDED_AIR_BELOW);
		out.hasSill = hasSill;
		out.windowHeight = hasSill ? (lintelBottomY - sillTopY) : MIN_SUSPENDED_AIR_BELOW;
		out.barStartDist = barStartDist;
		out.barEndDist = barEndDist;
		out.anchorX = sx;
		out.anchorY = lintelBottomY;
		out.anchorZ = sz;
		return true;
	}

	private static boolean isThreeColClear(
		ColumnSampler s, double wx, double wz, double rx, double rz, double minY, double maxY
	) {
		return s.isBandClear(wx, wz, minY, maxY)
			&& s.isBandClear(wx + rx * LATERAL_OFFSET, wz + rz * LATERAL_OFFSET, minY, maxY)
			&& s.isBandClear(wx - rx * LATERAL_OFFSET, wz - rz * LATERAL_OFFSET, minY, maxY);
	}

	private static final class BlockGetterSampler implements ColumnSampler {
		final BlockPos.MutableBlockPos pos;
		BlockGetter level;

		BlockGetterSampler(BlockPos.MutableBlockPos pos) {
			this.pos = pos;
		}

		@Override
		public double findLintelBottomY(double wx, double wz, double minY, double maxY) {
			int bx = Mth.floor(wx), bz = Mth.floor(wz);
			double lx = wx - bx, lz = wz - bz;
			for (int by = Mth.floor(minY); by <= Mth.floor(maxY); by++) {
				this.pos.set(bx, by, bz);
				BlockState st = this.level.getBlockState(this.pos);
				if (st.isAir()) continue;
				VoxelShape shape = st.getCollisionShape(this.level, this.pos);
				double localMin = shape.isEmpty() ? Double.POSITIVE_INFINITY : shape.min(Direction.Axis.Y, lz, lx);
				if (localMin == Double.POSITIVE_INFINITY) continue;
				double worldMin = by + localMin;
				if (worldMin >= minY - 1.0e-4 && worldMin <= maxY + 1.0e-4
					&& !VoxelColumnProbe.isPointSolidAt(this.level, this.pos, wx, worldMin - 0.04, wz)) {
					return worldMin;
				}
			}
			return Double.NaN;
		}

		@Override
		public double findSillTopY(double wx, double wz, double minY, double maxY) {
			int bx = Mth.floor(wx), bz = Mth.floor(wz);
			double lx = wx - bx, lz = wz - bz;
			for (int by = Mth.floor(maxY); by >= Mth.floor(minY) - 1; by--) {
				this.pos.set(bx, by, bz);
				BlockState st = this.level.getBlockState(this.pos);
				if (st.isAir()) continue;
				VoxelShape shape = st.getCollisionShape(this.level, this.pos);
				double localTop = shape.isEmpty() ? Double.NEGATIVE_INFINITY : shape.max(Direction.Axis.Y, lz, lx);
				if (localTop == Double.NEGATIVE_INFINITY) continue;
				double worldTop = by + localTop;
				if (worldTop > maxY + 0.05) continue;
				return worldTop >= minY - 0.05 ? worldTop : Double.NaN;
			}
			return Double.NaN;
		}

		@Override
		public boolean isBandClear(double wx, double wz, double minY, double maxY) {
			return VoxelColumnProbe.isVerticalBandClear(this.level, this.pos, wx, minY, maxY, wz);
		}
	}
}
