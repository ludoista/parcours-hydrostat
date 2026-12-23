package dev.ludoista.parcours.physics.ledge;

import dev.ludoista.parcours.state.ParkourState;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import dev.ludoista.parcours.physics.vault.VaultAction;
import dev.ludoista.parcours.physics.wall.WallKickAction;
import dev.ludoista.parcours.physics.wall.WallProbe;

class VaultAndCatPhysicsTest {
	@Test
	void kongEffortThresholdDistinguishesShortTapFromHeldSpace() {
		assertFalse(VaultAction.isLongEffortHold(1), "1 tick tap must stay short/tight");
		assertFalse(VaultAction.isLongEffortHold(2), "2 tick tap must stay short/tight");
		assertTrue(VaultAction.isLongEffortHold(3), "3+ ticks held Space must trigger Long Kong effort");
		assertTrue(VaultAction.isLongEffortHold(5));
	}

	@Test
	void kongShortAndLongPushOffAreDeterministicAndRecalibrated() {
		double shortH1 = VaultAction.computeKongPushHorizontalSpeed(1.0f, 0.5f, false);
		double shortH2 = VaultAction.computeKongPushHorizontalSpeed(1.0f, 0.5f, false);
		double longH1 = VaultAction.computeKongPushHorizontalSpeed(1.0f, 0.5f, true);
		double longH2 = VaultAction.computeKongPushHorizontalSpeed(1.0f, 0.5f, true);

		assertEquals(shortH1, shortH2, 1.0e-9, "Short Kong horizontal launch must be 100% deterministic");
		assertEquals(longH1, longH2, 1.0e-9, "Long Kong horizontal launch must be 100% deterministic");
		assertTrue(longH1 > shortH1 + 0.09, "Long Kong effort must provide substantial extra horizontal projection");

		double shortVy = VaultAction.computeKongPushVerticalSpeed(1.0f, false);
		double longVy = VaultAction.computeKongPushVerticalSpeed(1.0f, true);
		assertTrue(longVy > shortVy, "Long Kong effort should extend arc slightly");
		assertTrue(longVy < 0.28, "Kong vertical pop must stay shallow and never stack with vanilla 0.42");

		// Simulate Minecraft airborne trajectory from 1-block-tall obstacle top to ground (y = 1.0 -> 0.0)
		double shortDist = simulateKongDistance(shortH1, shortVy, 1.0);
		double longDist = simulateKongDistance(longH1, longVy, 1.0);
		assertTrue(shortDist >= 2.6 && shortDist <= 3.3,
			"Short Kong (~40% reduced) should land in ~2.7–3.2 blocks, got " + shortDist);
		assertTrue(longDist >= 3.6 && longDist <= 4.4,
			"Long Kong (~40% reduced) should land in ~3.7–4.3 blocks, got " + longDist);
	}

	private static double simulateKongDistance(double vh0, double vy0, double dropHeight) {
		double x = 0.0;
		double y = dropHeight;
		double vh = vh0;
		double vy = vy0;
		for (int t = 0; t < 40 && y > 0.0; t++) {
			x += vh;
			y += vy;
			vh = vh * 0.91 + 0.032; // vanilla air drag + Flow sprinting air control
			vy = (vy - 0.08) * 0.98;
		}
		return x;
	}

