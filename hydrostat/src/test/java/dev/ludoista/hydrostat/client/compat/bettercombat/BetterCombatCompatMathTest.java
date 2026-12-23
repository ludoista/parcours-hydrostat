package dev.ludoista.hydrostat.client.compat.bettercombat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.ludoista.hydrostat.client.physics.locomotion.GroundedGaitChoreographer;
import net.minecraft.util.Mth;
import org.junit.jupiter.api.Test;

class BetterCombatCompatMathTest {
	private static final float MAX_OFFSET_PX = 4.0f;
	private static final float SHOULDER_X_PX = 5.0f;
	private static final float SHOULDER_Y_PX = 2.0f;

	@Test
	void boneMaskLawDrivesProceduralAndVanillaCancelToZeroAtFullOwnership() {
		float[] sampleValues = {-1.4f, -0.5f, 0.0f, 0.75f, 1.8f};
		for (float val : sampleValues) {
			assertEquals(val, BetterCombatBlendMath.applyBoneMask(val, 0.0f), 1.0e-6f);
			assertEquals(val * 0.5f, BetterCombatBlendMath.applyBoneMask(val, 0.5f), 1.0e-6f);
			assertEquals(0.0f, BetterCombatBlendMath.applyBoneMask(val, 1.0f), 1.0e-6f);
			assertEquals(0.0f, BetterCombatBlendMath.applyBoneMask(val, 1.5f), 1.0e-6f);

			assertEquals(val, BetterCombatBlendMath.applyVanillaCancelMask(val, 0.0f), 1.0e-6f);
			assertEquals(val * 0.25f, BetterCombatBlendMath.applyVanillaCancelMask(val, 0.75f), 1.0e-6f);
			assertEquals(0.0f, BetterCombatBlendMath.applyVanillaCancelMask(val, 1.0f), 1.0e-6f);
			assertEquals(0.0f, BetterCombatBlendMath.applyVanillaCancelMask(val, 2.0f), 1.0e-6f);
		}

		// NaN external weight safely treated as 0.0f (no NaN propagation)
		assertEquals(1.0f, BetterCombatBlendMath.applyBoneMask(1.0f, Float.NaN), 1.0e-6f);
		assertEquals(1.0f, BetterCombatBlendMath.applyVanillaCancelMask(1.0f, Float.NaN), 1.0e-6f);
	}

	@Test
	void twoHandedGripPreservesExactRelativeDistanceBetweenArmsUnderTorsoRotations() {
		float[] bXRots = {-0.45f, 0.0f, 0.52f};
		float[] bYRots = {-0.48f, 0.0f, 0.48f};
		float[] bZRots = {-0.38f, 0.0f, 0.38f};
		float bXOff = 0.85f;
		float bYOff = 1.65f;
		float bZOff = -1.10f;

		for (float bXRot : bXRots) {
			for (float bYRot : bYRots) {
				for (float bZRot : bZRots) {
					float sinX = Mth.sin(bXRot);
					float cosX = Mth.cos(bXRot);
					float sinY = Mth.sin(bYRot);
					float cosY = Mth.cos(bYRot);
					float sinZ = Mth.sin(bZRot);
					float cosZ = Mth.cos(bZRot);

					float rShDx = GroundedGaitChoreographer.shoulderDeltaX(-SHOULDER_X_PX, SHOULDER_Y_PX, sinX, cosX, sinY, cosY, sinZ, cosZ);
					float rShDy = GroundedGaitChoreographer.shoulderDeltaY(-SHOULDER_X_PX, SHOULDER_Y_PX, sinX, cosX, sinY, cosY, sinZ, cosZ);
					float rShDz = GroundedGaitChoreographer.shoulderDeltaZ(-SHOULDER_X_PX, SHOULDER_Y_PX, sinX, sinY, cosY);

					float lShDx = GroundedGaitChoreographer.shoulderDeltaX(SHOULDER_X_PX, SHOULDER_Y_PX, sinX, cosX, sinY, cosY, sinZ, cosZ);
					float lShDy = GroundedGaitChoreographer.shoulderDeltaY(SHOULDER_X_PX, SHOULDER_Y_PX, sinX, cosX, sinY, cosY, sinZ, cosZ);
					float lShDz = GroundedGaitChoreographer.shoulderDeltaZ(SHOULDER_X_PX, SHOULDER_Y_PX, sinX, sinY, cosY);

					// Full 2H grip (twoHandedPoseBlend == 1.0f, both arms under BC ownership -> armFreeWeight == 0.0f)
					float rX = BetterCombatBlendMath.bakeShoulderOffsetX(bXOff, rShDx, 1.2f, 0.0f, 1.0f, MAX_OFFSET_PX);
					float rY = BetterCombatBlendMath.bakeShoulderOffsetY(bYOff, rShDy, 1.0f, MAX_OFFSET_PX);
					float rZ = BetterCombatBlendMath.bakeShoulderOffsetZ(bZOff, rShDz, -1.5f, 0.0f, 1.0f, MAX_OFFSET_PX);

					float lX = BetterCombatBlendMath.bakeShoulderOffsetX(bXOff, lShDx, -1.2f, 0.0f, 1.0f, MAX_OFFSET_PX);
					float lY = BetterCombatBlendMath.bakeShoulderOffsetY(bYOff, lShDy, 1.0f, MAX_OFFSET_PX);
					float lZ = BetterCombatBlendMath.bakeShoulderOffsetZ(bZOff, lShDz, 1.5f, 0.0f, 1.0f, MAX_OFFSET_PX);

					// Both shoulders receive identical rigid translation; relative distance stays strictly 10.0f px
					assertEquals(rX, lX, 1.0e-6f);
					assertEquals(rY, lY, 1.0e-6f);
					assertEquals(rZ, lZ, 1.0e-6f);

					float dx = (SHOULDER_X_PX + lX) - (-SHOULDER_X_PX + rX);
					float dy = (SHOULDER_Y_PX + lY) - (SHOULDER_Y_PX + rY);
					float dz = lZ - rZ;
					float dist = Mth.sqrt(dx * dx + dy * dy + dz * dz);
					assertEquals(2.0f * SHOULDER_X_PX, dist, 1.0e-5f);

					// Hitbox sacred cap <= 4.0f px
					assertTrue(Math.abs(rX) <= MAX_OFFSET_PX);
					assertTrue(Math.abs(rY) <= MAX_OFFSET_PX);
					assertTrue(Math.abs(rZ) <= MAX_OFFSET_PX);
				}
			}
		}

		assertEquals(0.0f, BetterCombatBlendMath.twoHandedRotInheritance(1.0f), 1.0e-6f);
		assertEquals(1.0f, BetterCombatBlendMath.twoHandedRotInheritance(0.0f), 1.0e-6f);
	}

	@Test
	void weaponMassScalesMonotonicallyFromLightOneHandedToHeavyTwoHanded() {
		float daggerMass = BetterCombatBlendMath.inferWeaponMass(false, 0.25f, 0.35f);
		float swordMass = BetterCombatBlendMath.inferWeaponMass(false, 0.55f, 0.50f);
		float claymoreMass = BetterCombatBlendMath.inferWeaponMass(true, 0.90f, 0.60f);

		assertTrue(Float.isFinite(daggerMass) && daggerMass >= 0.35f);
		assertTrue(daggerMass < swordMass, "Dagger should be lighter than sword");
		assertTrue(swordMass < claymoreMass, "Sword should be lighter than 2H claymore");
		assertTrue(claymoreMass <= 1.85f);
	}
}
