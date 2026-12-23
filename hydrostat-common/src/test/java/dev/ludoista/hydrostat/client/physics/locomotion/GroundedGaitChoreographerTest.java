package dev.ludoista.hydrostat.client.physics.locomotion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.util.Mth;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

class GroundedGaitChoreographerTest {
	@Test
	void shapeWaveBoundsMonotonicityAndLinearLimit() {
		float[] ks = {0.0f, 0.02f, 0.5f, 1.35f, 2.35f, 3.5f};
		for (float k : ks) {
			float prev = -2.0f;
			for (int i = -100; i <= 100; i++) {
				float x = i / 100.0f;
				float y = GroundedGaitChoreographer.shapeWave(x, k);
				assertTrue(Float.isFinite(y), "Non-finite shapeWave output");
				assertTrue(y >= -1.0f && y <= 1.0f, "shapeWave out of [-1, 1]: " + y);
				assertTrue(y >= prev - 1.0e-6f, "shapeWave not monotonic for k=" + k);
				prev = y;
			}
		}

		// Limit k -> 0 matches identity
		for (int i = -10; i <= 10; i++) {
			float x = i / 10.0f;
			assertEquals(x, GroundedGaitChoreographer.shapeWave(x, 0.0f), 1.0e-5f);
			assertEquals(x, GroundedGaitChoreographer.shapeWave(x, 0.04f), 1.0e-5f);
		}

		assertEquals(0.0f, GroundedGaitChoreographer.shapeWave(Float.NaN, 1.5f), 1.0e-6f);
		assertEquals(0.0f, GroundedGaitChoreographer.shapeWave(0.5f, Float.POSITIVE_INFINITY), 1.0e-6f);
	}

	@Test
	void softClampLinearNearZeroMonotonicAndStrictCap() {
		float limit = 4.0f;
		// Linear up to 65% of limit (2.6f)
		for (int i = -25; i <= 25; i++) {
			float v = i * 0.1f;
			assertEquals(v, GroundedGaitChoreographer.softClamp(v, limit), 1.0e-5f);
		}

		// Monotonicity and strict cap up to +-50.0f
		float prev = -limit - 1.0f;
		for (int i = -500; i <= 500; i++) {
			float v = i * 0.1f;
			float y = GroundedGaitChoreographer.softClamp(v, limit);
			assertTrue(Float.isFinite(y));
			assertTrue(Math.abs(y) <= limit, "softClamp exceeded limit: " + y);
			assertTrue(y >= prev - 1.0e-6f, "softClamp not monotonic at v=" + v);
			prev = y;
		}

		assertTrue(Math.abs(GroundedGaitChoreographer.softClamp(50.0f, limit)) <= limit);
		assertTrue(Math.abs(GroundedGaitChoreographer.softClamp(-50.0f, limit)) <= limit);
		assertEquals(0.0f, GroundedGaitChoreographer.softClamp(Float.NaN, limit), 1.0e-6f);
	}

