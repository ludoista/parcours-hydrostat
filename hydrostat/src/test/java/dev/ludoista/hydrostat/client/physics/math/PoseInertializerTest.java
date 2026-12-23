package dev.ludoista.hydrostat.client.physics.math;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class PoseInertializerTest {
	@Test
	void bolloQuinticSatisfiesC1BoundaryConditionsAndNoOvershootForNegativeVelocity() {
		float duration = 0.16f;
		float[] initialPositions = { 1.0f, 0.75f, 3.5f };
		float[] initialVelocities = { 0.0f, -2.5f, -12.0f, -45.0f };

		for (float x0 : initialPositions) {
			for (float v0 : initialVelocities) {
				float t1 = PoseInertializer.effectiveDuration(x0, v0, duration);
				assertTrue(t1 > 0.0f && t1 <= duration + 1.0e-6f);

				// f(0) = x0
				float f0 = PoseInertializer.evaluateOffset(x0, v0, t1, 0.0f);
				assertEquals(x0, f0, 1.0e-5f, "f(0) must equal x0");

				// f'(0) = v0 (analytic and finite difference)
				float df0 = PoseInertializer.evaluateDerivative(x0, v0, t1, 0.0f);
				assertEquals(v0, df0, 1.0e-4f, "f'(0) must equal v0");
				float h = 1.0e-4f * t1;
				float numDf0 = (PoseInertializer.evaluateOffset(x0, v0, t1, h) - f0) / h;
				assertEquals(v0, numDf0, Math.max(0.05f, Math.abs(v0) * 0.01f), "Numerical f'(0) must match v0");

				// f(T) = 0, f'(T) = 0, and f(t) = 0 for t > T
				assertEquals(0.0f, PoseInertializer.evaluateOffset(x0, v0, t1, t1), 1.0e-6f, "f(t1) must be 0");
				assertEquals(0.0f, PoseInertializer.evaluateDerivative(x0, v0, t1, t1), 1.0e-6f, "f'(t1) must be 0");
				assertEquals(0.0f, PoseInertializer.evaluateOffset(x0, v0, t1, duration), 1.0e-6f, "f(T) must be 0");
				assertEquals(0.0f, PoseInertializer.evaluateOffset(x0, v0, t1, duration + 0.05f), 1.0e-6f, "f(t > T) must be 0");

				// Zero overshoot across entire [0, t1] when x0 > 0 and v0 <= 0
				int samples = 200;
				for (int i = 0; i <= samples; i++) {
					float t = (t1 * i) / samples;
					float val = PoseInertializer.evaluateOffset(x0, v0, t1, t);
					assertTrue(val >= -1.0e-5f, "Overshoot below 0 detected at t=" + t + " (val=" + val + ") for x0=" + x0 + ", v0=" + v0);
					assertTrue(val <= x0 + 1.0e-5f, "Value exceeded x0 at t=" + t + " (val=" + val + ") for x0=" + x0 + ", v0=" + v0);
				}
			}
		}
	}

	@Test
	void bolloQuinticIsSymmetricAndNoOvershootForNegativeInitialOffset() {
		float duration = 0.16f;
		float x0 = -1.2f;
		float v0 = 18.0f; // moving toward 0 from negative side
		float t1 = PoseInertializer.effectiveDuration(x0, v0, duration);

		assertEquals(x0, PoseInertializer.evaluateOffset(x0, v0, t1, 0.0f), 1.0e-5f);
		assertEquals(v0, PoseInertializer.evaluateDerivative(x0, v0, t1, 0.0f), 1.0e-4f);
		assertEquals(0.0f, PoseInertializer.evaluateOffset(x0, v0, t1, t1), 1.0e-6f);
		assertEquals(0.0f, PoseInertializer.evaluateDerivative(x0, v0, t1, t1), 1.0e-6f);

		for (int i = 0; i <= 100; i++) {
			float t = (t1 * i) / 100.0f;
			float val = PoseInertializer.evaluateOffset(x0, v0, t1, t);
			assertTrue(val <= 1.0e-5f, "Negative-side overshoot above 0 detected: " + val);
			assertTrue(val >= x0 - 1.0e-5f, "Value dipped below x0: " + val);
		}
	}

	@Test
	void stateful36ChannelInertializerSmoothsPoseDiscontinuityToExactTarget() {
		PoseInertializer inertializer = new PoseInertializer();

		// Establish steady baseline pose across all 6 ModelParts
		for (int part = 0; part < PoseInertializer.PART_COUNT; part++) {
			int base = part * PoseInertializer.CHANNELS_PER_PART;
			inertializer.setPartTarget(base, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f);
		}
		inertializer.step(0.016f);
		assertFalse(inertializer.isActive());

		// Trigger transition to a dramatic new pose (e.g. SLIDE entry)
		inertializer.triggerTransition(0.16f);
		inertializer.setPartTarget(PoseInertializer.BODY, 0.0f, 10.0f, -2.0f, -0.78f, 0.0f, 0.14f);
		inertializer.setPartTarget(PoseInertializer.RIGHT_ARM, -1.0f, 10.0f, -1.5f, -1.2f, 0.0f, 0.4f);
		inertializer.setPartTarget(PoseInertializer.LEFT_LEG, 0.5f, 8.0f, -3.0f, -0.9f, 0.0f, 0.0f);

		// First frame after trigger: should stay close to old pose (no instant snap to 10.0f)
		inertializer.step(0.016f);
		assertTrue(inertializer.isActive());
		float bodyYFirst = inertializer.getOut(PoseInertializer.BODY + PoseInertializer.CH_Y);
		assertTrue(bodyYFirst > 0.0f && bodyYFirst < 2.5f, "First frame should ease smoothly from 0 toward 10, got " + bodyYFirst);

		// Step remaining duration (10 more frames * 0.016s = 0.176s > 0.16s)
		float prevBodyY = bodyYFirst;
		for (int frame = 0; frame < 10; frame++) {
			inertializer.step(0.016f);
			float curBodyY = inertializer.getOut(PoseInertializer.BODY + PoseInertializer.CH_Y);
			assertTrue(curBodyY >= prevBodyY - 1.0e-4f, "Body Y should progress monotonically without reverse kick");
			assertTrue(curBodyY <= 10.0f + 1.0e-4f, "Body Y must not overshoot target 10.0f");
			prevBodyY = curBodyY;
		}

		assertFalse(inertializer.isActive(), "Inertializer must deactivate once t >= duration");
		assertEquals(10.0f, inertializer.getOut(PoseInertializer.BODY + PoseInertializer.CH_Y), 1.0e-5f);
		assertEquals(-0.78f, inertializer.getOut(PoseInertializer.BODY + PoseInertializer.CH_XROT), 1.0e-5f);
		assertEquals(-1.2f, inertializer.getOut(PoseInertializer.RIGHT_ARM + PoseInertializer.CH_XROT), 1.0e-5f);
		assertEquals(-0.9f, inertializer.getOut(PoseInertializer.LEFT_LEG + PoseInertializer.CH_XROT), 1.0e-5f);
	}

	@Test
	void rotationalChannelTransitionFromTwoPiToZeroWrapsToZeroWithoutReverseSpin() {
		PoseInertializer inertializer = new PoseInertializer();
		float twoPi = (float) (Math.PI * 2.0);

		// End of a full 360-degree Parkour Roll: all xRot channels sit at +2*PI (~6.283 rad)
		for (int part = 0; part < PoseInertializer.PART_COUNT; part++) {
			int base = part * PoseInertializer.CHANNELS_PER_PART;
			inertializer.setPartTarget(base, 0.0f, 0.0f, 0.0f, twoPi, 0.0f, 0.0f);
		}
		inertializer.step(0.016f);
		inertializer.step(0.016f);

		// Roll finishes -> trigger inertializer transition back to 0.0 rad
		inertializer.triggerTransition(0.24f);
		for (int part = 0; part < PoseInertializer.PART_COUNT; part++) {
			int base = part * PoseInertializer.CHANNELS_PER_PART;
			inertializer.setPartTarget(base, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f);
		}

		// Shortest-angle wrap: wrapRadians(2*PI - 0.0) == 0.0 -> zero -360 degree reverse rewind!
		for (int frame = 0; frame < 16; frame++) {
			inertializer.step(0.016f);
			for (int part = 0; part < PoseInertializer.PART_COUNT; part++) {
				float xRot = inertializer.getOut(part * PoseInertializer.CHANNELS_PER_PART + PoseInertializer.CH_XROT);
				assertTrue(Math.abs(xRot) < 0.02f, "Expected zero reverse spin on part " + part + ", got " + xRot);
			}
		}
	}
}
