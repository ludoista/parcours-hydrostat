package dev.ludoista.parcours.physics.wall;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WallRunPhysicsTest {
	@Test
	void obliqueApproachAngleWindowAccepts12To44AndRejectsParallelAndHeadOn() {
		// Wall normal pointing +X (wall is on -X side)
		float nx = 1.0f;
		float nz = 0.0f;

		// Moving parallel along +Z (0 deg): rejected (no magnetic pull)
		assertFalse(WallRunProbe.isValidApproachAngle(0.0, 1.0, nx, nz));
		// Too shallow (8 deg): rejected
		double shallowRad = Math.toRadians(8.0);
		assertFalse(WallRunProbe.isValidApproachAngle(-Math.sin(shallowRad), Math.cos(shallowRad), nx, nz));
		// Moving away from wall (-25 deg): rejected
		double awayRad = Math.toRadians(25.0);
		assertFalse(WallRunProbe.isValidApproachAngle(Math.sin(awayRad), Math.cos(awayRad), nx, nz));
		// Head-on (48 deg, 65 deg, 90 deg): rejected
		double steep48 = Math.toRadians(48.0);
		assertFalse(WallRunProbe.isValidApproachAngle(-Math.sin(steep48), Math.cos(steep48), nx, nz));
		assertFalse(WallRunProbe.isValidApproachAngle(-1.0, 0.0, nx, nz));

		// Valid oblique angles: 14 deg, 28 deg, 42 deg
		for (double deg : new double[]{14.0, 28.0, 42.0}) {
			double rad = Math.toRadians(deg);
			assertTrue(
				WallRunProbe.isValidApproachAngle(-Math.sin(rad), Math.cos(rad), nx, nz),
				"Expected oblique angle " + deg + " deg to be accepted"
			);
		}
	}

	@Test
	void probeValidatesWallHeightDistanceAndBlocksSameNormalReentryInFlight() {
		// Continuous solid wall at x <= -0.60, y in [64.0, 67.0]
		WallProbe.WallVolumeSampler rightWall = (wx, wy, wz) -> wx <= -0.60 && wy >= 64.0 && wy <= 67.0;
		WallRunProbe.Result res = new WallRunProbe.Result();

		double angleRad = Math.toRadians(24.0);
		double moveX = -Math.sin(angleRad);
		double moveZ = Math.cos(angleRad);

		// First entry: valid right wall (+X normal, wallSide = +1 when running +Z)
		assertTrue(WallRunProbe.probe(rightWall, 0.0, 64.0, 0.0, moveX, moveZ, false, 0.0f, 0.0f, res));
		assertEquals(1.0f, res.wallNormalX, 1.0e-4f);
		assertEquals(0.0f, res.wallNormalZ, 1.0e-4f);
		assertEquals(1, res.wallSide);
		assertTrue(res.wallTangentZ > 0.99f);

		// Re-entry on the SAME wall normal (+1, 0) without touching ground: strictly blocked!
		assertFalse(WallRunProbe.probe(rightWall, 0.0, 64.0, 2.0, moveX, moveZ, true, 1.0f, 0.0f, res));

		// Opposite wall at x >= +0.60 (normal -1, 0) IS allowed after kicking off +1, 0 wall!
		WallProbe.WallVolumeSampler leftWall = (wx, wy, wz) -> wx >= 0.60 && wy >= 64.0 && wy <= 67.0;
		assertTrue(WallRunProbe.probe(leftWall, 0.0, 64.0, 2.0, Math.sin(angleRad), Math.cos(angleRad), true, 1.0f, 0.0f, res));
		assertEquals(-1.0f, res.wallNormalX, 1.0e-4f);
		assertEquals(-1, res.wallSide);

		// Low 1-block fence (y <= 64.9, missing chest height y+1.25): rejected
		WallProbe.WallVolumeSampler lowFence = (wx, wy, wz) -> wx <= -0.60 && wy >= 64.0 && wy <= 64.9;
		assertFalse(WallRunProbe.probe(lowFence, 0.0, 64.0, 0.0, moveX, moveZ, false, 0.0f, 0.0f, res));

		// Too far from wall (gap > 0.48 blocks -> center dist > 0.78): rejected
		WallProbe.WallVolumeSampler farWall = (wx, wy, wz) -> wx <= -0.95 && wy >= 64.0 && wy <= 67.0;
		assertFalse(WallRunProbe.probe(farWall, 0.0, 64.0, 0.0, moveX, moveZ, false, 0.0f, 0.0f, res));
	}

	@Test
	void parabolicArcOver12TicksRisesReachesApexAndDescendsNaturally() {
		double vy = WallRunAction.computeEntryVy(0.0, 0.65f);
		assertTrue(vy > 0.18 && vy < 0.28, "Entry vertical pop should be a modest athletic rise, got " + vy);

		double y = 0.0;
		double peakY = 0.0;
		int peakTick = 0;

		for (int tick = 1; tick <= WallRunAction.MAX_WALL_RUN_TICKS; tick++) {
			float gScale = WallRunAction.computeGravityScale(tick);
			assertTrue(gScale >= WallRunAction.MIN_GRAVITY_SCALE - 1.0e-4f && gScale <= 1.0001f);
			vy = WallRunAction.stepParabolicVy(vy, tick);
			y += vy;
			if (y > peakY) {
				peakY = y;
				peakTick = tick;
			}
		}

		// Must rise slightly on stride 1, reach apex mid-run (ticks 4..8), and be actively descending by tick 12
		assertTrue(peakY > 0.30 && peakY < 1.15, "Parabolic apex should be realistic (0.30..1.15 blocks), got " + peakY);
		assertTrue(peakTick >= 4 && peakTick <= 8, "Apex should occur around 2nd stride (ticks 4..8), got tick " + peakTick);
		assertTrue(vy < -0.15, "Gravity must reclaim player before tick 12 (vy < -0.15), got " + vy);
		assertTrue(y < peakY - 0.35, "Player must descend noticeably from apex before tick 12");
	}

	@Test
	void kickOffConservesAtLeast85PercentTangentialMomentumAndPushesOutward() {
		double[] vel = new double[3];
		double entryTanSpeed = 0.40; // 8.0 b/s (high Flow / Over-Flow)
		// Running along +Z on right wall (normal = +X, tangent = +Z), looking outward-forward
		WallRunAction.computeWallRunKickOffVelocity(
			1.0f, 0.0f,
			0.0f, 1.0f,
			entryTanSpeed,
			0.6, 0.8,
			1.15f,
			vel
		);

		double outComponent = vel[0]; // along wallNormal (+X)
		double vy = vel[1];
		double tanComponent = vel[2]; // along wallTangent (+Z)

		assertTrue(tanComponent >= entryTanSpeed * 0.849, "Must preserve >= 85% tangential speed, got " + tanComponent);
		assertTrue(outComponent >= 0.24, "Must push cleanly away from wall, got " + outComponent);
		assertTrue(vy >= 0.44 && vy <= 0.52, "Must provide crisp upward kick-off pop, got " + vy);
	}
}