	@Test
	void ledgeTraverseProjectsInputIntuitivelyAndRespectsLedgeEndAndSideWall() {
		// Wall at +Z (faceNormal = (0, -1) pointing outward toward player at Z = 0)
		// Facing wall (+Z): D (right) = (-1, 0), A (left) = (+1, 0), W (forward) = (0, +1)
		assertEquals(1.0f, LedgeTraverseProbe.projectTraverseInput(-1.0, 0.0, 0.0f, -1.0f), 1.0e-5f, "D should move +wallRight");
		assertEquals(-1.0f, LedgeTraverseProbe.projectTraverseInput(1.0, 0.0, 0.0f, -1.0f), 1.0e-5f, "A should move -wallRight");
		assertEquals(0.0f, LedgeTraverseProbe.projectTraverseInput(0.0, 1.0, 0.0f, -1.0f), 1.0e-5f, "W straight into wall must not drift");

		// Continuous ledge spanning x in [-2.0, +2.0] at z in [1.0, 2.0], topY = 2.0, with a side wall at x <= -1.2
		LedgeTraverseProbe.TraverseVolumeSampler continuousLedge = new LedgeTraverseProbe.TraverseVolumeSampler() {
			@Override
			public double sampleLedgeTopY(double wx, double minY, double wz, double maxY) {
				if (wz >= 1.0 && wz <= 2.0 && wx >= -2.0 && wx <= 2.0) {
					return 2.0;
				}
				return Double.NaN;
			}

			@Override
			public boolean isVerticalBandClear(double wx, double bandMinY, double bandMaxY, double wz) {
				// Side wall / inner corner blocking player body at x <= -1.2 in front of the wall (z < 1.0)
				return !(wx <= -1.2 && wz < 1.0 && bandMinY < 3.0);
			}
		};

		// 1. Move right (stepDist = +0.10 along wallRight = (-1, 0) -> x = 0.0 -> -0.10) on continuous ledge -> succeeds
		double validTop = LedgeTraverseProbe.probeTraverseStep(
			continuousLedge, 0.0, 2.0, 1.04, 0.0, 0.64, 0.0f, -1.0f, 0.10
		);
		assertEquals(2.0, validTop, 1.0e-6, "Continuous ledge must allow lateral traverse step");

		// 2. Approach ledge end on the left (x = +1.85, stepping left -> x = +1.95, lead hand at +2.15 > 2.0) -> stops cleanly
		double ledgeEndTop = LedgeTraverseProbe.probeTraverseStep(
			continuousLedge, 1.85, 2.0, 1.04, 1.85, 0.64, 0.0f, -1.0f, -0.10
		);
		assertTrue(Double.isNaN(ledgeEndTop), "Ledge traverse must stop cleanly before the end of the ledge");

		// 3. Approach side wall / inner corner on the right (x = -0.85, stepping right -> x = -0.95, body half-width hits -1.25 <= -1.2) -> stops cleanly
		double sideWallTop = LedgeTraverseProbe.probeTraverseStep(
			continuousLedge, -0.85, 2.0, 1.04, -0.85, 0.64, 0.0f, -1.0f, 0.10
		);
		assertTrue(Double.isNaN(sideWallTop), "Ledge traverse must stop cleanly against a side wall / inner corner");
	}

	@Test
	void ledgeProbeRefusesGroundedAndOneBlockSteps() {
		// Grounded -> NEVER engage Cat Hang
		assertFalse(LedgeProbe.canEngageCat(true, 0.0, false, 0, 0, 1.80, 0.40, 0.95, true));
		// 1-block step (height 1.0 < 1.15) -> NEVER grab low blocks during normal jumps
		assertFalse(LedgeProbe.canEngageCat(false, -0.05, false, 0, 0, 1.00, 0.40, 0.95, true));
		// Missing overhead compact clearance -> refused
		assertFalse(LedgeProbe.canEngageCat(false, -0.05, false, 0, 0, 1.80, 0.40, 0.95, false));
	}

	@Test
	void ledgeProbeEngagesOnTallWallsAndRespectsKongAntiRegrab() {
		// Standard 2-3 block wall ledge while airborne -> engage
		assertTrue(LedgeProbe.canEngageCat(false, 0.05, false, 0, 0, 1.85, 0.45, 0.90, true));

		// Anti-regrab immediately after Kong takeoff (vaultAirTicks < 3) -> MUST refuse so Long Kong never grabs takeoff wall
		assertFalse(LedgeProbe.canEngageCat(false, 0.10, true, 0, 0, 1.50, 0.40, 0.95, true));
		assertFalse(LedgeProbe.canEngageCat(false, 0.05, true, 2, 0, 1.50, 0.40, 0.95, true));

		// Across the gap after Kong (vaultAirTicks >= 3) -> Kong-Cat engages cleanly!
		assertTrue(LedgeProbe.canEngageCat(false, -0.10, true, 4, 0, 1.65, 0.42, 0.92, true));

		// Cooldown after releasing Cat Hang -> prevents immediate regrab
		assertFalse(LedgeProbe.canEngageCat(false, -0.10, false, 0, 4, 1.80, 0.40, 0.95, true));
	}

	@Test
	void catLeapImpactIntensityDifferentiatesLeapFromGentleHang() {
		float gentle = LedgeProbe.computeCatImpactIntensity(1.5f, -0.05, false);
		float leapAcrossGap = LedgeProbe.computeCatImpactIntensity(7.5f, -0.35, true);

		assertEquals(0.0f, gentle, 1.0e-5f, "Low-speed hang should have zero Cat Leap impact");
		assertTrue(leapAcrossGap >= 0.65f, "High-speed Kong-to-Cat leap must register strong impact intensity");
	}

