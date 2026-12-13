package dev.ludoista.hydrostat.client.physics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ProceduralFootStepperTest {
	@Test
	void swingCurvesAreStrictlyMonotonicWithExactEndpoints() {
		float[] snappinessValues = {0.5f, 1.15f, 2.0f};
		for (float snap : snappinessValues) {
			assertEquals(0.0f, ProceduralFootStepper.sculptSwingProgress(0.0f, snap), 1.0e-6f);
			assertEquals(1.0f, ProceduralFootStepper.sculptSwingProgress(1.0f, snap), 1.0e-6f);
			assertEquals(0.0f, ProceduralFootStepper.sculptSwingArc(0.0f, snap), 1.0e-5f);
			assertEquals(0.0f, ProceduralFootStepper.sculptSwingArc(1.0f, snap), 1.0e-5f);

			float prev = -1.0f;
			for (int i = 0; i <= 100; i++) {
				float t = i / 100.0f;
				float s = ProceduralFootStepper.sculptSwingProgress(t, snap);
				assertTrue(s >= prev, "sculptSwingProgress decreased at t=" + t + ", snap=" + snap);
				prev = s;
			}
		}
	}
}
