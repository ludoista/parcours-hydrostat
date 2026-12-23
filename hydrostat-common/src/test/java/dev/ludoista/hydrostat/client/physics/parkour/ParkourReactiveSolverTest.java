package dev.ludoista.hydrostat.client.physics.parkour;

import dev.ludoista.hydrostat.client.compat.bettercombat.BetterCombatBlendMath;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ParkourReactiveSolverTest {
	@Test
	void stepAbsorptionStartsAtFullHeightAndSettlesWithoutOvershoot() {
		ParkourReactiveSolver solver = new ParkourReactiveSolver();
		solver.submitStepAbsorption(1.0f);

		// First micro-step: should start near +16 model pixels (pushing visual down to absorb upward step)
		solver.step(1.0f / 120.0f, 0.0, 1.0, 0.0, 0.0f, 1.0f, -1.0f, 0.0f, 6.0f, true, false);
		assertTrue(solver.stepAbsorbYPx > 12.0f, "Expected strong initial step absorption");

		// Advance 0.25s: critically damped spring must settle near 0 without negative overshoot
		for (int i = 0; i < 30; i++) {
			solver.step(1.0f / 120.0f, 0.0, 1.0, 0.0, 0.0f, 1.0f, -1.0f, 0.0f, 6.0f, true, false);
			assertTrue(solver.stepAbsorbYPx >= 0.0f, "Critically damped absorption must not overshoot below 0");
		}
		assertTrue(solver.stepAbsorbYPx < 0.25f, "Expected absorption to settle cleanly, got " + solver.stepAbsorbYPx);
	}

	@Test
	void speedVaultEngagesUnilateralAnchorAndReleasesPastObstacle() {
		ParkourReactiveSolver solver = new ParkourReactiveSolver();
		solver.submitFlowState(0.8f, true);
		// Right hand planted 0.35 blocks ahead and slightly right at y = 1.0
		solver.submitHandAnchor(true, 1, -0.25, 1.0, 0.35, 1.0, true, ParkourReactiveSolver.VAULT_SPEED, 0.0f, -1.0f);

		solver.step(1.0f / 60.0f, 0.0, 0.5, 0.0, 0.0f, 1.0f, -1.0f, 0.0f, 7.0f, false, false);
		assertTrue(solver.transitionTriggered, "Engagement should trigger PoseInertializer");
		assertTrue(solver.rightArmOverrideWeight > 0.2f, "Right arm IK should engage when anchor is in reach");
		assertTrue(solver.bodyZRot < 0.0f, "Right hand plant should lean hips leftward (body.zRot < 0)");
		assertTrue(solver.rightLegZRot < 0.0f, "Speed vault should sweep legs away from planted right hand");

		// Player moves 1.8 blocks past the obstacle -> anchor naturally releases
		solver.submitFlowState(0.8f, false);
		for (int i = 0; i < 40; i++) {
			solver.step(1.0f / 60.0f, 0.0, 1.0, 1.8, 0.0f, 1.0f, -1.0f, 0.0f, 7.0f, true, false);
		}
		assertEquals(0.0f, solver.rightArmOverrideWeight, 0.02f);
		assertEquals(0.0f, solver.activeWeight, 0.02f);
	}

	@Test
	void stepVaultUsesMinimalRollAndDrivesOppositeLeadLegForward() {
		ParkourReactiveSolver solver = new ParkourReactiveSolver();
		solver.submitFlowState(0.15f, false);
		solver.submitHandAnchor(true, 1, -0.22, 1.5, 0.35, 1.5, false, ParkourReactiveSolver.VAULT_STEP, 0.0f, -1.0f);

		for (int i = 0; i < 4; i++) {
			solver.step(1.0f / 60.0f, 0.0, 0.5, 0.0, 0.0f, 1.0f, -1.0f, 0.0f, 4.5f, true, false);
		}
		assertEquals(ParkourReactiveSolver.VAULT_STEP, solver.getVaultType());
		assertTrue(solver.rightArmOverrideWeight > 0.4f, "Right hand should plant on ledge");
		assertTrue(Math.abs(solver.bodyZRot) < 0.12f, "Step vault must keep torso roll minimal");
		assertTrue(solver.leftLegXRot < -0.35f, "Opposite (left) leg should drive forward toward obstacleTopY");
	}

	@Test
	void lazyVaultProducesExpressiveObliqueTwistAndLateralLegSweep() {
		ParkourReactiveSolver solver = new ParkourReactiveSolver();
		solver.submitFlowState(0.65f, true);
		// Inner left hand (-1) planted on wall to the left
		solver.submitHandAnchor(true, -1, 0.25, 1.0, 0.35, 1.0, true, ParkourReactiveSolver.VAULT_LAZY, -1.0f, 0.0f);

		for (int i = 0; i < 5; i++) {
			solver.step(1.0f / 60.0f, 0.0, 0.5, 0.0, 0.0f, 1.0f, -1.0f, 0.0f, 6.2f, false, false);
		}
		assertEquals(ParkourReactiveSolver.VAULT_LAZY, solver.getVaultType());
		assertTrue(solver.leftArmOverrideWeight > 0.4f, "Inner left arm should anchor on wall");
		assertTrue(solver.bodyZRot > 0.2f, "Left inner hand should roll torso rightward away from wall");
		assertTrue(solver.rightLegZRot > 0.4f, "Lazy vault should sweep legs strongly across the obstacle");
	}

	@Test
	void kongVaultAnchorsBothHandsSymmetricallyWithZeroRollAndAirbornePreProjection() {
		ParkourReactiveSolver solver = new ParkourReactiveSolver();
		solver.submitFlowState(0.75f, true);
		// Center anchor ahead at (0, 1.0, 0.35), face normal pointing toward player (0, -1)
		solver.submitHandAnchor(true, 0, 0.0, 1.0, 0.35, 1.0, true, ParkourReactiveSolver.VAULT_KONG, 0.0f, -1.0f);

		for (int i = 0; i < 5; i++) {
			solver.step(1.0f / 60.0f, 0.0, 0.5, 0.0, 0.0f, 1.0f, -1.0f, 0.0f, 7.0f, false, false);
		}
		assertEquals(ParkourReactiveSolver.VAULT_KONG, solver.getVaultType());
		assertTrue(solver.rightArmOverrideWeight > 0.45f, "Right arm must anchor during Kong");
		assertTrue(solver.leftArmOverrideWeight > 0.45f, "Left arm must anchor symmetrically during Kong");
		assertEquals(solver.rightArmOverrideWeight, solver.leftArmOverrideWeight, 0.02f, "Bilateral Kong weights must be symmetric");
		assertEquals(solver.rightArmXRot, solver.leftArmXRot, 0.02f, "Bilateral Kong pitch must be symmetric");
		assertEquals(0.0f, solver.bodyZRot, 1.0e-5f, "Kong must have strictly zero lateral torso roll");
		assertEquals(0.0f, solver.bodyYRot, 1.0e-5f, "Kong must have strictly zero torso yaw");
		assertEquals(0.0f, solver.headZRot, 1.0e-5f, "Kong must keep head horizon level");
		assertEquals(0.0f, solver.rightLegZRot, 1.0e-5f, "Kong legs must tuck straight between arms");
		assertEquals(0.0f, solver.leftLegZRot, 1.0e-5f, "Kong legs must tuck straight between arms");

		// Release hands by reach while still airborne -> legs project forward (Kong-Pre silhouette)
		solver.submitFlowState(0.75f, false);
		for (int i = 0; i < 15; i++) {
			solver.step(1.0f / 60.0f, 0.0, 1.3, 1.9, 0.0f, 1.0f, -1.0f, 0.0f, 8.0f, false, false);
		}
		assertTrue(solver.rightLegXRot < -0.15f && solver.leftLegXRot < -0.15f,
			"Airborne Kong post-release should project both legs forward for precision landing prep");
		assertEquals(0.0f, solver.rightLegZRot, 1.0e-5f);
	}

	@Test
	void betterCombatFullBoneMaskCompletelySilencesParkourArmOverride() {
		ParkourReactiveSolver solver = new ParkourReactiveSolver();
		solver.submitFlowState(0.8f, true);
		solver.submitHandAnchor(true, 0, 0.0, 1.0, 0.35, 1.0, true, ParkourReactiveSolver.VAULT_KONG, 0.0f, -1.0f);
		solver.step(1.0f / 60.0f, 0.0, 0.5, 0.0, 0.0f, 1.0f, -1.0f, 0.0f, 7.0f, false, false);

		// HydrostatEntityState multiplies parkour arm/leg override weights by (1 - bcBoneWeight)
		float bcMaskActive = BetterCombatBlendMath.applyBoneMask(solver.rightArmOverrideWeight, 1.0f);
		float bcMaskFree = BetterCombatBlendMath.applyBoneMask(solver.rightArmOverrideWeight, 0.0f);
		assertEquals(0.0f, bcMaskActive, 1.0e-6f, "Full Better Combat bone weight must silence parkour override");
		assertTrue(bcMaskFree > 0.2f, "Unmasked arm must retain full parkour IK weight");
	}

	@Test
	void catHangAnchorsBothHandsWithBracedFeetLeapCompressionAndBetterCombatMask() {
		ParkourReactiveSolver solver = new ParkourReactiveSolver();
		// Wall face ahead at z = 0.40, outward normal pointing back toward player (0, -1), high Cat Leap impact
		solver.submitWallHangState(ParkourReactiveSolver.CAT_HANGING, 0.85f, 0.0, 2.0, 0.40, 0.0f, -1.0f);

		for (int i = 0; i < 6; i++) {
			solver.step(1.0f / 60.0f, 0.0, 0.48, 0.0, 0.0f, 1.0f, -1.0f, 0.0f, 0.0f, false, false);
		}
		assertEquals(ParkourReactiveSolver.CAT_HANGING, solver.getCatState());
		assertTrue(solver.rightArmOverrideWeight > 0.7f, "Right hand must anchor on ledge lip");
		assertTrue(solver.leftArmOverrideWeight > 0.7f, "Left hand must anchor symmetrically on ledge lip");
		assertEquals(solver.rightArmOverrideWeight, solver.leftArmOverrideWeight, 0.02f);
		assertTrue(solver.rightLegXRot < -0.45f && solver.leftLegXRot < -0.25f,
			"Cat Hang must brace both feet forward against the vertical wall (not dead-hang)");
		assertTrue(Math.abs(solver.rightLegXRot - solver.leftLegXRot) > 0.15f,
			"Cat Hang legs should have natural athletic asymmetry ready to push off");
		assertEquals(0.0f, solver.headXRot, 1.0e-5f, "Head must remain free to look around during Cat Hang");
		assertEquals(0.0f, solver.headZRot, 1.0e-5f);
		assertTrue(solver.bodyYOffsetPx > 0.3f, "Cat Leap impact should inject downward elastic compression");

		// Better Combat full bone mask must silence Cat Hang arm override cleanly
		assertEquals(0.0f, BetterCombatBlendMath.applyBoneMask(solver.rightArmOverrideWeight, 1.0f), 1.0e-6f);

		// Transition to CAT_CLIMBING: ladder top-out drape forward over lip
		solver.submitWallHangState(ParkourReactiveSolver.CAT_CLIMBING, 0.0f, 0.0, 2.0, 0.40, 0.0f, -1.0f, 0.0f);
		for (int i = 0; i < 12; i++) {
			solver.step(1.0f / 60.0f, 0.0, 1.35, 0.15, 0.0f, 1.0f, -1.0f, 0.0f, 3.0f, false, false);
		}
		assertTrue(solver.bodyXRot > 0.25f, "Climb-Up must pitch torso forward over the ledge lip");
		assertTrue(solver.bodyZOffsetPx < -1.0f, "Climb-Up should drape torso forward over the lip like ladder top-out");
	}

	@Test
	void catTraverseAlternatesArmsAndLegsAndReturnsCleanlyToStationaryPose() {
		ParkourReactiveSolver solver = new ParkourReactiveSolver();
		// Settle into stationary CAT_HANG first
		solver.submitWallHangState(ParkourReactiveSolver.CAT_HANGING, 0.0f, 0.0, 2.0, 0.40, 0.0f, -1.0f, 0.0f);
		for (int i = 0; i < 12; i++) {
			solver.step(1.0f / 60.0f, 0.0, 0.48, 0.0, 0.0f, 1.0f, -1.0f, 0.0f, 0.0f, false, false);
		}
		float idleBodyZRot = solver.bodyZRot;
		float idleRightArmZ = solver.rightArmZRot;
		float idleRightLegZ = solver.rightLegZRot;
		assertEquals(0.0f, idleBodyZRot, 1.0e-4f, "Stationary Cat Hang should have zero torso roll");
		assertTrue(solver.bodyZOffsetPx > 0.25f, "Stationary Cat Hang should hug close to the wall like ladder");

		// Shimmy rightward at 2.0 b/s: observe alternating hand-over-hand & opposite-limb foot cycle
		float minArmDiff = Float.POSITIVE_INFINITY;
		float maxArmDiff = Float.NEGATIVE_INFINITY;
		float minLegZ = Float.POSITIVE_INFINITY;
		float maxLegZ = Float.NEGATIVE_INFINITY;
		for (int i = 0; i < 36; i++) {
			solver.submitWallHangState(ParkourReactiveSolver.CAT_HANGING, 0.0f, 0.0, 2.0, 0.40, 0.0f, -1.0f, 2.0f);
			solver.step(1.0f / 60.0f, 0.0, 0.48, 0.0, 0.0f, 1.0f, -1.0f, 0.0f, 0.0f, false, false);
			float armDiff = solver.rightArmXRot - solver.leftArmXRot;
			minArmDiff = Math.min(minArmDiff, armDiff);
			maxArmDiff = Math.max(maxArmDiff, armDiff);
			minLegZ = Math.min(minLegZ, solver.rightLegZRot);
			maxLegZ = Math.max(maxLegZ, solver.rightLegZRot);
		}
		assertTrue(maxArmDiff > 0.05f && minArmDiff < -0.05f,
			"Traverse must alternate right and left arm reaches out of phase (min=" + minArmDiff + ", max=" + maxArmDiff + ")");
		assertTrue(maxLegZ - minLegZ > 0.25f,
			"Traverse must drive alternating lateral wall-braced foot steps");
		assertEquals(0.0f, BetterCombatBlendMath.applyBoneMask(solver.rightArmOverrideWeight, 1.0f), 1.0e-6f,
			"Better Combat full bone mask must still silence Cat Traverse arm override");

		// Release A/D (traverseSpeed = 0): pose returns smoothly to stationary Cat Hang
		solver.submitWallHangState(ParkourReactiveSolver.CAT_HANGING, 0.0f, 0.0, 2.0, 0.40, 0.0f, -1.0f, 0.0f);
		for (int i = 0; i < 36; i++) {
			solver.step(1.0f / 60.0f, 0.0, 0.48, 0.0, 0.0f, 1.0f, -1.0f, 0.0f, 0.0f, false, false);
		}
		assertEquals(0.0f, solver.bodyZRot, 0.02f, "Torso roll must return to 0 when traverse stops");
		assertEquals(idleRightArmZ, solver.rightArmZRot, 0.04f, "Right arm must return to stationary grip");
		assertEquals(idleRightLegZ, solver.rightLegZRot, 0.04f, "Right leg must return to stationary wall brace");
	}

	@Test
	void catHangSpottingPoseClampsHeadTwistsTorsoReleasesLookArmAndRespectsBetterCombat() {
		ParkourReactiveSolver solver = new ParkourReactiveSolver();
		solver.submitWallHangState(ParkourReactiveSolver.CAT_HANGING, 0.0f, 0.0, 2.0, 0.40, 0.0f, -1.0f, 0.0f);

		// Look far behind over the right shoulder (+150 deg relative to wall)
		float relYawDeg = 150.0f;
		float vanillaHeadYRad = (float) Math.toRadians(relYawDeg);
		for (int i = 0; i < 24; i++) {
			solver.step(1.0f / 60.0f, 0.0, 0.48, 0.0, 0.0f, 1.0f, -1.0f, 0.0f, 0.0f, false, false, relYawDeg, vanillaHeadYRad);
		}

		// Final head yaw (vanilla + additive compensation) must NEVER spin 180 deg ("Exorcist"); clamped to <= 82 deg
		float finalHeadYawDeg = (float) Math.toDegrees(vanillaHeadYRad + solver.headYRot);
		assertTrue(Math.abs(finalHeadYawDeg) <= 82.0f,
			"Spotting head yaw must stay within anatomical ±82 deg (got " + finalHeadYawDeg + ")");
		// Torso twists up to ~45 deg toward the look side and leans out away from the wall
		assertTrue(solver.bodyYRot > 0.55f && solver.bodyYRot <= 0.85f,
			"Spotting torso must twist naturally toward the look direction (got " + solver.bodyYRot + ")");
		assertTrue(solver.bodyZOffsetPx > 1.2f,
			"Spotting torso must lean back/out away from the wall (got " + solver.bodyZOffsetPx + ")");
		// Right arm (look side) eases off the ledge into balance/launch pose; left arm stays anchored on ledge
		assertTrue(solver.rightArmXRot > 0.30f && solver.rightArmZRot > 0.60f,
			"Look-side arm must release off the ledge when spotting >105 deg behind");
		assertTrue(solver.leftArmXRot < -1.0f,
			"Opposite supporting arm must remain firmly anchored on the ledge");

		// Better Combat full bone masks silence head, torso, and arm overrides cleanly
		assertEquals(0.0f, BetterCombatBlendMath.applyBoneMask(solver.headYRot, 1.0f), 1.0e-6f);
		assertEquals(0.0f, BetterCombatBlendMath.applyBoneMask(solver.bodyYRot, 1.0f), 1.0e-6f);
		assertEquals(0.0f, BetterCombatBlendMath.applyBoneMask(solver.rightArmOverrideWeight, 1.0f), 1.0e-6f);
	}

	@Test
	void wallKickPoseExtendsWallSideLegTiltsTorsoOutwardAndDissolvesCleanly() {
		ParkourReactiveSolver solver = new ParkourReactiveSolver();
		// Right leg kicks a wall on the right (kickLegSide = +1)
		solver.submitWallKick(1.0f, 0.0f, 1);
		solver.step(1.0f / 60.0f, 0.0, 2.0, 0.0, 0.0f, 1.0f, -1.0f, 0.0f, 4.0f, false, false);

		assertTrue(solver.transitionTriggered, "Wall Kick impulse must trigger PoseInertializer transition");
		assertTrue(solver.activeWeight > 0.7f, "Wall Kick pose must activate crisply");
		assertTrue(solver.rightLegZRot > 0.35f, "Wall-side right leg must extend outward against the kicked wall");
		assertTrue(solver.leftLegXRot < -0.50f, "Free left leg must tuck athletically during launch");
		assertTrue(solver.bodyZRot < -0.18f, "Torso must tilt outward away from the kicked wall");
		assertEquals(0.0f, BetterCombatBlendMath.applyBoneMask(solver.legOverrideWeight, 1.0f), 1.0e-6f,
			"Better Combat full leg mask must silence Wall Kick leg override");

		// Dissolves smoothly over ~0.16s
		for (int i = 0; i < 15; i++) {
			solver.step(1.0f / 60.0f, 0.0, 2.5, 0.0, 0.0f, 1.0f, -1.0f, 0.0f, 4.0f, false, false);
		}
		assertEquals(0.0f, solver.getWallKickWeight(), 1.0e-4f, "Wall Kick impulse must dissolve completely after ~0.16s");
	}

	@Test
	void bypassClearsSignalsCleanly() {
		ParkourReactiveSolver solver = new ParkourReactiveSolver();
		solver.submitFlowState(1.0f, true);
		solver.submitHandAnchor(true, -1, 0.25, 1.0, 0.30, 1.0, false);
		solver.step(1.0f / 60.0f, 0.0, 0.5, 0.0, 0.0f, 1.0f, -1.0f, 0.0f, 6.0f, true, true);

		assertEquals(0.0f, solver.getFlow(), 1.0e-5f);
		assertFalse(solver.isCompactPosture());
	}
}