	@Test
	void phaseContinuityInWalkSprintOverlapAndCleanStopDecay() {
		GroundedGaitChoreographer choreo = new GroundedGaitChoreographer();
		float dt = 1.0f / 60.0f;

		// 200 frames of walking (alternating R and L)
		float stepDur = 0.22f;
		boolean rightSwing = true;
		boolean leftSwing = false;
		float rightProg = 0.0f;
		float leftProg = 1.0f;
		boolean lastRight = true;
		float prevPhase = 0.0f;

		for (int frame = 0; frame < 200; frame++) {
			boolean rJust = false;
			boolean lJust = false;
			if (rightSwing) {
				rightProg += dt / stepDur;
				if (rightProg >= 1.0f) {
					rightProg = 1.0f;
					rightSwing = false;
					rJust = true;
					leftSwing = true;
					leftProg = 0.0f;
					lastRight = false;
				}
			} else if (leftSwing) {
				leftProg += dt / stepDur;
				if (leftProg >= 1.0f) {
					leftProg = 1.0f;
					leftSwing = false;
					lJust = true;
					rightSwing = true;
					rightProg = 0.0f;
					lastRight = true;
				}
			}

			choreo.evaluate(
				rightSwing, rightProg, 0.0f,
				leftSwing, leftProg, 0.0f,
				lastRight, rJust, lJust,
				0.30f, -0.30f,
				0.10f, -0.10f,
				4.3f, 4.3f,
				1.0f, 0.0f, 1.0f,
				false, true,
				1.15f, 1.0f, 1.0f, 1.0f, 0.04f,
				dt
			);

			if (frame > 0) {
				float angularDelta = Math.abs(GroundedGaitChoreographer.wrapRadiansSigned(choreo.masterPhaseRad - prevPhase));
				assertTrue(angularDelta < 0.75f, "Abrupt walk phase jump at frame " + frame + ": " + angularDelta);
			}
			prevPhase = choreo.masterPhaseRad;
		}
		assertTrue(choreo.gaitEnvelope > 0.90f, "Expected high gait envelope during steady walk");

		// 200 frames of sprinting with overlap (overlapGate = 0.78f -> both legs swinging simultaneously!)
		float sprintDur = 0.18f;
		rightSwing = true;
		leftSwing = false;
		rightProg = 0.0f;
		leftProg = 1.0f;
		lastRight = true;

		for (int frame = 0; frame < 200; frame++) {
			boolean rJust = false;
			boolean lJust = false;
			if (rightSwing) {
				rightProg += dt / sprintDur;
				if (rightProg >= 1.0f) {
					rightProg = 1.0f;
					rightSwing = false;
					rJust = true;
				}
			}
			if (leftSwing) {
				leftProg += dt / sprintDur;
				if (leftProg >= 1.0f) {
					leftProg = 1.0f;
					leftSwing = false;
					lJust = true;
				}
			}
			// Trigger opposite leg at overlapGate = 0.78f so both are simultaneously swinging
			if (rightSwing && !leftSwing && rightProg >= 0.78f) {
				leftSwing = true;
				leftProg = 0.0f;
				lastRight = false;
			} else if (leftSwing && !rightSwing && leftProg >= 0.78f) {
				rightSwing = true;
				rightProg = 0.0f;
				lastRight = true;
			}

			choreo.evaluate(
				rightSwing, rightProg, 0.0f,
				leftSwing, leftProg, 0.0f,
				lastRight, rJust, lJust,
				0.40f, -0.40f,
				0.08f, -0.08f,
				5.6f, 5.6f,
				1.0f, 1.0f, 1.0f,
				false, true,
				1.15f, 1.0f, 1.0f, 1.0f, 0.04f,
				dt
			);

			float angularDelta = Math.abs(GroundedGaitChoreographer.wrapRadiansSigned(choreo.masterPhaseRad - prevPhase));
			assertTrue(angularDelta < 0.85f, "Abrupt sprint-overlap phase jump at frame " + frame + ": " + angularDelta);
			prevPhase = choreo.masterPhaseRad;
		}

		// Clean decay to 0 when standing still
		for (int frame = 0; frame < 120; frame++) {
			choreo.evaluate(
				false, 1.0f, 0.0f,
				false, 1.0f, 0.0f,
				lastRight, false, false,
				0.04f, -0.04f,
				0.15f, -0.15f,
				0.0f, 0.0f,
				0.0f, 0.0f, 1.0f,
				false, true,
				1.15f, 1.0f, 1.0f, 1.0f, 0.04f,
				dt
			);
		}
		assertEquals(0.0f, choreo.gaitEnvelope, 1.0e-4f);
		assertEquals(0.0f, choreo.pelvisBouncePx, 1.0e-5f);
		assertEquals(0.0f, choreo.rightArmXRot, 1.0e-5f);
	}

