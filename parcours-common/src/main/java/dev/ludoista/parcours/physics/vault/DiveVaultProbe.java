package dev.ludoista.parcours.physics.vault;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.VoxelShape;
import dev.ludoista.parcours.physics.VoxelColumnProbe;

/**
 * Zero-allocation forward geometry probe for confined 1-block window Dive-Vaults
 * ({@code [Block at Y, 1-Block Air at Y+1, Block/Lintel at Y+2]}).
 * Returns {@code false} whenever no low lintel is present ({@code windowHeight > 1.38}).
 */
public final class DiveVaultProbe {
	public static final double MIN_SCAN_DIST = 0.20, MAX_SCAN_DIST = 1.75, SERVER_MAX_SCAN_DIST = 2.20;
	public static final double MIN_SILL_HEIGHT = 0.55, MAX_SILL_HEIGHT = 1.25, MAX_SILL_DEPTH = 2.35;
	public static final double MIN_WINDOW_HEIGHT = 0.90, MAX_WINDOW_HEIGHT = 1.38, REQUIRED_EXIT_HEIGHT = 0.90;
	private static final int FRONT_SCAN_STEPS = 12, BINARY_REFINE_STEPS = 3;
	private static final double DEPTH_STEP = 0.15, PASS_THROUGH_DROP = 0.45, LATERAL_OFFSET = 0.18, NORMAL_EPS = 0.14;

	private DiveVaultProbe() {
	}

	/** Column-query abstraction enabling zero-alloc runtime probing and pure JUnit 5 grid tests. */
	public interface ColumnSampler {
		double findSillTopY(double wx, double wz, double minY, double maxY);
		double findLintelBottomY(double wx, double wz, double minY, double maxY);
		boolean isBandClear(double wx, double wz, double minY, double maxY);
		boolean isSolidSurfaceAt(double wx, double wz, double minY, double expectedTopY);
	}

	/** Pre-allocated result & scratch buffer owned by {@code ParkourState}. */
	public static final class Result {
		public boolean found, isConfinedWindow;
		public double sillTopY, sillHeight, lintelBottomY, windowHeight;
		public double barStartDist, barEndDist, sillDepth, approachDot;
		public float faceNormalX, faceNormalZ;
		public double anchorX, anchorY, anchorZ;
		final BlockPos.MutableBlockPos scratchPos = new BlockPos.MutableBlockPos();
		final BlockGetterSampler scratchSampler = new BlockGetterSampler(this.scratchPos);

		public void clear() {
			this.found = this.isConfinedWindow = false;
			this.sillTopY = this.sillHeight = this.lintelBottomY = this.windowHeight = 0.0;
			this.barStartDist = this.barEndDist = this.sillDepth = this.approachDot = 0.0;
			this.faceNormalX = this.faceNormalZ = 0.0f;
			this.anchorX = this.anchorY = this.anchorZ = 0.0;
		}
	}

	public static boolean probe(BlockGetter level, double px, double feetY, double pz, double dirX, double dirZ, boolean fromServerPacket, Result out) {
		if (level == null) {
			out.clear();
			return false;
		}
		out.scratchSampler.level = level;
		boolean found = probe(out.scratchSampler, px, feetY, pz, dirX, dirZ, fromServerPacket ? SERVER_MAX_SCAN_DIST : MAX_SCAN_DIST, out);
		out.scratchSampler.level = null;
		return found;
	}

	public static boolean probe(ColumnSampler sampler, double px, double feetY, double pz, double dirX, double dirZ, Result out) {
		return probe(sampler, px, feetY, pz, dirX, dirZ, MAX_SCAN_DIST, out);
	}

