package dev.ludoista.hydrostat.client.physics;

import net.minecraft.util.Mth;

/**
 * Zero-allocation grounded gait choreographer driven directly by {@link ProceduralFootStepper}.
 * Extracts a continuous master gait phase from actual foot swings (including sprint overlap),
 * shapes waves via {@code tanh}, computes figure-8 pelvis motion with Walk-to-Sprint vertical
 * phase inversion, cervical head stabilization, single-segment virtual knee tuck, and
 * phase-lagged decoupled arm motion with virtual elbow convergence.
 */
public final class GroundedGaitChoreographer {
	private static final float SOFT_CLAMP_KNEE_RATIO = 0.65f;
	private static final float PHASE_CHASE_RATE = 55.0f;
	private static final float WALK_RECOIL_DELAY_RAD = 1.0f; // ~16% step delay at 2x frequency (0.50 rad in phi)
	private static final float HEAD_BOB_LAG_RAD = 0.94f; // ~15% step delay at 2x frequency

	private boolean phaseInitialized;
	private float laggedArmDrive;

	// Master phase [0, 2*PI): [0..PI) = right swing, [PI..2*PI) = left swing
	public float masterPhaseRad;
	public float gaitEnvelope;

	// Pelvis & torso artistic targets
	public float pelvisBouncePx;
	public float pelvisShiftXPx;
	public float torsoYawRad;
	public float torsoRollRad;
	public float torsoPitchBonusRad;
	public float torsoForwardDriveZPx;
	public float recoilImpactImpulse;

	// Virtual knee tuck (pivot cheating for single-segment legs)
	public float rightKneeTuckYPx;
	public float rightKneeTuckZPx;
	public float leftKneeTuckYPx;
	public float leftKneeTuckZPx;

	// Decoupled arm swing targets (phase-lagged + virtual elbow cheat + sprint bias)
	public float rightArmXRot;
	public float rightArmYRot;
	public float rightArmZRot;
	public float rightArmXOff;
	public float rightArmZOff;

	public float leftArmXRot;
	public float leftArmYRot;
	public float leftArmZRot;
	public float leftArmXOff;
	public float leftArmZOff;

	/**
	 * Resets all internal phase and output buffers.
	 */
	public void reset() {
		this.phaseInitialized = false;
		this.masterPhaseRad = 0.0f;
		this.gaitEnvelope = 0.0f;
		this.laggedArmDrive = 0.0f;
		clearOutputs();
	}