	@Test
	void walkToSprintVerticalBounceInversion() {
		GroundedGaitChoreographer walkChoreo = new GroundedGaitChoreographer();
		GroundedGaitChoreographer sprintChoreo = new GroundedGaitChoreographer();
		float dt = 0.05f;

		// Seed both to the exact same phase (rightSwingProgress = 0.12 -> near post-contact recoil / sprint apex)
		for (int i = 0; i < 20; i++) {
			walkChoreo.evaluate(
				true, 0.12f, 0.0f,
				false, 1.0f, 0.0f,
				true, false, false,
				-0.25f, 0.25f,
				0.10f, -0.10f,
				4.2f, 4.2f,
				1.0f, 0.0f, 1.0f,
				false, true,
				1.15f, 1.0f, 1.0f, 1.0f, 0.04f,
				dt
			);
			sprintChoreo.evaluate(
				true, 0.12f, 0.0f,
				false, 1.0f, 0.0f,
				true, false, false,
				-0.35f, 0.35f,
				0.08f, -0.08f,
				5.6f, 5.6f,
				1.0f, 1.0f, 1.0f,
				false, true,
				1.15f, 1.0f, 1.0f, 1.0f, 0.04f,
				dt
			);
		}

		// Walk bounce at post-contact recoil must be positive (+Y = Down) while Sprint bounce is inverted (-Y = Up)
		assertTrue(walkChoreo.pelvisBouncePx > 0.1f, "Expected positive (+Y down) walk recoil, got " + walkChoreo.pelvisBouncePx);
		assertTrue(sprintChoreo.pelvisBouncePx < -0.1f, "Expected negative (-Y up) sprint bounce inversion, got " + sprintChoreo.pelvisBouncePx);
		assertTrue(walkChoreo.pelvisBouncePx * sprintChoreo.pelvisBouncePx < 0.0f, "Walk and Sprint vertical bounce must invert sign");
	}

	@Test
	void kneeTuckZeroAtEndpointsAndBoostedOnStepUp() {
		GroundedGaitChoreographer flat = new GroundedGaitChoreographer();
		GroundedGaitChoreographer stair = new GroundedGaitChoreographer();
		float dt = 0.05f;

		// Warm up envelope
		for (int i = 0; i < 20; i++) {
			flat.evaluate(true, 0.5f, 0.0f, false, 1.0f, 0.0f, true, false, false, 0.0f, 0.0f, 0.1f, -0.1f, 4.3f, 4.3f, 1.0f, 0.0f, 1.0f, false, true, 1.15f, 1.0f, 1.0f, 1.0f, 0.04f, dt);
			stair.evaluate(true, 0.5f, 0.5f, false, 1.0f, 0.0f, true, false, false, 0.0f, 0.0f, 0.1f, -0.1f, 4.3f, 4.3f, 1.0f, 0.0f, 1.0f, false, true, 1.15f, 1.0f, 1.0f, 1.0f, 0.04f, dt);
		}

		assertTrue(flat.rightKneeTuckYPx < -0.5f, "Expected upward (-Y) knee tuck at mid-swing");
		assertTrue(stair.rightKneeTuckYPx < flat.rightKneeTuckYPx - 0.3f, "Expected stronger knee tuck when stepping up (stepDeltaY > 0)");

		// Endpoints t = 0 and t = 1 must strictly zero knee tuck
		flat.evaluate(true, 0.0f, 0.5f, false, 1.0f, 0.0f, true, false, false, -0.3f, 0.3f, 0.1f, -0.1f, 4.3f, 4.3f, 1.0f, 0.0f, 1.0f, false, true, 1.15f, 1.0f, 1.0f, 1.0f, 0.04f, dt);
		assertEquals(0.0f, flat.rightKneeTuckYPx, 1.0e-6f);
		assertEquals(0.0f, flat.rightKneeTuckZPx, 1.0e-6f);

		flat.evaluate(true, 1.0f, 0.5f, false, 1.0f, 0.0f, true, false, false, 0.3f, -0.3f, 0.1f, -0.1f, 4.3f, 4.3f, 1.0f, 0.0f, 1.0f, false, true, 1.15f, 1.0f, 1.0f, 1.0f, 0.04f, dt);
		assertEquals(0.0f, flat.rightKneeTuckYPx, 1.0e-6f);
		assertEquals(0.0f, flat.rightKneeTuckZPx, 1.0e-6f);
	}

