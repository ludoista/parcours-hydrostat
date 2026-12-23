package dev.ludoista.hydrostat.client.state;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.ludoista.hydrostat.client.config.HydrostatConfig;
import dev.ludoista.hydrostat.client.physics.math.MuscleJoint;
import java.lang.reflect.Field;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import org.junit.jupiter.api.Test;

class HydrostatEntityStateResetTest {
	@Test
	void allDeclaredMuscleJointFieldsAreRegistered() throws Exception {
		HydrostatEntityState state = new HydrostatEntityState();
		MuscleJoint[] registered = state.registeredJoints();
		int count = state.registeredJointCount();

		assertEquals(registered.length, count, "Expected all slots in allJoints to be filled");

		Set<MuscleJoint> registeredSet = Collections.newSetFromMap(new IdentityHashMap<>());
		for (int i = 0; i < count; i++) {
			assertNotNull(registered[i], "Registered MuscleJoint slot " + i + " must not be null");
			assertTrue(registeredSet.add(registered[i]), "Duplicate MuscleJoint registered at slot " + i);
		}

		int declaredCount = 0;
		for (Field field : HydrostatEntityState.class.getDeclaredFields()) {
			if (field.getType() == MuscleJoint.class) {
				declaredCount++;
				field.setAccessible(true);
				MuscleJoint instance = (MuscleJoint) field.get(state);
				assertNotNull(instance, "Declared MuscleJoint field " + field.getName() + " must not be null");
				assertTrue(
					registeredSet.contains(instance),
					"MuscleJoint field '" + field.getName() + "' was not created via registerJoint()"
				);
			}
		}

		assertEquals(declaredCount, count, "Registered joint count must match declared MuscleJoint fields");
	}

	@Test
	void teleportResetClearsAllJointsBaselinesSolvedLegsAndBakedDeltas() throws Exception {
		HydrostatEntityState state = new HydrostatEntityState();
		HydrostatConfig config = new HydrostatConfig();

		dirtyAllState(state, config);

		// Simulate non-Elytra teleport reset sequence + bakeDeltas(..., 0.0f)
		state.resetJointsAndPoseBaselines(false, 1.0f);
		state.resetPoseInertializer();
		state.bakeDeltas(config, 0.0f);

		for (MuscleJoint joint : state.registeredJoints()) {
			assertEquals(0.0f, joint.value(), 1.0e-6f, "Every MuscleJoint value must be zero after teleport reset");
			assertEquals(0.0f, joint.velocity(), 1.0e-6f, "Every MuscleJoint velocity must be zero after teleport reset");
		}

		assertEquals(0.0f, readFloatField(state, "currentHipStaticYPx"), 1.0e-6f);
		assertEquals(0.64f, readFloatField(state, "maxAllowedForwardPitch"), 1.0e-6f);
		assertEquals(-0.64f, readFloatField(state, "maxAllowedBackwardPitch"), 1.0e-6f);

		assertAllDeltasZero(state);

		// Verify PoseInertializer did not capture any stale pre-teleport pose into prevOut
		state.bakeDeltas(config, 0.016f);
		assertAllDeltasZero(state);
	}