	/**
	 * Evaluates grounded gait choreography from the current foot stepper state.
	 * Safe under {@code dt == 0.0f} (freezes phase/envelope without NaN).
	 */
	public void evaluate(
		boolean rightSwinging,
		float rightSwingProgress,
		float rightStepDeltaY,
		boolean leftSwinging,
		float leftSwingProgress,
		float leftStepDeltaY,
		boolean lastSteppedRight,
		boolean rightJustPlanted,
		boolean leftJustPlanted,
		float rightLocalFwdBlocks,
		float leftLocalFwdBlocks,
		float rightLocalRightBlocks,
		float leftLocalRightBlocks,
		float horizSpeed,
		float localVelFwd,
		float walkBlend,
		float sprintBlend,
		float groundedWeight,
		boolean isCrouching,
		boolean strafeRightInFront,
		float gaitSnappiness,
		float pelvisRecoilIntensity,
		float kneeTuckIntensity,
		float elbowCheatIntensity,
		float armPhaseLag,
		float dt
	) {
		float safeDt = (!Float.isFinite(dt) || dt < 0.0f) ? 0.0f : Math.min(dt, MuscleJoint.MAX_DT);
		float safeSprint = isCrouching ? 0.0f : clamp(sprintBlend, 0.0f, 1.0f);
		float safeWalk = clamp(walkBlend, 0.0f, 1.0f);
		float safeGrounded = clamp(groundedWeight, 0.0f, 1.0f);
		float safeSnap = clamp(gaitSnappiness, 0.5f, 2.0f);
		float safeRecoil = clamp(pelvisRecoilIntensity, 0.0f, 1.5f);
		float safeKnee = clamp(kneeTuckIntensity, 0.0f, 1.5f);
		float safeElbow = clamp(elbowCheatIntensity, 0.0f, 1.5f);
		float safeLag = clamp(armPhaseLag, 0.0f, 0.25f);

		boolean anySwinging = rightSwinging || leftSwinging;
		float moveWeight = clamp((horizSpeed - 0.12f) / 0.85f, 0.0f, 1.0f);
		float targetEnv = (anySwinging || horizSpeed > 0.20f)
			? Math.max(moveWeight, anySwinging ? 0.35f : 0.0f) * safeGrounded
			: 0.0f;

		if (safeDt > 1.0e-6f) {
			float envRate = targetEnv > this.gaitEnvelope ? 11.0f : 9.0f;
			this.gaitEnvelope += (targetEnv - this.gaitEnvelope) * clamp(safeDt * envRate, 0.0f, 1.0f);
			if (targetEnv <= 1.0e-4f && this.gaitEnvelope < 0.002f) {
				this.gaitEnvelope = 0.0f;
			}

			if (anySwinging) {
				float targetPhase = resolveTargetPhase(rightSwinging, rightSwingProgress, leftSwinging, leftSwingProgress, lastSteppedRight);
				if (!this.phaseInitialized) {
					this.masterPhaseRad = targetPhase;
					this.phaseInitialized = true;
				} else {
					advancePhaseForward(targetPhase, safeDt);
				}
			}
		}

		float env = this.gaitEnvelope;
		if (env <= 1.0e-4f) {
			clearOutputs();
			return;
		}

		float phi = this.masterPhaseRad;
		float waveK = clamp(Mth.lerp(safeSprint, 1.35f, 2.35f) * safeSnap, 0.1f, 3.5f);
		float crouchDamp = isCrouching ? 0.30f : 1.0f;
		float fwdAlignAbs = horizSpeed > 0.25f ? clamp(Math.abs(localVelFwd) / horizSpeed, 0.0f, 1.0f) : 1.0f;
		float fwdGaitWeight = clamp((fwdAlignAbs - 0.28f) / 0.42f, 0.0f, 1.0f);
		float strafeWeight = (1.0f - fwdGaitWeight) * moveWeight;

		// 1. Vertical Pelvis Bounce (2x frequency) with Walk-to-Sprint phase inversion:
		// Walk (sprint=0): +Y (Down/Recoil) peaks ~16% after contact; -Y (Up) peaks after Passing.
		// Sprint (sprint=1): delay blends to 0 so -Y (Up / airborne lift) peaks RIGHT AT THE STRIDE APEX
		// (phi = 0 / PI, legs & arms fully extended) and +Y (Down / grounded support) at mid-stance (phi = PI/2).
		float recoilDelay = Mth.lerp(safeSprint, WALK_RECOIL_DELAY_RAD, 0.0f);
		float bouncePhase = 2.0f * phi - recoilDelay + Mth.PI * safeSprint;
		float rawBounce = shapeWave(Mth.cos(bouncePhase), waveK * 0.75f);
		float bounceAmpPx = Mth.lerp(safeSprint, 0.80f, 1.75f) * safeRecoil * crouchDamp;
		this.pelvisBouncePx = rawBounce * bounceAmpPx * env;

		// Terrain step-down recoil impulse & stride-apex torso pitch drive:
		// Upright/compact through mid-stance (Passing), leaning forward dynamically into each stride apex!
		float stepDownImpulse = 0.0f;
		if (rightJustPlanted && rightStepDeltaY < -0.05f) {
			stepDownImpulse = Math.max(stepDownImpulse, clamp(-rightStepDeltaY * 18.0f, 0.0f, 14.0f));
		}
		if (leftJustPlanted && leftStepDeltaY < -0.05f) {
			stepDownImpulse = Math.max(stepDownImpulse, clamp(-leftStepDeltaY * 18.0f, 0.0f, 14.0f));
		}
		this.recoilImpactImpulse = stepDownImpulse * safeRecoil * env;

		float activeStepUp = 0.0f;
		if (rightSwinging && rightStepDeltaY > 0.05f) {
			activeStepUp = Math.max(activeStepUp, rightStepDeltaY * Mth.sin(clamp(rightSwingProgress, 0.0f, 1.0f) * Mth.PI));
		}
		if (leftSwinging && leftStepDeltaY > 0.05f) {
			activeStepUp = Math.max(activeStepUp, leftStepDeltaY * Mth.sin(clamp(leftSwingProgress, 0.0f, 1.0f) * Mth.PI));
		}
		float apexFactor = Math.max(0.0f, -rawBounce);
		float strideApexPitch = (0.045f * safeWalk + 0.145f * safeSprint) * apexFactor * env;
		this.torsoPitchBonusRad = (clamp(activeStepUp * 0.24f, 0.0f, 0.16f) * env + strideApexPitch) * crouchDamp;

		// 2. Lateral Weight Transfer: keep forward walk/sprint clean (ZERO hip wiggle / "rebolado"),
		// reserving lateral shift & roll strictly for lateral strafing crossovers.
		float phaseShiftX = shapeWave(Mth.sin(phi), waveK * 0.70f);
		float shiftAmpPx = 0.55f * strafeWeight * safeRecoil * crouchDamp;
		this.pelvisShiftXPx = phaseShiftX * shiftAmpPx * env;

		// Real geometric leg separation in [-1, 1]:
		// +1 when RIGHT leg is ahead of LEFT leg (rightLocalFwd > leftLocalFwd)
		// -1 when LEFT leg is ahead of RIGHT leg (leftLocalFwd > rightLocalFwd)
		//  0 at mid-stance / Passing (both legs aligned under the body)
		float refStrideBlocks = Mth.lerp(safeSprint, 0.56f, 0.88f);
		float legSepRaw = clamp((rightLocalFwdBlocks - leftLocalFwdBlocks) / refStrideBlocks, -1.0f, 1.0f);
		float oppositionWave = shapeWave(legSepRaw, waveK);

		// 3. Torso Horizontal Rotation (1x, Actions & Stuff shoulder-led counter-rotation, locked to real legs):
		// oppositionWave > 0 (right leg ahead) -> body.yRot > 0 (left shoulder forward -Z, right shoulder back +Z)
		// oppositionWave < 0 (left leg ahead)  -> body.yRot < 0 (right shoulder forward -Z, left shoulder back +Z)
		// oppositionWave = 0 (Passing)         -> body.yRot = 0 (torso squared)
		float walkSprintYaw = oppositionWave * Mth.lerp(safeSprint, 0.30f, 0.46f) * fwdGaitWeight;
		float strafeLaneSign = strafeRightInFront ? -1.0f : 1.0f;
		float strafeYaw = clamp(phaseShiftX * 0.16f + (rightLocalRightBlocks - leftLocalRightBlocks - 0.12f) * 0.30f * strafeLaneSign, -0.28f, 0.28f) * strafeWeight;
		this.torsoYawRad = (walkSprintYaw + strafeYaw) * env;

		float rollWave = shapeWave(Mth.sin(phi - 0.35f), waveK * 0.65f);
		this.torsoRollRad = rollWave * (0.075f * strafeWeight) * safeRecoil * crouchDamp * env;

		float runEnergy = (!isCrouching) ? clamp((horizSpeed - 1.6f) / 4.0f, 0.0f, 1.0f) : 0.0f;
		this.torsoForwardDriveZPx = (-0.40f * runEnergy - 1.35f * safeSprint) * env;

		// 4. Virtual Knee Tuck (pivot cheating during Passing, strictly 0 at t = 0 and t = 1)
		float kneeScale = safeKnee * env * (isCrouching ? 0.35f : 1.0f);
		float baseKneeLiftPx = Mth.lerp(safeSprint, 1.10f, 2.40f);

		if (rightSwinging) {
			float arc = computeKneeTuckArc(rightSwingProgress);
			float stepBoost = rightStepDeltaY > 0.0f ? clamp(rightStepDeltaY * 1.65f, 0.0f, 1.85f) : 0.0f;
			float lift = (baseKneeLiftPx + stepBoost) * arc * kneeScale;
			this.rightKneeTuckYPx = -lift;
			this.rightKneeTuckZPx = -lift * 0.42f;
		} else {
			this.rightKneeTuckYPx = 0.0f;
			this.rightKneeTuckZPx = 0.0f;
		}

		if (leftSwinging) {
			float arc = computeKneeTuckArc(leftSwingProgress);
			float stepBoost = leftStepDeltaY > 0.0f ? clamp(leftStepDeltaY * 1.65f, 0.0f, 1.85f) : 0.0f;
			float lift = (baseKneeLiftPx + stepBoost) * arc * kneeScale;
			this.leftKneeTuckYPx = -lift;
			this.leftKneeTuckZPx = -lift * 0.42f;
		} else {
			this.leftKneeTuckYPx = 0.0f;
			this.leftKneeTuckZPx = 0.0f;
		}

		// 6. Decoupled Arms: locked to real leg opposition with smooth organic curve (no robotic tanh snap)
		// and subtle overlapping-action lag (never inverts opposition).
		// armOppWave > 0 (right leg ahead) -> rightArm swings BACK (+xRot), leftArm swings FORWARD (-xRot)
		// armOppWave < 0 (left leg ahead)  -> rightArm swings FORWARD (-xRot), leftArm swings BACK (+xRot)
		float armOppWave = shapeWave(legSepRaw, clamp(waveK * 0.42f, 0.1f, 1.10f));
		if (safeDt > 1.0e-6f) {
			if (safeLag <= 0.005f) {
				this.laggedArmDrive = armOppWave;
			} else {
				float lagRate = Mth.lerp(clamp(safeLag / 0.25f, 0.0f, 1.0f), 42.0f, 16.0f);
				this.laggedArmDrive += (armOppWave - this.laggedArmDrive) * clamp(safeDt * lagRate, 0.0f, 1.0f);
			}
		}
		float rawArmWave = this.laggedArmDrive;
		float armDrive = fwdGaitWeight * (isCrouching ? 0.30f : 1.0f) * env;
		float fwdAmp = Mth.lerp(safeSprint, 0.54f, 1.36f) * (0.45f + 0.55f * safeWalk);
		float backAmp = Mth.lerp(safeSprint, 0.46f, 1.22f) * (0.45f + 0.55f * safeWalk);
		float sprintFwdBias = -0.14f * safeSprint * armDrive;

		float rSwing = (rawArmWave < 0.0f ? (rawArmWave * fwdAmp) : (rawArmWave * backAmp)) * armDrive + sprintFwdBias;
		float lSwing = (-rawArmWave < 0.0f ? (-rawArmWave * fwdAmp) : (-rawArmWave * backAmp)) * armDrive + sprintFwdBias;

		float rFwdFactor = clamp(-rSwing / 0.95f, 0.0f, 1.20f);
		float lFwdFactor = clamp(-lSwing / 0.95f, 0.0f, 1.20f);
		float rBackFactor = clamp(rSwing / 0.95f, 0.0f, 1.20f);
		float lBackFactor = clamp(lSwing / 0.95f, 0.0f, 1.20f);

		float elbowFactor = safeElbow * armDrive;
		float sprintArmArc = safeSprint * armDrive;
		float strafeBalanceZ = 0.04f * strafeWeight * env;

		this.rightArmXRot = rSwing;
		this.leftArmXRot = lSwing;

		// Virtual elbow cheat: inward chest convergence (yRot + zRot) & forward shoulder reach (-zOff) on forward swing,
		// and clean outward flare (+zRot / -zRot) when sweeping behind the hip in sprint (open silhouette).
		this.rightArmYRot = (-0.36f * rFwdFactor + 0.24f * rBackFactor * safeSprint) * elbowFactor;
		this.leftArmYRot = (0.36f * lFwdFactor - 0.24f * lBackFactor * safeSprint) * elbowFactor;

		float rClearZ = Mth.lerp(clamp(rFwdFactor, 0.0f, 1.0f), 0.24f, -0.10f * safeElbow) * sprintArmArc
			- 0.07f * rFwdFactor * elbowFactor * (1.0f - safeSprint);
		float lClearZ = Mth.lerp(clamp(lFwdFactor, 0.0f, 1.0f), -0.24f, 0.10f * safeElbow) * sprintArmArc
			+ 0.07f * lFwdFactor * elbowFactor * (1.0f - safeSprint);
		this.rightArmZRot = rClearZ + strafeBalanceZ;
		this.leftArmZRot = lClearZ - strafeBalanceZ;

		this.rightArmXOff = Mth.lerp(clamp(rFwdFactor, 0.0f, 1.0f), -0.18f, 0.16f) * sprintArmArc;
		this.leftArmXOff = Mth.lerp(clamp(lFwdFactor, 0.0f, 1.0f), 0.18f, -0.16f) * sprintArmArc;

		this.rightArmZOff = -0.85f * rFwdFactor * elbowFactor;
		this.leftArmZOff = -0.85f * lFwdFactor * elbowFactor;
	}

