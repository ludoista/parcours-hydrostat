package dev.ludoista.parcours.physics.ledge;

import dev.ludoista.parcours.physics.bar.PoleProbe;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.VoxelShape;
import dev.ludoista.parcours.physics.VoxelColumnProbe;

/**
 * Zero-allocation ledge detector for {@code CAT_HANG} and {@code CAT_LEAP}.
 * Activates exclusively while airborne ({@code !onGround}) with {@code Space} held/pressed
 * facing a grabable wall ledge between {@code 1.15} and {@code 2.35} blocks above the player's feet,
 * with {@code >= 0.90} blocks of overhead compact clearance.
 */
public final class LedgeProbe {
	public static final double MIN_LEDGE_HEIGHT = 1.15;
	public static final double MAX_LEDGE_HEIGHT = 2.35;
	public static final double MAX_WALL_DIST = 0.72;
	public static final double MIN_APPROACH_DOT = 0.60;
	public static final double MAX_ENGAGE_VY = 0.18;
	public static final int MIN_VAULT_AIR_TICKS_FOR_CAT = 3;
	public static final double REQUIRED_HANDHOLD_CLEARANCE = 0.38;
	public static final double REQUIRED_COMPACT_CLEARANCE = 0.90;
	public static final double REQUIRED_STANDING_CLEARANCE = 1.80;
	public static final double HANG_STANDOFF_FROM_WALL = 0.36;
	public static final double HANG_FEET_BELOW_LEDGE = 1.52;

	private static final double MIN_SCAN_DIST = 0.16;
	private static final int FRONT_SCAN_STEPS = 12;
	private static final int BINARY_REFINE_STEPS = 3;
	private static final double NORMAL_SAMPLE_EPS = 0.14;

	private LedgeProbe() {
	}

	/**
	 * Pre-allocated result & scratch buffer owned by {@code ParkourState} (zero heap allocation).
	 */
	public static final class Result {
		public boolean found;
		public double ledgeTopY;
		public double ledgeHeight;
		public double distToWall;
		public double approachDot;
		public float faceNormalX;
		public float faceNormalZ;
		public double anchorX;
		public double anchorY;
		public double anchorZ;
		public double hangX;
		public double hangY;
		public double hangZ;
		public boolean hasClimbClearance;
		public boolean hasStandingClearance;

		final BlockPos.MutableBlockPos scratchPos = new BlockPos.MutableBlockPos();
		final LedgeTraverseProbe.BlockGetterTraverseSampler traverseSampler = new LedgeTraverseProbe.BlockGetterTraverseSampler(this.scratchPos);
		public final LedgeTraverseProbe.CornerResult cornerResult = new LedgeTraverseProbe.CornerResult();

		public void clear() {
			this.found = false;
			this.ledgeTopY = 0.0;
			this.ledgeHeight = 0.0;
			this.distToWall = 0.0;
			this.approachDot = 0.0;
			this.faceNormalX = 0.0f;
			this.faceNormalZ = 0.0f;
			this.anchorX = 0.0;
			this.anchorY = 0.0;
			this.anchorZ = 0.0;
			this.hangX = 0.0;
			this.hangY = 0.0;
			this.hangZ = 0.0;
			this.hasClimbClearance = false;
			this.hasStandingClearance = false;
			this.cornerResult.clear();
		}
	}

	/**
	 * Pure deterministic gate checking kinematic & geometric eligibility for Cat Hang / Cat Leap.
	 */
	public static boolean canEngageCat(
		boolean onGround,
		double vy,
		boolean airborneFromVault,
		int vaultAirTicks,
		int catCooldownTicks,
		double ledgeHeight,
		double distToWall,
		double approachDot,
		boolean hasCompactClearance
	) {
		if (onGround || catCooldownTicks > 0) {
			return false;
		}
		if (airborneFromVault && vaultAirTicks < MIN_VAULT_AIR_TICKS_FOR_CAT) {
			return false;
		}
		if (vy > MAX_ENGAGE_VY) {
			return false;
		}
		if (!hasCompactClearance) {
			return false;
		}
		if (ledgeHeight < MIN_LEDGE_HEIGHT || ledgeHeight > MAX_LEDGE_HEIGHT) {
			return false;
		}
		if (distToWall < 0.0 || distToWall > MAX_WALL_DIST) {
			return false;
		}
		return approachDot >= MIN_APPROACH_DOT;
	}

