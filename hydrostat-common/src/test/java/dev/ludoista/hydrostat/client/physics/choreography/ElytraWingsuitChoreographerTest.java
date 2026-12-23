package dev.ludoista.hydrostat.client.physics.choreography;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ElytraWingsuitChoreographerTest {
	@Test
	void elytraWingsuitSmoothTransitionsAirbrakeSpreadAndMidAirImpact() {
		ElytraWingsuitChoreographer wingsuit = new ElytraWingsuitChoreographer();
		float dt = 0.02f;

		// 1. Smooth entry transition: first frame must NOT snap to 1.0
		wingsuit.evaluate(true, false, false, 15.0f, 0.0f, 0.0f, -2.0f, 16.0f, 0, 0.02f, 1.0f, 1.0f, 120.0f, 16.0f, dt);
		assertTrue(wingsuit.smoothElytraBlend > 0.05f && wingsuit.smoothElytraBlend < 0.40f,
			"Expected smooth gradual entry, got " + wingsuit.smoothElytraBlend);

		// Converge into streamlined high-speed dive
		for (int i = 0; i < 40; i++) {
			wingsuit.evaluate(true, false, false, 35.0f, 0.0f, 0.0f, -12.0f, 24.0f, 0, i * dt, 1.0f, 1.0f, 120.0f, 16.0f, dt);
		}
		assertTrue(wingsuit.smoothElytraBlend > 0.95f, "Expected full wingsuit blend");
		float divePitchDeg = wingsuit.smoothElytraPitchDeg;
		float diveArmZ = Math.abs(wingsuit.rightArmZRot);
		float diveLegZ = Math.abs(wingsuit.rightLegZRot);

		// 2. Holding Shift in flight triggers spread-eagle ("X") airbrake & nose-up flare
		for (int i = 0; i < 40; i++) {
			wingsuit.evaluate(true, false, true, 35.0f, 0.0f, 0.0f, -8.0f, 16.0f, 0, (40 + i) * dt, 1.0f, 1.0f, 120.0f, 16.0f, dt);
		}
		assertTrue(wingsuit.airbrakeBlend > 0.90f, "Expected airbrakeBlend near 1.0, got " + wingsuit.airbrakeBlend);
		assertTrue(Math.abs(wingsuit.rightArmZRot) > 1.0f && Math.abs(wingsuit.leftArmZRot) > 1.0f,
			"Expected wide spread-eagle arms in Shift airbrake, got R=" + wingsuit.rightArmZRot + " L=" + wingsuit.leftArmZRot);
		assertTrue(Math.abs(wingsuit.rightLegZRot) > 0.45f && Math.abs(wingsuit.leftLegZRot) > 0.45f,
			"Expected wide spread-eagle legs in Shift airbrake, got R=" + wingsuit.rightLegZRot + " L=" + wingsuit.leftLegZRot);
		assertTrue(Math.abs(wingsuit.rightArmZRot) > diveArmZ + 0.45f, "Airbrake arms must spread much wider than dive");
		assertTrue(Math.abs(wingsuit.rightLegZRot) > diveLegZ + 0.30f, "Airbrake legs must spread much wider than dive");
		assertTrue(wingsuit.smoothElytraPitchDeg > divePitchDeg + 10.0f,
			"Airbrake flare should pitch nose up (less negative XP angle) relative to dive: airbrake=" + wingsuit.smoothElytraPitchDeg + " dive=" + divePitchDeg);

		// 3. Mid-air kinetic impact (abrupt wall crash + hurtTime) creates elastic jolt & finite values even at dt == 0
		wingsuit.evaluate(true, false, false, 0.0f, 1.5f, 0.0f, -1.0f, 2.0f, 10, 2.0f, 1.0f, 1.0f, 120.0f, 16.0f, dt);
		wingsuit.evaluate(true, false, false, 0.0f, 1.5f, 0.0f, -1.0f, 2.0f, 9, 2.02f, 1.0f, 1.0f, 120.0f, 16.0f, dt);
		assertTrue(Math.abs(wingsuit.torsoPitchRad) > 0.05f || Math.abs(wingsuit.torsoYOffPx) > 0.05f,
			"Expected elastic jolt on mid-air impact");
		wingsuit.evaluate(true, false, false, 0.0f, 0.0f, 0.0f, 0.0f, 2.0f, 9, 2.02f, 1.0f, 1.0f, 120.0f, 16.0f, 0.0f);
		assertTrue(Float.isFinite(wingsuit.rightArmXRot) && Float.isFinite(wingsuit.smoothElytraPitchDeg));

		// 4. Touchdown exit triggers impact severity and smoothly decays blend back to 0 without snap
		wingsuit.evaluate(false, true, false, 0.0f, 0.0f, 0.0f, 0.0f, 4.0f, 0, 2.04f, 1.0f, 1.0f, 120.0f, 16.0f, dt);
		assertTrue(wingsuit.touchdownImpactSeverity > 0.20f, "Expected touchdown impact severity on high-speed landing");
		assertTrue(wingsuit.smoothElytraBlend > 0.50f, "Expected smooth exit blend, not instant snap");
		for (int i = 0; i < 60; i++) {
			wingsuit.evaluate(false, true, false, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0, (110 + i) * dt, 1.0f, 1.0f, 120.0f, 16.0f, dt);
		}
		assertEquals(0.0f, wingsuit.smoothElytraBlend, 1.0e-4f);
	}

	@Test
	void snapToFlightSeedsSteadyStateWingsuitPoseAndClearsImpacts() {
		ElytraWingsuitChoreographer wingsuit = new ElytraWingsuitChoreographer();
		// Dirty state with bank roll and kinetic impact
		wingsuit.evaluate(true, false, true, 25.0f, 3.0f, 0.0f, -6.0f, 18.0f, 10, 0.5f, 1.0f, 1.0f, 120.0f, 16.0f, 0.02f);

		wingsuit.snapToFlight(-15.0f);

		assertEquals(1.0f, wingsuit.smoothElytraBlend, 1.0e-5f);
		assertEquals(-75.0f, wingsuit.smoothElytraPitchDeg, 1.0e-4f);
		assertEquals(0.0f, wingsuit.elytraBankRollDeg, 1.0e-5f);
		assertEquals(0.0f, wingsuit.wallSplatBlend, 1.0e-5f);
		assertTrue(wingsuit.headPitchRad < -0.15f, "Expected head lifted in snapshot pose, got " + wingsuit.headPitchRad);
		assertTrue(wingsuit.rightArmXRot > 0.15f && wingsuit.leftArmXRot > 0.15f);
		assertTrue(wingsuit.rightArmZRot > 0.25f && wingsuit.leftArmZRot < -0.25f);
		assertTrue(wingsuit.rightLegXRot > 0.10f && wingsuit.leftLegXRot > 0.10f);
	}
}
