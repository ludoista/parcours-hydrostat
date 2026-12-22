package dev.ludoista.hydrostat.client.physics.parkour;

import dev.ludoista.hydrostat.client.physics.CriticallyDampedSpring;
import dev.ludoista.hydrostat.client.physics.HydrostatMath;
import dev.ludoista.hydrostat.client.physics.ParkourReactiveSolver;
import net.minecraft.util.Mth;

/**
 * Zero-allocation 6-part biomechanical choreographer for Parkour Roll ({@code ROLL}) and
 * airborne aperture-tuck ({@code UNDERBAR}) in Minecraft 26.3's flat sibling {@code PlayerModel}.
 */
public final class RollUnderChoreographer {
	public static final float ROLL_DURATION_SEC = 0.48f;
	public static final float UNDER_AXIAL_SPIN_DURATION_SEC = 0.22f;
	public static final float FAST_EXIT_TRANSITION_DURATION = 0.10f;
	private static final float UNDER_ENTER_OMEGA = 52.0f;
	private static final float UNDER_EXIT_OMEGA = 32.0f;

	private static final float VANILLA_CROUCH_BODY_XROT = 0.50f;
	private static final float VANILLA_CROUCH_ARM_XROT = 0.40f;
	private static final float VANILLA_CROUCH_BODY_Y = 3.2f;
	private static final float VANILLA_CROUCH_HEAD_EXTRA_Y = 1.0f;
	private static final float VANILLA_CROUCH_LEG_Z = 4.0f;

	private boolean rollSignalActive;
	private boolean rollVisualActive;
	private float rollPhase;
	private int rollSide = 1;

	private boolean underActive;
	private boolean prevUnderActive;
	private float underClearanceBlocks = 1.0f;
	private boolean underHasSill = true;
	private float underProgress = 0.0f;
	private final CriticallyDampedSpring underSpring = new CriticallyDampedSpring();
	private float underAxialSpinTimer;
	private boolean lowCeilingCrawlActive;
	private boolean prevLowCeilingCrawlActive;
	private float proneFlipProgress;
	private boolean turningToProne;
	private float postManeuverSettleTimer;
	private float crawlPhase;
	private float crawlMoveAct;
	private double prevEx;
	private double prevEz;
	private boolean hasPrevPos;
	private float exitTransitionDuration = FAST_EXIT_TRANSITION_DURATION;
	private boolean transitionTriggered;

	public static final float DIVE_ROLL_START_PHASE = 0.20f;

	public void submitRoll(boolean active, int side) {
		submitRoll(active, side, false);
	}

	public void submitRoll(boolean active, int side, boolean fromDive) {
		if (active && !this.rollSignalActive) {
			this.rollVisualActive = true;
			this.rollPhase = fromDive ? DIVE_ROLL_START_PHASE : 0.0f;
			this.rollSide = side < 0 ? -1 : 1;
			this.transitionTriggered = true;
		}
		this.rollSignalActive = active;
	}

	public void submitUnder(boolean active) {
		submitUnder(active, this.underClearanceBlocks, this.underHasSill, this.underProgress);
	}

	public void submitUnder(boolean active, float clearanceBlocks, boolean hasSill) {
		submitUnder(active, clearanceBlocks, hasSill, 0.5f);
	}

	public void submitUnder(boolean active, float clearanceBlocks, boolean hasSill, float progress) {
		this.underActive = active;
		if (active) {
			this.underClearanceBlocks = HydrostatMath.clampFiniteZero(
				clearanceBlocks > 0.1f ? clearanceBlocks : 1.0f, 0.85f, 1.75f
			);
			this.underHasSill = hasSill;
			this.underProgress = HydrostatMath.clampFiniteZero(progress, 0.0f, 1.0f);
		}
	}

	public void clear() {
		if (this.rollVisualActive || this.underActive) {
			this.transitionTriggered = true;
		}
		this.rollSignalActive = false;
		this.rollVisualActive = false;
		this.rollPhase = 0.0f;
		this.underActive = false;
		this.underClearanceBlocks = 1.0f;
		this.underHasSill = true;
		this.underProgress = 0.0f;
		this.underAxialSpinTimer = 0.0f;
		this.lowCeilingCrawlActive = false;
		this.prevLowCeilingCrawlActive = false;
		this.proneFlipProgress = 0.0f;
		this.turningToProne = false;
		this.postManeuverSettleTimer = 0.0f;
	}

	public void step(float dt, boolean bypassed) {
		step(dt, bypassed, 3.0f, false, 0.0, 0.0);
	}

	public void step(float dt, boolean bypassed, float liveCeilingClearance) {
		step(dt, bypassed, liveCeilingClearance, false, 0.0, 0.0);
	}

	public void step(float dt, boolean bypassed, float liveCeilingClearance, boolean isCompactHitbox, float horizDistDelta) {
		step(dt, bypassed, liveCeilingClearance, isCompactHitbox, this.prevEx + horizDistDelta, this.prevEz);
	}

