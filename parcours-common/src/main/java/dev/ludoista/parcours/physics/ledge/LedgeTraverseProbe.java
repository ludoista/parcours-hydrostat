package dev.ludoista.parcours.physics.ledge;

import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.BlockGetter;

/**
 * Zero-allocation lateral ledge traverse (shimmy) and 90° outer/inner corner turning probe
 * for {@code CAT_HANG}. Separated from airborne ledge detection in {@link LedgeProbe}.
 */
public final class LedgeTraverseProbe {
	public static final double TRAVERSE_HEIGHT_TOLERANCE = 0.25;
	public static final double OUTER_CORNER_INWARD_DEPTH = 0.48;
	private static final float TRAVERSE_INPUT_DEADZONE = 0.20f;
	private static final double TRAVERSE_HAND_LEAD_MARGIN = 0.20;
	private static final double TRAVERSE_BODY_HALF_WIDTH = 0.30;
	private static final double TRAVERSE_LIP_CLEARANCE = 0.38;

	public static final int CORNER_NONE = 0;
	public static final int CORNER_OUTER = 1;
	public static final int CORNER_INNER = 2;

	private LedgeTraverseProbe() {
	}

	/**
	 * Pre-allocated result holder for outer/inner corner turns during Ledge Traverse (zero allocation).
	 */
	public static final class CornerResult {
		public int cornerType = CORNER_NONE;
		public double newLedgeTopY;
		public double newAnchorX;
		public double newAnchorY;
		public double newAnchorZ;
		public double midHangX;
		public double midHangY;
		public double midHangZ;
		public double newHangX;
		public double newHangY;
		public double newHangZ;
		public float newFaceNormalX;
		public float newFaceNormalZ;

		public void clear() {
			this.cornerType = CORNER_NONE;
			this.newLedgeTopY = 0.0;
			this.newAnchorX = 0.0;
			this.newAnchorY = 0.0;
			this.newAnchorZ = 0.0;
			this.midHangX = 0.0;
			this.midHangY = 0.0;
			this.midHangZ = 0.0;
			this.newHangX = 0.0;
			this.newHangY = 0.0;
			this.newHangZ = 0.0;
			this.newFaceNormalX = 0.0f;
			this.newFaceNormalZ = 0.0f;
		}
	}

	/**
	 * Minimal zero-allocation volume sampler used by {@link #probeTraverseStep} and {@link #probeCornerTurn}
	 * so runtime calls and pure unit tests execute the exact same 3D ledge-traverse validation geometry.
	 */
	public interface TraverseVolumeSampler {
		double sampleLedgeTopY(double wx, double minY, double wz, double maxY);

		boolean isVerticalBandClear(double wx, double bandMinY, double bandMaxY, double wz);
	}

	static final class BlockGetterTraverseSampler implements TraverseVolumeSampler {
		private final BlockPos.MutableBlockPos pos;
		BlockGetter level;

		BlockGetterTraverseSampler(BlockPos.MutableBlockPos pos) {
			this.pos = pos;
		}

		@Override
		public double sampleLedgeTopY(double wx, double minY, double wz, double maxY) {
			return LedgeProbe.sampleLedgeTopY(this.level, this.pos, wx, minY, wz, maxY);
		}

		@Override
		public boolean isVerticalBandClear(double wx, double bandMinY, double bandMaxY, double wz) {
			return LedgeProbe.isVerticalBandClear(this.level, this.pos, wx, bandMinY, bandMaxY, wz);
		}
	}

