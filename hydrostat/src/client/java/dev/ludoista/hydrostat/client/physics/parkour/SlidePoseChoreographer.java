package dev.ludoista.hydrostat.client.physics.parkour;

import dev.ludoista.hydrostat.client.physics.CriticallyDampedSpring;
import dev.ludoista.hydrostat.client.physics.HydrostatMath;
import dev.ludoista.hydrostat.client.physics.ParkourReactiveSolver;

/**
 * Zero-allocation biomechanical choreographer for the grounded Figure-4 Baseball Slide pose.
 * Respects anatomical laterality ({@code mainArm}): the non-dominant side forms the ground-contact
 * base (Figure-4 tucked leg crossing inward beneath the lead knee + non-dominant hand bracing on the
 * slope via analytic 1-bone IK), while the dominant side leads forward (extended lead leg + dominant
 * arm projected in front of the chest). Solves exact ZYX waist coupling and lifts the head above the
 * reclined collar edge so the chin never sinks into the torso.
 */
public final class SlidePoseChoreographer {
	public static final int FLAG_DOWNHILL = 1 << 0;
	public static final int FLAG_LEFT_TUCK = 1 << 1;

	private static final float LEG_ENTER_OMEGA = 15.5f;
	private static final float LEG_EXIT_OMEGA = 11.5f;
	private static final float TORSO_ENTER_OMEGA = 12.0f;
	private static final float TORSO_EXIT_OMEGA = 10.5f;
	private static final float ENV_SMOOTH_RATE = 14.0f;

	// Exact Vanilla HumanoidModel#setupAnim crouching + AvatarRenderer#getRenderOffset constants (26.3 bytecode)
	private static final float VANILLA_CROUCH_BODY_XROT = 0.50f;
	private static final float VANILLA_CROUCH_ARM_XROT = 0.40f;
	private static final float VANILLA_CROUCH_LEG_Z = 4.0f;
	private static final float VANILLA_CROUCH_BODY_Y = 3.2f;
	private static final float VANILLA_CROUCH_HEAD_EXTRA_Y = 1.0f; // head.y (+4.2) - body.y (+3.2)
	private static final float STANDING_FLOOR_Y_PX = 24.0f;
	private static final float CROUCH_RENDER_SHIFT_PX = 2.0f;

	private boolean active;
	private boolean prevActive;
	private int tuckSide = -1;
	private float targetSlopePitch;
	private float smoothSlopePitch;
	private float targetFrontRelY;
	private float targetBackRelY;
	private float smoothFrontRelY;
	private float smoothBackRelY;
	private float targetCeilingClearance = 10.0f;
	private float smoothTightCeiling;
	private float smoothSpeedNorm;

	private final CriticallyDampedSpring legSpring = new CriticallyDampedSpring();
	private final CriticallyDampedSpring torsoSpring = new CriticallyDampedSpring();
	private boolean transitionTriggered;

	public void submit(boolean slideActive, float slopePitchRad, float tuckParam, int flags) {
		this.active = slideActive;
		if (slideActive) {
			if (Math.abs(tuckParam) > 0.1f) {
				this.tuckSide = tuckParam < 0.0f ? -1 : 1;
			} else {
				this.tuckSide = (flags & FLAG_LEFT_TUCK) != 0 ? -1 : 1;
			}
			this.targetSlopePitch = HydrostatMath.clampFiniteZero(slopePitchRad, -0.45f, 0.65f);
		} else {
			this.targetSlopePitch = 0.0f;
		}
	}

	public void submitEnvironment(float frontRelY, float backRelY, float ceilingClearanceBlocks) {
		this.targetFrontRelY = HydrostatMath.clampFiniteZero(frontRelY, -0.75f, 0.45f);
		this.targetBackRelY = HydrostatMath.clampFiniteZero(backRelY, -0.75f, 0.45f);
		this.targetCeilingClearance = Float.isFinite(ceilingClearanceBlocks)
			? HydrostatMath.clampFiniteZero(ceilingClearanceBlocks, 0.70f, 10.0f)
			: 10.0f;
	}