	@Test
	void elytraFlightSnapshotPreservesWingsuitPostureWithoutResidualGroundState() throws Exception {
		HydrostatEntityState state = new HydrostatEntityState();
		HydrostatConfig config = new HydrostatConfig();

		dirtyAllState(state, config);

		// Simulate mid-flight Elytra snapshot reset sequence (chunk hitch, F5 toggle, or mid-flight /tp)
		state.resetJointsAndPoseBaselines(false, 1.0f);
		state.seedElytraFlightSnapshot(config, -20.0f, 0.0f);
		state.resetPoseInertializer();
		state.bakeDeltas(config, 0.0f);

		assertEquals(1.0f, state.smoothElytraBlend, 1.0e-5f);
		assertEquals(-70.0f, state.smoothElytraPitchDeg, 1.0e-4f);

		// Every single joint must have zero residual velocity
		for (MuscleJoint joint : state.registeredJoints()) {
			assertEquals(0.0f, joint.velocity(), 1.0e-6f, "No MuscleJoint may keep pre-reset velocity");
		}

		// Non-flight ground/landing/context/transition joints must be strictly zero
		String[] zeroedJointNames = {
			"torsoRoll", "torsoYawDrag", "headYawDrag", "armPitchInertia", "armRollInertia",
			"verticalSquash", "landingSquash", "landingLean", "landingArmBrace",
			"hipYOffset", "hipRoll",
			"rightArmProcXOff", "rightArmProcZOff", "leftArmProcXOff", "leftArmProcZOff",
			"contextTorsoXOff", "contextTorsoYOff", "contextTorsoZOff", "contextTorsoPitch", "contextTorsoRoll",
			"contextHeadPitch", "actionHeadRoll",
			"rightPoseTransX", "rightPoseTransY", "rightPoseTransZ",
			"leftPoseTransX", "leftPoseTransY", "leftPoseTransZ"
		};
		for (String name : zeroedJointNames) {
			MuscleJoint joint = readJointField(state, name);
			assertEquals(0.0f, joint.value(), 1.0e-6f, "Non-flight joint '" + name + "' must be zeroed");
		}

		// Steady-state wingsuit flight posture must be baked immediately (no 1-frame Vanilla plank pop)
		assertTrue(state.headXRot < -0.15f, "Expected head lifted into flight direction, got " + state.headXRot);
		assertTrue(state.rightArmXRot > 0.15f && state.leftArmXRot > 0.15f,
			"Expected swept-back wingsuit arms, got R=" + state.rightArmXRot + " L=" + state.leftArmXRot);
		assertTrue(state.rightArmZRot > 0.20f && state.leftArmZRot < -0.20f,
			"Expected wingsuit arm V-spread, got R=" + state.rightArmZRot + " L=" + state.leftArmZRot);
		assertTrue(state.rightLegXRot > 0.10f && state.leftLegXRot > 0.10f,
			"Expected streamlined wingsuit legs, got R=" + state.rightLegXRot + " L=" + state.leftLegXRot);
		assertTrue(Float.isFinite(state.bodyPoseQuat.w) && Math.abs(state.bodyPoseQuat.lengthSquared() - 1.0f) < 1.0e-4f);
	}

	private static void dirtyAllState(HydrostatEntityState state, HydrostatConfig config) throws Exception {
		for (MuscleJoint joint : state.registeredJoints()) {
			joint.addValue(0.35f);
			joint.addImpulse(5.0f);
		}
		writeFloatField(state, "currentHipStaticYPx", 1.75f);
		writeFloatField(state, "maxAllowedForwardPitch", 0.04f);
		writeFloatField(state, "maxAllowedBackwardPitch", -0.04f);
		writeFloatField(state, "lastSprintFactor", 1.0f);
		writeBooleanField(state, "lastIsCrouching", true);
		writeFloatField(state, "solvedRightLegXOff", 0.8f);
		writeFloatField(state, "solvedRightLegYOff", -1.4f);
		writeFloatField(state, "solvedRightLegZOff", -2.1f);
		writeFloatField(state, "solvedRightLegXRotDelta", 0.65f);
		writeFloatField(state, "solvedRightLegYRotDelta", 0.15f);
		writeFloatField(state, "solvedRightLegZRotDelta", 0.25f);
		writeFloatField(state, "solvedLeftLegXOff", -0.8f);
		writeFloatField(state, "solvedLeftLegYOff", -1.2f);
		writeFloatField(state, "solvedLeftLegZOff", 1.9f);
		writeFloatField(state, "solvedLeftLegXRotDelta", -0.60f);
		writeFloatField(state, "solvedLeftLegYRotDelta", -0.15f);
		writeFloatField(state, "solvedLeftLegZRotDelta", -0.25f);
		state.bakeDeltas(config, 0.016f);
	}

