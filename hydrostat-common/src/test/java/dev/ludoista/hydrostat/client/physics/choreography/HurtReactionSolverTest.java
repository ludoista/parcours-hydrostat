package dev.ludoista.hydrostat.client.physics.choreography;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import dev.ludoista.hydrostat.client.physics.locomotion.GroundedGaitChoreographer;
import dev.ludoista.hydrostat.client.physics.math.MuscleJoint;

class HurtReactionSolverTest {
	@Test
	void edgeTriggerFiresOnInitialAndConsecutiveHitsBeforeHurtTimeReturnsToZero() {
		HurtReactionSolver solver = new HurtReactionSolver();
		solver.reset(0);

		// First hit: 0 -> 10
		solver.evaluate(10, 0.0f, -2.5f, 0.0f, 1.0f, 1.0f, true, 0.05f);
		assertTrue(solver.triggered, "Initial hit should trigger");
		assertTrue(solver.torsoPitchImpulse < 0.0f, "Backward knockback should pitch torso backward");
		assertTrue(solver.squashImpulse > 0.0f, "Hit should produce downward squash impulse");

		// Decaying hurtTime (10 -> 9 -> 8 -> 6): must NOT re-trigger
		solver.evaluate(9, 0.0f, 0.0f, 0.0f, 1.0f, 1.0f, true, 0.05f);
		assertFalse(solver.triggered);
		solver.evaluate(8, 0.0f, 0.0f, 0.0f, 1.0f, 1.0f, true, 0.05f);
		assertFalse(solver.triggered);
		solver.evaluate(6, 0.0f, 0.0f, 0.0f, 1.0f, 1.0f, true, 0.05f);
		assertFalse(solver.triggered);

		// Consecutive hit while hurtTime is still > 0 (6 -> 10): MUST trigger
		solver.evaluate(10, 0.0f, -2.5f, 0.0f, 1.0f, 1.0f, true, 0.05f);
		assertTrue(solver.triggered, "Consecutive hit before hurtTime==0 must trigger");
	}

	@Test
	void rapidDotHitsAreAttenuatedToPreventJitterAndRecoverAfterCooldown() {
		HurtReactionSolver solver = new HurtReactionSolver();
		solver.reset(0);

		// First full-strength hit
		solver.evaluate(10, 0.0f, -3.0f, 0.0f, 1.0f, 1.0f, true, 0.05f);
		assertTrue(solver.triggered);
		float fullPitch = solver.torsoPitchImpulse;
		float fullSquash = solver.squashImpulse;

		// Rapid DoT hit 0.25s later (< 0.55s window): attenuated by DOT_ATTENUATION (40%)
		solver.evaluate(5, 0.0f, 0.0f, 0.0f, 1.0f, 1.0f, true, 0.20f);
		solver.evaluate(10, 0.0f, -3.0f, 0.0f, 1.0f, 1.0f, true, 0.05f);
		assertTrue(solver.triggered);
		assertEquals(fullPitch * HurtReactionSolver.DOT_ATTENUATION, solver.torsoPitchImpulse, 1.0e-5f);
		assertEquals(fullSquash * HurtReactionSolver.DOT_ATTENUATION, solver.squashImpulse, 1.0e-5f);

		// Wait > 0.55s across multiple clamped steps, then hit again: back to 100%
		for (int i = 0; i < 14; i++) {
			solver.evaluate(0, 0.0f, 0.0f, 0.0f, 1.0f, 1.0f, true, 0.05f);
		}
		solver.evaluate(10, 0.0f, -3.0f, 0.0f, 1.0f, 1.0f, true, 0.05f);
		assertTrue(solver.triggered);
		assertEquals(fullPitch, solver.torsoPitchImpulse, 1.0e-5f);
		assertEquals(fullSquash, solver.squashImpulse, 1.0e-5f);
	}

	@Test
	void directionalProjectionAndNonDirectionalAlternatingFallbackStayFiniteAndBounded() {
		HurtReactionSolver solver = new HurtReactionSolver();
		solver.reset(0);

		// Hit from behind (hurtDir = 180 deg) pushes torso forward (+pitch)
		solver.evaluate(10, 180.0f, 0.0f, 0.0f, 1.0f, 1.0f, true, 0.05f);
		assertTrue(solver.triggered);
		assertTrue(solver.torsoPitchImpulse > 0.0f);

		// Wait out DoT window
		for (int i = 0; i < 14; i++) {
			solver.evaluate(0, 0.0f, 0.0f, 0.0f, 1.0f, 1.0f, true, 0.05f);
		}

		// Non-directional hits (fire/poison/fall): backward recoil + alternating roll sign
		solver.evaluate(10, 0.0f, 0.0f, 0.0f, 1.0f, 1.0f, true, 0.05f);
		assertTrue(solver.triggered);
		float firstRoll = solver.torsoRollImpulse;
		assertTrue(solver.torsoPitchImpulse < 0.0f);
		assertTrue(Math.abs(firstRoll) > 0.1f);

		for (int i = 0; i < 14; i++) {
			solver.evaluate(0, 0.0f, 0.0f, 0.0f, 1.0f, 1.0f, true, 0.05f);
		}
		solver.evaluate(10, 0.0f, 0.0f, 0.0f, 1.0f, 1.0f, true, 0.05f);
		assertTrue(solver.triggered);
		assertEquals(-firstRoll, solver.torsoRollImpulse, 1.0e-5f);

		// Invalid context (dead/spectator/sleeping) produces zero impulses
		solver.evaluate(0, 0.0f, 0.0f, 0.0f, 1.0f, 1.0f, false, 0.05f);
		solver.evaluate(10, 45.0f, -5.0f, 3.0f, 1.5f, 1.0f, false, 0.05f);
		assertFalse(solver.triggered);
		assertEquals(0.0f, solver.torsoPitchImpulse, 1.0e-6f);

		// NaN inputs never propagate NaN and spring + softClamp remain strictly <= 4.0f px
		solver.evaluate(0, 0.0f, 0.0f, 0.0f, 1.0f, 1.0f, true, 0.05f);
		solver.evaluate(10, Float.NaN, Float.NaN, Float.POSITIVE_INFINITY, 1.5f, 1.0f, true, Float.NaN);
		assertTrue(Float.isFinite(solver.torsoPitchImpulse));
		assertTrue(Float.isFinite(solver.torsoRollImpulse));
		assertTrue(Float.isFinite(solver.squashImpulse));

		MuscleJoint squashJoint = new MuscleJoint(-1.3f, 3.8f);
		squashJoint.addImpulse(solver.squashImpulse);
		for (int i = 0; i < 30; i++) {
			squashJoint.step(0.0f, 90.0f, 14.0f, 0.016f);
			float clamped = GroundedGaitChoreographer.softClamp(squashJoint.value(), 4.0f);
			assertTrue(Float.isFinite(clamped) && Math.abs(clamped) <= 4.0f);
		}
	}
}