	@Test
	void outerCornerDetectedAndInterpolatedSmoothlyWithoutTeleport() {
		// 1x1x3 pillar at x in [0, 1], z in [0, 1], top at y = 3.0
		LedgeTraverseProbe.TraverseVolumeSampler pillar = new LedgeTraverseProbe.TraverseVolumeSampler() {
			@Override
			public double sampleLedgeTopY(double wx, double minY, double wz, double maxY) {
				if (wx >= 0.0 && wx <= 1.0 && wz >= 0.0 && wz <= 1.0 && 3.0 >= minY && 3.0 <= maxY) {
					return 3.0;
				}
				return Double.NaN;
			}

			@Override
			public boolean isVerticalBandClear(double wx, double bandMinY, double bandMaxY, double wz) {
				boolean insidePillar = wx > 0.0 && wx < 1.0 && wz > 0.0 && wz < 1.0 && bandMinY < 3.0;
				return !insidePillar;
			}
		};

		// Player hanging on +Z face (normal = (0, +1)), shimmying right (+X = wallRight) near x = 0.78
		LedgeTraverseProbe.CornerResult corner = new LedgeTraverseProbe.CornerResult();
		assertTrue(
			LedgeTraverseProbe.probeCornerTurn(pillar, 0.78, 3.0, 0.96, 0.78, 1.48, 1.36, 0.0f, 1.0f, 1.0, corner),
			"Pillar edge must detect valid outer corner turn"
		);
		assertEquals(LedgeTraverseProbe.CORNER_OUTER, corner.cornerType);
		assertEquals(1.0f, corner.newFaceNormalX, 1.0e-4f, "Outer corner normal must rotate to +X");
		assertEquals(0.0f, corner.newFaceNormalZ, 1.0e-4f);
		assertTrue(corner.newHangX > 1.25 && corner.newHangZ < 0.75, "New hang position must stand off the +X face");

		// Verify 5-tick smooth Bezier arc interpolation & normal rotation
		ParkourState state = new ParkourState();
		state.cat.hangX = 0.78;
		state.cat.hangY = 1.48;
		state.cat.hangZ = 1.36;
		state.cat.ledgeAnchorX = 0.78;
		state.cat.ledgeAnchorY = 3.0;
		state.cat.ledgeAnchorZ = 0.96;
		state.cat.wallNormalX = 0.0f;
		state.cat.wallNormalZ = 1.0f;

		CatAction.beginCornerTurn(state, corner, 1.0f);
		assertTrue(state.cat.corner.turning);
		for (int i = 0; i < CatAction.OUTER_CORNER_TURN_TICKS; i++) {
			CatAction.stepCornerTurn(false, state);
			// Normal must remain unit-length throughout the arc
			assertEquals(1.0, Math.hypot(state.cat.wallNormalX, state.cat.wallNormalZ), 1.0e-3);
		}
		assertFalse(state.cat.corner.turning, "Corner turn must finish cleanly in 5 ticks");
		assertEquals(1.0f, state.cat.wallNormalX, 1.0e-4f);
		assertEquals(0.0f, state.cat.wallNormalZ, 1.0e-4f);
		assertEquals(corner.newHangX, state.cat.hangX, 1.0e-4);
		assertEquals(corner.newHangZ, state.cat.hangZ, 1.0e-4);
	}

