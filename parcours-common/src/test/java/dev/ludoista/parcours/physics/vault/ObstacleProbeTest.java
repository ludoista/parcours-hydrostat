package dev.ludoista.parcours.physics.vault;

import dev.ludoista.parcours.state.VaultType;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ObstacleProbeTest {
	@Test
	void oneBlockPlatformAlwaysReturnsNoneForVanillaJump() {
		// Even while sprinting at max flow, a 1-block solid platform / uphill step must stay 100% vanilla jump
		VaultType type = ObstacleProbe.classifyVault(
			1.0, 0.50, 2.50, false, 1.0, true, true, 7.5f, 1.0f
		);
		assertEquals(VaultType.NONE, type);
	}

	@Test
	void walkingAtOneBlockWallReturnsNoneForVanillaJump() {
		// Not sprinting -> NONE
		assertEquals(
			VaultType.NONE,
			ObstacleProbe.classifyVault(1.0, 0.45, 1.0, true, 1.0, true, false, 4.3f, 0.0f)
		);
		// Sprinting flag true but speed below 4.6 b/s -> NONE
		assertEquals(
			VaultType.NONE,
			ObstacleProbe.classifyVault(1.0, 0.45, 1.0, true, 1.0, true, true, 4.2f, 0.3f)
		);
	}

	@Test
	void missingCompactClearanceAlwaysReturnsNone() {
		assertEquals(
			VaultType.NONE,
			ObstacleProbe.classifyVault(1.0, 0.45, 1.0, true, 1.0, false, true, 6.5f, 0.8f)
		);
		assertEquals(
			VaultType.NONE,
			ObstacleProbe.classifyVault(1.5, 0.45, 2.0, true, 1.0, false, true, 6.5f, 0.8f)
		);
	}

	@Test
	void fenceOrTallWallWithPlatformBehindReturnsStep() {
		// 1.5-block fence/wall with solid ground behind (!passThrough) -> STEP even at low speed
		VaultType type = ObstacleProbe.classifyVault(
			1.50, 0.50, 2.50, false, 0.95, true, false, 3.8f, 0.0f
		);
		assertEquals(VaultType.STEP, type);
	}

	@Test
	void lowMomentumThinWallReturnsStep() {
		// Thin wall, frontal, sprinting but flow < 0.25 -> STEP
		VaultType type = ObstacleProbe.classifyVault(
			1.0, 0.50, 1.0, true, 0.95, true, true, 5.6f, 0.15f
		);
		assertEquals(VaultType.STEP, type);
	}

	@Test
	void frontalThinWallWithFlowReturnsSpeed() {
		// Thin wall (depth <= 1.25), frontal (dot >= 0.78), close range (0.20..0.80), sprinting + flow >= 0.25 -> SPEED
		VaultType type = ObstacleProbe.classifyVault(
			1.0, 0.55, 1.0, true, 0.96, true, true, 6.4f, 0.45f
		);
		assertEquals(VaultType.SPEED, type);

		// Fence (height 1.50, depth 0.25), frontal, high flow -> SPEED
		VaultType fenceSpeed = ObstacleProbe.classifyVault(
			1.50, 0.45, 0.25, true, 0.92, true, true, 6.2f, 0.50f
		);
		assertEquals(VaultType.SPEED, fenceSpeed);
	}

	@Test
	void diagonalThinWallReturnsLazyAndSelectsInnerHand() {
		// Oblique approach (dot = 0.60 in [0.32, 0.78]) on thin wall -> LAZY
		VaultType type = ObstacleProbe.classifyVault(
			1.0, 0.55, 1.0, true, 0.60, true, true, 6.0f, 0.50f
		);
		assertEquals(VaultType.LAZY, type);

		// Wall on player's RIGHT (faceNormal = (+1, 0), player moving (-0.5, 0.866)) -> inner hand is RIGHT (+1)
		assertEquals(1, ObstacleProbe.resolveLazyInnerHand(-0.5, 0.866, 1.0, 0.0));
		// Wall on player's LEFT (faceNormal = (-1, 0), player moving (+0.5, 0.866)) -> inner hand is LEFT (-1)
		assertEquals(-1, ObstacleProbe.resolveLazyInnerHand(0.5, 0.866, -1.0, 0.0));
	}

	@Test
	void wideTwoBlockWallReturnsKong() {
		// Case A: 2-block-thick wall (depth = 2.0 in [1.30, 2.35]), frontal, sprinting -> KONG
		VaultType type = ObstacleProbe.classifyVault(
			1.0, 0.65, 2.0, true, 0.95, true, true, 6.2f, 0.15f
		);
		assertEquals(VaultType.KONG, type);
	}

	@Test
	void earlyDiveAtThinWallWithFlowReturnsKong() {
		// Case B: thin wall (depth = 1.0), early dive (dist = 1.15 in [0.85, 1.55]), frontal, flow >= 0.35 -> KONG
		VaultType type = ObstacleProbe.classifyVault(
			1.0, 1.15, 1.0, true, 0.96, true, true, 6.8f, 0.50f
		);
		assertEquals(VaultType.KONG, type);

		// Too far with low flow (< 0.35) -> must NOT trigger early dive or speed vault (returns NONE for vanilla jump)
		VaultType lowFlowFar = ObstacleProbe.classifyVault(
			1.0, 1.15, 1.0, true, 0.96, true, true, 5.8f, 0.20f
		);
		assertEquals(VaultType.NONE, lowFlowFar);
	}

	private static ObstacleProbe.ObstacleVolumeSampler boxObstacleSampler(
		double minX,
		double maxX,
		double minZ,
		double maxZ,
		double topY,
		double lintelBottomY
	) {
		return new ObstacleProbe.ObstacleVolumeSampler() {
			private boolean inBox(double wx, double wz) {
				return wx >= minX && wx <= maxX && wz >= minZ && wz <= maxZ;
			}

			@Override
			public double sampleColumnTopY(double wx, double minY, double wz, double searchCeilingY) {
				if (inBox(wx, wz) && topY >= minY && topY <= searchCeilingY) {
					return topY;
				}
				return 0.0 >= minY && 0.0 <= searchCeilingY ? 0.0 : Double.NaN;
			}

			@Override
			public boolean isObstacleSolidAt(double wx, double wz, double feetY, double obstacleTopY) {
				return inBox(wx, wz) && topY >= obstacleTopY - 0.25;
			}

			@Override
			public boolean hasClearance(
				double wx,
				double surfaceY,
				double wz,
				double rightX,
				double rightZ,
				double requiredHeight
			) {
				double minY = surfaceY + 0.05;
				double maxY = surfaceY + requiredHeight;
				return isVerticalBandClear(wx, minY, maxY, wz)
					&& isVerticalBandClear(wx + rightX * 0.18, minY, maxY, wz + rightZ * 0.18)
					&& isVerticalBandClear(wx - rightX * 0.18, minY, maxY, wz - rightZ * 0.18);
			}

			@Override
			public boolean isVerticalBandClear(double wx, double bandMinY, double bandMaxY, double wz) {
				if (inBox(wx, wz) && bandMinY < topY && bandMaxY > 0.0) {
					return false;
				}
				if (!Double.isNaN(lintelBottomY) && inBox(wx, wz) && bandMaxY > lintelBottomY && bandMinY < lintelBottomY + 1.0) {
					return false;
				}
				return true;
			}
		};
	}

	@Test
	void probeDetectsThinWallSpeedAndLazyVault() {
		ObstacleProbe.ObstacleVolumeSampler thinWall = boxObstacleSampler(-5.0, 5.0, 1.0, 2.0, 1.0, Double.NaN);
		ObstacleProbe.Result res = new ObstacleProbe.Result();

		// Frontal sprint into 1-block-deep wall -> SPEED
		assertTrue(ObstacleProbe.probe(thinWall, 0.0, 0.0, 0.45, 0.0, 1.0, 1, true, 6.2f, 0.50f, res));
		assertTrue(res.found);
		assertEquals(VaultType.SPEED, res.vaultType);
		assertTrue(res.passThrough);
		assertTrue(res.hasStandingClearance);
		assertEquals(0.0f, res.faceNormalX, 1.0e-4f);
		assertEquals(-1.0f, res.faceNormalZ, 1.0e-4f);
		assertEquals(1, res.handSide);

		// Diagonal approach (dot = 0.60) into same thin wall -> LAZY with inner hand (+1)
		assertTrue(ObstacleProbe.probe(thinWall, 0.0, 0.0, 0.55, 0.8, 0.6, -1, true, 6.0f, 0.50f, res));
		assertTrue(res.found);
		assertEquals(VaultType.LAZY, res.vaultType);
		assertTrue(res.passThrough);
		assertEquals(1, res.handSide);
	}

	@Test
	void probeDetectsWideTwoBlockKongObstacle() {
		ObstacleProbe.ObstacleVolumeSampler wideWall = boxObstacleSampler(-5.0, 5.0, 1.0, 3.0, 1.0, Double.NaN);
		ObstacleProbe.Result res = new ObstacleProbe.Result();

		assertTrue(ObstacleProbe.probe(wideWall, 0.0, 0.0, 0.40, 0.0, 1.0, 1, true, 6.4f, 0.45f, res));
		assertTrue(res.found);
		assertEquals(VaultType.KONG, res.vaultType);
		assertTrue(res.passThrough);
		assertTrue(res.hasStandingClearance);
		assertEquals(0, res.handSide, "KONG must select bilateral handSide = 0");
		assertTrue(res.obstacleDepth >= 1.30 && res.obstacleDepth <= 2.35);
	}

	@Test
	void probeDowngradesKongUnderLowLintelToSpeedOrStep() {
		// 2-block-deep obstacle (topY = 1.0) with low lintel at y = 2.10 (1.10 blocks clearance: >= 0.90 compact, < 1.38 Kong ceiling)
		ObstacleProbe.ObstacleVolumeSampler lowLintelKong = boxObstacleSampler(-5.0, 5.0, 1.0, 3.0, 1.0, 2.10);
		ObstacleProbe.Result res = new ObstacleProbe.Result();

		// High flow (>= 0.25) -> downgraded from KONG to SPEED
		assertTrue(ObstacleProbe.probe(lowLintelKong, 0.0, 0.0, 0.40, 0.0, 1.0, 1, true, 6.4f, 0.50f, res));
		assertTrue(res.found);
		assertEquals(VaultType.SPEED, res.vaultType);
		assertFalse(res.hasStandingClearance);

		// Low flow (< 0.25) -> downgraded from KONG to STEP
		assertTrue(ObstacleProbe.probe(lowLintelKong, 0.0, 0.0, 0.40, 0.0, 1.0, -1, true, 6.4f, 0.15f, res));
		assertTrue(res.found);
		assertEquals(VaultType.STEP, res.vaultType);
		assertFalse(res.hasStandingClearance);
		assertEquals(-1, res.handSide);
	}
}