	/**
	 * Projects a horizontal world-space movement input vector onto the wall's right tangent
	 * ({@code wallRight = (+faceNormalZ, -faceNormalX)} when {@code faceNormal} points outward toward the player).
	 * Facing the wall, pressing {@code A} yields negative (left) and {@code D} yields positive (right).
	 */
	public static float projectTraverseInput(double inputX, double inputZ, float faceNormalX, float faceNormalZ) {
		float fnLenSq = faceNormalX * faceNormalX + faceNormalZ * faceNormalZ;
		if (fnLenSq < 1.0e-4f) {
			return 0.0f;
		}
		float invFn = 1.0f / Mth.sqrt(fnLenSq);
		double wallRightX = faceNormalZ * invFn;
		double wallRightZ = -faceNormalX * invFn;
		float proj = (float) (inputX * wallRightX + inputZ * wallRightZ);
		if (Math.abs(proj) < TRAVERSE_INPUT_DEADZONE) {
			return 0.0f;
		}
		return Mth.clamp(proj, -1.0f, 1.0f);
	}

	/**
	 * Zero-allocation runtime wrapper validating a lateral shimmy step along a grabbed ledge.
	 *
	 * @return the validated next {@code ledgeTopY}, or {@link Double#NaN} if the ledge ends or a side wall blocks movement.
	 */
	public static double probeTraverseStep(
		BlockGetter level,
		LedgeProbe.Result scratch,
		double currentAnchorX,
		double currentLedgeTopY,
		double currentAnchorZ,
		double currentHangX,
		double currentHangZ,
		float faceNormalX,
		float faceNormalZ,
		double signedStepDist
	) {
		if (level == null || scratch == null) {
			return Double.NaN;
		}
		scratch.traverseSampler.level = level;
		try {
			return probeTraverseStep(
				scratch.traverseSampler,
				currentAnchorX,
				currentLedgeTopY,
				currentAnchorZ,
				currentHangX,
				currentHangZ,
				faceNormalX,
				faceNormalZ,
				signedStepDist
			);
		} finally {
			scratch.traverseSampler.level = null;
		}
	}