	@Test
	void innerCornerDetectedWhenPerpendicularWallHasMatchingLedge() {
		// L-shaped corner: Wall A at z in [0, 1], x in [0, 2]; Wall B at x in [1, 2], z in [1, 2]; both top = 3.0
		LedgeTraverseProbe.TraverseVolumeSampler innerCornerWorld = new LedgeTraverseProbe.TraverseVolumeSampler() {
			@Override
			public double sampleLedgeTopY(double wx, double minY, double wz, double maxY) {
				boolean onWallA = wx >= 0.0 && wx <= 2.0 && wz >= 0.0 && wz <= 1.0;
				boolean onWallB = wx >= 1.0 && wx <= 2.0 && wz >= 1.0 && wz <= 2.0;
				if ((onWallA || onWallB) && 3.0 >= minY && 3.0 <= maxY) {
					return 3.0;
				}
				return Double.NaN;
			}

			@Override
			public boolean isVerticalBandClear(double wx, double bandMinY, double bandMaxY, double wz) {
				boolean inWallA = wx > 0.0 && wx < 2.0 && wz > 0.0 && wz < 1.0 && bandMinY < 3.0;
				boolean inWallB = wx > 1.0 && wx < 2.0 && wz > 1.0 && wz < 2.0 && bandMinY < 3.0;
				return !inWallA && !inWallB;
			}
		};

		// Player hanging on +Z face of Wall A at x = 0.64, z = 1.36, shimmying right (+X) toward Wall B at x = 1.0
		LedgeTraverseProbe.CornerResult corner = new LedgeTraverseProbe.CornerResult();
		assertTrue(
			LedgeTraverseProbe.probeCornerTurn(innerCornerWorld, 0.64, 3.0, 0.96, 0.64, 1.48, 1.36, 0.0f, 1.0f, 1.0, corner),
			"L-shaped blocking wall with matching ledge must detect inner corner pivot"
		);
		assertEquals(LedgeTraverseProbe.CORNER_INNER, corner.cornerType);
		assertEquals(-1.0f, corner.newFaceNormalX, 1.0e-4f, "Inner corner normal must face -X away from Wall B");
		assertEquals(0.0f, corner.newFaceNormalZ, 1.0e-4f);
	}

	@Test
	void catHangSpaceDecisionSeparatesClimbUpFromCatToCatAndGuardsOriginWall() {
		// Wall normal = (0, +1) -> inward = (0, -1)
		// Looking straight at wall (0, -1) -> dot = +1.0 >= 0.25 -> Climb-Up
		assertTrue(CatAction.shouldClimbUp(0.0, -1.0, 0.0f, 1.0f));
		// Looking 60 deg off wall -> cos(60) = 0.5 >= 0.25 -> Climb-Up
		assertTrue(CatAction.shouldClimbUp(Math.sin(Math.toRadians(60.0)), -Math.cos(Math.toRadians(60.0)), 0.0f, 1.0f));
		// Looking 90 deg sideways -> dot = 0.0 < 0.25 -> Cat-to-Cat
		assertFalse(CatAction.shouldClimbUp(1.0, 0.0, 0.0f, 1.0f));
		// Looking directly behind (0, +1) -> dot = -1.0 < 0.25 -> Cat-to-Cat
		assertFalse(CatAction.shouldClimbUp(0.0, 1.0, 0.0f, 1.0f));

		// Cat-to-Cat velocity pushes cleanly away from origin wall and clears 3.5-4.5 block gap
		double[] vel = new double[3];
		CatAction.computeCatToCatVelocity(0.0, 1.0, 0.0f, 1.0f, 0.5f, vel);
		assertTrue(vel[1] >= 0.44 && vel[1] <= 0.52, "Cat-to-Cat vertical arc should be calibrated (0.44..0.52)");
		assertTrue(vel[2] > 0.45, "Cat-to-Cat must push strongly along look/outward direction");
		// Simulate 12 ticks of MC air drag (0.91/tick) -> horizontal reach must fall in ~3.5-4.5 blocks
		double dist = 0.0;
		double vz = vel[2];
		for (int t = 0; t < 12; t++) {
			dist += vz;
			vz *= 0.91;
		}
		assertTrue(dist >= 3.5 && dist <= 4.6, "Cat-to-Cat must clear 3.5-4.5 block gap (got " + dist + ")");

		// Origin-wall anti-regrab blocks same face/block while immediately allowing opposite wall
		assertTrue(LedgeProbe.isOriginWallBlocked(6, 0.0f, 1.0f, 0, 0, 0.0f, 1.0f, 0.5, 0.96),
			"Origin wall must be blocked during anti-regrab window");
		assertFalse(LedgeProbe.isOriginWallBlocked(6, 0.0f, 1.0f, 0, 0, 0.0f, -1.0f, 0.5, 4.04),
			"Opposite wall must be immediately grabable for fluid Cat-to-Cat!");
	}