	public static boolean probe(ColumnSampler sampler, double px, double feetY, double pz, double dirX, double dirZ, double maxScanDist, Result out) {
		out.clear();
		double lenSq = dirX * dirX + dirZ * dirZ;
		if (sampler == null || lenSq < 1.0e-5) return false;
		double invLen = 1.0 / Math.sqrt(lenSq);
		double nx = dirX * invLen, nz = dirZ * invLen, rx = -nz, rz = nx;
		double minSillY = feetY + MIN_SILL_HEIGHT, maxSillY = feetY + MAX_SILL_HEIGHT;

		// 1. Scan forward for front sill face; abort immediately on full-height wall
		double prevDist = 0.0, hitDist = Double.NaN, hitTopY = Double.NaN;
		for (int i = 0; i < FRONT_SCAN_STEPS; i++) {
			double dist = Mth.lerp((double) i / (FRONT_SCAN_STEPS - 1), MIN_SCAN_DIST, maxScanDist);
			double sx = px + nx * dist, sz = pz + nz * dist;
			double topY = sampler.findSillTopY(sx, sz, minSillY, maxSillY);
			if (!Double.isNaN(topY)) {
				hitDist = dist;
				hitTopY = topY;
				break;
			}
			if (!sampler.isBandClear(sx, sz, feetY + 0.25, feetY + 1.55)) return false;
			prevDist = dist;
		}
		if (Double.isNaN(hitDist)) return false;

		double lo = prevDist, hi = hitDist, sillTopY = hitTopY;
		for (int b = 0; b < BINARY_REFINE_STEPS; b++) {
			double mid = 0.5 * (lo + hi);
			double midTop = sampler.findSillTopY(px + nx * mid, pz + nz * mid, minSillY, maxSillY);
			if (!Double.isNaN(midTop)) { hi = mid; sillTopY = midTop; } else { lo = mid; }
		}
		double barStartDist = hi, sillHeight = sillTopY - feetY;
		if (sillHeight < MIN_SILL_HEIGHT - 1.0e-4 || sillHeight > MAX_SILL_HEIGHT + 1.0e-4) return false;

		// 2. Verify true upper confinement (lintel forming 0.90..1.38-block window)
		double lintelBottomY = Double.NaN;
		for (double off = 0.05; off <= 0.36; off += 0.15) {
			double cand = sampler.findLintelBottomY(px + nx * (barStartDist + off), pz + nz * (barStartDist + off),
				sillTopY + MIN_WINDOW_HEIGHT - 0.02, sillTopY + MAX_WINDOW_HEIGHT + 0.02);
			if (!Double.isNaN(cand)) { lintelBottomY = cand; break; }
		}
		if (Double.isNaN(lintelBottomY)) return false;
		double windowHeight = lintelBottomY - sillTopY;
		if (windowHeight < MIN_WINDOW_HEIGHT - 1.0e-4 || windowHeight > MAX_WINDOW_HEIGHT + 1.0e-4) return false;
		// Reject only if player is already crouched inside a 1-block crawlspace (allow 2-block-tall hallways!)
		if (lintelBottomY - feetY < 1.45) return false;

		// 3. Measure sill depth & verify pass-through drop-off (sillDepth <= 1.45)
		double barEndDist = Double.NaN;
		for (double d = barStartDist + DEPTH_STEP; d <= barStartDist + MAX_SILL_DEPTH + 0.08; d += DEPTH_STEP) {
			double behindTop = sampler.findSillTopY(px + nx * d, pz + nz * d, sillTopY - PASS_THROUGH_DROP, lintelBottomY - 0.05);
			if (Double.isNaN(behindTop) || (sillTopY - behindTop) >= PASS_THROUGH_DROP) { barEndDist = d; break; }
		}
		if (Double.isNaN(barEndDist) || (barEndDist - barStartDist) > MAX_SILL_DEPTH + 0.08) return false;

		// 4. Verify 3-column clear window band and compact exit clearance
		double bandMinY = sillTopY + 0.03, bandMaxY = lintelBottomY - 0.03;
		if (bandMaxY <= bandMinY) return false;
		double midDist = 0.5 * (barStartDist + barEndDist);
		if (!isThreeColClear(sampler, px + nx * (barStartDist + 0.06), pz + nz * (barStartDist + 0.06), rx, rz, bandMinY, bandMaxY)
			|| !isThreeColClear(sampler, px + nx * midDist, pz + nz * midDist, rx, rz, bandMinY, bandMaxY)) return false;
		double exitTopY = bandMinY + REQUIRED_EXIT_HEIGHT;
		if (!isThreeColClear(sampler, px + nx * (barEndDist + 0.25), pz + nz * (barEndDist + 0.25), rx, rz, bandMinY, exitTopY)
			|| !isThreeColClear(sampler, px + nx * (barEndDist + 0.80), pz + nz * (barEndDist + 0.80), rx, rz, bandMinY, exitTopY)) return false;

		// 5. Estimate outward horizontal face normal & approach alignment
		double faceX = px + nx * barStartDist, faceZ = pz + nz * barStartDist;
		double intX = faceX + nx * 0.04, intZ = faceZ + nz * 0.04;
		double fnX = (sampler.isSolidSurfaceAt(intX + NORMAL_EPS, intZ, feetY, sillTopY) ? -1.0 : 0.0)
			+ (sampler.isSolidSurfaceAt(intX - NORMAL_EPS, intZ, feetY, sillTopY) ? 1.0 : 0.0);
		double fnZ = (sampler.isSolidSurfaceAt(intX, intZ + NORMAL_EPS, feetY, sillTopY) ? -1.0 : 0.0)
			+ (sampler.isSolidSurfaceAt(intX, intZ - NORMAL_EPS, feetY, sillTopY) ? 1.0 : 0.0);
		double fnLenSq = fnX * fnX + fnZ * fnZ;
		if (fnLenSq > 1.0e-5) { double invFn = 1.0 / Math.sqrt(fnLenSq); fnX *= invFn; fnZ *= invFn; }
		else { fnX = -nx; fnZ = -nz; }
		double approachDot = nx * (-fnX) + nz * (-fnZ);
		if (approachDot < 0.05) { fnX = -nx; fnZ = -nz; approachDot = 1.0; }

		out.found = out.isConfinedWindow = true;
		out.sillTopY = sillTopY; out.sillHeight = sillHeight;
		out.lintelBottomY = lintelBottomY; out.windowHeight = windowHeight;
		out.barStartDist = barStartDist; out.barEndDist = barEndDist; out.sillDepth = barEndDist - barStartDist;
		out.approachDot = approachDot; out.faceNormalX = (float) fnX; out.faceNormalZ = (float) fnZ;
		out.anchorX = faceX + nx * 0.08; out.anchorY = sillTopY; out.anchorZ = faceZ + nz * 0.08;
		return true;
	}

