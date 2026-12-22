package dev.ludoista.hydrostat.client.physics.parkour;

import dev.ludoista.hydrostat.client.physics.ParkourReactiveSolver;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

class BarPoleChoreographerTest {
	@Test
	void poleSpinAnchorsInnerArmTiltsTorsoCentrifugallyAndSweepsLegs() {
		ParkourReactiveSolver solver = new ParkourReactiveSolver();
		// Pole is to the right of the player (-X in world when facing +Z -> right = (-1, 0))
		double entityX = 0.58;
		double entityY = 64.0;
		double entityZ = 0.0;
		solver.submitParkourManeuver(
			ParkourReactiveSolver.MODE_POLE_SPIN, 0, 0.55f, 0.0f, 0.0f, 1.0f, 0.0, 65.35, 0.0
		);

		for (int i = 0; i < 20; i++) {
			solver.step(1.0f / 60.0f, entityX, entityY, entityZ, 0.0f, 1.0f, -1.0f, 0.0f, 6.4f, false, false);
			assertAllFinite(solver);
		}

		assertTrue(solver.getBarPoleWeight() > 0.90f, "BarPole weight should converge rapidly near 1.0");
		// Centrifugal torso tilt must be between 18 deg (0.314 rad) and 36 deg (0.628 rad)
		float absRoll = Math.abs(solver.bodyZRot);
		assertTrue(absRoll >= 0.30f && absRoll <= 0.65f, "Torso must tilt centrifugally outward (18..36 deg), got " + absRoll);
		assertTrue(solver.rightArmOverrideWeight > 0.85f, "Inner arm must be IK-anchored to pole axis");
		assertTrue(solver.leftArmOverrideWeight > 0.75f, "Outer arm must open for centrifugal balance");
		assertTrue(solver.legOverrideWeight > 0.85f && solver.rightLegXRot > 0.30f, "Legs must sweep behind with inertial lag");
	}

	@Test
	void poleHoldAndFiremanSlideHugPoleWithBothHandsAndLegs() {
		ParkourReactiveSolver solver = new ParkourReactiveSolver();
		solver.submitParkourManeuver(
			ParkourReactiveSolver.MODE_POLE_HOLD,
			BarPoleChoreographer.FLAG_POLE_FIREMAN_SLIDE,
			0.0f, 1.0f, 0.0f, 1.0f,
			0.0, 65.35, 0.55
		);

		for (int i = 0; i < 20; i++) {
			solver.step(1.0f / 60.0f, 0.0, 64.0, 0.0, 0.0f, 1.0f, -1.0f, 0.0f, 0.0f, false, false);
			assertAllFinite(solver);
		}

		assertTrue(solver.rightArmOverrideWeight > 0.85f && solver.leftArmOverrideWeight > 0.85f, "Both hands must hug pole");
		assertTrue(solver.rightArmXRot < -0.5f && solver.leftArmXRot < -0.5f, "Both arms must reach forward/up onto pole");
		assertTrue(solver.bodyZOffsetPx < 0.0f, "Pelvis/torso must stay slightly pulled back (negative bodyZOffsetPx)");
		assertTrue(solver.legOverrideWeight > 0.85f, "Both legs must stabilize around pole");
		assertTrue(solver.rightLegXRot < -0.10f && solver.leftLegXRot < -0.10f, "Legs must hug forward around the pole during Fireman Slide");
		assertTrue(solver.rightLegZRot < -0.10f && solver.leftLegZRot > 0.10f, "Legs must clamp inward around pole");

		// Even if vanilla crouch flag is active on a remote player, Fireman Slide must cancel crouch pitch
		solver.step(1.0f / 60.0f, 0.0, 64.0, 0.0, 0.0f, 1.0f, -1.0f, 0.0f, 0.0f, false, false, 0.0f, 0.0f, true);
		assertAllFinite(solver);
		assertTrue(solver.bodyXRot < 0.0f, "When vanilla crouch is present, Fireman Slide must subtract vanilla +0.50 crouch pitch");
	}

	@Test
	void ceilingGripReachesOverheadAlternatesHandsAndSwingsLegsInertially() {
		ParkourReactiveSolver solver = new ParkourReactiveSolver();
		// Traverse forward (+Z) at 3.4 b/s
		float dist = 0.0f;
		for (int i = 0; i < 24; i++) {
			dist += 0.06f;
			solver.submitParkourManeuver(
				ParkourReactiveSolver.MODE_CEILING_GRIP, 0, dist, 3.4f, 0.0f, 1.0f, 0.0, 66.0, dist
			);
			solver.step(1.0f / 60.0f, 0.0, 64.1, dist, 0.0f, 1.0f, -1.0f, 0.0f, 3.4f, false, false);
			assertAllFinite(solver);
		}

		assertTrue(solver.getBarPoleWeight() > 0.90f);
		// Overhead arms should be pitched strongly upward (negative xRot < -1.5 rad)
		assertTrue(solver.rightArmXRot < -1.5f && solver.leftArmXRot < -1.5f, "Both arms must reach overhead to ceiling grid");
		assertTrue(solver.legOverrideWeight > 0.85f, "Legs must hang under pendulum control");
		assertTrue(Math.abs(solver.rightLegXRot) > 0.05f || Math.abs(solver.leftLegXRot) > 0.05f, "Legs must respond with damped pendulum");
	}

	private static void assertAllFinite(ParkourReactiveSolver s) {
		assertTrue(Float.isFinite(s.bodyXRot) && Float.isFinite(s.bodyYRot) && Float.isFinite(s.bodyZRot));
		assertTrue(Float.isFinite(s.rightArmXRot) && Float.isFinite(s.rightArmZRot));
		assertTrue(Float.isFinite(s.leftArmXRot) && Float.isFinite(s.leftArmZRot));
		assertTrue(Float.isFinite(s.rightLegXRot) && Float.isFinite(s.rightLegZRot));
		assertTrue(Float.isFinite(s.leftLegXRot) && Float.isFinite(s.leftLegZRot));
	}
}
