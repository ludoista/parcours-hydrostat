package dev.ludoista.hydrostat.client.physics.locomotion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.util.Mth;
import org.junit.jupiter.api.Test;
import dev.ludoista.hydrostat.client.physics.probe.FootGroundProbe;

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

	@Test
	void tightSprintTurnReproducingCsvNeverLandsFeetBehindBodyOrDoubleSteps() {
		ProceduralFootStepper stepper = new ProceduralFootStepper(new FootGroundProbe());
		stepper.enableFlatGroundForTesting(0.0);

		double posX = 0.0;
		double posZ = 0.0;
		float speed = 7.25f;
		float velYawDeg = 0.0f;
		float turnRateDegPerSec = 270.0f;
		float bodyLagDeg = 22.0f;
		float dt = 0.010f;

		int rightLandings = 0;
		int leftLandings = 0;
		int lastLandedSide = 0; // +1 right, -1 left
		boolean rightTargetLocked = false;
		double lockedRightTx = 0.0;
		double lockedRightTz = 0.0;
		boolean leftTargetLocked = false;
		double lockedLeftTx = 0.0;
		double lockedLeftTz = 0.0;

		for (int frame = 0; frame < 200; frame++) {
			velYawDeg += turnRateDegPerSec * dt;
			float bodyRotDeg = velYawDeg - bodyLagDeg;
			float velYawRad = velYawDeg * (Mth.PI / 180.0f);
			float velX = -Mth.sin(velYawRad) * speed;
			float velZ = Mth.cos(velYawRad) * speed;
			if (frame > 0) {
				posX += velX * dt;
				posZ += velZ * dt;
			}

			// Include mild Flow speed oscillation (-2.5 b/s^2) as seen in the in-game CSV trace
			float tangentialAcc = (frame % 20 < 10) ? -2.5f : 1.0f;
			stepper.step(
				null, posX, 0.0, posZ, bodyRotDeg,
				velX, 0.0f, velZ, speed, tangentialAcc,
				true, false, true, false, 1.0f, 1.15f, 0.0f, dt
			);

			// Zero 0ms double-step invariant: a foot that just planted may never re-launch on the same frame
			assertFalse(stepper.rightJustPlanted && stepper.rightSwinging, "Right foot double-stepped on frame " + frame);
			assertFalse(stepper.leftJustPlanted && stepper.leftSwinging, "Left foot double-stepped on frame " + frame);

			// Final-descent target freeze invariant (progress >= 0.75 -> zero landing foot skating)
			if (stepper.rightSwinging && stepper.rightSwingProgress >= 0.75f) {
				if (!rightTargetLocked) {
					rightTargetLocked = true;
					lockedRightTx = stepper.rightTargetX();
					lockedRightTz = stepper.rightTargetZ();
				} else {
					assertEquals(lockedRightTx, stepper.rightTargetX(), 1.0e-6, "Right target drifted during final descent at frame " + frame);
					assertEquals(lockedRightTz, stepper.rightTargetZ(), 1.0e-6, "Right target drifted during final descent at frame " + frame);
				}
			} else {
				rightTargetLocked = false;
			}
			if (stepper.leftSwinging && stepper.leftSwingProgress >= 0.75f) {
				if (!leftTargetLocked) {
					leftTargetLocked = true;
					lockedLeftTx = stepper.leftTargetX();
					lockedLeftTz = stepper.leftTargetZ();
				} else {
					assertEquals(lockedLeftTx, stepper.leftTargetX(), 1.0e-6, "Left target drifted during final descent at frame " + frame);
					assertEquals(lockedLeftTz, stepper.leftTargetZ(), 1.0e-6, "Left target drifted during final descent at frame " + frame);
				}
			} else {
				leftTargetLocked = false;
			}

			// Skip the first 0.25s startup warmup while turn-rate estimator settles
			if (frame < 25) {
				continue;
			}

			float bodyYawRad = bodyRotDeg * (Mth.PI / 180.0f);
			float fwdX = -Mth.sin(bodyYawRad);
			float fwdZ = Mth.cos(bodyYawRad);
			float moveDirX = velX / speed;
			float moveDirZ = velZ / speed;
			float laneX = -moveDirZ;
			float laneZ = moveDirX;
			float bodyRightX = -Mth.cos(bodyYawRad);
			float bodyRightZ = -Mth.sin(bodyYawRad);
			if (laneX * bodyRightX + laneZ * bodyRightZ < 0.0f) {
				laneX = -laneX;
				laneZ = -laneZ;
			}

			if (stepper.rightJustPlanted) {
				rightLandings++;
				assertTrue(lastLandedSide != 1, "Right foot landed twice consecutively at frame " + frame);
				lastLandedSide = 1;
				double localFwd = (stepper.rightWorldX - posX) * fwdX + (stepper.rightWorldZ - posZ) * fwdZ;
				double rightLane = (stepper.rightWorldX - posX) * laneX + (stepper.rightWorldZ - posZ) * laneZ;
				assertTrue(localFwd >= 0.25, "Right foot landed behind/too close in sprint turn at frame " + frame + ": localFwd=" + localFwd);
				assertTrue(rightLane >= -0.05, "Right foot scissored across left lane at frame " + frame + ": rightLane=" + rightLane);
			}
			if (stepper.leftJustPlanted) {
				leftLandings++;
				assertTrue(lastLandedSide != -1, "Left foot landed twice consecutively at frame " + frame);
				lastLandedSide = -1;
				double localFwd = (stepper.leftWorldX - posX) * fwdX + (stepper.leftWorldZ - posZ) * fwdZ;
				double leftLane = (stepper.leftWorldX - posX) * laneX + (stepper.leftWorldZ - posZ) * laneZ;
				assertTrue(localFwd >= 0.25, "Left foot landed behind/too close in sprint turn at frame " + frame + ": localFwd=" + localFwd);
				assertTrue(leftLane <= 0.05, "Left foot scissored across right lane at frame " + frame + ": leftLane=" + leftLane);
			}
		}

		assertTrue(rightLandings >= 4 && leftLandings >= 4,
			"Expected steady alternating sprint turn steps, got R=" + rightLandings + " L=" + leftLandings);
	}

	@Test
	void tightWalkTurnPlacesFeetAheadWithoutFalseBraking() {
		ProceduralFootStepper stepper = new ProceduralFootStepper(new FootGroundProbe());
		stepper.enableFlatGroundForTesting(0.0);

		double posX = 0.0;
		double posZ = 0.0;
		float speed = 4.317f;
		float velYawDeg = 0.0f;
		float turnRateDegPerSec = 220.0f;
		float bodyLagDeg = 20.0f;
		float dt = 0.010f;

		int rightLandings = 0;
		int leftLandings = 0;
		int lastLandedSide = 0;

		for (int frame = 0; frame < 220; frame++) {
			velYawDeg += turnRateDegPerSec * dt;
			float bodyRotDeg = velYawDeg - bodyLagDeg;
			float velYawRad = velYawDeg * (Mth.PI / 180.0f);
			float velX = -Mth.sin(velYawRad) * speed;
			float velZ = Mth.cos(velYawRad) * speed;
			if (frame > 0) {
				posX += velX * dt;
				posZ += velZ * dt;
			}

			stepper.step(
				null, posX, 0.0, posZ, bodyRotDeg,
				velX, 0.0f, velZ, speed, 0.0f,
				true, false, true, false, 0.0f, 1.15f, 0.0f, dt
			);

			assertFalse(stepper.rightSwinging && stepper.leftSwinging, "Walk turn must not overlap both swings at frame " + frame);
			if (frame < 30) {
				continue;
			}

			float bodyYawRad = bodyRotDeg * (Mth.PI / 180.0f);
			float fwdX = -Mth.sin(bodyYawRad);
			float fwdZ = Mth.cos(bodyYawRad);

			if (stepper.rightJustPlanted) {
				rightLandings++;
				assertTrue(lastLandedSide != 1, "Right foot double-stepped in walk turn at frame " + frame);
				lastLandedSide = 1;
				double localFwd = (stepper.rightWorldX - posX) * fwdX + (stepper.rightWorldZ - posZ) * fwdZ;
				assertTrue(localFwd >= 0.18, "Right foot landed behind in walk turn at frame " + frame + ": localFwd=" + localFwd);
			}
			if (stepper.leftJustPlanted) {
				leftLandings++;
				assertTrue(lastLandedSide != -1, "Left foot double-stepped in walk turn at frame " + frame);
				lastLandedSide = -1;
				double localFwd = (stepper.leftWorldX - posX) * fwdX + (stepper.leftWorldZ - posZ) * fwdZ;
				assertTrue(localFwd >= 0.18, "Left foot landed behind in walk turn at frame " + frame + ": localFwd=" + localFwd);
			}
		}

		assertTrue(rightLandings >= 3 && leftLandings >= 3,
			"Expected steady alternating walk turn steps, got R=" + rightLandings + " L=" + leftLandings);
	}

	@Test
	void hardStopBrakingShortensLandingTargetCleanly() {
		ProceduralFootStepper stepper = new ProceduralFootStepper(new FootGroundProbe());
		stepper.enableFlatGroundForTesting(0.0);

		double posZ = 0.0;
		float speed = 5.6f;
		float dt = 0.010f;

		// Run straight along +Z (bodyRotDeg = 0) for 0.5s
		for (int frame = 0; frame < 50; frame++) {
			if (frame > 0) {
				posZ += speed * dt;
			}
			stepper.step(
				null, 0.0, 0.0, posZ, 0.0f,
				0.0f, 0.0f, speed, speed, 0.0f,
				true, false, true, false, 1.0f, 1.15f, 0.0f, dt
			);
		}

		// Hard stop braking (-18 b/s^2) down to 0
		for (int frame = 0; frame < 60; frame++) {
			float prevSpeed = speed;
			speed = Math.max(0.0f, speed - 18.0f * dt);
			float tangAcc = (speed - prevSpeed) / dt;
			posZ += speed * dt;
			float sprintBlend = Mth.clamp((speed - 4.55f) / 0.95f, 0.0f, 1.0f);
			stepper.step(
				null, 0.0, 0.0, posZ, 0.0f,
				0.0f, 0.0f, speed, speed, tangAcc,
				true, false, true, false, sprintBlend, 1.15f, 0.0f, dt
			);
		}

		double rightDist = Math.hypot(stepper.rightWorldX, stepper.rightWorldZ - posZ);
		double leftDist = Math.hypot(stepper.leftWorldX, stepper.leftWorldZ - posZ);
		assertTrue(rightDist <= 0.45, "Right foot overshot after hard stop braking: dist=" + rightDist);
		assertTrue(leftDist <= 0.45, "Left foot overshot after hard stop braking: dist=" + leftDist);
	}

	@Test
	void lateralStrafePreservesFrontBackCrossoverLanesWithoutOverlap() {
		ProceduralFootStepper stepper = new ProceduralFootStepper(new FootGroundProbe());
		stepper.enableFlatGroundForTesting(0.0);

		double posX = 0.0;
		float speed = 4.3f;
		float dt = 0.010f;
		int landings = 0;

		// Strafe purely along +X while facing +Z (bodyRotDeg = 0)
		for (int frame = 0; frame < 150; frame++) {
			if (frame > 0) {
				posX += speed * dt;
			}
			stepper.step(
				null, posX, 0.0, 0.0, 0.0f,
				speed, 0.0f, 0.0f, speed, 0.0f,
				true, false, true, false, 0.0f, 1.15f, 0.0f, dt
			);

			assertFalse(stepper.rightSwinging && stepper.leftSwinging, "Lateral strafe must never overlap swings at frame " + frame);
			if (frame >= 25 && (stepper.rightJustPlanted || stepper.leftJustPlanted)) {
				landings++;
				if (stepper.strafeRightInFront) {
					assertTrue(stepper.rightWorldZ > stepper.leftWorldZ + 0.05,
						"Expected right foot in front strafe lane at frame " + frame);
				} else {
					assertTrue(stepper.leftWorldZ > stepper.rightWorldZ + 0.05,
						"Expected left foot in front strafe lane at frame " + frame);
				}
			}
		}

		assertTrue(landings >= 4, "Expected repeated lateral strafe steps, got " + landings);
	}
}