	/**
	 * Classifies incoming impact intensity ({@code 0..1}) to differentiate a high-energy {@code CAT_LEAP}
	 * (jumping across a gap or flying out of a {@code KONG}) from a gentle climb-hang.
	 */
	public static float computeCatImpactIntensity(
		float incomingHorizSpeedBps,
		double incomingVyPerTick,
		boolean airborneFromVault
	) {
		float downSpeedBps = (float) Math.max(0.0, -incomingVyPerTick * 20.0);
		if (incomingHorizSpeedBps < 3.2f && downSpeedBps < 4.2f && !airborneFromVault) {
			return 0.0f;
		}
		float horizTerm = Mth.clamp((incomingHorizSpeedBps - 2.4f) / 6.2f, 0.0f, 1.0f);
		float downTerm = Mth.clamp((downSpeedBps - 2.0f) / 10.0f, 0.0f, 1.0f);
		float raw = horizTerm * 0.65f + downTerm * 0.55f + (airborneFromVault ? 0.20f : 0.0f);
		return Mth.clamp(raw, 0.18f, 1.0f);
	}

	/**
	 * Probes ahead of {@code (feetX, feetY, feetZ)} along horizontal look/move direction {@code (dirX, dirZ)}
	 * for a valid wall ledge to grab.
	 */
	public static boolean probe(
		BlockGetter level,
		double feetX,
		double feetY,
		double feetZ,
		double dirX,
		double dirZ,
		double vy,
		boolean onGround,
		boolean airborneFromVault,
		int vaultAirTicks,
		int catCooldownTicks,
		Result out
	) {
		out.clear();
		if (level == null) {
			return false;
		}

		double dirLenSq = dirX * dirX + dirZ * dirZ;
		if (dirLenSq < 1.0e-5) {
			return false;
		}
		double invLen = 1.0 / Math.sqrt(dirLenSq);
		double nx = dirX * invLen;
		double nz = dirZ * invLen;
		double rightX = -nz;
		double rightZ = nx;

		BlockPos.MutableBlockPos pos = out.scratchPos;
		double prevDist = 0.0;
		double searchMinY = feetY + MIN_LEDGE_HEIGHT - 0.05;
		double searchMaxY = feetY + MAX_LEDGE_HEIGHT + 0.05;
		double hitDist = Double.NaN;
		double hitTopY = Double.NaN;

		for (int i = 0; i < FRONT_SCAN_STEPS; i++) {
			double t = (double) i / (double) (FRONT_SCAN_STEPS - 1);
			double dist = Mth.lerp(t, MIN_SCAN_DIST, MAX_WALL_DIST);
			double sx = feetX + nx * dist;
			double sz = feetZ + nz * dist;

			double topY = sampleLedgeTopY(level, pos, sx, searchMinY, sz, searchMaxY);
			if (Double.isNaN(topY)) {
				prevDist = dist;
				continue;
			}

			double height = topY - feetY;
			if (height < MIN_LEDGE_HEIGHT || height > MAX_LEDGE_HEIGHT) {
				prevDist = dist;
				continue;
			}
			hitDist = dist;
			hitTopY = topY;
			break;
		}
		if (Double.isNaN(hitDist)) {
			return false;
		}

		// Refine wall face distance via 3-step binary search
		double lo = prevDist;
		double hi = hitDist;
		double refinedTopY = hitTopY;
		for (int b = 0; b < BINARY_REFINE_STEPS; b++) {
			double mid = 0.5 * (lo + hi);
			double mx = feetX + nx * mid;
			double mz = feetZ + nz * mid;
			double midTop = sampleLedgeTopY(level, pos, mx, searchMinY, mz, searchMaxY);
			if (!Double.isNaN(midTop) && (midTop - feetY) >= MIN_LEDGE_HEIGHT && (midTop - feetY) <= MAX_LEDGE_HEIGHT) {
				hi = mid;
				refinedTopY = midTop;
			} else {
				lo = mid;
			}
		}

		double distToWall = hi;
		double ledgeTopY = refinedTopY;
		double ledgeHeight = ledgeTopY - feetY;
		double faceX = feetX + nx * distToWall;
		double faceZ = feetZ + nz * distToWall;

		// Inspect hit block VoxelShape for isolated axial poles (deferred to PoleAction) and thin bars/panes
		double interiorX = faceX + nx * 0.05;
		double interiorZ = faceZ + nz * 0.05;
		int hitBx = Mth.floor(interiorX);
		int hitBy = Mth.floor(ledgeTopY - 0.08);
		int hitBz = Mth.floor(interiorZ);
		pos.set(hitBx, hitBy, hitBz);
		VoxelShape hitShape = level.getBlockState(pos).getCollisionShape(level, pos);
		if (hitShape.isEmpty()) {
			hitBx = Mth.floor(faceX);
			hitBz = Mth.floor(faceZ);
			pos.set(hitBx, hitBy, hitBz);
			hitShape = level.getBlockState(pos).getCollisionShape(level, pos);
		}

		boolean thinEdge = false;
		double thinAnchorX = 0.0;
		double thinAnchorZ = 0.0;
		double fnX;
		double fnZ;

		if (!hitShape.isEmpty()) {
			double sMinX = hitShape.min(Direction.Axis.X);
			double sMaxX = hitShape.max(Direction.Axis.X);
			double sMinZ = hitShape.min(Direction.Axis.Z);
			double sMaxZ = hitShape.max(Direction.Axis.Z);
			if (PoleProbe.isAxialPoleBounds(sMinX, sMaxX, sMinZ, sMaxZ)) {
				return false;
			}
			double spanX = sMaxX - sMinX;
			double spanZ = sMaxZ - sMinZ;
			boolean thinPanelZ = spanZ < 0.45 && spanX >= 0.45;
			boolean thinPanelX = spanX < 0.45 && spanZ >= 0.45;
			boolean thinCorner = spanX < 0.45 && spanZ < 0.45;
			if (thinPanelZ || thinPanelX || thinCorner) {
				thinEdge = true;
				double barCx = hitBx + 0.5 * (sMinX + sMaxX);
				double barCz = hitBz + 0.5 * (sMinZ + sMaxZ);
				if (thinPanelZ) {
					fnX = 0.0;
					fnZ = feetZ >= barCz ? 1.0 : -1.0;
					faceZ = hitBz + (fnZ > 0.0 ? sMaxZ : sMinZ);
					thinAnchorX = Mth.clamp(faceX, hitBx + sMinX + 0.02, hitBx + sMaxX - 0.02);
					thinAnchorZ = barCz;
				} else if (thinPanelX) {
					fnX = feetX >= barCx ? 1.0 : -1.0;
					fnZ = 0.0;
					faceX = hitBx + (fnX > 0.0 ? sMaxX : sMinX);
					thinAnchorX = barCx;
					thinAnchorZ = Mth.clamp(faceZ, hitBz + sMinZ + 0.02, hitBz + sMaxZ - 0.02);
				} else {
					if (Math.abs(feetX - barCx) >= Math.abs(feetZ - barCz)) {
						fnX = feetX >= barCx ? 1.0 : -1.0;
						fnZ = 0.0;
						faceX = hitBx + (fnX > 0.0 ? sMaxX : sMinX);
					} else {
						fnX = 0.0;
						fnZ = feetZ >= barCz ? 1.0 : -1.0;
						faceZ = hitBz + (fnZ > 0.0 ? sMaxZ : sMinZ);
					}
					thinAnchorX = barCx;
					thinAnchorZ = barCz;
				}
			} else {
				fnX = 0.0;
				fnZ = 0.0;
			}
		} else {
			fnX = 0.0;
			fnZ = 0.0;
		}

		if (!thinEdge) {
			// Estimate outward horizontal wall normal via finite-difference sampling for thick blocks
			boolean solidPosX = isLedgeSolidAt(level, pos, interiorX + NORMAL_SAMPLE_EPS, interiorZ, searchMinY, ledgeTopY);
			boolean solidNegX = isLedgeSolidAt(level, pos, interiorX - NORMAL_SAMPLE_EPS, interiorZ, searchMinY, ledgeTopY);
			boolean solidPosZ = isLedgeSolidAt(level, pos, interiorX, interiorZ + NORMAL_SAMPLE_EPS, searchMinY, ledgeTopY);
			boolean solidNegZ = isLedgeSolidAt(level, pos, interiorX, interiorZ - NORMAL_SAMPLE_EPS, searchMinY, ledgeTopY);

			fnX = (solidPosX ? -1.0 : 0.0) + (solidNegX ? 1.0 : 0.0);
			fnZ = (solidPosZ ? -1.0 : 0.0) + (solidNegZ ? 1.0 : 0.0);
			double fnLenSq = fnX * fnX + fnZ * fnZ;
			if (fnLenSq > 1.0e-5) {
				double invFn = 1.0 / Math.sqrt(fnLenSq);
				fnX *= invFn;
				fnZ *= invFn;
			} else {
				fnX = -nx;
				fnZ = -nz;
			}
		}

		double approachDot = nx * (-fnX) + nz * (-fnZ);
		if (!thinEdge && approachDot < 0.05) {
			fnX = -nx;
			fnZ = -nz;
			approachDot = 1.0;
		}

		double inwardX = -fnX;
		double inwardZ = -fnZ;

		double handCheckX = thinEdge ? thinAnchorX : (faceX + inwardX * 0.16);
		double handCheckZ = thinEdge ? thinAnchorZ : (faceZ + inwardZ * 0.16);
		double climbCheckX = thinEdge ? thinAnchorX : (faceX + inwardX * 0.22);
		double climbCheckZ = thinEdge ? thinAnchorZ : (faceZ + inwardZ * 0.22);

		// Verify handhold clearance (>= 0.38 blocks) above ledgeTopY so slabs and wall crevices are grabable
		boolean handholdClear = hasClearance(
			level, pos, handCheckX, ledgeTopY, handCheckZ, rightX, rightZ, REQUIRED_HANDHOLD_CLEARANCE
		);

		if (!canEngageCat(
			onGround, vy, airborneFromVault, vaultAirTicks, catCooldownTicks,
			ledgeHeight, distToWall, approachDot, handholdClear
		)) {
			return false;
		}

		boolean climbClear = hasClearance(
			level, pos, climbCheckX, ledgeTopY, climbCheckZ, rightX, rightZ, REQUIRED_COMPACT_CLEARANCE
		);
		boolean standingClear = climbClear && hasClearance(
			level, pos, climbCheckX, ledgeTopY, climbCheckZ, rightX, rightZ, REQUIRED_STANDING_CLEARANCE
		);

		double hangX = faceX + fnX * HANG_STANDOFF_FROM_WALL;
		double hangY = ledgeTopY - HANG_FEET_BELOW_LEDGE;
		double hangZ = faceZ + fnZ * HANG_STANDOFF_FROM_WALL;

		// Reject grabbing inside cramped low-ceiling gaps (< 1.48 blocks at the hanging body column)
		if (!VoxelColumnProbe.isVerticalBandClear(level, pos, hangX, hangY + 0.20, hangY + 1.48, hangZ)) {
			return false;
		}

		out.found = true;
		out.ledgeTopY = ledgeTopY;
		out.ledgeHeight = ledgeHeight;
		out.distToWall = distToWall;
		out.approachDot = approachDot;
		out.faceNormalX = (float) fnX;
		out.faceNormalZ = (float) fnZ;
		out.anchorX = thinEdge ? thinAnchorX : (faceX + inwardX * 0.04);
		out.anchorY = ledgeTopY;
		out.anchorZ = thinEdge ? thinAnchorZ : (faceZ + inwardZ * 0.04);
		out.hangX = hangX;
		out.hangY = hangY;
		out.hangZ = hangZ;
		out.hasClimbClearance = climbClear;
		out.hasStandingClearance = standingClear;
		return true;
	}