	private void clearOutputs() {
		this.pelvisBouncePx = 0.0f;
		this.pelvisShiftXPx = 0.0f;
		this.torsoYawRad = 0.0f;
		this.torsoRollRad = 0.0f;
		this.torsoPitchBonusRad = 0.0f;
		this.torsoForwardDriveZPx = 0.0f;
		this.recoilImpactImpulse = 0.0f;
		this.rightKneeTuckYPx = 0.0f;
		this.rightKneeTuckZPx = 0.0f;
		this.leftKneeTuckYPx = 0.0f;
		this.leftKneeTuckZPx = 0.0f;
		this.rightArmXRot = 0.0f;
		this.rightArmYRot = 0.0f;
		this.rightArmZRot = 0.0f;
		this.rightArmXOff = 0.0f;
		this.rightArmZOff = 0.0f;
		this.leftArmXRot = 0.0f;
		this.leftArmYRot = 0.0f;
		this.leftArmZRot = 0.0f;
		this.leftArmXOff = 0.0f;
		this.leftArmZOff = 0.0f;
	}

	private static float resolveTargetPhase(
		boolean rightSwinging,
		float rightSwingProgress,
		boolean leftSwinging,
		float leftSwingProgress,
		boolean lastSteppedRight
	) {
		float rProg = clamp(rightSwingProgress, 0.0f, 1.0f);
		float lProg = clamp(leftSwingProgress, 0.0f, 1.0f);
		if (rightSwinging && !leftSwinging) {
			return rProg * Mth.PI;
		}
		if (leftSwinging && !rightSwinging) {
			return Mth.PI + lProg * Mth.PI;
		}
		// Sprint overlap (both legs swinging simultaneously): follow the most recently launched foot
		return lastSteppedRight ? (rProg * Mth.PI) : (Mth.PI + lProg * Mth.PI);
	}