	@Test
	void zeroNanOrInfinityUnderEdgeDeltaTimes() {
		GroundedGaitChoreographer choreo = new GroundedGaitChoreographer();
		float[] dts = {0.0f, 0.05f, 1.0f / 240.0f};
		for (float dt : dts) {
			choreo.evaluate(
				true, 0.45f, -0.5f,
				false, 1.0f, 0.0f,
				true, true, false,
				0.20f, -0.20f,
				0.10f, -0.10f,
				5.2f, 5.2f,
				1.0f, 0.7f, 1.0f,
				false, true,
				1.4f, 1.2f, 1.1f, 1.2f, 0.04f,
				dt
			);
			assertTrue(Float.isFinite(choreo.masterPhaseRad));
			assertTrue(Float.isFinite(choreo.gaitEnvelope));
			assertTrue(Float.isFinite(choreo.pelvisBouncePx));
			assertTrue(Float.isFinite(choreo.pelvisShiftXPx));
			assertTrue(Float.isFinite(choreo.torsoYawRad));
			assertTrue(Float.isFinite(choreo.torsoRollRad));
			assertTrue(Float.isFinite(choreo.torsoPitchBonusRad));
			assertTrue(Float.isFinite(choreo.recoilImpactImpulse));
			assertTrue(Float.isFinite(choreo.rightKneeTuckYPx));
			assertTrue(Float.isFinite(choreo.rightKneeTuckZPx));
			assertTrue(Float.isFinite(choreo.leftKneeTuckYPx));
			assertTrue(Float.isFinite(choreo.leftKneeTuckZPx));
			assertTrue(Float.isFinite(choreo.rightArmXRot));
			assertTrue(Float.isFinite(choreo.rightArmYRot));
			assertTrue(Float.isFinite(choreo.rightArmZRot));
			assertTrue(Float.isFinite(choreo.rightArmXOff));
			assertTrue(Float.isFinite(choreo.rightArmZOff));
			assertTrue(Float.isFinite(choreo.leftArmXRot));
			assertTrue(Float.isFinite(choreo.leftArmYRot));
			assertTrue(Float.isFinite(choreo.leftArmZRot));
			assertTrue(Float.isFinite(choreo.leftArmXOff));
			assertTrue(Float.isFinite(choreo.leftArmZOff));
		}
	}

	@Test
	void shoulderBXRotCompensationMatchesJomlModelPartRotationZYX() {
		float[][] rotations = {
			{0.55f, 0.0f, 0.0f},
			{-0.40f, 0.0f, 0.0f},
			{0.0f, 0.35f, 0.0f},
			{0.0f, 0.0f, 0.30f},
			{0.48f, -0.28f, 0.22f},
			{-0.32f, 0.42f, -0.19f}
		};
		float[] shoulderXs = {-5.0f, 5.0f};
		float sy = 2.0f;

		for (float[] rot : rotations) {
			float bx = rot[0];
			float by = rot[1];
			float bz = rot[2];
			Quaternionf q = new Quaternionf().rotationZYX(bz, by, bx);
			float sinX = (float) Math.sin(bx);
			float cosX = (float) Math.cos(bx);
			float sinY = (float) Math.sin(by);
			float cosY = (float) Math.cos(by);
			float sinZ = (float) Math.sin(bz);
			float cosZ = (float) Math.cos(bz);

			for (float sx : shoulderXs) {
				Vector3f rotated = q.transform(new Vector3f(sx, sy, 0.0f));
				float expectedDx = rotated.x - sx;
				float expectedDy = rotated.y - sy;
				float expectedDz = rotated.z;

				assertEquals(expectedDx, GroundedGaitChoreographer.shoulderDeltaX(sx, sy, sinX, cosX, sinY, cosY, sinZ, cosZ), 1.0e-5f);
				assertEquals(expectedDy, GroundedGaitChoreographer.shoulderDeltaY(sx, sy, sinX, cosX, sinY, cosY, sinZ, cosZ), 1.0e-5f);
				assertEquals(expectedDz, GroundedGaitChoreographer.shoulderDeltaZ(sx, sy, sinX, sinY, cosY), 1.0e-5f);
			}
		}

		// Explicitly verify pure forward pitch (+bXRot): shoulder at y = +2 px below neck moves slightly UP (-Y) and BACK (+Z)
		// relative to neck, so hip-to-shoulder forward shift is -(12 - 2) * sin(bXRot) = -10 * sin(bXRot).
		float pitch = 0.50f;
		assertTrue(GroundedGaitChoreographer.shoulderDeltaY(-5.0f, 2.0f, Mth.sin(pitch), Mth.cos(pitch), 0.0f, 1.0f, 0.0f, 1.0f) < 0.0f);
		assertTrue(GroundedGaitChoreographer.shoulderDeltaZ(-5.0f, 2.0f, Mth.sin(pitch), 0.0f, 1.0f) > 0.0f);
	}

