package dev.ludoista.parcours.physics.ground;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RollAndUnderPhysicsTest {
	/**
	 * Minimal synthetic voxel world for deterministic 3D aperture probing without Minecraft bootstrap.
	 */
	private static final class SyntheticSampler implements UnderApertureProbe.ColumnSampler {
		private final boolean[][][] solid; // [x][y][z], origin at (0,0,0)

		SyntheticSampler(int sizeX, int sizeY, int sizeZ) {
			this.solid = new boolean[sizeX][sizeY][sizeZ];
		}

		void setBlock(int x, int y, int z, boolean isSolid) {
			if (x >= 0 && x < this.solid.length && y >= 0 && y < this.solid[0].length && z >= 0 && z < this.solid[0][0].length) {
				this.solid[x][y][z] = isSolid;
			}
		}

		private boolean isSolidCell(int x, int y, int z) {
			if (x < 0 || x >= this.solid.length || y < 0 || y >= this.solid[0].length || z < 0 || z >= this.solid[0][0].length) {
				return false;
			}
			return this.solid[x][y][z];
		}

		@Override
		public double findLintelBottomY(double wx, double wz, double minY, double maxY) {
			int bx = (int) Math.floor(wx);
			int bz = (int) Math.floor(wz);
			int minBy = (int) Math.floor(minY);
			int maxBy = (int) Math.floor(maxY);
			for (int by = minBy; by <= maxBy; by++) {
				if (isSolidCell(bx, by, bz) && !isSolidCell(bx, by - 1, bz)) {
					double worldMin = by;
					if (worldMin >= minY - 1.0e-4 && worldMin <= maxY + 1.0e-4) {
						return worldMin;
					}
				}
			}
			return Double.NaN;
		}

		@Override
		public double findSillTopY(double wx, double wz, double minY, double maxY) {
			int bx = (int) Math.floor(wx);
			int bz = (int) Math.floor(wz);
			int minBy = (int) Math.floor(minY) - 1;
			int maxBy = (int) Math.floor(maxY);
			for (int by = maxBy; by >= minBy; by--) {
				if (isSolidCell(bx, by, bz)) {
					double worldTop = by + 1.0;
					if (worldTop <= maxY + 0.05 && worldTop >= minY - 0.05) {
						return worldTop;
					}
					if (worldTop < minY - 0.05) {
						return Double.NaN;
					}
				}
			}
			return Double.NaN;
		}

		@Override
		public boolean isBandClear(double wx, double wz, double minY, double maxY) {
			int bx = (int) Math.floor(wx);
			int bz = (int) Math.floor(wz);
			int minBy = (int) Math.floor(minY) - 1;
			int maxBy = (int) Math.floor(maxY);
			for (int by = minBy; by <= maxBy; by++) {
				if (isSolidCell(bx, by, bz)) {
					double worldMin = by;
					double worldMax = by + 1.0;
					if (worldMax > minY && worldMin < maxY) {
						return false;
					}
				}
			}
			return true;
		}
	}

	@Test
	void detectsBlockAirBlockWindowFromAboveAndBelowSill() {
		// Wall at z=2 with [Block at Y=0, Air at Y=1, Block at Y=2] across x=1..3
		SyntheticSampler world = new SyntheticSampler(5, 5, 6);
		for (int x = 1; x <= 3; x++) {
			world.setBlock(x, 0, 2, true);
			world.setBlock(x, 1, 2, false);
			world.setBlock(x, 2, 2, true);
		}
		UnderApertureProbe.Result res = new UnderApertureProbe.Result();

		// 1. Approaching from above (feetY = 1.45, head at 3.25 colliding with lintel at Y=2.0)
		assertTrue(UnderApertureProbe.probe(world, 2.5, 1.45, 1.4, 0.0, 1.0, false, res),
			"Must detect [Block Y=0, Air Y=1, Block Y=2] when approaching from above (feetY=1.45)");
		assertTrue(res.hasSill);
		assertEquals(2.0, res.lintelBottomY, 1.0e-4);
		assertEquals(1.0, res.sillTopY, 1.0e-4);
		assertEquals(1.0, res.windowHeight, 1.0e-4);

		// 2. Approaching below an elevated sill (feetY = 0.55 < sillTopY = 1.0) without floor support
		//    must be rejected as ELEVATED_SILL_WINDOW so DIVE_VAULT handles it instead of UNDER.
		assertFalse(UnderApertureProbe.probe(world, 2.5, 0.55, 1.4, 0.0, 1.0, false, res),
			"Must reject elevated [Block Y=0, Air Y=1, Block Y=2] sill when approaching below sill at feetY=0.55");
		assertEquals("ELEVATED_SILL_WINDOW", res.diagReason);
		assertTrue(res.hasSill);
		assertEquals(2.0, res.lintelBottomY, 1.0e-4);
		assertEquals(1.0, res.sillTopY, 1.0e-4);
	}

	@Test
	void detectsSuspendedOverheadBarFromAboveAndRejectsClosedWallOrThickCeiling() {
		// 1. Suspended bar at z=2, Y=2 (no sill below)
		SyntheticSampler barWorld = new SyntheticSampler(5, 5, 6);
		for (int x = 1; x <= 3; x++) {
			barWorld.setBlock(x, 2, 2, true);
		}
		UnderApertureProbe.Result res = new UnderApertureProbe.Result();
		assertTrue(UnderApertureProbe.probe(barWorld, 2.5, 1.25, 1.4, 0.0, 1.0, false, res),
			"Must detect suspended overhead bar when approaching high");
		assertFalse(res.hasSill);
		assertEquals(2.0, res.lintelBottomY, 1.0e-4);

		// 2. Closed solid wall at z=2 (Y=0, Y=1, Y=2 all solid) -> MUST REJECT
		SyntheticSampler wallWorld = new SyntheticSampler(5, 5, 6);
		for (int x = 1; x <= 3; x++) {
			wallWorld.setBlock(x, 0, 2, true);
			wallWorld.setBlock(x, 1, 2, true);
			wallWorld.setBlock(x, 2, 2, true);
		}
		assertFalse(UnderApertureProbe.probe(wallWorld, 2.5, 1.20, 1.4, 0.0, 1.0, false, res),
			"Closed solid wall must never trigger UNDER");

		// 3. Thick cave ceiling (z=2,3,4 all solid at Y=2 -> thickness > 1.35) -> MUST REJECT
		SyntheticSampler caveWorld = new SyntheticSampler(5, 5, 6);
		for (int x = 1; x <= 3; x++) {
			for (int z = 2; z <= 4; z++) {
				caveWorld.setBlock(x, 2, z, true);
			}
		}
		assertFalse(UnderApertureProbe.probe(caveWorld, 2.5, 1.20, 1.4, 0.0, 1.0, false, res),
			"Thick overhead cave ceiling (> 1.35 blocks) must never trigger UNDER");
	}

	@Test
	void detectsHouseWindowWithContinuousRoofBehindSill() {
		// House/bridge wall at z=2: [Block Y=0, Air Y=1, Block Y=2] with continuous roof at Y=2 across z=2,3,4,5
		// covering an indoor 2-block-tall room [Air Y=0, Air Y=1, Roof Y=2]
		SyntheticSampler houseWorld = new SyntheticSampler(5, 5, 7);
		for (int x = 1; x <= 3; x++) {
			houseWorld.setBlock(x, 0, 2, true);
			houseWorld.setBlock(x, 1, 2, false);
			for (int z = 2; z <= 5; z++) {
				houseWorld.setBlock(x, 2, z, true);
			}
		}
		UnderApertureProbe.Result res = new UnderApertureProbe.Result();

		assertTrue(UnderApertureProbe.probe(houseWorld, 2.5, 1.45, 1.4, 0.0, 1.0, false, res),
			"House window with continuous roof behind sill must trigger UNDER, diag=" + res.diagReason);
		assertEquals("OK", res.diagReason);
		assertTrue(res.hasSill);
		assertEquals(2.0, res.lintelBottomY, 1.0e-4);
		assertEquals(1.0, res.sillTopY, 1.0e-4);
		assertEquals(1.0, res.windowHeight, 1.0e-4);

		// Already underneath the continuous roof (z=2.5) without an entry edge -> MUST REJECT
		assertFalse(UnderApertureProbe.probe(houseWorld, 2.5, 1.05, 2.5, 0.0, 1.0, false, res),
			"Already under the continuous roof must reject with ALREADY_UNDER_CEILING");
		assertEquals("ALREADY_UNDER_CEILING", res.diagReason);
	}

	@Test
	void underFunnelVyDucksHighApproachesAndLiftsLowShins() {
		// Lintel at 2.0 -> maxSafeFeetY = 1.12; sill at 1.0 -> minSafeFeetY = 1.02
		double highVy = UnderAction.computeFunnelVy(1.45, 0.05, 1.02, 1.12, true, 0);
		assertTrue(highVy < -0.15, "Coming from above must apply smooth downward duck, got " + highVy);

		double lowVy = UnderAction.computeFunnelVy(0.65, -0.05, 1.02, 1.12, true, 0);
		assertTrue(lowVy > 0.10, "Coming slightly low on sill must lift shins cleanly, got " + lowVy);

		double safeVy = UnderAction.computeFunnelVy(1.06, -0.25, 1.02, 1.12, true, 2);
		assertTrue(safeVy >= -0.06 && safeVy <= 0.05, "Inside safe band must damp vy, got " + safeVy);
	}

	@Test
	void rollRejectsPureVerticalDropAndMitigatesFallDamageCurve() {
		// Pure vertical drop (horizSpeed = 0.0) MUST NEVER trigger Roll even when armed from high fall
		assertFalse(RollAction.canTriggerRoll(true, false, false, false, false, 8.0, 0.0, false),
			"Pure vertical drop without horizontal velocity must never trigger Roll");
		assertFalse(RollAction.canTriggerRoll(true, false, false, false, false, 8.0, 0.05, true),
			"Near-zero horizontal velocity must not trigger Roll");

		// Small 1-2 block step-down (< 2.8 blocks) must never trigger Roll
		assertFalse(RollAction.canTriggerRoll(true, false, false, false, false, 2.0, 0.28, true),
			"Small drop < 2.8 blocks must not trigger Roll");

		// Valid high-fall landing with horizontal velocity -> triggers Roll
		assertTrue(RollAction.canTriggerRoll(true, false, false, false, false, 4.5, 0.22, false));
		assertTrue(RollAction.canTriggerRoll(true, false, false, false, false, 4.5, 0.12, true));

		// Fall damage mitigation curve: <= 7.0 blocks -> 0.0; 7..18 -> scaled by 0.45; > 22 -> heavy/lethal
		assertEquals(0.0, RollAction.computeMitigatedFallDistance(3.5), 1.0e-5);
		assertEquals(0.0, RollAction.computeMitigatedFallDistance(7.0), 1.0e-5);

		double at14 = RollAction.computeMitigatedFallDistance(14.0);
		assertEquals(3.0 + 7.0 * 0.45, at14, 1.0e-4);
		assertTrue(at14 < 14.0 * 0.55, "14-block rolled fall must be strongly mitigated");

		double at24 = RollAction.computeMitigatedFallDistance(24.0);
		assertTrue(at24 > 20.0, "24-block fall must remain heavy/lethal even with Roll, got " + at24);
	}
}