	private void advancePhaseForward(float targetPhase, float dt) {
		float signedDelta = wrapRadiansSigned(targetPhase - this.masterPhaseRad);
		float forwardDelta;
		if (signedDelta >= 0.0f) {
			forwardDelta = signedDelta;
		} else if (signedDelta < -Mth.HALF_PI) {
			// Target wrapped around 2*PI ahead of current phase
			forwardDelta = signedDelta + Mth.TWO_PI;
		} else {
			// Current phase is slightly ahead (e.g., sprint overlap handoff): hold without jumping backward
			forwardDelta = 0.0f;
		}

		float alpha = clamp(dt * PHASE_CHASE_RATE, 0.0f, 1.0f);
		float next = this.masterPhaseRad + forwardDelta * alpha;
		this.masterPhaseRad = wrapRadiansPositive(next);
	}

	private static float computeKneeTuckArc(float progress) {
		float t = clamp(progress, 0.0f, 1.0f);
		if (t <= 1.0e-5f || t >= 1.0f - 1.0e-5f) {
			return 0.0f;
		}
		float s = Mth.sin(t * Mth.PI);
		return s * s; // Smoothly concentrated around Passing (t = 0.5), strictly 0 at t = 0 and t = 1
	}

	/**
	 * Normalized {@code tanh} wave-shaping in {@code [-1, 1]}.
	 * Linear as {@code k -> 0}, progressively crisper and punchier for higher {@code k}.
	 */
	public static float shapeWave(float sinVal, float k) {
		if (!Float.isFinite(sinVal) || !Float.isFinite(k)) {
			return 0.0f;
		}
		float clampedSin = clamp(sinVal, -1.0f, 1.0f);
		if (k <= 0.05f) {
			return clampedSin;
		}
		double tk = Math.tanh(k);
		if (tk <= 1.0e-6) {
			return clampedSin;
		}
		return clamp((float) (Math.tanh(k * clampedSin) / tk), -1.0f, 1.0f);
	}