	@Test
	void headStaysStableAndShoulderYawLeadsOppositeLeg() {
		GroundedGaitChoreographer leftAhead = new GroundedGaitChoreographer();
		GroundedGaitChoreographer rightAhead = new GroundedGaitChoreographer();
		float dt = 0.05f;

		// Left leg ahead (leftLocalFwd = +0.40, rightLocalFwd = -0.40):
		//   -> right shoulder forward (body.yRot < 0), right arm forward (rightArmXRot < 0), left arm back (leftArmXRot > 0)
		// Right leg ahead (rightLocalFwd = +0.40, leftLocalFwd = -0.40):
		//   -> left shoulder forward (body.yRot > 0), left arm forward (leftArmXRot < 0), right arm back (rightArmXRot > 0)
		for (int i = 0; i < 20; i++) {
			leftAhead.evaluate(true, 0.02f, 0.0f, false, 1.0f, 0.0f, true, false, false, -0.40f, 0.40f, 0.1f, -0.1f, 4.5f, 4.5f, 1.0f, 0.0f, 1.0f, false, true, 1.15f, 1.0f, 1.0f, 1.0f, 0.04f, dt);
			rightAhead.evaluate(false, 1.0f, 0.0f, true, 0.02f, 0.0f, false, false, false, 0.40f, -0.40f, 0.1f, -0.1f, 4.5f, 4.5f, 1.0f, 0.0f, 1.0f, false, true, 1.15f, 1.0f, 1.0f, 1.0f, 0.04f, dt);
		}

		assertTrue(leftAhead.torsoYawRad < -0.10f, "Expected body.yRot < 0 (right shoulder forward) when left leg leads, got " + leftAhead.torsoYawRad);
		assertTrue(leftAhead.rightArmXRot < -0.20f, "Expected right arm forward (-xRot) when left leg leads, got " + leftAhead.rightArmXRot);
		assertTrue(leftAhead.leftArmXRot > 0.15f, "Expected left arm back (+xRot) when left leg leads, got " + leftAhead.leftArmXRot);

		assertTrue(rightAhead.torsoYawRad > 0.10f, "Expected body.yRot > 0 (left shoulder forward) when right leg leads, got " + rightAhead.torsoYawRad);
		assertTrue(rightAhead.leftArmXRot < -0.20f, "Expected left arm forward (-xRot) when right leg leads, got " + rightAhead.leftArmXRot);
		assertTrue(rightAhead.rightArmXRot > 0.15f, "Expected right arm back (+xRot) when right leg leads, got " + rightAhead.rightArmXRot);

		// Forward walking must not wiggle laterally (zero hip wiggle)
		assertEquals(0.0f, leftAhead.pelvisShiftXPx, 1.0e-5f);
		assertEquals(0.0f, leftAhead.torsoRollRad, 1.0e-5f);
	}
}