	@Test
	void wallKickFiresOnFlatWallBlocksInfiniteSameFaceAndAllowsOppositeWall() {
		// Two parallel tall flat walls: West wall at x <= 0.0 (normal +X), East wall at x >= 3.0 (normal -X)
		WallProbe.WallVolumeSampler corridor = (wx, wy, wz) -> (wx <= 0.0 || wx >= 3.0) && wy >= 0.0 && wy <= 10.0;
		WallProbe.Result res = new WallProbe.Result();

		// 1. First Wall Kick next to West wall (x = 0.45, looking +Z) -> succeeds with normal (+1, 0)
		assertTrue(WallProbe.probe(corridor, 0.45, 2.0, 0.0, 0.0, 1.0, 0, 0.0f, 0.0f, res),
			"Wall Kick must fire on a flat wall with no ledge");
		assertEquals(1.0f, res.wallNormalX, 1.0e-4f);
		assertEquals(0.0f, res.wallNormalZ, 1.0e-4f);

		// 2. Second kick on the SAME West wall face -> BLOCKED (no infinite single-wall climbing!)
		assertFalse(WallProbe.probe(corridor, 0.45, 3.0, 0.5, 0.0, 1.0, 1, 1.0f, 0.0f, res),
			"Consecutive Wall Kick on the same wall face must be blocked");

		// 3. Second kick on the OPPOSITE East wall face (x = 2.55) -> ALLOWED (wall-to-wall Tic-Tac!)
		assertTrue(WallProbe.probe(corridor, 2.55, 3.0, 1.0, 0.0, 1.0, 1, 1.0f, 0.0f, res),
			"Wall Kick on opposite wall face must be allowed");
		assertEquals(-1.0f, res.wallNormalX, 1.0e-4f);

		// 4. Impulse vector never kicks into the wall even when looking directly into it
		double[] kickVel = new double[3];
		WallKickAction.computeWallKickVelocity(1.0f, 0.0f, -1.0, 0.0, 0.5f, kickVel);
		assertTrue(kickVel[0] > 0.20, "Wall Kick must always push outward along wallNormal");
		assertTrue(kickVel[1] >= 0.44 && kickVel[1] <= 0.50, "Wall Kick vertical pop must be calibrated (0.44..0.50)");
	}

	@Test
	void slabSlitTraverseUnderWallAndVerticalDynoCalibration() {
		// Wall at z >= 1.0 (normal 0, -1) with a 0.5-block slab slit (top at y = 2.5, upper wall starts at y = 3.0)
		// for x in [0.0, 4.0], and a solid full wall closing the slit for x > 4.0
		LedgeTraverseProbe.TraverseVolumeSampler slabSlitWall = new LedgeTraverseProbe.TraverseVolumeSampler() {
			@Override
			public double sampleLedgeTopY(double wx, double minY, double wz, double maxY) {
				if (wz >= 1.0 && wx >= 0.0 && wx <= 4.0 && 2.5 >= minY && 2.5 <= maxY) {
					return 2.5;
				}
				return Double.NaN;
			}

			@Override
			public boolean isVerticalBandClear(double wx, double bandMinY, double bandMaxY, double wz) {
				if (wz >= 1.0) {
					if (wx > 4.0) {
						return false; // solid wall blocks slit beyond x = 4.0
					}
					// Lower slab [2.0, 2.5] + upper wall [3.0, 6.0] leaving a 0.5-block handhold gap [2.5, 3.0]
					boolean hitsLower = bandMaxY > 2.0 && bandMinY < 2.5;
					boolean hitsUpper = bandMaxY > 3.0 && bandMinY < 6.0;
					return !hitsLower && !hitsUpper;
				}
				return true; // open air in front of wall (z < 1.0)
			}
		};

		// Lateral shimmy inside the 0.5-block slab slit succeeds
		double nextY = LedgeTraverseProbe.probeTraverseStep(
			slabSlitWall, 1.5, 2.5, 1.04, 1.5, 0.64, 0.0f, -1.0f, 0.10
		);
		assertEquals(2.5, nextY, 1.0e-5, "Traversing along a 0.5-block slab slit under a wall must succeed");

		// Traversing into the closed solid wall at x > 4.0 (moving in +X => signedStepDist < 0 since wallRight = (-1, 0))
		double blockedY = LedgeTraverseProbe.probeTraverseStep(
			slabSlitWall, 3.85, 2.5, 1.04, 3.85, 0.64, 0.0f, -1.0f, -0.10
		);
		assertTrue(Double.isNaN(blockedY), "Traversing into a closed wall section must stop cleanly");

		// Vertical Wall-Run / Dyno vy calibration
		assertEquals(0.46, CatAction.computeWallDynoVy(0.0f), 1.0e-5);
		assertEquals(0.50, CatAction.computeWallDynoVy(1.0f), 1.0e-5);
		assertEquals(0.46, CatAction.computeWallDynoVy(-0.5f), 1.0e-5);
		assertEquals(0.50, CatAction.computeWallDynoVy(2.0f), 1.0e-5);
	}
}
