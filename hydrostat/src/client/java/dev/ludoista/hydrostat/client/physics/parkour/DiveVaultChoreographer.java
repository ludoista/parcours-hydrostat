package dev.ludoista.hydrostat.client.physics.parkour;

import dev.ludoista.hydrostat.client.physics.CriticallyDampedSpring;
import dev.ludoista.hydrostat.client.physics.HydrostatMath;
import dev.ludoista.hydrostat.client.physics.ParkourReactiveSolver;
import net.minecraft.util.Mth;

/**
 * Zero-allocation 6-part biomechanical choreographer for precision 1-block window Dive-Vault ({@code DIVE_VAULT}).
 * Keeps the entire body horizontalized inside {@code Posture.COMPACT} ({@code 0.6 x 0.85}) without clipping
 * the overhead lintel, extends legs straight behind the waist, and transitions arms from sill-skim to a
 * diagonal Dive Roll reception triangle.
 */
public final class DiveVaultChoreographer {
	public static final int MODE_DIVE_VAULT = 8;
	public static final int FLAG_DIVE_SKIM = 1 << 4;
	public static final float DIVE_DURATION_SEC = 0.40f;

	private static final float DIVE_ENTER_OMEGA = 44.0f;
	private static final float DIVE_EXIT_OMEGA = 32.0f;
	private static final float VANILLA_CROUCH_BODY_XROT = 0.50f;
	private static final float VANILLA_CROUCH_ARM_XROT = 0.40f;
	private static final float VANILLA_CROUCH_BODY_Y = 3.2f;
	private static final float VANILLA_CROUCH_HEAD_EXTRA_Y = 1.0f;
	private static final float VANILLA_CROUCH_LEG_Z = 4.0f;

	private boolean active;
	private boolean prevActive;
	private boolean transitionTriggered;
	private int dominantSide = 1;
	private float progress;
	private boolean skimFlight;

	private final CriticallyDampedSpring weightSpring = new CriticallyDampedSpring();

	public void submit(boolean active, int flags, float progressParam, float dominantSideParam) {
		this.active = active;
		if (active) {
			this.dominantSide = dominantSideParam < 0.0f ? -1 : 1;
			this.skimFlight = (flags & FLAG_DIVE_SKIM) != 0;
			if (this.skimFlight) {
				this.progress = 1.0f;
			} else if (Float.isFinite(progressParam) && progressParam >= 0.0f) {
				float clamped = HydrostatMath.clampFiniteZero(progressParam, 0.0f, 1.0f);
				if (!this.prevActive || clamped > this.progress || Math.abs(clamped - this.progress) > 0.22f) {
					this.progress = clamped;
				}
			}
		} else {
			this.skimFlight = false;
		}
	}

	public void clear() {
		if (this.active) {
			this.transitionTriggered = true;
		}
		this.active = false;
		this.skimFlight = false;
	}

	public void step(float dt, boolean bypassed) {
		if (bypassed) {
			clear();
		}
		if (this.active != this.prevActive) {
			if (this.active) {
				this.weightSpring.snap(1.0f);
				this.transitionTriggered = false;
				if (!this.skimFlight) {
					this.progress = 0.0f;
				}
			} else {
				this.transitionTriggered = true;
			}
			this.prevActive = this.active;
		}
		if (dt <= 0.0f) {
			return;
		}
		float targetW = this.active ? 1.0f : 0.0f;
		this.weightSpring.stepWithSnap(
			targetW, this.active ? DIVE_ENTER_OMEGA : DIVE_EXIT_OMEGA, dt, 0.003f, 0.01f
		);
		if (this.active && !this.skimFlight) {
			this.progress = HydrostatMath.clampFiniteZero(this.progress + dt / DIVE_DURATION_SEC, 0.0f, 1.0f);
		}
	}

	public boolean consumeTransitionTriggered() {
		boolean triggered = this.transitionTriggered;
		this.transitionTriggered = false;
		return triggered;
	}

	public boolean isActive() {
		return this.active;
	}

	public float getWeight() {
		return HydrostatMath.clampFiniteZero(this.weightSpring.value, 0.0f, 1.0f);
	}

	public float getProgress() {
		return this.progress;
	}

	/** Coupled 6-part horizontal torpedo kinematics inside the 1-block window. */
	public void applyTo(
		ParkourReactiveSolver out,
		boolean isCrouching,
		boolean rightDominant,
		float vanillaHeadXRad,
		float vanillaHeadYRad
	) {
		applyTo(out, isCrouching, rightDominant, vanillaHeadXRad, vanillaHeadYRad, 0.0f, 0.0f, 0.0f, 0.0f);
	}