	/**
	 * Dynamically verifies whether there is sufficient compact overhead clearance ({@code >= 0.90} blocks)
	 * behind the currently grabbed ledge anchor to execute a {@code Climb-Up / Top-Out}.
	 */
	public static boolean hasClimbUpClearance(
		BlockGetter level,
		BlockPos.MutableBlockPos scratchPos,
		double anchorX,
		double ledgeTopY,
		double anchorZ,
		float faceNormalX,
		float faceNormalZ
	) {
		if (level == null) {
			return false;
		}
		float fnLenSq = faceNormalX * faceNormalX + faceNormalZ * faceNormalZ;
		if (fnLenSq < 1.0e-4f) {
			return true;
		}
		double invFn = 1.0 / Math.sqrt(fnLenSq);
		double fnX = faceNormalX * invFn;
		double fnZ = faceNormalZ * invFn;
		double inwardX = -fnX;
		double inwardZ = -fnZ;
		double wallRightX = fnZ;
		double wallRightZ = -fnX;
		return hasClearance(
			level,
			scratchPos,
			anchorX + inwardX * 0.18,
			ledgeTopY,
			anchorZ + inwardZ * 0.18,
			wallRightX,
			wallRightZ,
			REQUIRED_COMPACT_CLEARANCE
		);
	}