	public void step(float dt, boolean bypassed, float liveCeilingClearance, boolean lowCeilingProne, double ex, double ez) {
		if (bypassed) {
			clear();
		}
		double frameHorizDist = 0.0;
		if (this.hasPrevPos) {
			double d = Math.hypot(ex - this.prevEx, ez - this.prevEz);
			if (Double.isFinite(d) && d <= 1.5) {
				frameHorizDist = d;
			}
		}
		this.prevEx = ex;
		this.prevEz = ez;
		this.hasPrevPos = true;

		if (liveCeilingClearance <= 1.30f) {
			this.underAxialSpinTimer = 0.0f;
		}
		this.lowCeilingCrawlActive = !bypassed && !this.rollVisualActive && lowCeilingProne;
		if (this.lowCeilingCrawlActive && !this.prevLowCeilingCrawlActive) {
			this.proneFlipProgress = 0.0f;
			this.turningToProne = false;
			this.postManeuverSettleTimer = 0.14f;
		} else if (!this.lowCeilingCrawlActive && liveCeilingClearance > 1.35f) {
			this.proneFlipProgress = 0.0f;
			this.turningToProne = false;
			this.postManeuverSettleTimer = 0.0f;
		}
		this.prevLowCeilingCrawlActive = this.lowCeilingCrawlActive;

		boolean effectiveUnder = (this.underActive || this.lowCeilingCrawlActive) && !this.rollVisualActive;
		if (effectiveUnder != this.prevUnderActive) {
			if (effectiveUnder) {
				this.underSpring.snap(1.0f);
				this.transitionTriggered = false;
				this.underAxialSpinTimer = 0.0f;
			} else {
				this.transitionTriggered = true;
				this.exitTransitionDuration = FAST_EXIT_TRANSITION_DURATION;
			}
			this.prevUnderActive = effectiveUnder;
		}
		if (dt > 0.0f) {
			if (this.rollVisualActive) {
				this.underAxialSpinTimer = 0.0f;
				this.rollPhase += dt / ROLL_DURATION_SEC;
				if (this.rollPhase >= 1.0f) {
					this.rollVisualActive = false;
					this.rollPhase = 0.0f;
					this.transitionTriggered = true;
					this.exitTransitionDuration = FAST_EXIT_TRANSITION_DURATION;
				}
			}
			if (this.underAxialSpinTimer > 0.0f) {
				if (liveCeilingClearance <= 1.30f) {
					this.underAxialSpinTimer = 0.0f;
				} else {
					this.underAxialSpinTimer = Math.max(0.0f, this.underAxialSpinTimer - dt);
					if (this.underAxialSpinTimer <= 1.0e-4f) {
						this.underAxialSpinTimer = 0.0f;
						this.transitionTriggered = true;
						this.exitTransitionDuration = FAST_EXIT_TRANSITION_DURATION;
					}
				}
			}
			if (this.lowCeilingCrawlActive) {
				this.postManeuverSettleTimer = Math.max(0.0f, this.postManeuverSettleTimer - dt);
				double horizSpeedBps = frameHorizDist / Math.max(dt, 1.0e-4f);
				if (this.proneFlipProgress < 1.0f && this.postManeuverSettleTimer <= 0.0f && horizSpeedBps > 0.22) {
					this.turningToProne = true;
				}
				if (this.turningToProne) {
					this.proneFlipProgress = Math.min(1.0f, this.proneFlipProgress + dt / 0.26f);
				}
				if (this.proneFlipProgress >= 1.0f) {
					this.crawlPhase = (this.crawlPhase + (float) (frameHorizDist * 4.4)) % Mth.TWO_PI;
					this.crawlMoveAct = Mth.clamp((float) horizSpeedBps * 0.35f, 0.0f, 1.0f);
				} else {
					this.crawlMoveAct = 0.0f;
				}
			} else if (this.underActive) {
				this.crawlPhase = (this.crawlPhase + (float) (frameHorizDist * 4.4)) % Mth.TWO_PI;
				this.crawlMoveAct = Mth.clamp((float) (frameHorizDist / Math.max(dt, 1.0e-4f)) * 0.35f, 0.0f, 1.0f);
			} else {
				this.crawlMoveAct = 0.0f;
			}
			float underTarget = effectiveUnder ? 1.0f : 0.0f;
			this.underSpring.stepWithSnap(
				underTarget, underTarget > 0.5f ? UNDER_ENTER_OMEGA : UNDER_EXIT_OMEGA, dt, 0.003f, 0.01f
			);
		}
	}

	public boolean isUnderExplicitActive() {
		return this.underActive;
	}

	public boolean isLowCeilingCrawlActive() {
		return this.lowCeilingCrawlActive;
	}

	public float getExitTransitionDuration() {
		return this.exitTransitionDuration;
	}

	public boolean consumeTransitionTriggered() {
		boolean triggered = this.transitionTriggered;
		this.transitionTriggered = false;
		return triggered;
	}

	public boolean isRollActive() {
		return this.rollVisualActive;
	}