	/**
	 * C1-continuous soft-knee clamp: strictly linear up to {@code 65%} of {@code limit},
	 * then smoothly saturates via {@code tanh} to an asymptote at {@code +-limit}.
	 */
	public static float softClamp(float value, float limit) {
		if (!Float.isFinite(value) || !Float.isFinite(limit) || limit <= 0.0f) {
			return 0.0f;
		}
		float absV = Math.abs(value);
		float knee = limit * SOFT_CLAMP_KNEE_RATIO;
		if (absV <= knee) {
			return value;
		}
		float headroom = limit - knee;
		float excess = absV - knee;
		float saturated = knee + headroom * (float) Math.tanh(excess / headroom);
		if (saturated > limit) {
			saturated = limit;
		}
		return value < 0.0f ? -saturated : saturated;
	}

	/**
	 * Computes exact shoulder pivot offset deltas (dx, dy, dz) for a point {@code (sx, sy, 0)}
	 * rotated by {@code R_z(bZRot) * R_y(bYRot) * R_x(bXRot)} (matching {@code ModelPart#translateAndRotate}).
	 */
	public static float shoulderDeltaX(float sx, float sy, float sinX, float cosX, float sinY, float cosY, float sinZ, float cosZ) {
		float x2 = sx * cosY + sy * sinX * sinY;
		float y2 = sy * cosX;
		return (x2 * cosZ - y2 * sinZ) - sx;
	}

	public static float shoulderDeltaY(float sx, float sy, float sinX, float cosX, float sinY, float cosY, float sinZ, float cosZ) {
		float x2 = sx * cosY + sy * sinX * sinY;
		float y2 = sy * cosX;
		return (x2 * sinZ + y2 * cosZ) - sy;
	}

	public static float shoulderDeltaZ(float sx, float sy, float sinX, float sinY, float cosY) {
		return -sx * sinY + sy * sinX * cosY;
	}

	static float wrapRadiansSigned(float rad) {
		float wrapped = rad % Mth.TWO_PI;
		if (wrapped > Mth.PI) {
			wrapped -= Mth.TWO_PI;
		} else if (wrapped < -Mth.PI) {
			wrapped += Mth.TWO_PI;
		}
		return wrapped;
	}

	private static float wrapRadiansPositive(float rad) {
		float wrapped = rad % Mth.TWO_PI;
		return wrapped < 0.0f ? (wrapped + Mth.TWO_PI) : wrapped;
	}

	private static float clamp(float value, float min, float max) {
		if (!Float.isFinite(value)) {
			return 0.0f;
		}
		return value < min ? min : (value > max ? max : value);
	}
}
