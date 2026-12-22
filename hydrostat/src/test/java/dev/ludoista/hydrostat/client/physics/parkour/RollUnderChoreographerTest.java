package dev.ludoista.hydrostat.client.physics.parkour;

import dev.ludoista.hydrostat.client.physics.ParkourReactiveSolver;
import net.minecraft.util.Mth;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RollUnderChoreographerTest {
	@Test
	void rollAtHalfCycleRotatesAllSixPartsCohesivelyWithoutDetachmentOrNaN() {
		ParkourReactiveSolver solver = new ParkourReactiveSolver();
		solver.setVanillaHeadPitchRad(0.35f);
		solver.submitParkourManeuver(
			ParkourReactiveSolver.MODE_ROLL, 0, 1.0f, 6.0f, 0.0f, 1.0f, 0.0, 64.0, 0.0
		);

		// Step to midpoint (rollPhase = 0.5 -> t = 0.24s, 12 frames of 0.02s)
		float dt = 0.02f;
		for (int i = 0; i < 12; i++) {
			solver.step(dt, 0.0, 64.0, 0.0, 0.0f, 1.0f, -1.0f, 0.0f, 6.5f, true, false, 0.0f, 0.25f, false, true);
			assertAllFinite(solver);
		}

		assertTrue(solver.isRollVisualActive(), "Roll must remain 100% active at midpoint");
		assertEquals(0.5f, solver.getRollPhase(), 0.02f);

		// At u = 0.5, quintic(0.5) = 0.5 -> theta = PI, tuck = 1.0
		assertEquals(Mth.PI, solver.bodyXRot, 0.08f, "Torso must be inverted at theta ~= PI");
		assertTrue(solver.headXRot > Mth.PI, "Head must rotate with theta and tuck chin toward chest");
		assertEquals(solver.bodyXOffsetPx, solver.headXOffsetPx, 1.0e-5f, "Head must stay pinned to orbiting neck X");
		assertEquals(solver.bodyYOffsetPx, solver.headYOffsetPx, 1.0e-5f, "Head must stay pinned to orbiting neck Y");
		assertEquals(solver.bodyZOffsetPx, solver.headZOffsetPx, 1.0e-5f, "Head must stay pinned to orbiting neck Z");

		// Both arms rotate with theta and fold inward
		assertTrue(solver.rightArmXRot > 1.2f && solver.rightArmXRot < 2.2f, "Right arm must rotate with theta folded inward");
		assertTrue(solver.leftArmXRot > 1.2f && solver.leftArmXRot < 2.2f, "Left arm must rotate with theta folded inward");
		assertTrue(solver.rightArmZRot > 0.20f && solver.leftArmZRot < -0.20f);

		// Waist & legs stay rigidly coupled: distance between orbiting neck and waist equals torso length (12 px)
		float neckY = solver.bodyYOffsetPx;
		float waistY = solver.rightLegYOffsetPx + 12.0f;
		float dx = solver.rightLegXOffsetPx - solver.bodyXOffsetPx;
		float dy = waistY - neckY;
		float dz = solver.rightLegZOffsetPx - solver.bodyZOffsetPx;
		float torsoSpanPx = Mth.sqrt(dx * dx + dy * dy + dz * dz);
		assertEquals(12.0f, torsoSpanPx, 0.05f, "Orbiting neck-to-waist distance must stay rigidly 12 px at 180 deg");

		assertEquals(solver.rightLegYOffsetPx, solver.leftLegYOffsetPx, 1.0e-5f);
		assertEquals(1.0f, solver.legOverrideWeight, 1.0e-5f);
		assertTrue(solver.rightLegXRot > 0.5f && solver.rightLegXRot < 1.5f, "Legs must rotate with theta tucked to chest");

		// Complete remaining 13 frames (total 0.50s > 0.48s) -> exits immediately & triggers inertializer
		boolean sawExitTransition = false;
		for (int i = 0; i < 14; i++) {
			solver.step(dt, 0.0, 64.0, 0.0, 0.0f, 1.0f, -1.0f, 0.0f, 6.5f, true, false, 0.0f, 0.0f, false, true);
			assertAllFinite(solver);
			if (!solver.isRollVisualActive() && solver.transitionTriggered) {
				sawExitTransition = true;
			}
		}
		assertFalse(solver.isRollVisualActive(), "Roll must deactivate immediately at phase >= 1.0");
		assertTrue(sawExitTransition, "Roll completion must trigger PoseInertializer transition");
	}

	@Test
	void underPoseFitsStrictlyInsideOneBlockGapWithoutCeilingOrSillClipping() {
		ParkourReactiveSolver solver = new ParkourReactiveSolver();
		solver.setVanillaHeadPitchRad(0.25f);
		// 1.00-block gap (lintel at Y=65, feet at Y=64 -> paramA = 1.0, hasSill = true, u = 0.40)
		float paramBMid = 0.05f + 0.95f * 0.40f;
		solver.submitParkourManeuver(
			ParkourReactiveSolver.MODE_UNDERBAR, 0, 1.0f, paramBMid, 0.0f, 1.0f, 0.0, 65.0, 0.0
		);

		// Fast entry: within 5 frames (0.083s < 2 ticks) must already reach > 0.85 weight
		for (int i = 0; i < 5; i++) {
			solver.step(1.0f / 60.0f, 0.0, 64.0, 0.0, 0.0f, 1.0f, -1.0f, 0.0f, 6.2f, false, false, 0.0f, 0.0f, true, true);
			assertAllFinite(solver);
		}
		assertTrue(solver.getUnderWeight() > 0.85f, "Under weight must converge rapidly inside 2 ticks, got " + solver.getUnderWeight());

		for (int i = 0; i < 15; i++) {
			solver.step(1.0f / 60.0f, 0.0, 64.0, 0.0, 0.0f, 1.0f, -1.0f, 0.0f, 6.2f, false, false, 0.0f, 0.0f, true, true);
			assertAllFinite(solver);
		}

		// Final model coordinates (crouched: floorY = 22.0, lintel at Y_model = 6.0; -Z is forward)
		float finalBodyX = solver.bodyXRot + 0.50f;
		float finalNeckY = 3.2f + solver.bodyYOffsetPx;
		float finalNeckZ = solver.bodyZOffsetPx;
		float finalHeadX = 0.25f + solver.headXRot;
		float finalHeadTopY = (4.2f + solver.headYOffsetPx) - 8.0f * Mth.cos(finalHeadX);
		float finalWaistY = 12.0f + solver.rightLegYOffsetPx;
		float finalWaistZ = 4.0f + solver.rightLegZOffsetPx;
		float finalFootY = finalWaistY + 12.0f * Mth.cos(solver.rightLegXRot);

		assertTrue(finalBodyX < -0.65f, "Torso must recline backward (finalBodyX < -0.65) for Feet-First Underbar, got " + finalBodyX);
		assertTrue(finalWaistZ < finalNeckZ, "Pelvis (" + finalWaistZ + " px) must lead ahead of shoulders (" + finalNeckZ + " px) in -Z");
		assertTrue(finalHeadTopY > 6.0f, "Head top (" + finalHeadTopY + " px) must stay strictly below lintel (6.0 px)");
		assertTrue(finalNeckY > 13.5f, "Neck (" + finalNeckY + " px) must drop under the lintel, not clip ceiling");
		assertTrue(finalFootY < 22.0f, "Feet-first piked feet (" + finalFootY + " px) must stay above sill (22.0 px)");
		assertTrue(solver.rightLegXRot < -1.0f && solver.leftLegXRot < -1.0f,
			"Legs must pike forward feet-first (< -1.0 rad), got R=" + solver.rightLegXRot + " L=" + solver.leftLegXRot);
		assertTrue(solver.rightArmXRot < -2.2f && solver.leftArmXRot < -2.2f,
			"Arms must reach overhead to pull through on the lintel (< -2.2 rad), got R=" + solver.rightArmXRot + " L=" + solver.leftArmXRot);

		// Overhead bar pull-through sweep: advancing u from 0.40 to 0.95 sweeps arms further back-overhead
		float midArmX = solver.rightArmXRot;
		solver.submitParkourManeuver(
			ParkourReactiveSolver.MODE_UNDERBAR, 0, 1.0f, 0.05f + 0.95f * 0.95f, 0.0f, 1.0f, 0.0, 65.0, 0.0
		);
		solver.step(1.0f / 60.0f, 0.0, 64.0, 0.0, 0.0f, 1.0f, -1.0f, 0.0f, 6.2f, false, false, 0.0f, 0.0f, true, true);
		assertTrue(solver.rightArmXRot < midArmX - 0.35f,
			"Advancing Underbar progress must sweep arms overhead from front to back");

		// Procedural clearance adaptation: wider 1.55-block gap relaxes recline angle (less negative finalBodyX)
		ParkourReactiveSolver wideSolver = new ParkourReactiveSolver();
		wideSolver.submitParkourManeuver(
			ParkourReactiveSolver.MODE_UNDERBAR, 0, 1.55f, paramBMid, 0.0f, 1.0f, 0.0, 65.55, 0.0
		);
		for (int i = 0; i < 20; i++) {
			wideSolver.step(1.0f / 60.0f, 0.0, 64.0, 0.0, 0.0f, 1.0f, -1.0f, 0.0f, 6.2f, false, false, 0.0f, 0.0f, true, true);
		}
		assertTrue((wideSolver.bodyXRot + 0.50f) > finalBodyX + 0.35f,
			"Wider 1.55-block clearance must procedurally relax torso recline compared to 1.0-block gap");
	}

	private static void assertAllFinite(ParkourReactiveSolver s) {
		assertTrue(Float.isFinite(s.bodyXRot) && Float.isFinite(s.bodyYRot) && Float.isFinite(s.bodyZRot));
		assertTrue(Float.isFinite(s.bodyXOffsetPx) && Float.isFinite(s.bodyYOffsetPx) && Float.isFinite(s.bodyZOffsetPx));
		assertTrue(Float.isFinite(s.headXRot) && Float.isFinite(s.headYRot) && Float.isFinite(s.headZRot));
		assertTrue(Float.isFinite(s.headXOffsetPx) && Float.isFinite(s.headYOffsetPx) && Float.isFinite(s.headZOffsetPx));
		assertTrue(Float.isFinite(s.rightArmXRot) && Float.isFinite(s.rightArmZRot));
		assertTrue(Float.isFinite(s.leftArmXRot) && Float.isFinite(s.leftArmZRot));
		assertTrue(Float.isFinite(s.rightLegXRot) && Float.isFinite(s.rightLegYOffsetPx) && Float.isFinite(s.rightLegZOffsetPx));
		assertTrue(Float.isFinite(s.leftLegXRot) && Float.isFinite(s.leftLegYOffsetPx) && Float.isFinite(s.leftLegZOffsetPx));
	}
}