	/**
	 * Verifies that the grabbed ledge block is still solid (safety release if the block is broken while hanging).
	 */
	public static boolean isLedgeStillSolid(
		BlockGetter level,
		BlockPos.MutableBlockPos scratchPos,
		double anchorX,
		double anchorY,
		double anchorZ
	) {
		if (level == null) {
			return false;
		}
		double top = sampleLedgeTopY(level, scratchPos, anchorX, anchorY - 0.45, anchorZ, anchorY + 0.15);
		return !Double.isNaN(top) && Math.abs(top - anchorY) <= 0.35;
	}

	/**
	 * Returns {@code true} when a candidate ledge matches the origin wall recently kicked off via Cat-to-Cat,
	 * blocking immediate re-grab of the origin face while allowing immediate grab of an opposite/different wall.
	 */
	public static boolean isOriginWallBlocked(
		int ignoreWallTicks,
		float ignoreNormalX,
		float ignoreNormalZ,
		int ignoreBlockX,
		int ignoreBlockZ,
		float candidateNormalX,
		float candidateNormalZ,
		double candidateAnchorX,
		double candidateAnchorZ
	) {
		if (ignoreWallTicks <= 0) {
			return false;
		}
		float normalDot = ignoreNormalX * candidateNormalX + ignoreNormalZ * candidateNormalZ;
		if (normalDot < 0.70f) {
			return false;
		}
		int bx = Mth.floor(candidateAnchorX);
		int bz = Mth.floor(candidateAnchorZ);
		return Math.abs(bx - ignoreBlockX) <= 1 && Math.abs(bz - ignoreBlockZ) <= 1;
	}

