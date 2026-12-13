package dev.ludoista.parcours.physics;

import dev.ludoista.parcours.state.VaultType;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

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
}
