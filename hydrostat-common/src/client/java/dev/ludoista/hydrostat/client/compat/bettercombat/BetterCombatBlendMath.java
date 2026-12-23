package dev.ludoista.hydrostat.client.compat.bettercombat;

import dev.ludoista.hydrostat.client.physics.math.HydrostatMath;

import dev.ludoista.hydrostat.client.physics.locomotion.GroundedGaitChoreographer;

/**
 * Pure, zero-allocation math helpers for Better Combat bone masking, two-handed grip invariance,
 * and metadata-driven combat follow-through impulses. Isolated for direct unit testing.
 */
public final class BetterCombatBlendMath {
	private BetterCombatBlendMath() {
	}

	/**
	 * Universal additive-pipeline mask law: attenuates a procedural contribution by {@code (1 - w)}
	 * so full external bone ownership ({@code w == 1.0f}) drives Hydrostat's contribution strictly to {@code 0}.
	 */
	public static float applyBoneMask(float proceduralValue, float externalWeight) {
		float free = 1.0f - clamp01(externalWeight);
		return proceduralValue * free;
	}

	/**
	 * Universal Vanilla-cancellation mask law: attenuates Vanilla walk-cycle cancellation factors
	 * by {@code (1 - w)} so an externally driven bone never receives inverted phantom walk swing.
	 */
	public static float applyVanillaCancelMask(float vanillaCancelFactor, float externalWeight) {
		return applyBoneMask(vanillaCancelFactor, externalWeight);
	}

	/**
	 * Computes the rotational inheritance factor for two-handed grips: {@code 1.0f} when free,
	 * {@code 0.0f} when fully in a two-handed pose or attack.
	 */
	public static float twoHandedRotInheritance(float twoHandedPoseBlend) {
		return 1.0f - clamp01(twoHandedPoseBlend);
	}

	/**
	 * Computes a shoulder's final X offset in {@code bakeDeltas}, zeroing rotational torso inheritance
	 * proportionally to {@code twoHandedPoseBlend} while keeping rigid translation {@code bXOff} intact.
	 */
	public static float bakeShoulderOffsetX(
		float bXOff,
		float shoulderRotDx,
		float procArmXOff,
		float armFreeWeight,
		float twoHandedPoseBlend,
		float maxOffsetPx
	) {
		return bakeShoulderOffset(bXOff, shoulderRotDx, procArmXOff, armFreeWeight, twoHandedPoseBlend, maxOffsetPx);
	}

	/**
	 * Computes a shoulder's final Y offset in {@code bakeDeltas}, zeroing rotational torso inheritance
	 * proportionally to {@code twoHandedPoseBlend} while keeping rigid translation {@code bYOff} intact.
	 */
	public static float bakeShoulderOffsetY(
		float bYOff,
		float shoulderRotDy,
		float twoHandedPoseBlend,
		float maxOffsetPx
	) {
		return bakeShoulderOffset(bYOff, shoulderRotDy, 0.0f, 0.0f, twoHandedPoseBlend, maxOffsetPx);
	}

	/**
	 * Computes a shoulder's final Z offset in {@code bakeDeltas}, zeroing rotational torso inheritance
	 * proportionally to {@code twoHandedPoseBlend} while keeping rigid translation {@code bZOff} intact.
	 */
	public static float bakeShoulderOffsetZ(
		float bZOff,
		float shoulderRotDz,
		float procArmZOff,
		float armFreeWeight,
		float twoHandedPoseBlend,
		float maxOffsetPx
	) {
		return bakeShoulderOffset(bZOff, shoulderRotDz, procArmZOff, armFreeWeight, twoHandedPoseBlend, maxOffsetPx);
	}

	private static float bakeShoulderOffset(
		float bodyOff,
		float shoulderRotDelta,
		float procArmOff,
		float armFreeWeight,
		float twoHandedPoseBlend,
		float maxOffsetPx
	) {
		float rotInherit = twoHandedRotInheritance(twoHandedPoseBlend);
		float raw = bodyOff + shoulderRotDelta * rotInherit + procArmOff * clamp01(armFreeWeight);
		return GroundedGaitChoreographer.softClamp(raw, maxOffsetPx);
	}

	/**
	 * Infers weapon physical "mass" from Better Combat metadata so fast 1H daggers stay crisp/dry
	 * while heavy 2H claymores/halberds/hammers carry visible follow-through weight.
	 */
	public static float inferWeaponMass(boolean isTwoHanded, float attackDurationSec, float upswingRate) {
		float base = isTwoHanded ? 1.15f : 0.55f;
		float durFactor = clamp(attackDurationSec / 0.55f, 0.55f, 1.65f);
		float upFactor = 0.75f + 0.50f * clamp(upswingRate, 0.10f, 0.90f);
		return clamp(base * durFactor * upFactor, 0.35f, 1.85f);
	}

	private static float clamp01(float value) {
		if (!Float.isFinite(value) || value <= 0.0f) {
			return 0.0f;
		}
		return Math.min(value, 1.0f);
	}

	private static float clamp(float value, float min, float max) {
		return HydrostatMath.clampFiniteMin(value, min, max);
	}
}