	/** Coupled 6-part horizontal torpedo kinematics inside the 1-block window. */
	public void applyTo(
		ParkourReactiveSolver out,
		boolean isCrouching,
		boolean rightDominant,
		float vanillaHeadXRad,
		float vanillaHeadYRad,
		float vanillaRightArmXRot,
		float vanillaLeftArmXRot,
		float vanillaRightLegXRot,
		float vanillaLeftLegXRot
	) {
		float w = getWeight();
		if (w <= 0.004f) {
			return;
		}

		float u = HydrostatMath.clampFiniteZero(this.progress, 0.0f, 1.0f);
		float rollPrep = this.skimFlight ? 1.0f : HydrostatMath.clampFiniteZero((u - 0.50f) * 2.0f, 0.0f, 1.0f);
		float crouch = isCrouching ? 1.0f : 0.0f;
		float side = (this.dominantSide != 0 ? this.dominantSide : (rightDominant ? 1 : -1));

		// 1. Horizontalized torso: interpolate bodyY from +15.5px at sill apex to +19.2px on traversal
		float bXRot = Mth.lerp(u, 1.32f, 1.46f);
		float bYRot = side * Mth.lerp(rollPrep, 0.06f, 0.12f);
		float bZRot = -side * Mth.lerp(rollPrep, 0.08f, 0.18f);
		float bodyY = Mth.lerp(u, 15.5f, 19.2f);
		float bodyZ = -6.0f;

		out.bodyXRot = (bXRot - VANILLA_CROUCH_BODY_XROT * crouch) * w;
		out.bodyYRot = bYRot * w;
		out.bodyZRot = bZRot * w;
		out.bodyXOffsetPx = 0.0f;
		out.bodyYOffsetPx = (bodyY - VANILLA_CROUCH_BODY_Y * crouch) * w;
		out.bodyZOffsetPx = bodyZ * w;

		// 2. Head pinned to neck looking forward through the 1-block window
		out.headXRot = (-0.28f - vanillaHeadXRad * 0.35f) * w;
		out.headYRot = (-vanillaHeadYRad * 0.35f - side * 0.10f * rollPrep) * w;
		out.headZRot = (-bZRot * 0.5f) * w;
		out.headXOffsetPx = out.bodyXOffsetPx;
		out.headYOffsetPx = (bodyY - (VANILLA_CROUCH_BODY_Y + VANILLA_CROUCH_HEAD_EXTRA_Y) * crouch) * w;
		out.headZOffsetPx = out.bodyZOffsetPx;

		// 3. Legs pinned to rotated waist & extended straight back, canceling Vanilla pendulum
		float cosBX = Mth.cos(bXRot);
		float sinBX = Mth.sin(bXRot);
		float waistY = bodyY + 12.0f * cosBX;
		float waistZ = bodyZ + 12.0f * sinBX;
		float leadLegX = Mth.lerp(rollPrep, 1.44f, 1.28f);
		float trailLegX = Mth.lerp(rollPrep, 1.40f, 1.20f);
		out.rightLegXRot = ((side > 0.0f ? leadLegX : trailLegX) - vanillaRightLegXRot) * w;
		out.leftLegXRot = ((side > 0.0f ? trailLegX : leadLegX) - vanillaLeftLegXRot) * w;
		out.rightLegYRot = 0.0f;
		out.leftLegYRot = 0.0f;
		out.rightLegZRot = 0.10f * w;
		out.leftLegZRot = -0.10f * w;
		out.rightLegXOffsetPx = 0.0f;
		out.leftLegXOffsetPx = 0.0f;
		out.rightLegYOffsetPx = (waistY - 12.0f) * w;
		out.leftLegYOffsetPx = (waistY - 12.0f) * w;
		out.rightLegZOffsetPx = (waistZ - VANILLA_CROUCH_LEG_Z * crouch) * w;
		out.leftLegZOffsetPx = (waistZ - VANILLA_CROUCH_LEG_Z * crouch) * w;
		out.legOverrideWeight = w;

		// 4. Arms attached to rotated shoulders: sill-skim into diagonal Dive Roll reception triangle
		float shModelY = bodyY + 2.0f * cosBX;
		float shModelZ = bodyZ + 2.0f * sinBX;
		float rightArmX;
		float leftArmX;
		float rightArmZ;
		float leftArmZ;
		if (u < 0.50f) {
			float skimT = u * 2.0f;
			float baseArmX = Mth.lerp(skimT, -1.52f, -1.42f);
			rightArmX = baseArmX - 0.05f * side;
			leftArmX = baseArmX + 0.05f * side;
			rightArmZ = -0.18f;
			leftArmZ = 0.18f;
		} else {
			float prepT = (u - 0.50f) * 2.0f;
			float smoothPrep = prepT * prepT * (3.0f - 2.0f * prepT);
			float leadArmX = Mth.lerp(smoothPrep, -1.42f, -1.24f);
			float supportArmX = Mth.lerp(smoothPrep, -1.42f, -1.02f);
			rightArmX = side > 0.0f ? leadArmX : supportArmX;
			leftArmX = side > 0.0f ? supportArmX : leadArmX;
			rightArmZ = Mth.lerp(smoothPrep, -0.18f, 0.24f);
			leftArmZ = Mth.lerp(smoothPrep, 0.18f, -0.24f);
		}
		out.rightArmXOffsetPx = 0.0f;
		out.leftArmXOffsetPx = 0.0f;
		out.rightArmYOffsetPx = (shModelY - 2.0f - VANILLA_CROUCH_BODY_Y * crouch) * w;
		out.leftArmYOffsetPx = (shModelY - 2.0f - VANILLA_CROUCH_BODY_Y * crouch) * w;
		out.rightArmZOffsetPx = shModelZ * w;
		out.leftArmZOffsetPx = shModelZ * w;
		out.rightArmXRot = (rightArmX - vanillaRightArmXRot - VANILLA_CROUCH_ARM_XROT * crouch) * w;
		out.leftArmXRot = (leftArmX - vanillaLeftArmXRot - VANILLA_CROUCH_ARM_XROT * crouch) * w;
		out.rightArmZRot = rightArmZ * w;
		out.leftArmZRot = leftArmZ * w;
		out.rightArmOverrideWeight = w;
		out.leftArmOverrideWeight = w;
		out.hasExplicitArmOffsets = true;
		out.preCancelledVanilla = true;
	}

	public void reset() {
		this.active = false;
		this.prevActive = false;
		this.transitionTriggered = false;
		this.dominantSide = 1;
		this.progress = 0.0f;
		this.skimFlight = false;
		this.weightSpring.reset();
	}
}
