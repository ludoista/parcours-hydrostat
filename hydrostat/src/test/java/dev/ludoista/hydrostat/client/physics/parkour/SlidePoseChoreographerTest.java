package dev.ludoista.hydrostat.client.physics.parkour;

import dev.ludoista.hydrostat.client.physics.ParkourReactiveSolver;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SlidePoseChoreographerTest {
	@Test
	void figureFourRightDominantHasDominantArmForwardInwardTuckAndLiftedHead() {
		ParkourReactiveSolver solver = new ParkourReactiveSolver();
		solver.submitFlowState(1.35f, true);
		assertEquals(1.35f, solver.getFlow(), 1.0e-5f, "Solver must accept Over-Flow up to 1.40");

		solver.submitParkourManeuver(
			ParkourReactiveSolver.MODE_SLIDE,
			SlidePoseChoreographer.FLAG_DOWNHILL | SlidePoseChoreographer.FLAG_LEFT_TUCK,
			0.35f,
			-1.0f,
			0.0f,
			1.0f,
			0.0,
			64.0,
			0.0
		);

		solver.step(1.0f / 60.0f, 0.0, 64.0, 0.0, 0.0f, 1.0f, -1.0f, 0.0f, 7.0f, true, false, 0.0f, 0.0f, true, true);
		assertTrue(solver.transitionTriggered, "Slide engagement must trigger C^2 PoseInertializer");

		for (int i = 0; i < 32; i++) {
			solver.step(1.0f / 60.0f, 0.0, 64.0, 0.0, 0.0f, 1.0f, -1.0f, 0.0f, 7.0f, true, false, 0.0f, 0.0f, true, true);
		}

		assertTrue(solver.getSlideWeight() > 0.90f, "Slide weight should converge near 1.0");
		assertTrue(solver.bodyXRot < -1.0f, "Torso must recline backward (including crouch +0.50 compensation)");
		assertTrue(Math.abs(solver.headXRot) < 0.20f, "Head must stay near horizon (never pitched down)");
		// Head must lift above reclined front collar edge + cancel Vanilla crouch +1.0px head sink
		assertTrue(solver.headYOffsetPx < solver.bodyYOffsetPx - 1.5f, "Head must sit cleanly above reclined chest collar");

		// Right-handed (rightDominant=true): RIGHT leg leads forward on its own hip (XOff=0);
		// LEFT leg tucks in Figure-4 with foot crossing INWARD (+zRot > 0 moves left foot rightward under right knee!)
		assertTrue(solver.rightLegXRot < solver.leftLegXRot, "Dominant right leg must extend further forward");
		assertEquals(0.0f, solver.rightLegXOffsetPx, 1.0e-4f, "Lead leg must stay on its own hip, never in middle of torso");
		assertTrue(solver.leftLegXOffsetPx > 0.5f, "Tucked left hip must open slightly outward (+X)");
		assertTrue(solver.leftLegZRot > 0.30f, "Tucked left foot must cross INWARD (+zRot) in true Figure-4");

		// Dominant RIGHT arm in front of body (xRot < 0); non-dominant LEFT arm bracing back/down on slope (xRot > 0)
		assertTrue(solver.rightArmXRot < -0.90f, "Dominant right arm must project in front of body");
		assertTrue(solver.leftArmXRot + 0.40f > 0.20f, "Non-dominant left arm must angle back/down onto slope");
		assertTrue(solver.leftArmZRot < -0.20f, "Non-dominant left arm must open outward (-zRot) to touch ground beside hip");
	}

	@Test
	void leftDominantMirrorsArmsAndFigureFourLegsCleanly() {
		ParkourReactiveSolver solver = new ParkourReactiveSolver();
		solver.submitParkourManeuver(ParkourReactiveSolver.MODE_SLIDE, 0, 0.0f, 1.0f, 0.0f, 1.0f, 0.0, 64.0, 0.0);

		for (int i = 0; i < 32; i++) {
			solver.step(1.0f / 60.0f, 0.0, 64.0, 0.0, 0.0f, 1.0f, -1.0f, 0.0f, 7.0f, true, false, 0.0f, 0.0f, false, false);
		}

		// Left-handed (rightDominant=false): LEFT arm dominant in front (< 0), RIGHT arm non-dominant on slope (> 0)
		assertTrue(solver.leftArmXRot < -0.80f, "Dominant left arm must project in front of body");
		assertTrue(solver.rightArmXRot > 0.20f, "Non-dominant right arm must brace down onto slope");
		assertTrue(solver.rightArmZRot > 0.20f, "Non-dominant right arm must open outward (+zRot) beside hip");
		// LEFT leg leads forward; RIGHT leg tucks with foot crossing INWARD (-zRot < 0 moves right foot leftward)
		assertTrue(solver.leftLegXRot < solver.rightLegXRot, "Dominant left leg must lead forward");
		assertTrue(solver.rightLegZRot < -0.30f, "Tucked right foot must cross INWARD (-zRot) in true Figure-4");
	}

	@Test
	void proceduralEnvironmentAdaptsLeadLegRearHandAndLowCeiling() {
		ParkourReactiveSolver flat = new ParkourReactiveSolver();
		ParkourReactiveSolver dropAhead = new ParkourReactiveSolver();
		ParkourReactiveSolver lowCeiling = new ParkourReactiveSolver();
		flat.submitParkourManeuver(ParkourReactiveSolver.MODE_SLIDE, 0, 0.0f, -1.0f, 0.0f, 1.0f, 0.0, 64.0, 0.0);
		dropAhead.submitParkourManeuver(ParkourReactiveSolver.MODE_SLIDE, 0, 0.0f, -1.0f, 0.0f, 1.0f, 0.0, 64.0, 0.0);
		lowCeiling.submitParkourManeuver(ParkourReactiveSolver.MODE_SLIDE, 0, 0.0f, -1.0f, 0.0f, 1.0f, 0.0, 64.0, 0.0);
		flat.submitSlideEnvironment(0.0f, 0.0f, 10.0f);
		dropAhead.submitSlideEnvironment(-0.50f, 0.20f, 10.0f);
		lowCeiling.submitSlideEnvironment(0.0f, 0.0f, 1.0f);

		for (int i = 0; i < 32; i++) {
			flat.step(1.0f / 60.0f, 0.0, 64.0, 0.0, 0.0f, 1.0f, -1.0f, 0.0f, 7.0f, true, false, 0.0f, 0.0f, true, true);
			dropAhead.step(1.0f / 60.0f, 0.0, 64.0, 0.0, 0.0f, 1.0f, -1.0f, 0.0f, 7.0f, true, false, 0.0f, 0.0f, true, true);
			lowCeiling.step(1.0f / 60.0f, 0.0, 64.0, 0.0, 0.0f, 1.0f, -1.0f, 0.0f, 7.0f, true, false, 0.0f, 0.0f, true, true);
		}
		assertTrue(dropAhead.rightLegXRot > flat.rightLegXRot, "Leading right leg must dip downward on descending terrain");
		assertTrue(dropAhead.leftArmXRot > flat.leftArmXRot, "Non-dominant left arm IK must adapt to back ground height");
		assertTrue(lowCeiling.bodyXRot < flat.bodyXRot - 0.20f, "Low 1-block ceiling must flatten torso further");
	}

	@Test
	void crouchCompensationProducesIdenticalNetFigureFourPose() {
		ParkourReactiveSolver standing = new ParkourReactiveSolver();
		ParkourReactiveSolver crouching = new ParkourReactiveSolver();
		standing.submitParkourManeuver(ParkourReactiveSolver.MODE_SLIDE, 0, 0.25f, -1.0f, 0.0f, 1.0f, 0.0, 64.0, 0.0);
		crouching.submitParkourManeuver(ParkourReactiveSolver.MODE_SLIDE, 0, 0.25f, -1.0f, 0.0f, 1.0f, 0.0, 64.0, 0.0);

		for (int i = 0; i < 32; i++) {
			standing.step(1.0f / 60.0f, 0.0, 64.0, 0.0, 0.0f, 1.0f, -1.0f, 0.0f, 7.0f, true, false, 0.0f, 0.0f, false, true);
			crouching.step(1.0f / 60.0f, 0.0, 64.0, 0.0, 0.0f, 1.0f, -1.0f, 0.0f, 7.0f, true, false, 0.0f, 0.0f, true, true);
		}

		float w = standing.getSlideWeight();
		assertEquals(standing.bodyXRot, 0.50f * w + crouching.bodyXRot, 0.02f, "Net body.xRot must match when crouching");
		assertEquals(standing.bodyYOffsetPx, (3.2f + 2.0f) * w + crouching.bodyYOffsetPx, 0.15f, "Net world body.y must match");
		assertEquals(standing.headYOffsetPx, (4.2f + 2.0f) * w + crouching.headYOffsetPx, 0.15f, "Net world head.y must match");
		assertEquals(standing.rightLegZOffsetPx, 4.0f * w + crouching.rightLegZOffsetPx, 0.05f, "Net lead leg.z must match");
		assertEquals(standing.leftLegZOffsetPx, 4.0f * w + crouching.leftLegZOffsetPx, 0.05f, "Net tuck leg.z must match");
		assertEquals(standing.rightArmXRot, 0.40f * w + crouching.rightArmXRot, 0.02f, "Net dominant arm.xRot must match");
		assertEquals(standing.leftArmXRot, 0.40f * w + crouching.leftArmXRot, 0.02f, "Net support arm.xRot must match");
	}

	@Test
	void slideExitTriggersInertializerAndDissolvesCleanly() {
		ParkourReactiveSolver solver = new ParkourReactiveSolver();
		solver.submitParkourManeuver(ParkourReactiveSolver.MODE_SLIDE, 0, 0.0f, -1.0f, 0.0f, 1.0f, 0.0, 64.0, 0.0);
		for (int i = 0; i < 32; i++) {
			solver.step(1.0f / 60.0f, 0.0, 64.0, 0.0, 0.0f, 1.0f, -1.0f, 0.0f, 6.0f, true, false);
		}
		assertTrue(solver.getSlideWeight() > 0.85f);

		solver.submitParkourManeuver(ParkourReactiveSolver.MODE_NONE, 0, 0.0f, 0.0f, 0.0f, 0.0f, 0.0, 64.0, 0.0);
		solver.step(1.0f / 60.0f, 0.0, 64.0, 0.0, 0.0f, 1.0f, -1.0f, 0.0f, 3.0f, true, false);
		assertTrue(solver.transitionTriggered, "Slide exit must trigger C^2 PoseInertializer");

		float prevW = solver.getSlideWeight();
		for (int i = 0; i < 60; i++) {
			solver.step(1.0f / 60.0f, 0.0, 64.0, 0.0, 0.0f, 1.0f, -1.0f, 0.0f, 3.0f, true, false);
			assertTrue(solver.getSlideWeight() <= prevW + 1.0e-5f, "Slide weight must decay monotonically on exit");
			prevW = solver.getSlideWeight();
		}
		assertEquals(0.0f, solver.getSlideWeight(), 1.0e-4f);
		assertFalse(solver.transitionTriggered);
	}

	@Test
	void signedStepAbsorptionHandlesDownhillStairSnap() {
		ParkourReactiveSolver solver = new ParkourReactiveSolver();
		solver.submitStepAbsorption(-0.50f);
		solver.step(0.0f, 0.0, 64.0, 0.0, 0.0f, 1.0f, -1.0f, 0.0f, 6.0f, true, false);
		assertTrue(solver.stepAbsorbYPx < -7.0f, "Negative stepDeltaY must push visual model upward (-Y px)");

		for (int i = 0; i < 25; i++) {
			solver.step(1.0f / 60.0f, 0.0, 64.0, 0.0, 0.0f, 1.0f, -1.0f, 0.0f, 6.0f, true, false);
		}
		assertTrue(Math.abs(solver.stepAbsorbYPx) < 0.25f, "Reverse step absorption spring must settle smoothly to 0");
	}
}