	private static void assertAllDeltasZero(HydrostatEntityState state) {
		assertEquals(0.0f, state.bodyXRot, 1.0e-6f);
		assertEquals(0.0f, state.bodyYRot, 1.0e-6f);
		assertEquals(0.0f, state.bodyZRot, 1.0e-6f);
		assertEquals(0.0f, state.bodyXOffset, 1.0e-6f);
		assertEquals(0.0f, state.bodyYOffset, 1.0e-6f);
		assertEquals(0.0f, state.bodyZOffset, 1.0e-6f);

		assertEquals(0.0f, state.headXRot, 1.0e-6f);
		assertEquals(0.0f, state.headYRot, 1.0e-6f);
		assertEquals(0.0f, state.headZRot, 1.0e-6f);
		assertEquals(0.0f, state.headXOffset, 1.0e-6f);
		assertEquals(0.0f, state.headYOffset, 1.0e-6f);
		assertEquals(0.0f, state.headZOffset, 1.0e-6f);

		assertEquals(0.0f, state.rightArmXRot, 1.0e-6f);
		assertEquals(0.0f, state.rightArmYRot, 1.0e-6f);
		assertEquals(0.0f, state.rightArmZRot, 1.0e-6f);
		assertEquals(0.0f, state.rightArmXOffset, 1.0e-6f);
		assertEquals(0.0f, state.rightArmYOffset, 1.0e-6f);
		assertEquals(0.0f, state.rightArmZOffset, 1.0e-6f);
		assertEquals(0.0f, state.rightArmPoseTransX, 1.0e-6f);
		assertEquals(0.0f, state.rightArmPoseTransY, 1.0e-6f);
		assertEquals(0.0f, state.rightArmPoseTransZ, 1.0e-6f);

		assertEquals(0.0f, state.leftArmXRot, 1.0e-6f);
		assertEquals(0.0f, state.leftArmYRot, 1.0e-6f);
		assertEquals(0.0f, state.leftArmZRot, 1.0e-6f);
		assertEquals(0.0f, state.leftArmXOffset, 1.0e-6f);
		assertEquals(0.0f, state.leftArmYOffset, 1.0e-6f);
		assertEquals(0.0f, state.leftArmZOffset, 1.0e-6f);
		assertEquals(0.0f, state.leftArmPoseTransX, 1.0e-6f);
		assertEquals(0.0f, state.leftArmPoseTransY, 1.0e-6f);
		assertEquals(0.0f, state.leftArmPoseTransZ, 1.0e-6f);

		assertEquals(0.0f, state.rightLegXOffset, 1.0e-6f);
		assertEquals(0.0f, state.rightLegYOffset, 1.0e-6f);
		assertEquals(0.0f, state.rightLegZOffset, 1.0e-6f);
		assertEquals(0.0f, state.rightLegXRot, 1.0e-6f);
		assertEquals(0.0f, state.rightLegYRot, 1.0e-6f);
		assertEquals(0.0f, state.rightLegZRot, 1.0e-6f);

		assertEquals(0.0f, state.leftLegXOffset, 1.0e-6f);
		assertEquals(0.0f, state.leftLegYOffset, 1.0e-6f);
		assertEquals(0.0f, state.leftLegZOffset, 1.0e-6f);
		assertEquals(0.0f, state.leftLegXRot, 1.0e-6f);
		assertEquals(0.0f, state.leftLegYRot, 1.0e-6f);
		assertEquals(0.0f, state.leftLegZRot, 1.0e-6f);

		assertEquals(0.0f, state.bodyPoseQuat.x, 1.0e-6f);
		assertEquals(0.0f, state.bodyPoseQuat.y, 1.0e-6f);
		assertEquals(0.0f, state.bodyPoseQuat.z, 1.0e-6f);
		assertEquals(1.0f, state.bodyPoseQuat.w, 1.0e-6f);
	}

	private static MuscleJoint readJointField(HydrostatEntityState state, String name) throws Exception {
		Field field = HydrostatEntityState.class.getDeclaredField(name);
		field.setAccessible(true);
		return (MuscleJoint) field.get(state);
	}

	private static float readFloatField(HydrostatEntityState state, String name) throws Exception {
		Field field = HydrostatEntityState.class.getDeclaredField(name);
		field.setAccessible(true);
		return field.getFloat(state);
	}

	private static void writeFloatField(HydrostatEntityState state, String name, float value) throws Exception {
		Field field = HydrostatEntityState.class.getDeclaredField(name);
		field.setAccessible(true);
		field.setFloat(state, value);
	}

	private static void writeBooleanField(HydrostatEntityState state, String name, boolean value) throws Exception {
		Field field = HydrostatEntityState.class.getDeclaredField(name);
		field.setAccessible(true);
		field.setBoolean(state, value);
	}
}