	/**
	 * Validates a lateral shimmy step along {@code wallRight = (+faceNormalZ, -faceNormalX)}:
	 * <ol>
	 *   <li>Grabable ledge continuity at both the center anchor and leading hand edge (within {@code ±0.25} blocks).</li>
	 *   <li>Overhead clearance immediately above the lip so hands never clip into a continuing upper wall.</li>
	 *   <li>Full body &amp; leading-side clearance in front of the wall so the player stops cleanly at inner corners / side walls.</li>
	 * </ol>
	 *
	 * @return validated next {@code ledgeTopY}, or {@link Double#NaN} when blocked.
	 */
	public static double probeTraverseStep(
		TraverseVolumeSampler sampler,
		double currentAnchorX,
		double currentLedgeTopY,
		double currentAnchorZ,
		double currentHangX,
		double currentHangZ,
		float faceNormalX,
		float faceNormalZ,
		double signedStepDist
	) {
		if (sampler == null || Math.abs(signedStepDist) < 1.0e-5) {
			return Double.NaN;
		}
		float fnLenSq = faceNormalX * faceNormalX + faceNormalZ * faceNormalZ;
		if (fnLenSq < 1.0e-4f) {
			return Double.NaN;
		}
		double invFn = 1.0 / Math.sqrt(fnLenSq);
		double fnX = faceNormalX * invFn;
		double fnZ = faceNormalZ * invFn;
		double inwardX = -fnX;
		double inwardZ = -fnZ;
		double wallRightX = fnZ;
		double wallRightZ = -fnX;
		double dirSign = signedStepDist > 0.0 ? 1.0 : -1.0;

		double nextAnchorX = currentAnchorX + wallRightX * signedStepDist;
		double nextAnchorZ = currentAnchorZ + wallRightZ * signedStepDist;
		double minY = currentLedgeTopY - TRAVERSE_HEIGHT_TOLERANCE - 0.05;
		double maxY = currentLedgeTopY + TRAVERSE_HEIGHT_TOLERANCE + 0.05;

		// 1. Continuous grabable ledge at next center anchor and leading hand edge
		double nextTopY = sampler.sampleLedgeTopY(nextAnchorX, minY, nextAnchorZ, maxY);
		if (Double.isNaN(nextTopY) || Math.abs(nextTopY - currentLedgeTopY) > TRAVERSE_HEIGHT_TOLERANCE) {
			return Double.NaN;
		}

		double leadAnchorX = nextAnchorX + dirSign * wallRightX * TRAVERSE_HAND_LEAD_MARGIN;
		double leadAnchorZ = nextAnchorZ + dirSign * wallRightZ * TRAVERSE_HAND_LEAD_MARGIN;
		double leadTopY = sampler.sampleLedgeTopY(leadAnchorX, minY, leadAnchorZ, maxY);
		if (Double.isNaN(leadTopY) || Math.abs(leadTopY - nextTopY) > TRAVERSE_HEIGHT_TOLERANCE) {
			return Double.NaN;
		}

		// 2. Overhead clearance immediately above the lip (prevents traversing under/into a full continuing wall)
		double lipCheckX = nextAnchorX + inwardX * 0.14;
		double lipCheckZ = nextAnchorZ + inwardZ * 0.14;
		if (!sampler.isVerticalBandClear(lipCheckX, nextTopY + 0.04, nextTopY + TRAVERSE_LIP_CLEARANCE, lipCheckZ)) {
			return Double.NaN;
		}

		// 3. Body clearance in front of wall + leading side-wall / inner-corner block check
		double nextHangX = currentHangX + wallRightX * signedStepDist;
		double nextHangZ = currentHangZ + wallRightZ * signedStepDist;
		double nextHangY = nextTopY - LedgeProbe.HANG_FEET_BELOW_LEDGE;
		double bodyMinY = nextHangY + 0.08;
		double bodyMaxY = nextHangY + 1.72;

		if (!sampler.isVerticalBandClear(nextHangX, bodyMinY, bodyMaxY, nextHangZ)) {
			return Double.NaN;
		}
		double sideX = nextHangX + dirSign * wallRightX * TRAVERSE_BODY_HALF_WIDTH;
		double sideZ = nextHangZ + dirSign * wallRightZ * TRAVERSE_BODY_HALF_WIDTH;
		if (!sampler.isVerticalBandClear(sideX, bodyMinY, bodyMaxY, sideZ)) {
			return Double.NaN;
		}
		double innerSideX = nextHangX + dirSign * wallRightX * (TRAVERSE_BODY_HALF_WIDTH - 0.02) + inwardX * 0.14;
		double innerSideZ = nextHangZ + dirSign * wallRightZ * (TRAVERSE_BODY_HALF_WIDTH - 0.02) + inwardZ * 0.14;
		if (!sampler.isVerticalBandClear(innerSideX, bodyMinY, bodyMaxY, innerSideZ)) {
			return Double.NaN;
		}

		return nextTopY;
	}

	/**
	 * Zero-allocation runtime wrapper probing for an inner or outer corner turn when straight
	 * Ledge Traverse hits a side wall or reaches the end of a block/pillar face.
	 */
	public static boolean probeCornerTurn(
		BlockGetter level,
		LedgeProbe.Result scratch,
		double currentAnchorX,
		double currentLedgeTopY,
		double currentAnchorZ,
		double currentHangX,
		double currentHangY,
		double currentHangZ,
		float faceNormalX,
		float faceNormalZ,
		double dirSign,
		CornerResult out
	) {
		out.clear();
		if (level == null || scratch == null) {
			return false;
		}
		scratch.traverseSampler.level = level;
		try {
			return probeCornerTurn(
				scratch.traverseSampler,
				currentAnchorX,
				currentLedgeTopY,
				currentAnchorZ,
				currentHangX,
				currentHangY,
				currentHangZ,
				faceNormalX,
				faceNormalZ,
				dirSign,
				out
			);
		} finally {
			scratch.traverseSampler.level = null;
		}
	}