	private static boolean isLedgeSolidAt(
		BlockGetter level,
		BlockPos.MutableBlockPos pos,
		double wx,
		double wz,
		double minY,
		double ledgeTopY
	) {
		return VoxelColumnProbe.isPointSolidAt(level, pos, wx, ledgeTopY - 0.12, wz);
	}

	static double sampleLedgeTopY(
		BlockGetter level,
		BlockPos.MutableBlockPos pos,
		double wx,
		double minY,
		double wz,
		double searchCeilingY
	) {
		return VoxelColumnProbe.sampleGrabableTopYThinAware(level, pos, wx, minY, wz, searchCeilingY, REQUIRED_HANDHOLD_CLEARANCE);
	}

	private static boolean hasClearance(
		BlockGetter level,
		BlockPos.MutableBlockPos pos,
		double wx,
		double surfaceY,
		double wz,
		double rightX,
		double rightZ,
		double requiredHeight
	) {
		return VoxelColumnProbe.hasClearance(level, pos, wx, surfaceY, wz, rightX, rightZ, requiredHeight);
	}

	static boolean isVerticalBandClear(
		BlockGetter level,
		BlockPos.MutableBlockPos pos,
		double wx,
		double bandMinY,
		double bandMaxY,
		double wz
	) {
		return VoxelColumnProbe.isVerticalBandClear(level, pos, wx, bandMinY, bandMaxY, wz);
	}
}
