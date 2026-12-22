package dev.ludoista.hydrostat.client.physics.parkour;

import dev.ludoista.hydrostat.client.physics.ParkourReactiveSolver;
import net.minecraft.util.Mth;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DiveVaultChoreographerTest {
	@Test
	void diveVaultCouplesAllSixPartsHorizontallyWithoutNaNOrWaistDetachment() {
		ParkourReactiveSolver solver = new ParkourReactiveSolver();
		solver.setVanillaHeadPitchRad(0.20f);
		solver.submitParkourManeuver(
			ParkourReactiveSolver.MODE_DIVE_VAULT, 0, 0.55f, 1.0f, 0.0f, 1.0f, 0.0, 65.0, 1.0
		);

		float dt = 1.0f / 60.0f;
		for (int i = 0; i < 15; i++) {
			solver.step(dt, 0.0, 64.0, 0.0, 0.0f, 1.0f, -1.0f, 0.0f, 7.0f, false, false, 0.0f, 0.0f, false, true);
			assertAllFinite(solver);
		}

		assertTrue(solver.getDiveVaultWeight() > 0.90f, "Dive-Vault weight must converge rapidly");
		assertTrue(solver.bodyXRot > 1.10f, "Torso must pitch horizontally forward (bodyXRot > 1.1 rad), got " + solver.bodyXRot);

		// Head pinned to neck
		assertEquals(solver.bodyXOffsetPx, solver.headXOffsetPx, 1.0e-4f);
		assertEquals(solver.bodyYOffsetPx, solver.headYOffsetPx, 1.0e-4f);
		assertEquals(solver.bodyZOffsetPx, solver.headZOffsetPx, 1.0e-4f);

		// Legs pinned to waist (neck-to-waist distance == 12 px) and extended straight behind (> 1.0 rad)
		float neckY = solver.bodyYOffsetPx;
		float waistY = solver.rightLegYOffsetPx + 12.0f;
		float dx = solver.rightLegXOffsetPx - solver.bodyXOffsetPx;
		float dy = waistY - neckY;
		float dz = solver.rightLegZOffsetPx - solver.bodyZOffsetPx;
		float torsoSpanPx = Mth.sqrt(dx * dx + dy * dy + dz * dz);
		assertEquals(12.0f, torsoSpanPx, 0.15f, "Neck-to-waist distance must stay rigidly ~12 px during Dive-Vault");

		assertTrue(solver.rightLegXRot > 1.0f && solver.leftLegXRot > 1.0f,
			"Legs must extend backward in horizontal torpedo line (> 1.0 rad), got R=" + solver.rightLegXRot + " L=" + solver.leftLegXRot);
		assertTrue(solver.legOverrideWeight > 0.90f);
		assertTrue(solver.rightArmOverrideWeight > 0.85f && solver.leftArmOverrideWeight > 0.85f);

		// Head top must stay strictly below 1-block ceiling (neckY_world + 0.5*cos(headXRot) < 64.95)
		float neckWorldY = 64.0f + (24.0f - solver.bodyYOffsetPx) / 16.0f;
		float headTopWorldY = neckWorldY + 0.5f * Mth.cos(solver.headXRot);
		assertTrue(headTopWorldY < 64.95f,
			"Dive-Vault headTop (" + headTopWorldY + ") must stay strictly below 1-block lintel (65.0)");
	}

	@Test
	void underExitUnderLowCeilingPerformsFlatAxialBarrelSpinWithoutPitchingThroughCeiling() {
		RollUnderChoreographer choreographer = new RollUnderChoreographer();
		ParkourReactiveSolver solver = new ParkourReactiveSolver();
		choreographer.submitUnder(true, 1.0f, true, 0.9f);
		choreographer.step(0.016f, false, 1.0f);
		// Exit UNDERBAR while still under a 1.0-block ceiling -> transitions to low-ceiling LIE_DOWN -> ROLL_TO_PRONE without axial spin timer
		choreographer.submitUnder(false);
		choreographer.step(0.016f, false, 1.0f, true, 0.0, 0.0);
		assertTrue(!choreographer.isUnderAxialSpinActive(), "Exiting UNDERBAR under 1-block ceiling must not trigger legacy axial spin timer");
		assertTrue(choreographer.isLowCeilingCrawlActive(), "Exiting UNDERBAR under 1-block ceiling must activate low-ceiling crawl state machine");

		choreographer.applyUnderTo(solver, false, true, 0.0f, 0.0f);
		assertTrue(solver.bodyYOffsetPx >= 15.0f, "Low-ceiling LIE_DOWN must stay flat inside 1-block gap without clipping ceiling");

		// Advance past 0.14s settle timer while moving forward to enter Stage 2 (ROLL_TO_PRONE)
		for (int i = 0; i < 16; i++) {
			choreographer.step(0.016f, false, 1.0f, true, 0.0, i * 0.06);
		}
		choreographer.applyUnderTo(solver, false, true, 0.0f, 0.0f);
		assertTrue(Math.abs(solver.bodyZRot) > 0.8f, "ROLL_TO_PRONE must rotate around longitudinal axis (bodyZRot)");
	}

	@Test
	void diveToRollTransitionStartsRollAtPhaseZeroPointTwoZeroWithoutRewindingToStanding() {
		RollUnderChoreographer choreographer = new RollUnderChoreographer();
		choreographer.submitRoll(true, 1, true);
		assertTrue(choreographer.isRollActive());
		assertEquals(0.20f, choreographer.getRollPhase(), 1.0e-5f,
			"Dive -> Roll must start directly at rollPhase == 0.20f (~75 deg) without rewinding to 0.0f");
		assertTrue(choreographer.consumeTransitionTriggered(), "Dive -> Roll must trigger C^2 PoseInertializer");

		// Also verify through ParkourReactiveSolver with FLAG_ROLL_FROM_DIVE
		ParkourReactiveSolver solver = new ParkourReactiveSolver();
		solver.submitParkourManeuver(
			ParkourReactiveSolver.MODE_DIVE_VAULT, ParkourReactiveSolver.FLAG_DIVE_SKIM, 1.0f, 1.0f, 0.0f, 1.0f, 0.0, 65.0, 1.0
		);
		solver.step(0.016f, 0.0, 64.5, 0.0, 0.0f, 1.0f, -1.0f, 0.0f, 7.0f, false, false, 0.0f, 0.0f, false, true);

		solver.submitParkourManeuver(
			ParkourReactiveSolver.MODE_ROLL, ParkourReactiveSolver.FLAG_ROLL_FROM_DIVE, 1.0f, 1.0f, 0.0f, 1.0f, 0.0, 64.0, 2.0
		);
		assertTrue(solver.isRollVisualActive());
		assertEquals(0.20f, solver.getRollPhase(), 1.0e-5f,
			"ParkourReactiveSolver must forward FLAG_ROLL_FROM_DIVE so roll starts at phase 0.20f");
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