	/**
	 * Probes for a valid 90° inner corner (perpendicular blocking wall with matching ledge) or
	 * outer corner (wrapping around the end of a pillar/wall face) along {@code moveDir = wallRight * dirSign}.
	 */
	public static boolean probeCornerTurn(
		TraverseVolumeSampler sampler,
		double currentAnchorX,
		double currentLedgeTopY,
		double currentAnchorZ,
		double currentHangX,
		double currentHangY,
		double currentHangZ,
		float faceNormalX,
		float faceNormalZ,
		double dirSign,
		CornerResult out
	) {
		out.clear();
		if (sampler == null || Math.abs(dirSign) < 0.5) {
			return false;
		}
		float fnLenSq = faceNormalX * faceNormalX + faceNormalZ * faceNormalZ;
		if (fnLenSq < 1.0e-4f) {
			return false;
		}
		double invFn = 1.0 / Math.sqrt(fnLenSq);
		double fnX = faceNormalX * invFn;
		double fnZ = faceNormalZ * invFn;
		double inwardX = -fnX;
		double inwardZ = -fnZ;
		double sign = dirSign > 0.0 ? 1.0 : -1.0;
		double moveX = fnZ * sign;
		double moveZ = -fnX * sign;

		double minY = currentLedgeTopY - TRAVERSE_HEIGHT_TOLERANCE - 0.05;
		double maxY = currentLedgeTopY + TRAVERSE_HEIGHT_TOLERANCE + 0.05;

		// 1. Inner Corner check: perpendicular wall blocking lateral travel in moveDir with matching grabable lip
		double prevD = 0.22;
		for (int i = 0; i < 4; i++) {
			double d = Mth.lerp(i / 3.0, 0.30, 0.56);
			double sx = currentHangX + moveX * d;
			double sz = currentHangZ + moveZ * d;
			double sideTopY = sampler.sampleLedgeTopY(sx, minY, sz, maxY);
			if (!Double.isNaN(sideTopY) && Math.abs(sideTopY - currentLedgeTopY) <= TRAVERSE_HEIGHT_TOLERANCE) {
				double lo = prevD;
				double hi = d;
				double refinedTopY = sideTopY;
				for (int b = 0; b < 3; b++) {
					double mid = 0.5 * (lo + hi);
					double mx = currentHangX + moveX * mid;
					double mz = currentHangZ + moveZ * mid;
					double midTop = sampler.sampleLedgeTopY(mx, minY, mz, maxY);
					if (!Double.isNaN(midTop) && Math.abs(midTop - currentLedgeTopY) <= TRAVERSE_HEIGHT_TOLERANCE) {
						hi = mid;
						refinedTopY = midTop;
					} else {
						lo = mid;
					}
				}

				double faceX = currentHangX + moveX * hi;
				double faceZ = currentHangZ + moveZ * hi;
				double newFnX = -moveX;
				double newFnZ = -moveZ;
				double newAnchorX = faceX + moveX * 0.04;
				double newAnchorZ = faceZ + moveZ * 0.04;

				// Verify lip overhead clearance on the perpendicular wall
				if (!sampler.isVerticalBandClear(
					faceX + moveX * 0.14, refinedTopY + 0.04, refinedTopY + TRAVERSE_LIP_CLEARANCE, faceZ + moveZ * 0.14
				)) {
					break;
				}

				double newHangX = faceX + newFnX * LedgeProbe.HANG_STANDOFF_FROM_WALL;
				double newHangZ = faceZ + newFnZ * LedgeProbe.HANG_STANDOFF_FROM_WALL;
				double newHangY = refinedTopY - LedgeProbe.HANG_FEET_BELOW_LEDGE;
				if (!sampler.isVerticalBandClear(newHangX, newHangY + 0.08, newHangY + 1.72, newHangZ)) {
					break;
				}

				out.cornerType = CORNER_INNER;
				out.newLedgeTopY = refinedTopY;
				out.newAnchorX = newAnchorX;
				out.newAnchorY = refinedTopY;
				out.newAnchorZ = newAnchorZ;
				out.newHangX = newHangX;
				out.newHangY = newHangY;
				out.newHangZ = newHangZ;
				out.midHangX = 0.5 * (currentHangX + newHangX) + (fnX + newFnX) * 0.04;
				out.midHangY = 0.5 * (currentHangY + newHangY);
				out.midHangZ = 0.5 * (currentHangZ + newHangZ) + (fnZ + newFnZ) * 0.04;
				out.newFaceNormalX = (float) newFnX;
				out.newFaceNormalZ = (float) newFnZ;
				return true;
			}
			prevD = d;
		}

		// 2. Outer Corner check: current wall ends in moveDir; probe the perpendicular outer face (newNormal = +moveDir)
		double lastSolidDist = 0.0;
		boolean foundEnd = false;
		for (int i = 1; i <= 7; i++) {
			double d = i * 0.06;
			double sx = currentAnchorX + moveX * d;
			double sz = currentAnchorZ + moveZ * d;
			double top = sampler.sampleLedgeTopY(sx, minY, sz, maxY);
			if (!Double.isNaN(top) && Math.abs(top - currentLedgeTopY) <= TRAVERSE_HEIGHT_TOLERANCE) {
				lastSolidDist = d;
			} else {
				foundEnd = true;
				break;
			}
		}
		if (!foundEnd) {
			return false;
		}

		double edgeDist = lastSolidDist + 0.03;
		double edgeX = currentAnchorX + moveX * edgeDist;
		double edgeZ = currentAnchorZ + moveZ * edgeDist;

		double newFnX = moveX;
		double newFnZ = moveZ;
		double sideFaceX = edgeX + inwardX * OUTER_CORNER_INWARD_DEPTH;
		double sideFaceZ = edgeZ + inwardZ * OUTER_CORNER_INWARD_DEPTH;
		double newAnchorX = sideFaceX - moveX * 0.06;
		double newAnchorZ = sideFaceZ - moveZ * 0.06;

		double outerTopY = sampler.sampleLedgeTopY(newAnchorX, minY, newAnchorZ, maxY);
		if (Double.isNaN(outerTopY) || Math.abs(outerTopY - currentLedgeTopY) > TRAVERSE_HEIGHT_TOLERANCE) {
			return false;
		}

		// Verify overhead lip clearance above the outer perpendicular face
		if (!sampler.isVerticalBandClear(
			newAnchorX - moveX * 0.10, outerTopY + 0.04, outerTopY + TRAVERSE_LIP_CLEARANCE, newAnchorZ - moveZ * 0.10
		)) {
			return false;
		}

		double newHangX = sideFaceX + newFnX * LedgeProbe.HANG_STANDOFF_FROM_WALL;
		double newHangZ = sideFaceZ + newFnZ * LedgeProbe.HANG_STANDOFF_FROM_WALL;
		double newHangY = outerTopY - LedgeProbe.HANG_FEET_BELOW_LEDGE;

		// Corner arc waypoint outside the 90° vertex so the player wraps cleanly without clipping the block
		double midHangX = edgeX + fnX * LedgeProbe.HANG_STANDOFF_FROM_WALL + newFnX * (LedgeProbe.HANG_STANDOFF_FROM_WALL + 0.08);
		double midHangZ = edgeZ + fnZ * LedgeProbe.HANG_STANDOFF_FROM_WALL + newFnZ * (LedgeProbe.HANG_STANDOFF_FROM_WALL + 0.08);
		double midHangY = 0.5 * (currentHangY + newHangY);

		if (!sampler.isVerticalBandClear(midHangX, midHangY + 0.08, midHangY + 1.72, midHangZ)
			|| !sampler.isVerticalBandClear(newHangX, newHangY + 0.08, newHangY + 1.72, newHangZ)) {
			return false;
		}

		out.cornerType = CORNER_OUTER;
		out.newLedgeTopY = outerTopY;
		out.newAnchorX = newAnchorX;
		out.newAnchorY = outerTopY;
		out.newAnchorZ = newAnchorZ;
		out.midHangX = midHangX;
		out.midHangY = midHangY;
		out.midHangZ = midHangZ;
		out.newHangX = newHangX;
		out.newHangY = newHangY;
		out.newHangZ = newHangZ;
		out.newFaceNormalX = (float) newFnX;
		out.newFaceNormalZ = (float) newFnZ;
		return true;
	}
}