	public float getRollPhase() {
		return this.rollPhase;
	}

	public float getUnderWeight() {
		float base = HydrostatMath.clampFiniteZero(this.underSpring.value, 0.0f, 1.0f);
		return this.underAxialSpinTimer > 0.0f ? Math.max(base, 0.95f) : base;
	}

	public boolean isUnderAxialSpinActive() {
		return this.underAxialSpinTimer > 0.0f;
	}

	/** Coupled 6-part rolling ball kinematics orbiting COM (never multiplies theta by a decaying weight). */
	public void applyRollTo(
		ParkourReactiveSolver out, boolean isCrouching, boolean rightDominant,
		float vanillaHeadXRad, float vanillaHeadYRad
	) {
		applyRollTo(out, isCrouching, rightDominant, vanillaHeadXRad, vanillaHeadYRad, 0.0f, 0.0f, 0.0f, 0.0f);
	}

	/** Coupled 6-part rolling ball kinematics orbiting COM (never multiplies theta by a decaying weight). */
	public void applyRollTo(
		ParkourReactiveSolver out, boolean isCrouching, boolean rightDominant,
		float vanillaHeadXRad, float vanillaHeadYRad,
		float vanillaRightArmXRot, float vanillaLeftArmXRot,
		float vanillaRightLegXRot, float vanillaLeftLegXRot
	) {
		float u = HydrostatMath.clampFiniteZero(this.rollPhase, 0.0f, 1.0f);
		float quintic = u * u * u * (10.0f - 15.0f * u + 6.0f * u * u);
		float theta = quintic * Mth.TWO_PI;
		float tuck = Mth.sin(u * Mth.PI);
		float side = rightDominant ? 1.0f : -1.0f;
		float crouch = isCrouching ? 1.0f : 0.0f;

		float floorY = 24.0f - 2.0f * crouch;
		float comY = Mth.lerp(tuck, 6.0f + VANILLA_CROUCH_BODY_Y * crouch, floorY - 8.2f);
		float comZ = -1.2f * tuck;

		// 1. Torso orbiting COM (mid-torso vector R_zyx * (0, +6, 0))
		float finalBodyX = theta;
		float finalBodyY = side * 0.14f * tuck;
		float finalBodyZ = -side * 0.18f * tuck;
		float sinX = (float) Math.sin(finalBodyX), cosX = (float) Math.cos(finalBodyX);
		float sinY = (float) Math.sin(finalBodyY), cosY = (float) Math.cos(finalBodyY);
		float sinZ = (float) Math.sin(finalBodyZ), cosZ = (float) Math.cos(finalBodyZ);

		float midDx = 6.0f * (sinX * sinY * cosZ - cosX * sinZ);
		float midDy = 6.0f * (sinX * sinY * sinZ + cosX * cosZ);
		float midDz = 6.0f * (sinX * cosY);

		float neckX = -midDx, neckY = comY - midDy, neckZ = comZ - midDz;
		float waistX = midDx, waistY = comY + midDy, waistZ = comZ + midDz;

		out.bodyXRot = finalBodyX - VANILLA_CROUCH_BODY_XROT * crouch;
		out.bodyYRot = finalBodyY;
		out.bodyZRot = finalBodyZ;
		out.bodyXOffsetPx = neckX;
		out.bodyYOffsetPx = neckY - VANILLA_CROUCH_BODY_Y * crouch;
		out.bodyZOffsetPx = neckZ;

		// 2. Head pinned to orbiting neck, rotating with theta + chin tucked to chest
		out.headXRot = theta + 0.58f * tuck - vanillaHeadXRad * tuck;
		out.headYRot = -vanillaHeadYRad * 0.85f * tuck - side * 0.18f * tuck;
		out.headZRot = -finalBodyZ * 0.5f;
		out.headXOffsetPx = out.bodyXOffsetPx;
		out.headYOffsetPx = out.bodyYOffsetPx;
		out.headZOffsetPx = out.bodyZOffsetPx;

		// 3. Arms rotating with theta and folded inward embracing shins/shoulder
		out.rightArmXRot = theta - (1.35f + 0.12f * side) * tuck - VANILLA_CROUCH_ARM_XROT * crouch - vanillaRightArmXRot;
		out.leftArmXRot = theta - (1.35f - 0.12f * side) * tuck - VANILLA_CROUCH_ARM_XROT * crouch - vanillaLeftArmXRot;
		out.rightArmZRot = 0.28f * tuck;
		out.leftArmZRot = -0.28f * tuck;
		out.rightArmZOffsetPx = 0.0f;
		out.leftArmZOffsetPx = 0.0f;
		out.rightArmOverrideWeight = 0.96f;
		out.leftArmOverrideWeight = 0.96f;

		// 4. Legs pinned to orbiting waist and rotating with theta folded to chest
		float hipYOff = waistY - 12.0f;
		float hipZOff = waistZ - VANILLA_CROUCH_LEG_Z * crouch;
		out.rightLegXRot = theta - (2.05f + 0.14f * side) * tuck - vanillaRightLegXRot;
		out.leftLegXRot = theta - (2.05f - 0.14f * side) * tuck - vanillaLeftLegXRot;
		out.rightLegYRot = 0.0f;
		out.leftLegYRot = 0.0f;
		out.rightLegZRot = -0.08f * tuck;
		out.leftLegZRot = 0.08f * tuck;
		out.rightLegXOffsetPx = waistX;
		out.leftLegXOffsetPx = waistX;
		out.rightLegYOffsetPx = hipYOff;
		out.leftLegYOffsetPx = hipYOff;
		out.rightLegZOffsetPx = hipZOff;
		out.leftLegZOffsetPx = hipZOff;
		out.legOverrideWeight = 1.0f;
		out.hasExplicitArmOffsets = false;
		out.preCancelledVanilla = true;
	}