	public void clear() {
		this.active = false;
		this.targetSlopePitch = 0.0f;
		this.targetFrontRelY = 0.0f;
		this.targetBackRelY = 0.0f;
		this.targetCeilingClearance = 10.0f;
	}

	public void step(float dt, boolean bypassed, float velForward) {
		if (bypassed) {
			clear();
		}
		if (this.active != this.prevActive) {
			this.transitionTriggered = true;
			this.prevActive = this.active;
		}

		if (dt > 0.0f) {
			float targetW = this.active ? 1.0f : 0.0f;
			this.legSpring.stepWithSnap(targetW, this.active ? LEG_ENTER_OMEGA : LEG_EXIT_OMEGA, dt, 0.003f, 0.01f);
			this.torsoSpring.stepWithSnap(targetW, this.active ? TORSO_ENTER_OMEGA : TORSO_EXIT_OMEGA, dt, 0.003f, 0.01f);

			float envAlpha = HydrostatMath.clampFiniteZero(dt * ENV_SMOOTH_RATE, 0.0f, 1.0f);
			this.smoothSlopePitch += (this.targetSlopePitch - this.smoothSlopePitch) * envAlpha;
			this.smoothFrontRelY += (this.targetFrontRelY - this.smoothFrontRelY) * envAlpha;
			this.smoothBackRelY += (this.targetBackRelY - this.smoothBackRelY) * envAlpha;

			float tightTarget = this.active ? HydrostatMath.smoothstep(1.65f, 0.95f, this.targetCeilingClearance) : 0.0f;
			this.smoothTightCeiling += (tightTarget - this.smoothTightCeiling) * envAlpha;

			float spdTarget = this.active ? HydrostatMath.smoothstep(3.35f, 9.2f, Math.max(0.0f, velForward)) : 0.0f;
			this.smoothSpeedNorm += (spdTarget - this.smoothSpeedNorm) * envAlpha;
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
		return HydrostatMath.clampFiniteZero(Math.max(this.legSpring.value, this.torsoSpring.value), 0.0f, 1.0f);
	}

	public int getTuckSide() {
		return this.tuckSide;
	}

	/**
	 * Writes floor-contact, dominant-hand-aware Figure-4 Slide pose channels into {@link ParkourReactiveSolver}.
	 */
	public void applyTo(ParkourReactiveSolver out, boolean isCrouching, boolean rightDominant) {
		float wLeg = HydrostatMath.clampFiniteZero(this.legSpring.value, 0.0f, 1.0f);
		float wTorso = HydrostatMath.clampFiniteZero(this.torsoSpring.value, 0.0f, 1.0f);
		// supportSign: +1 when Left (+X) is the non-dominant support side (right-handed); -1 for left-handed
		float supportSign = rightDominant ? 1.0f : -1.0f;
		float crouch = isCrouching ? 1.0f : 0.0f;

		float probeSlope = (float) Math.atan2(this.smoothBackRelY - this.smoothFrontRelY, 1.0f);
		float slope = HydrostatMath.clampFiniteZero(
			Math.abs(this.smoothSlopePitch) > 0.05f
				? (this.smoothSlopePitch * 0.65f + probeSlope * 0.35f)
				: probeSlope,
			-0.45f,
			0.65f
		);

		float tightCeil = this.smoothTightCeiling;
		float speedNorm = this.smoothSpeedNorm;
		float finalBodyX = HydrostatMath.clampFiniteZero(
			-0.72f - 0.32f * speedNorm - 0.30f * tightCeil - 0.32f * slope,
			-1.34f,
			-0.58f
		);
		// Non-dominant shoulder lowers toward the slope (+supportSign Z) and pulls back (-supportSign Y),
		// bringing the dominant shoulder forward and up in an athletic guard.
		float finalBodyY = -supportSign * (0.24f - 0.08f * tightCeil);
		float finalBodyZ = supportSign * (0.18f - 0.06f * tightCeil);

		// 1. Exact ZYX waist offset of (0, +12, 0) from neck -> keeps waist dead-center at (0, targetWaistY, waistZ)
		float sinX = (float) Math.sin(finalBodyX);
		float cosX = (float) Math.cos(finalBodyX);
		float sinY = (float) Math.sin(finalBodyY);
		float cosY = (float) Math.cos(finalBodyY);
		float sinZ = (float) Math.sin(finalBodyZ);
		float cosZ = (float) Math.cos(finalBodyZ);

		float waistDx = 12.0f * (sinX * sinY * cosZ - cosX * sinZ);
		float waistDy = 12.0f * (sinX * sinY * sinZ + cosX * cosZ);
		float waistDz = 12.0f * (sinX * cosY);

		float floorY = STANDING_FLOOR_Y_PX - CROUCH_RENDER_SHIFT_PX * crouch;
		float targetWaistY = floorY - (2.35f - 0.40f * tightCeil);
		float targetWaistZ = -3.6f;

		float neckX = -waistDx;
		float neckY = targetWaistY - waistDy;
		float neckZ = targetWaistZ - waistDz;

		out.bodyXRot = (finalBodyX - VANILLA_CROUCH_BODY_XROT * crouch) * wTorso;
		out.bodyYRot = finalBodyY * wTorso;
		out.bodyZRot = finalBodyZ * wTorso;
		out.bodyXOffsetPx = neckX * wTorso;
		out.bodyYOffsetPx = (neckY - VANILLA_CROUCH_BODY_Y * crouch) * wTorso;
		out.bodyZOffsetPx = neckZ * wTorso;

		// 2. Head sits cleanly on top of the reclined collar: cancel crouch's extra +1px sink AND
		// lift above the raised front chest edge (z=-2 rises by 2*sin(|finalBodyX|) when reclining back).
		float chestCollarLiftPx = VANILLA_CROUCH_HEAD_EXTRA_Y * crouch + 1.65f * Math.abs(sinX);
		out.headXRot = (-0.05f + 0.08f * slope - 0.08f * tightCeil) * wTorso;
		out.headYRot = -finalBodyY * 0.30f * wTorso;
		out.headZRot = -finalBodyZ * 0.50f * wTorso;
		out.headXOffsetPx = out.bodyXOffsetPx;
		out.headYOffsetPx = out.bodyYOffsetPx - chestCollarLiftPx * wTorso;
		out.headZOffsetPx = out.bodyZOffsetPx - 0.65f * (1.0f - cosX) * wTorso;

		// 3. True single-segment Figure-4 legs anchored to centered waist (0, targetWaistY, targetWaistZ)
		float waistYDelta = targetWaistY - 12.0f;
		float legZBase = targetWaistZ - VANILLA_CROUCH_LEG_Z * crouch;

		// Dominant leading leg: aligned on its own hip (XOff=0), skimming the real ground ahead
		float frontTrackAdj = HydrostatMath.clampFiniteZero(-this.smoothFrontRelY * 0.55f, -0.28f, 0.34f);
		float leadXRot = HydrostatMath.clampFiniteZero(-1.44f - 0.14f * slope - 0.06f * tightCeil + frontTrackAdj, -1.66f, -1.05f) * wLeg;
		float leadYRot = (supportSign * 0.06f) * wLeg;
		float leadZRot = (supportSign * 0.05f) * wLeg;
		float leadYOff = waistYDelta * wLeg;
		float leadZOff = legZBase * wLeg;

		// Non-dominant Figure-4 leg: hip shifts slightly outward (knee resting on ground) while
		// zRot crosses the shin/foot INWARD (+supportSign) underneath the lead knee!
		float tuckXRot = (-1.18f + 0.12f * slope - 0.10f * tightCeil) * wLeg;
		float tuckYRot = (-supportSign * 0.28f) * wLeg;
		float tuckZRot = (supportSign * (0.46f - 0.08f * tightCeil)) * wLeg;
		float tuckXOff = (supportSign * 1.15f) * wLeg;
		float tuckYOff = (waistYDelta + 0.35f) * wLeg;
		float tuckZOff = (legZBase + 1.25f) * wLeg;

		if (rightDominant) {
			// Right leg leads forward; Left leg tucks inward in Figure-4
			out.rightLegXRot = leadXRot;
			out.rightLegYRot = leadYRot;
			out.rightLegZRot = leadZRot;
			out.rightLegXOffsetPx = 0.0f;
			out.rightLegYOffsetPx = leadYOff;
			out.rightLegZOffsetPx = leadZOff;
			out.leftLegXRot = tuckXRot;
			out.leftLegYRot = tuckYRot;
			out.leftLegZRot = tuckZRot;
			out.leftLegXOffsetPx = tuckXOff;
			out.leftLegYOffsetPx = tuckYOff;
			out.leftLegZOffsetPx = tuckZOff;
		} else {
			// Left leg leads forward; Right leg tucks inward in Figure-4
			out.rightLegXRot = tuckXRot;
			out.rightLegYRot = tuckYRot;
			out.rightLegZRot = tuckZRot;
			out.rightLegXOffsetPx = tuckXOff;
			out.rightLegYOffsetPx = tuckYOff;
			out.rightLegZOffsetPx = tuckZOff;
			out.leftLegXRot = leadXRot;
			out.leftLegYRot = leadYRot;
			out.leftLegZRot = leadZRot;
			out.leftLegXOffsetPx = 0.0f;
			out.leftLegYOffsetPx = leadYOff;
			out.leftLegZOffsetPx = leadZOff;
		}
		out.legOverrideWeight = wLeg;

		// 4. Arms: non-dominant hand braces outward/down onto the slope; dominant arm guards in front of chest
		float supportShoulderY = neckY + 2.0f + 5.0f * Math.abs(sinZ);
		float shoulderToFloorPx = HydrostatMath.clampFiniteZero((floorY - supportShoulderY) - this.smoothBackRelY * 16.0f, 3.0f, 11.8f);
		float rearBraceAngle = (float) Math.acos(HydrostatMath.clampFiniteZero(shoulderToFloorPx / 12.0f, 0.22f, 0.98f));
		// For arms, R_z(zRot)*(0,+12,0) = (-12*sin(z), +12*cos(z), 0): outward on support side is -supportSign!
		float supportArmX = (rearBraceAngle - VANILLA_CROUCH_ARM_XROT * crouch) * wTorso;
		float supportArmZ = (-supportSign * (0.44f - 0.12f * tightCeil)) * wTorso;
		float supportArmZOff = 0.9f * wTorso;
		float supportArmW = 0.92f * wTorso;

		// Dominant arm projected forward in front of the body (slight inward athletic guard: -supportSign)
		float domArmX = (-1.02f - 0.22f * tightCeil - 0.10f * speedNorm - VANILLA_CROUCH_ARM_XROT * crouch) * wTorso;
		float domArmZ = (-supportSign * (0.18f - 0.06f * tightCeil)) * wTorso;
		float domArmZOff = (-1.1f - 0.3f * tightCeil) * wTorso;
		float domArmW = 0.88f * wTorso;

		if (rightDominant) {
			out.rightArmXRot = domArmX;
			out.rightArmZRot = domArmZ;
			out.rightArmZOffsetPx = domArmZOff;
			out.rightArmOverrideWeight = domArmW;
			out.leftArmXRot = supportArmX;
			out.leftArmZRot = supportArmZ;
			out.leftArmZOffsetPx = supportArmZOff;
			out.leftArmOverrideWeight = supportArmW;
		} else {
			out.rightArmXRot = supportArmX;
			out.rightArmZRot = supportArmZ;
			out.rightArmZOffsetPx = supportArmZOff;
			out.rightArmOverrideWeight = supportArmW;
			out.leftArmXRot = domArmX;
			out.leftArmZRot = domArmZ;
			out.leftArmZOffsetPx = domArmZOff;
			out.leftArmOverrideWeight = domArmW;
		}
	}

	public void reset() {
		this.active = false;
		this.prevActive = false;
		this.tuckSide = -1;
		this.targetSlopePitch = 0.0f;
		this.smoothSlopePitch = 0.0f;
		this.targetFrontRelY = 0.0f;
		this.targetBackRelY = 0.0f;
		this.smoothFrontRelY = 0.0f;
		this.smoothBackRelY = 0.0f;
		this.targetCeilingClearance = 10.0f;
		this.smoothTightCeiling = 0.0f;
		this.smoothSpeedNorm = 0.0f;
		this.legSpring.reset();
		this.torsoSpring.reset();
		this.transitionTriggered = false;
	}
}