	private static boolean isThreeColClear(ColumnSampler s, double wx, double wz, double rx, double rz, double minY, double maxY) {
		return s.isBandClear(wx, wz, minY, maxY)
			&& s.isBandClear(wx + rx * LATERAL_OFFSET, wz + rz * LATERAL_OFFSET, minY, maxY)
			&& s.isBandClear(wx - rx * LATERAL_OFFSET, wz - rz * LATERAL_OFFSET, minY, maxY);
	}

	private static final class BlockGetterSampler implements ColumnSampler {
		final BlockPos.MutableBlockPos pos;
		BlockGetter level;

		BlockGetterSampler(BlockPos.MutableBlockPos pos) { this.pos = pos; }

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
				if (worldTop < minY - 0.05) return Double.NaN;
				if (!VoxelColumnProbe.isPointSolidAt(this.level, this.pos, wx, worldTop + 0.04, wz)) return worldTop;
			}
			return Double.NaN;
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
					&& !VoxelColumnProbe.isPointSolidAt(this.level, this.pos, wx, worldMin - 0.04, wz)) return worldMin;
			}
			return Double.NaN;
		}

		@Override
		public boolean isBandClear(double wx, double wz, double minY, double maxY) {
			return VoxelColumnProbe.isVerticalBandClear(this.level, this.pos, wx, minY, maxY, wz);
		}

		@Override
		public boolean isSolidSurfaceAt(double wx, double wz, double minY, double expectedTopY) {
			double top = findSillTopY(wx, wz, minY, expectedTopY + 0.20);
			return !Double.isNaN(top) && top >= expectedTopY - 0.35;
		}
	}
}