	/**
	 * Biomechanical Feet-First Underbar kinematics ({@code UNDERBAR}) and coherent 6-part ground-supported crawl.
	 */
	public void applyUnderTo(
		ParkourReactiveSolver out, boolean isCrouching, boolean rightDominant,
		float vanillaHeadXRad, float vanillaHeadYRad
	) {
		applyUnderTo(out, isCrouching, rightDominant, vanillaHeadXRad, vanillaHeadYRad, 0.0f, 0.0f, 0.0f, 0.0f);
	}

	/**
	 * Biomechanical Feet-First Underbar kinematics ({@code UNDERBAR}) and coherent 6-part ground-supported crawl.
	 */
	public void applyUnderTo(
		ParkourReactiveSolver out, boolean isCrouching, boolean rightDominant,
		float vanillaHeadXRad, float vanillaHeadYRad,
		float vanillaRightArmXRot, float vanillaLeftArmXRot,
		float vanillaRightLegXRot, float vanillaLeftLegXRot
	) {
		float w = getUnderWeight();
		float crouch = isCrouching ? 1.0f : 0.0f;
		float side = rightDominant ? 1.0f : -1.0f;

		// 3-Stage Biomechanical 1-Block Ceiling State Machine: LIE_DOWN -> ROLL_TO_PRONE -> PRONE_CRAWL
		if (this.lowCeilingCrawlActive) {
			if (this.proneFlipProgress <= 0.001f) {
				// Stage 1: LIE_DOWN (supine/semi-lateral resting on y = 24.0 px floor)
				float bXRot = -1.48f;
				float bYRot = side * 0.12f;
				float bZRot = side * 0.16f;
				float bodyY = 20.0f;
				float bodyZ = 5.8f;

				out.bodyXRot = (bXRot - VANILLA_CROUCH_BODY_XROT * crouch) * w;
				out.bodyYRot = bYRot * w;
				out.bodyZRot = bZRot * w;
				out.bodyXOffsetPx = 0.0f;
				out.bodyYOffsetPx = (bodyY - VANILLA_CROUCH_BODY_Y * crouch) * w;
				out.bodyZOffsetPx = bodyZ * w;

				out.headXRot = (0.42f - vanillaHeadXRad * 0.45f) * w;
				out.headYRot = (-vanillaHeadYRad * 0.25f) * w;
				out.headZRot = (-bZRot * 0.5f) * w;
				out.headXOffsetPx = out.bodyXOffsetPx;
				out.headYOffsetPx = (bodyY - (VANILLA_CROUCH_BODY_Y + VANILLA_CROUCH_HEAD_EXTRA_Y) * crouch) * w;
				out.headZOffsetPx = out.bodyZOffsetPx;

				float cosBX = Mth.cos(bXRot);
				float sinBX = Mth.sin(bXRot);
				float waistY = bodyY + 12.0f * cosBX;
				float waistZ = bodyZ + 12.0f * sinBX;
				out.rightLegXOffsetPx = 0.0f;
				out.leftLegXOffsetPx = 0.0f;
				out.rightLegYOffsetPx = (waistY - 12.0f) * w;
				out.leftLegYOffsetPx = (waistY - 12.0f) * w;
				out.rightLegZOffsetPx = (waistZ - VANILLA_CROUCH_LEG_Z * crouch) * w;
				out.leftLegZOffsetPx = (waistZ - VANILLA_CROUCH_LEG_Z * crouch) * w;
				out.rightLegXRot = (-1.46f - vanillaRightLegXRot) * w;
				out.leftLegXRot = (-1.38f - vanillaLeftLegXRot) * w;
				out.rightLegYRot = 0.0f;
				out.leftLegYRot = 0.0f;
				out.rightLegZRot = 0.12f * w;
				out.leftLegZRot = -0.14f * w;
				out.legOverrideWeight = w;

				float shModelY = bodyY + 2.0f * cosBX;
				float shModelZ = bodyZ + 2.0f * sinBX;
				out.rightArmXOffsetPx = 0.0f;
				out.leftArmXOffsetPx = 0.0f;
				out.rightArmYOffsetPx = (shModelY - 2.0f - VANILLA_CROUCH_BODY_Y * crouch) * w;
				out.leftArmYOffsetPx = (shModelY - 2.0f - VANILLA_CROUCH_BODY_Y * crouch) * w;
				out.rightArmZOffsetPx = shModelZ * w;
				out.leftArmZOffsetPx = shModelZ * w;
				out.rightArmXRot = (-1.28f - vanillaRightArmXRot - VANILLA_CROUCH_ARM_XROT * crouch) * w;
				out.leftArmXRot = (-1.22f - vanillaLeftArmXRot - VANILLA_CROUCH_ARM_XROT * crouch) * w;
				out.rightArmZRot = 0.26f * w;
				out.leftArmZRot = -0.26f * w;
				out.rightArmOverrideWeight = w;
				out.leftArmOverrideWeight = w;
				out.hasExplicitArmOffsets = true;
				out.preCancelledVanilla = true;
				return;
			}

			if (this.proneFlipProgress < 0.999f) {
				// Stage 2: ROLL_TO_PRONE (longitudinal axial roll tight to the floor, max height < 0.50m)
				float s = HydrostatMath.smoothstep(0.0f, 1.0f, this.proneFlipProgress);
				float sinRoll = Mth.sin(s * Mth.PI);
				float bXRot = Mth.lerp(s, -1.48f, 1.46f);
				float bYRot = Mth.lerp(s, side * 0.12f, 0.0f);
				float bZRot = side * sinRoll * 1.45f;
				float bodyY = Mth.lerp(s, 20.0f, 19.2f);
				float bodyZ = Mth.lerp(s, 5.8f, -6.0f);

				out.bodyXRot = (bXRot - VANILLA_CROUCH_BODY_XROT * crouch) * w;
				out.bodyYRot = bYRot * w;
				out.bodyZRot = bZRot * w;
				out.bodyXOffsetPx = 0.0f;
				out.bodyYOffsetPx = (bodyY - VANILLA_CROUCH_BODY_Y * crouch) * w;
				out.bodyZOffsetPx = bodyZ * w;

				out.headXRot = (Mth.lerp(s, 0.42f, -0.28f) - vanillaHeadXRad * 0.40f) * w;
				out.headYRot = (-vanillaHeadYRad * 0.25f) * w;
				out.headZRot = (bZRot * 0.45f) * w;
				out.headXOffsetPx = out.bodyXOffsetPx;
				out.headYOffsetPx = (bodyY - (VANILLA_CROUCH_BODY_Y + VANILLA_CROUCH_HEAD_EXTRA_Y) * crouch) * w;
				out.headZOffsetPx = out.bodyZOffsetPx;

				// Analytical ZYX waist & shoulder positions so limbs stay coupled on the floor during the flip
				float sinX = Mth.sin(bXRot), cosX = Mth.cos(bXRot);
				float sinY = Mth.sin(bYRot), cosY = Mth.cos(bYRot);
				float sinZ = Mth.sin(bZRot), cosZ = Mth.cos(bZRot);

				float waistX = 12.0f * (sinX * sinY * cosZ - cosX * sinZ);
				float waistY = bodyY + 12.0f * (sinX * sinY * sinZ + cosX * cosZ);
				float waistZ = bodyZ + 12.0f * (sinX * cosY);
				out.rightLegXOffsetPx = waistX * w;
				out.leftLegXOffsetPx = waistX * w;
				out.rightLegYOffsetPx = (waistY - 12.0f) * w;
				out.leftLegYOffsetPx = (waistY - 12.0f) * w;
				out.rightLegZOffsetPx = (waistZ - VANILLA_CROUCH_LEG_Z * crouch) * w;
				out.leftLegZOffsetPx = (waistZ - VANILLA_CROUCH_LEG_Z * crouch) * w;
				out.rightLegXRot = (Mth.lerp(s, -1.46f, 1.44f) - vanillaRightLegXRot) * w;
				out.leftLegXRot = (Mth.lerp(s, -1.38f, 1.44f) - vanillaLeftLegXRot) * w;
				out.rightLegYRot = 0.0f;
				out.leftLegYRot = 0.0f;
				out.rightLegZRot = (bZRot * 0.55f + 0.10f) * w;
				out.leftLegZRot = (bZRot * 0.55f - 0.10f) * w;
				out.legOverrideWeight = w;

				float shX = 2.0f * (sinX * sinY * cosZ - cosX * sinZ);
				float shY = bodyY + 2.0f * (sinX * sinY * sinZ + cosX * cosZ);
				float shZ = bodyZ + 2.0f * (sinX * cosY);
				out.rightArmXOffsetPx = shX * w;
				out.leftArmXOffsetPx = shX * w;
				out.rightArmYOffsetPx = (shY - 2.0f - VANILLA_CROUCH_BODY_Y * crouch) * w;
				out.leftArmYOffsetPx = (shY - 2.0f - VANILLA_CROUCH_BODY_Y * crouch) * w;
				out.rightArmZOffsetPx = shZ * w;
				out.leftArmZOffsetPx = shZ * w;
				// Brace arm pushes against the floor to drive the roll-to-prone turn
				float rArmPush = side > 0.0f ? (0.45f * sinRoll) : (-0.25f * sinRoll);
				float lArmPush = side < 0.0f ? (0.45f * sinRoll) : (-0.25f * sinRoll);
				out.rightArmXRot = (Mth.lerp(s, -1.28f, -1.42f) + rArmPush - vanillaRightArmXRot - VANILLA_CROUCH_ARM_XROT * crouch) * w;
				out.leftArmXRot = (Mth.lerp(s, -1.22f, -1.42f) + lArmPush - vanillaLeftArmXRot - VANILLA_CROUCH_ARM_XROT * crouch) * w;
				out.rightArmZRot = (Mth.lerp(s, 0.26f, -0.18f) + bZRot * 0.35f) * w;
				out.leftArmZRot = (Mth.lerp(s, -0.26f, 0.18f) + bZRot * 0.35f) * w;
				out.rightArmOverrideWeight = w;
				out.leftArmOverrideWeight = w;
				out.hasExplicitArmOffsets = true;
				out.preCancelledVanilla = true;
				return;
			}

			// Stage 3: PRONE_CRAWL (prone on belly, alternating crawl when moving or calm forearm rest when stationary)
			float moveAct = this.crawlMoveAct;
			float crawlSin = Mth.sin(this.crawlPhase);
			float crawlCos = Mth.cos(this.crawlPhase);

			float bXRot = 1.46f;
			float bYRot = crawlSin * 0.08f * moveAct;
			float bZRot = crawlCos * 0.05f * moveAct;
			float bodyY = 19.2f;
			float bodyZ = -6.0f;

			out.bodyXRot = (bXRot - VANILLA_CROUCH_BODY_XROT * crouch) * w;
			out.bodyYRot = bYRot * w;
			out.bodyZRot = bZRot * w;
			out.bodyXOffsetPx = 0.0f;
			out.bodyYOffsetPx = (bodyY - VANILLA_CROUCH_BODY_Y * crouch) * w;
			out.bodyZOffsetPx = bodyZ * w;

			out.headXRot = (-0.28f - vanillaHeadXRad * 0.35f) * w;
			out.headYRot = (-vanillaHeadYRad * 0.25f) * w;
			out.headZRot = (-bZRot * 0.5f) * w;
			out.headXOffsetPx = out.bodyXOffsetPx;
			out.headYOffsetPx = (bodyY - (VANILLA_CROUCH_BODY_Y + VANILLA_CROUCH_HEAD_EXTRA_Y) * crouch) * w;
			out.headZOffsetPx = out.bodyZOffsetPx;

			float cosBX = Mth.cos(bXRot);
			float sinBX = Mth.sin(bXRot);
			float waistY = bodyY + 12.0f * cosBX;
			float waistZ = bodyZ + 12.0f * sinBX;
			out.rightLegXOffsetPx = 0.0f;
			out.leftLegXOffsetPx = 0.0f;
			out.rightLegYOffsetPx = (waistY - 12.0f) * w;
			out.leftLegYOffsetPx = (waistY - 12.0f) * w;
			out.rightLegZOffsetPx = (waistZ - VANILLA_CROUCH_LEG_Z * crouch) * w;
			out.leftLegZOffsetPx = (waistZ - VANILLA_CROUCH_LEG_Z * crouch) * w;
			out.rightLegXRot = ((1.44f + crawlSin * 0.24f * moveAct) - vanillaRightLegXRot) * w;
			out.leftLegXRot = ((1.44f - crawlSin * 0.24f * moveAct) - vanillaLeftLegXRot) * w;
			out.rightLegYRot = 0.0f;
			out.leftLegYRot = 0.0f;
			out.rightLegZRot = 0.10f * w;
			out.leftLegZRot = -0.10f * w;
			out.legOverrideWeight = w;

			float shModelY = bodyY + 2.0f * cosBX;
			float shModelZ = bodyZ + 2.0f * sinBX;
			out.rightArmXOffsetPx = 0.0f;
			out.leftArmXOffsetPx = 0.0f;
			out.rightArmYOffsetPx = (shModelY - 2.0f - VANILLA_CROUCH_BODY_Y * crouch) * w;
			out.leftArmYOffsetPx = (shModelY - 2.0f - VANILLA_CROUCH_BODY_Y * crouch) * w;
			out.rightArmZOffsetPx = (shModelZ - crawlSin * 1.8f * moveAct) * w;
			out.leftArmZOffsetPx = (shModelZ + crawlSin * 1.8f * moveAct) * w;
			out.rightArmXRot = ((-1.42f + crawlSin * 0.45f * moveAct) - vanillaRightArmXRot - VANILLA_CROUCH_ARM_XROT * crouch) * w;
			out.leftArmXRot = ((-1.42f - crawlSin * 0.45f * moveAct) - vanillaLeftArmXRot - VANILLA_CROUCH_ARM_XROT * crouch) * w;
			out.rightArmZRot = -0.18f * w;
			out.leftArmZRot = 0.18f * w;
			out.rightArmOverrideWeight = w;
			out.leftArmOverrideWeight = w;
			out.hasExplicitArmOffsets = true;
			out.preCancelledVanilla = true;
			return;
		}

		// Flat 180-deg axial barrel-spin when exiting UNDERBAR into a 1-block crawlspace (zero ceiling clipping)
		if (this.underAxialSpinTimer > 0.0f) {
			float s = 1.0f - HydrostatMath.clampFiniteZero(this.underAxialSpinTimer / UNDER_AXIAL_SPIN_DURATION_SEC, 0.0f, 1.0f);
			float smooth = s * s * (3.0f - 2.0f * s);
			float spinRad = side * smooth * Mth.PI;
			float comY = 16.6f;
			out.bodyXRot = -1.25f * (1.0f - smooth) + 1.40f * smooth - VANILLA_CROUCH_BODY_XROT * crouch;
			out.bodyYRot = spinRad * 0.35f;
			out.bodyZRot = spinRad;
			out.bodyXOffsetPx = 0.0f;
			out.bodyYOffsetPx = comY - VANILLA_CROUCH_BODY_Y * crouch;
			out.bodyZOffsetPx = 0.0f;
			out.headXRot = 0.35f - vanillaHeadXRad * 0.70f;
			out.headYRot = -vanillaHeadYRad * 0.35f;
			out.headZRot = spinRad;
			out.headXOffsetPx = 0.0f;
			out.headYOffsetPx = comY - (VANILLA_CROUCH_BODY_Y + VANILLA_CROUCH_HEAD_EXTRA_Y) * crouch;
			out.headZOffsetPx = 0.0f;
			out.rightArmXRot = -1.35f - VANILLA_CROUCH_ARM_XROT * crouch - vanillaRightArmXRot;
			out.leftArmXRot = -1.35f - VANILLA_CROUCH_ARM_XROT * crouch - vanillaLeftArmXRot;
			out.rightArmZRot = 0.20f;
			out.leftArmZRot = -0.20f;
			out.rightArmZOffsetPx = 0.0f;
			out.leftArmZOffsetPx = 0.0f;
			out.rightArmOverrideWeight = 0.94f;
			out.leftArmOverrideWeight = 0.94f;
			out.rightLegXRot = Mth.lerp(smooth, -1.25f, 1.30f) - vanillaRightLegXRot;
			out.leftLegXRot = Mth.lerp(smooth, -1.18f, 1.24f) - vanillaLeftLegXRot;
			out.rightLegYRot = 0.0f;
			out.leftLegYRot = 0.0f;
			out.rightLegZRot = spinRad * 0.5f;
			out.leftLegZRot = spinRad * 0.5f;
			out.rightLegXOffsetPx = 0.0f;
			out.leftLegXOffsetPx = 0.0f;
			out.rightLegYOffsetPx = comY - 12.0f;
			out.leftLegYOffsetPx = comY - 12.0f;
			out.rightLegZOffsetPx = -VANILLA_CROUCH_LEG_Z * crouch;
			out.leftLegZOffsetPx = -VANILLA_CROUCH_LEG_Z * crouch;
			out.legOverrideWeight = 1.0f;
			out.hasExplicitArmOffsets = false;
			out.preCancelledVanilla = true;
			return;
		}

		float clearance = HydrostatMath.clampFiniteZero(this.underClearanceBlocks, 0.85f, 1.75f);
		float tightness = HydrostatMath.clampFiniteZero((1.55f - clearance) / 0.55f, 0.0f, 1.0f);
		float u = HydrostatMath.clampFiniteZero(this.underProgress, 0.0f, 1.0f);
		boolean hasSill = this.underHasSill;

		// 1. Torso reclined backward (finalBodyX < 0 -> shoulders/head recede & drop, pelvis projects forward in -Z)
		float finalBodyX = -Mth.lerp(tightness, 0.72f, 1.22f);
		float finalBodyY = side * 0.05f;
		float finalBodyZ = -side * 0.05f;
		float sinX = (float) Math.sin(finalBodyX), cosX = (float) Math.cos(finalBodyX);
		float sinY = (float) Math.sin(finalBodyY), cosY = (float) Math.cos(finalBodyY);
		float sinZ = (float) Math.sin(finalBodyZ), cosZ = (float) Math.cos(finalBodyZ);

		// Half-torso vector R_zyx * (0, +6, 0) orbiting COM inside strict [ceilModelY, floorY]
		float midDx = 6.0f * (sinX * sinY * cosZ - cosX * sinZ);
		float midDy = 6.0f * (sinX * sinY * sinZ + cosX * cosZ);
		float midDz = 6.0f * (sinX * cosY);

		float floorY = 24.0f - 2.0f * crouch;
		float ceilModelY = floorY - clearance * 16.0f;
		float minSafeNeckY = ceilModelY + 8.0f;
		float maxSafeWaistY = floorY - (hasSill ? 3.6f : 2.2f);
		float minComY = minSafeNeckY + Math.abs(midDy);
		float maxComY = maxSafeWaistY - Math.abs(midDy);
		float comY = minComY <= maxComY ? 0.5f * (minComY + maxComY) : minComY;
		float comZ = 1.8f;

		float neckX = -midDx;
		float neckY = comY - midDy;
		float neckZ = comZ - midDz;
		float waistX = midDx;
		float waistY = comY + midDy;
		float waistZ = comZ + midDz;

		out.bodyXRot = (finalBodyX - VANILLA_CROUCH_BODY_XROT * crouch) * w;
		out.bodyYRot = finalBodyY * w;
		out.bodyZRot = finalBodyZ * w;
		out.bodyXOffsetPx = neckX * w;
		out.bodyYOffsetPx = (neckY - VANILLA_CROUCH_BODY_Y * crouch) * w;
		out.bodyZOffsetPx = neckZ * w;

		// 2. Head pinned to neck, chin tucked slightly looking straight ahead through the exit
		out.headXRot = (0.24f - vanillaHeadXRad * 0.70f) * w;
		out.headYRot = (-vanillaHeadYRad * 0.30f) * w;
		out.headZRot = (-finalBodyZ * 0.5f) * w;
		out.headXOffsetPx = out.bodyXOffsetPx;
		out.headYOffsetPx = (neckY - (VANILLA_CROUCH_BODY_Y + VANILLA_CROUCH_HEAD_EXTRA_Y) * crouch) * w;
		out.headZOffsetPx = out.bodyZOffsetPx;

		// 3. Legs Feet-First Pike (legXRot < 0 -> feet lead forward over sill, then lower for running exit)
		float hipYOff = (waistY - 12.0f) * w;
		float hipZOff = (waistZ - VANILLA_CROUCH_LEG_Z * crouch) * w;
		float pikeAngle = -Mth.lerp(tightness, 1.15f, 1.42f);
		float exitDrop = HydrostatMath.clampFiniteZero((u - 0.70f) / 0.30f, 0.0f, 1.0f);
		float legPike = Mth.lerp(exitDrop, pikeAngle, -0.55f);
		out.rightLegXRot = ((legPike + (rightDominant ? -0.06f : 0.06f)) - vanillaRightLegXRot) * w;
		out.leftLegXRot = ((legPike + (rightDominant ? 0.06f : -0.06f)) - vanillaLeftLegXRot) * w;
		out.rightLegYRot = 0.0f;
		out.leftLegYRot = 0.0f;
		out.rightLegZRot = -0.06f * w;
		out.leftLegZRot = 0.06f * w;
		out.rightLegXOffsetPx = waistX * w;
		out.leftLegXOffsetPx = waistX * w;
		out.rightLegYOffsetPx = hipYOff;
		out.leftLegYOffsetPx = hipYOff;
		out.rightLegZOffsetPx = hipZOff;
		out.leftLegZOffsetPx = hipZOff;
		out.legOverrideWeight = w;

		// 4. Arms Overhead Bar Pull-Through (sweep from front-above -2.52 rad to back-above -3.55 rad)
		float overheadSweep = Mth.lerp(u, -2.52f, -3.55f);
		out.rightArmXRot = (overheadSweep - 0.05f * side - VANILLA_CROUCH_ARM_XROT * crouch - vanillaRightArmXRot) * w;
		out.leftArmXRot = (overheadSweep + 0.05f * side - VANILLA_CROUCH_ARM_XROT * crouch - vanillaLeftArmXRot) * w;
		out.rightArmZRot = 0.14f * w;
		out.leftArmZRot = -0.14f * w;
		out.rightArmZOffsetPx = 0.0f;
		out.leftArmZOffsetPx = 0.0f;
		out.rightArmOverrideWeight = 0.94f * w;
		out.leftArmOverrideWeight = 0.94f * w;
		out.hasExplicitArmOffsets = false;
		out.preCancelledVanilla = true;
	}

	public void reset() {
		this.rollSignalActive = false;
		this.rollVisualActive = false;
		this.rollPhase = 0.0f;
		this.rollSide = 1;
		this.underActive = false;
		this.prevUnderActive = false;
		this.underClearanceBlocks = 1.0f;
		this.underHasSill = true;
		this.underProgress = 0.0f;
		this.underSpring.reset();
		this.underAxialSpinTimer = 0.0f;
		this.lowCeilingCrawlActive = false;
		this.prevLowCeilingCrawlActive = false;
		this.proneFlipProgress = 0.0f;
		this.turningToProne = false;
		this.postManeuverSettleTimer = 0.0f;
		this.crawlPhase = 0.0f;
		this.crawlMoveAct = 0.0f;
		this.prevEx = 0.0;
		this.prevEz = 0.0;
		this.hasPrevPos = false;
		this.exitTransitionDuration = FAST_EXIT_TRANSITION_DURATION;
		this.transitionTriggered = false;
	}
}
