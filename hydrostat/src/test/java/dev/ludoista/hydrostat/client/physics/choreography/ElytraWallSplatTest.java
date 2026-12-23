package dev.ludoista.hydrostat.client.physics.choreography;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ElytraWallSplatTest {
	@Test
	void highSpeedWallCrashTriggersSplatWithSafePushbackAndCleanPeelOff() {
		ElytraWingsuitChoreographer elytra = new ElytraWingsuitChoreographer();
		elytra.reset();

		// Fly fast toward +Z (wall normal points -Z = (0, -1))
		for (int i = 0; i < 10; i++) {
			stepFlight(elytra, true, false, 0.0f, 0.0f, 0.0f, 18.0f, 0, false, -1.0f, 10.0f, 10.0f, 1.0f, i * 0.03f, 0.03f);
		}
		assertEquals(0.0f, elytra.wallSplatBlend, 1.0e-4f);

		// Slam into wall: speed drops to 0, hurtTime > 0, wall detected at 0.42 blocks
		stepFlight(elytra, true, false, 0.0f, 0.0f, 0.0f, 0.2f, 10, true, -1.0f, 0.42f, 10.0f, 1.0f, 0.33f, 0.03f);

		assertTrue(elytra.wallSplatBlend > 0.15f, "Wall crash should enter splat smoothly");
		assertTrue(elytra.smoothElytraPitchDeg > -90.0f, "Pitch should rise toward wall splat");
		assertEquals(0.0f, elytra.elytraBankRollDeg, 1.0e-4f, "Bank roll must zero on splat");
		assertTrue(elytra.wallSplatPushZ < 0.0f, "Pushback must point along wall normal (-Z)");
		assertTrue(Math.abs(elytra.wallSplatPushZ) <= 0.25f, "Pushback must respect <= 0.25 block invariant");
		assertTrue(elytra.rightArmXRot < -0.1f && elytra.leftArmXRot < -0.1f, "Arms should splay upward against wall");

		// Turn away from wall and let splat peel off smoothly over ~1.5 seconds (gentle low-speed exit)
		for (int i = 0; i < 55; i++) {
			stepFlight(elytra, false, false, 0.0f, 0.0f, -1.0f, 0.0f, 0, false, -1.0f, 10.0f, 10.0f, -1.0f, 0.36f + i * 0.03f, 0.03f);
		}
		assertEquals(0.0f, elytra.wallSplatBlend, 0.02f, "Splat should peel off cleanly");
		assertEquals(0.0f, elytra.wallSplatPushZ, 0.02f);
	}

	@Test
	void lowSpeedNearGroundEngagesClearLandingFlarePose() {
		ElytraWingsuitChoreographer elytra = new ElytraWingsuitChoreographer();
		elytra.reset();

		// Slow glide 0.8 blocks above ground -> must flare upright & reach legs forward for touchdown
		for (int i = 0; i < 20; i++) {
			stepFlight(elytra, true, false, 5.0f, 0.0f, -1.2f, 5.0f, 0, false, 0.0f, 10.0f, 0.8f, 1.0f, i * 0.03f, 0.03f);
		}

		assertTrue(elytra.landingFlareBlend > 0.75f, "Low-speed near-ground flight must engage landing flare");
		assertTrue(elytra.smoothElytraPitchDeg > -40.0f, "Body should pitch clearly upright for feet-first landing");
		assertTrue(elytra.rightLegXRot < -0.25f, "Lead leg should reach forward to absorb landing");
		assertTrue(elytra.rightArmZRot > 0.6f && elytra.leftArmZRot < -0.6f, "Arms should flare wide for balance");
	}

	@Test
	void coneObstacleAvoidanceDodgesSideObstacleAndThreadsNarrowGapsKnifeEdge() {
		ElytraWingsuitChoreographer elytra = new ElytraWingsuitChoreographer();
		elytra.reset();

		// Obstacle on the LEFT (leftClear = 0.0, rightClear = 1.0) -> bank & shift toward RIGHT (+X)
		for (int i = 0; i < 20; i++) {
			stepFlightWithCone(elytra, true, false, 0.0f, 0.0f, 16.0f, 0, false, 0.0f, 10.0f, 10.0f, 1.0f, 0.0f, 1.0f, i * 0.03f, 0.03f);
		}
		assertTrue(elytra.elytraBankRollDeg > 20.0f, "Left obstacle should bank right to dodge");
		assertTrue(elytra.avoidShiftX > 0.08f && elytra.avoidShiftX <= 0.25f, "Should gently shift right within <= 0.25 cap");

		// Narrow gap (BOTH left and right blocked: leftClear = 0.0, rightClear = 0.0) -> knife-edge roll & arm tuck!
		for (int i = 0; i < 25; i++) {
			stepFlightWithCone(elytra, true, false, 0.0f, 0.0f, 18.0f, 0, false, 0.0f, 10.0f, 10.0f, 1.0f, 0.0f, 0.0f, 0.60f + i * 0.03f, 0.03f);
		}
		assertTrue(Math.abs(elytra.elytraBankRollDeg) > 45.0f, "Narrow gap should trigger knife-edge roll");
		assertTrue(Math.abs(elytra.rightArmZRot) < 0.15f && Math.abs(elytra.leftArmZRot) < 0.15f, "Arms should tuck tight in narrow gap");
	}

	@Test
	void strongMouseTurnUnlocksNatural360AirRoll() {
		ElytraWingsuitChoreographer elytra = new ElytraWingsuitChoreographer();
		elytra.reset();

		// Establish flight
		for (int i = 0; i < 8; i++) {
			stepFlightWithCone(elytra, true, false, 0.0f, 0.0f, 16.0f, 0, false, 0.0f, 10.0f, 10.0f, 1.0f, 1.0f, 1.0f, i * 0.03f, 0.03f);
		}

		// Strong mouse turn (+yawRate = 6.0 rad/s) unlocks circular roll past 180 and completes 360 cleanly!
		boolean crossedUpsideDown = false;
		for (int i = 0; i < 75; i++) {
			float yawRate = i < 16 ? 6.0f : 0.0f;
			stepFlightWithCone(elytra, true, false, yawRate, 0.0f, 16.0f, 0, false, 0.0f, 10.0f, 10.0f, 1.0f, 1.0f, 1.0f, 0.24f + i * 0.03f, 0.03f);
			if (Math.abs(elytra.airRollDeg) > 135.0f) {
				crossedUpsideDown = true;
			}
		}

		assertTrue(crossedUpsideDown, "Strong mouse turn must unlock circular roll past 135 deg");
		assertEquals(0.0f, elytra.airRollDeg, 3.0f, "Circular roll must settle cleanly back to 0");
	}

	@Test
	void quickShiftTapTriggers180InvertedGlideOnlyHighAboveGroundWithClearCone() {
		ElytraWingsuitChoreographer elytra = new ElytraWingsuitChoreographer();
		elytra.reset();

		// Establish high-altitude clear-sky flight (groundDist = 9.5 blocks, cone 100% clear)
		for (int i = 0; i < 8; i++) {
			stepFlightWithCone(elytra, true, false, 0.0f, 0.0f, 16.0f, 0, false, 0.0f, 10.0f, 9.5f, 1.0f, 1.0f, 1.0f, i * 0.03f, 0.03f);
		}

		// Quick Shift tap (0.09s) then release -> enters 180-degree Inverted Glide!
		for (int i = 0; i < 3; i++) {
			stepFlightWithCone(elytra, true, true, 0.0f, 0.0f, 16.0f, 0, false, 0.0f, 10.0f, 9.5f, 1.0f, 1.0f, 1.0f, 0.24f + i * 0.03f, 0.03f);
		}
		for (int i = 0; i < 20; i++) {
			stepFlightWithCone(elytra, true, false, 0.0f, 0.0f, 16.0f, 0, false, 0.0f, 10.0f, 9.5f, 1.0f, 1.0f, 1.0f, 0.33f + i * 0.03f, 0.03f);
		}
		assertTrue(elytra.invertedGlideBlend > 0.85f, "High clear-sky Shift tap must enter 180 Inverted Glide");
		float enteredSign = Math.signum(elytra.elytraBankRollDeg);
		assertTrue(Math.abs(elytra.elytraBankRollDeg) > 150.0f, "Inverted glide must roll toward 180 degrees");

		// Toggle off: must continue in the SAME direction toward 360 -> 0 (never rewind!)
		for (int i = 0; i < 3; i++) {
			stepFlightWithCone(elytra, true, true, 0.0f, 0.0f, 16.0f, 0, false, 0.0f, 10.0f, 9.5f, 1.0f, 1.0f, 1.0f, 0.93f + i * 0.03f, 0.03f);
		}
		for (int i = 0; i < 25; i++) {
			stepFlightWithCone(elytra, true, false, 0.0f, 0.0f, 16.0f, 0, false, 0.0f, 10.0f, 9.5f, 1.0f, 1.0f, 1.0f, 1.02f + i * 0.03f, 0.03f);
			if (i < 5) {
				assertEquals(enteredSign, Math.signum(elytra.elytraBankRollDeg), "Exit must keep rotating same direction toward 360");
			}
		}
		assertTrue(elytra.invertedGlideBlend < 0.05f, "Toggle off must exit inverted glide smoothly");
	}

	@Test
	void glancingCornerScrapeAtSpeedDoesNotTriggerWallSplat() {
		ElytraWingsuitChoreographer elytra = new ElytraWingsuitChoreographer();
		elytra.reset();

		for (int i = 0; i < 8; i++) {
			stepFlightWithCone(elytra, true, false, 0.0f, 0.0f, 18.0f, 0, false, -1.0f, 10.0f, 10.0f, 1.0f, 1.0f, 1.0f, i * 0.03f, 0.03f);
		}

		// Glancing corner hit: drops from 18 -> 12 b/s (still flying fast!) -> must NOT enter wallSplat
		stepFlightWithCone(elytra, true, false, 0.0f, 2.0f, 12.0f, 0, true, -1.0f, 0.45f, 10.0f, 1.0f, 1.0f, 1.0f, 0.27f, 0.03f);
		assertEquals(0.0f, elytra.wallSplatBlend, 1.0e-4f, "Glancing corner scrape while still flying must not trigger wall splat");
	}

	@Test
	void invertedGlideContinuesFrom180To360NeverRewinds() {
		ElytraWingsuitChoreographer elytra = new ElytraWingsuitChoreographer();
		elytra.reset();
		float dt = 0.02f;
		float t = 0.0f;

		// Stabilize high-altitude clear-sky flight
		for (int i = 0; i < 20; i++) {
			t += dt;
			stepFlightWithCone(elytra, true, false, 0.0f, 0.0f, 16.0f, 0, false, -1.0f, 10.0f, 20.0f, 1.0f, 1.0f, 1.0f, t, dt);
		}

		// Quick Shift tap (3 frames = 0.06s, then release) to enter 180 inverted glide
		for (int i = 0; i < 3; i++) {
			t += dt;
			stepFlightWithCone(elytra, true, true, 0.0f, 0.0f, 16.0f, 0, false, -1.0f, 10.0f, 20.0f, 1.0f, 1.0f, 1.0f, t, dt);
		}
		for (int i = 0; i < 50; i++) {
			t += dt;
			stepFlightWithCone(elytra, true, false, 0.0f, 0.0f, 16.0f, 0, false, -1.0f, 10.0f, 20.0f, 1.0f, 1.0f, 1.0f, t, dt);
		}
		assertEquals(-180.0f, elytra.elytraBankRollDeg, 1.0f, "First flight Shift tap should settle at -180 deg");

		// Second Shift tap to exit: MUST continue strictly forward -180 -> -360 -> 0 (never rewind toward 0!)
		for (int i = 0; i < 3; i++) {
			t += dt;
			stepFlightWithCone(elytra, true, true, 0.0f, 0.0f, 16.0f, 0, false, -1.0f, 10.0f, 20.0f, 1.0f, 1.0f, 1.0f, t, dt);
		}
		boolean passed270 = false;
		boolean completed = false;
		float prevAbs = 180.0f;
		for (int i = 0; i < 60; i++) {
			t += dt;
			stepFlightWithCone(elytra, true, false, 0.0f, 0.0f, 16.0f, 0, false, -1.0f, 10.0f, 20.0f, 1.0f, 1.0f, 1.0f, t, dt);
			float deg = elytra.elytraBankRollDeg;
			if (!completed) {
				if (Math.abs(deg) < 0.5f && passed270) {
					completed = true;
				} else {
					assertTrue(deg <= -prevAbs + 0.1f, "Exit roll must continue monotonically past -180 toward -360, got " + deg);
					prevAbs = Math.abs(deg);
					if (deg <= -270.0f) {
						passed270 = true;
					}
				}
			}
		}
		assertTrue(passed270 && completed, "Exit must pass -270 deg and cleanly complete full -360 -> 0 wrap");
	}

	@Test
	void shortHighAccelFlickTriggersMagneticAirRollWhileLongGentleCurveDoesNot() {
		ElytraWingsuitChoreographer elytra = new ElytraWingsuitChoreographer();
		elytra.reset();
		float dt = 0.02f;
		float t = 0.0f;

		for (int i = 0; i < 15; i++) {
			t += dt;
			stepFlightWithCone(elytra, true, false, 0.0f, 0.0f, 16.0f, 0, false, -1.0f, 10.0f, 20.0f, 1.0f, 1.0f, 1.0f, t, dt);
		}

		// 1. Long gentle curve (yawRate = +1.4 rad/s for 1.5s = 120 deg total turn, low accel): must NEVER roll!
		for (int i = 0; i < 75; i++) {
			t += dt;
			stepFlightWithCone(elytra, true, false, 1.4f, 0.0f, 16.0f, 0, false, -1.0f, 10.0f, 20.0f, 1.0f, 1.0f, 1.0f, t, dt);
			assertTrue(Math.abs(elytra.airRollDeg) < 60.0f, "Long gentle curve must stay in normal banking, got " + elytra.airRollDeg);
		}

		// Settle back to 0
		for (int i = 0; i < 30; i++) {
			t += dt;
			stepFlightWithCone(elytra, true, false, 0.0f, 0.0f, 16.0f, 0, false, -1.0f, 10.0f, 20.0f, 1.0f, 1.0f, 1.0f, t, dt);
		}

		// 2. Short, high-acceleration mouse flick (0.20s at +6.0 rad/s): MUST coast & magnet-complete ONE 360!
		for (int i = 0; i < 10; i++) {
			t += dt;
			stepFlightWithCone(elytra, true, false, 6.0f, 0.0f, 16.0f, 0, false, -1.0f, 10.0f, 20.0f, 1.0f, 1.0f, 1.0f, t, dt);
		}

		boolean crossed180ToNeg = false;
		for (int i = 0; i < 90; i++) {
			t += dt;
			stepFlightWithCone(elytra, true, false, 0.0f, 0.0f, 16.0f, 0, false, -1.0f, 10.0f, 20.0f, 1.0f, 1.0f, 1.0f, t, dt);
			if (elytra.airRollDeg < -100.0f) {
				crossed180ToNeg = true;
			}
		}
		assertTrue(crossed180ToNeg, "Short high-acceleration flick should latch magnet and carry across +-180 to finish 360");
		assertEquals(0.0f, elytra.airRollDeg, 2.0f, "Roll should settle cleanly back to 0 after completing 360");
	}

	@Test
	void obstacleAvoidanceAndGentleTurnsNeverTriggerAccidentalAirRoll() {
		ElytraWingsuitChoreographer elytra = new ElytraWingsuitChoreographer();
		elytra.reset();
		float dt = 0.02f;
		float t = 0.0f;

		// Fly through a narrow corridor (both walls close) while making a moderate turn (yawRate = 1.6 rad/s)
		for (int i = 0; i < 60; i++) {
			t += dt;
			stepFlightWithCone(elytra, true, false, 1.6f, 0.0f, 16.0f, 0, false, -1.0f, 10.0f, 20.0f, 1.0f, 0.2f, 0.2f, t, dt);
			assertTrue(Math.abs(elytra.airRollDeg) < 135.0f, "Corridor dodge + gentle turn must never spin into an accidental Air Roll, got " + elytra.airRollDeg);
		}
	}

	private static void stepFlight(
		ElytraWingsuitChoreographer elytra,
		boolean isFallFlying,
		boolean isCrouching,
		float lookPitchDeg,
		float velX,
		float velY,
		float velZ,
		int hurtTime,
		boolean hasFrontWall,
		float wallNormalZ,
		float wallDist,
		float groundDist,
		float lookAlign,
		float timeSec,
		float dt
	) {
		elytra.evaluate(
			isFallFlying, false, isCrouching,
			lookPitchDeg, 0.0f,
			velX, velY, velZ,
			hurtTime,
			hasFrontWall, 0.0f, wallNormalZ, wallDist, groundDist, 0.0f, lookAlign,
			timeSec, 1.0f, 1.0f, 90.0f, 14.0f, dt
		);
	}

	private static void stepFlightWithCone(
		ElytraWingsuitChoreographer elytra,
		boolean isFallFlying,
		boolean isCrouching,
		float yawRate,
		float velX,
		float velZ,
		int hurtTime,
		boolean hasFrontWall,
		float wallNormalZ,
		float wallDist,
		float groundDist,
		float lookAlign,
		float leftClear,
		float rightClear,
		float timeSec,
		float dt
	) {
		elytra.evaluate(
			isFallFlying, false, isCrouching,
			0.0f, yawRate,
			velX, 0.0f, velZ,
			hurtTime,
			hasFrontWall, 0.0f, wallNormalZ, wallDist, groundDist, 0.0f, lookAlign,
			leftClear, rightClear, 1.0f, 1.0f, 1.0f, 0.0f,
			timeSec, 1.0f, 1.0f, 90.0f, 14.0f, dt
		);
	}
}
