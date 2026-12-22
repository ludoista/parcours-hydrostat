package dev.ludoista.hydrostat.client.physics.parkour;

import dev.ludoista.hydrostat.client.physics.ParkourReactiveSolver;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

class WallRunChoreographerTest {
	@Test
	void wallRunTiltsTorsoAwayOpensWallArmAndDrivesThreeAngledStrides() {
		ParkourReactiveSolver solver = new ParkourReactiveSolver();
		boolean entryTransitionSeen = false;
		float minLegDiff = Float.POSITIVE_INFINITY;
		float maxLegDiff = Float.NEGATIVE_INFINITY;

		// Simulate 0.60s (36 frames at 60 FPS) on a right-side wall (wallSide = +1)
		for (int i = 0; i < 36; i++) {
			float progress = (float) i / 36.0f;
			solver.submitParkourManeuver(
				ParkourReactiveSolver.MODE_WALL_RUN,
				0,
				progress,
				1.0f,
				0.0f,
				1.0f,
				-0.4,
				64.85,
				i * 0.1
			);
			solver.step(1.0f / 60.0f, 0.0, 64.0, i * 0.1, 0.0f, 1.0f, -1.0f, 0.0f, 7.2f, false, false);
			assertAllFinite(solver);
			if (solver.transitionTriggered) {
				entryTransitionSeen = true;
			}
			if (i >= 10) {
				float diff = solver.rightLegXRot - solver.leftLegXRot;
				minLegDiff = Math.min(minLegDiff, diff);
				maxLegDiff = Math.max(maxLegDiff, diff);
			}
		}

		assertTrue(entryTransitionSeen, "Entry must trigger PoseInertializer C^2 transition");
		assertTrue(solver.getWallRunWeight() > 0.90f, "WallRun weight must converge near 1.0");
		// Right wall (+1) -> body leans away (-zRot ~ -0.28 rad = -16 deg), legs angle toward wall (+zRot > 0)
		assertTrue(solver.bodyZRot < -0.22f && solver.bodyZRot > -0.34f, "Torso must lean ~16 deg away from right wall, got " + solver.bodyZRot);
		assertTrue(solver.bodyXRot > 0.15f, "Torso must maintain athletic forward pitch");
		assertTrue(solver.headZRot > 0.10f, "Head must counter-roll to stabilize horizon");
		assertTrue(solver.rightArmZRot > 0.30f, "Wall-side right arm must open toward right wall");
		assertTrue(solver.leftArmZRot < -0.15f, "Outer left arm must counterbalance outward");
		assertTrue(solver.rightLegZRot > 0.22f && solver.leftLegZRot > 0.22f, "Legs must angle toward right wall");
		assertTrue(maxLegDiff > 0.8f && minLegDiff < -0.8f, "Legs must cycle across alternating strides");

		// Exit triggers PoseInertializer transition and dissolves smoothly back to 0
		boolean exitTransitionSeen = false;
		solver.submitParkourManeuver(ParkourReactiveSolver.MODE_NONE, 0, 0.0f, 0.0f, 0.0f, 0.0f, 0.0, 0.0, 0.0);
		for (int i = 0; i < 30; i++) {
			solver.step(1.0f / 60.0f, 0.0, 64.0, 3.6, 0.0f, 1.0f, -1.0f, 0.0f, 6.0f, false, false);
			assertAllFinite(solver);
			if (solver.transitionTriggered) {
				exitTransitionSeen = true;
			}
		}
		assertTrue(exitTransitionSeen, "Exit must trigger PoseInertializer C^2 transition");
		assertTrue(solver.getWallRunWeight() < 0.05f, "WallRun weight must dissolve cleanly on exit");
	}

	@Test
	void leftWallMirrorsTorsoRollArmAbductionAndLegWallAngle() {
		ParkourReactiveSolver solver = new ParkourReactiveSolver();
		for (int i = 0; i < 18; i++) {
			solver.submitParkourManeuver(
				ParkourReactiveSolver.MODE_WALL_RUN,
				WallRunChoreographer.FLAG_WALL_RUN_LEFT_WALL,
				i / 36.0f,
				-1.0f,
				0.0f,
				1.0f,
				0.4,
				64.85,
				i * 0.1
			);
			solver.step(1.0f / 60.0f, 0.0, 64.0, i * 0.1, 0.0f, 1.0f, -1.0f, 0.0f, 7.0f, false, false);
			assertAllFinite(solver);
		}

		// Left wall (-1) -> torso leans right (+zRot), left arm opens left (-zRot), legs angle left (-zRot)
		assertTrue(solver.bodyZRot > 0.22f, "Torso must lean away from left wall (+zRot), got " + solver.bodyZRot);
		assertTrue(solver.leftArmZRot < -0.30f, "Wall-side left arm must open toward left wall");
		assertTrue(solver.rightLegZRot < -0.22f && solver.leftLegZRot < -0.22f, "Legs must angle toward left wall");
	}

	private static void assertAllFinite(ParkourReactiveSolver s) {
		assertTrue(Float.isFinite(s.bodyXRot) && Float.isFinite(s.bodyYRot) && Float.isFinite(s.bodyZRot));
		assertTrue(Float.isFinite(s.headXRot) && Float.isFinite(s.headYRot) && Float.isFinite(s.headZRot));
		assertTrue(Float.isFinite(s.rightArmXRot) && Float.isFinite(s.rightArmZRot));
		assertTrue(Float.isFinite(s.leftArmXRot) && Float.isFinite(s.leftArmZRot));
		assertTrue(Float.isFinite(s.rightLegXRot) && Float.isFinite(s.rightLegZRot));
		assertTrue(Float.isFinite(s.leftLegXRot) && Float.isFinite(s.leftLegZRot));
	}
}
