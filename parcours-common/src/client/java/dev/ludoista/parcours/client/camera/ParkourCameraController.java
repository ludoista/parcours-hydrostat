package dev.ludoista.parcours.client.camera;

import dev.ludoista.parcours.state.VaultType;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;

/**
 * First-person cinematic camera feedback for Parcours (zero heap allocation):
 * <ul>
 *   <li>Smooth vertical compensation (~0.10s critically damped) for {@code maxUpStep} + {@code eyeHeight} transitions</li>
 *   <li>Vault-type-specific camera feedback ({@code STEP}, {@code SPEED}, {@code LAZY}, {@code KONG} + Long Kong effort FOV pulse)</li>
 *   <li>Tactile Cat Leap vertical/pitch compression (keeping Cat Hang 100% free to look around) and Climb-Up lift</li>
 *   <li>Progressive Flow FOV boost (ready for YACL configuration)</li>
 * </ul>
 */
public final class ParkourCameraController {
	private static final float MIN_DT = 1.0e-4f;
	private static final float MAX_DT = 0.05f;
	private static final double NANOS_TO_SECONDS = 1.0e-9;
	private static final float DEFAULT_VAULT_ROLL_DEGREES = 6.0f;

	/** Configurable base roll scale for Speed Vault (degrees). */
	public static float vaultRollDegrees = DEFAULT_VAULT_ROLL_DEGREES;
	/** Configurable maximum progressive FOV boost at flow == 1.0 (8% -> ~+5.5 to +7 deg). */
	public static float flowFovBoostScale = 0.08f;
	/** Optional full 0 -> 360 deg quintic first-person pitch roll (default false = comfortable shoulder dive). */
	public static boolean fullFirstPersonRoll = false;

	private static long lastFrameNanos;

	// Critically damped vertical step-up / Cat Leap camera compensation (blocks)
	private static final DampedSpring stepCompSpring = new DampedSpring();

	// Critically damped vault roll (degrees)
	private static final DampedSpring rollSpring = new DampedSpring();

	// Critically damped vault / Cat pitch (degrees; >0 dips downward, <0 lifts upward)
	private static final DampedSpring pitchSpring = new DampedSpring();
	private static boolean kongReliefPending;

	// Critically damped subtle yaw twist for LAZY exit (degrees)
	private static final DampedSpring yawSpring = new DampedSpring();

	// Transient FOV effort surge for Long Kong push-off (decays smoothly to 0)
	private static float effortFovPulse;

	// Ultra-subtle rhythmic micro-sway during Cat Hang lateral traverse (zero nausea)
	private static float catTraverseSpeed;
	private static float catTraverseActivity;
	private static float catTraversePhase;

	// First-person lean-out micro-offset (+faceNormal * 0.12) when spotting sideways/behind in CAT_HANG
	private static float catLeanOutTargetX;
	private static float catLeanOutTargetZ;
	private static float catLeanOutX;
	private static float catLeanOutZ;

	// Subtle continuous Slide camera tilt (~4 deg * -tuckSide roll + light pitch)
	private static float slideRollTargetDeg;
	private static float slidePitchTargetDeg;
	private static float slideRollDeg;
	private static float slidePitchDeg;

	// Centrifugal Pole Spin roll (up to ±10 deg away from pole axis) & Ceiling Grip rhythmic micro-sway
	private static float poleSpinRollTargetDeg;
	private static float poleSpinRollDeg;
	private static float ceilingSwayActivity;
	private static float ceilingSwayPhase;
	private static float ceilingSwayTargetAct;

	// Horizontal Wall-Run camera tilt (~10 deg roll tilting away from the wall face)
	private static float wallRunRollTargetDeg;
	private static float wallRunRollDeg;

	// Optional full 360-degree first-person Parkour Roll timer (0..0.48s)
	private static final float FULL_ROLL_DURATION_SEC = 0.48f;
	private static boolean fullRollActive;
	private static float fullRollElapsed;

	private ParkourCameraController() {
	}

	/**
	 * Called on the tick a Vault fires on the local player.
	 */
	public static void onVaultTriggered(VaultType vaultType, int handSide) {
		float side = handSide < 0 ? -1.0f : 1.0f;
		float rollScale = rollScale();
		kongReliefPending = false;

		switch (vaultType) {
			case STEP -> {
				rollSpring.setTarget(-side * 2.5f * rollScale, 0.11f);
				pitchSpring.setTarget(1.8f, 0.09f);
				yawSpring.clearTarget();
			}
			case SPEED -> {
				rollSpring.setTarget(-side * 6.0f * rollScale, 0.14f);
				pitchSpring.clearTarget();
				yawSpring.clearTarget();
			}
			case LAZY -> {
				rollSpring.setTarget(-side * 7.5f * rollScale, 0.15f);
				pitchSpring.clearTarget();
				yawSpring.setTarget(side * 2.6f, 0.14f);
			}
			case KONG -> {
				// Strictly zero lateral roll so the landing block stays 100% level for precision aiming
				rollSpring.clearTarget();
				pitchSpring.setTarget(4.0f, 0.10f);
				kongReliefPending = true;
				yawSpring.clearTarget();
			}
			default -> {
			}
		}
	}

	/**
	 * Called when the short Kong push-off fires after clearing the front edge.
	 */
	public static void onKongPushOff() {
		rollSpring.clearTarget();
		yawSpring.clearTarget();
		kongReliefPending = false;
		pitchSpring.setTarget(-2.5f, 0.11f);
	}

	/**
	 * Called when Space-hold effort extends a vault into a full-power Long Kong launch.
	 * Applies crisp pitch relief + brief FOV punch while keeping lateral roll strictly at 0°.
	 */
	public static void onKongEffortBoost() {
		rollSpring.clearTarget();
		kongReliefPending = false;
		pitchSpring.setTarget(-3.0f, 0.13f);
		effortFovPulse = 0.055f;
	}

	/**
	 * Called on Cat Hang / Cat Leap engagement: short tactile compression proportional to impact,
	 * settling quickly so the camera stays 100% free while hanging.
	 */
	public static void onCatEngage(float impactIntensity) {
		float clamped = Mth.clamp(impactIntensity, 0.0f, 1.0f);
		rollSpring.clearTarget();
		yawSpring.clearTarget();
		kongReliefPending = false;
		pitchSpring.setTarget(1.8f + 3.4f * clamped, 0.08f + 0.04f * clamped);
		if (clamped > 0.10f) {
			stepCompSpring.value = Mth.clamp(stepCompSpring.value - (0.06f + 0.16f * clamped), -0.95f, 0.95f);
			stepCompSpring.vel = 0.0f;
		}
	}

	/**
	 * Called when Climb-Up starts from Cat Hang: subtle forward pitch over the lip.
	 */
	public static void onCatClimbUp() {
		rollSpring.clearTarget();
		kongReliefPending = false;
		pitchSpring.setTarget(2.2f, 0.11f);
		catTraverseSpeed = 0.0f;
	}

	/**
	 * Feeds live signed lateral ledge traverse speed (blocks/sec) for ultra-subtle rhythmic grip feedback.
	 */
	public static void onCatTraverse(float traverseSpeed) {
		catTraverseSpeed = Float.isFinite(traverseSpeed) ? Mth.clamp(traverseSpeed, -4.0f, 4.0f) : 0.0f;
	}

	/**
	 * Updates smooth first-person lean-out micro-offset ({@code +faceNormal * 0.12}) when the player
	 * looks away/behind while hanging in {@code CAT_HANG}, preventing wall clipping and conveying
	 * the physical sensation of leaning back from the ledge to spot a Cat-to-Cat jump.
	 */
	public static void onCatHangCamera(boolean hanging, float wallNormalX, float wallNormalZ, float lookYawDeg) {
		if (!hanging) {
			catLeanOutTargetX = 0.0f;
			catLeanOutTargetZ = 0.0f;
			return;
		}
		float fnLenSq = wallNormalX * wallNormalX + wallNormalZ * wallNormalZ;
		if (fnLenSq < 1.0e-4f) {
			catLeanOutTargetX = 0.0f;
			catLeanOutTargetZ = 0.0f;
			return;
		}
		float invFn = 1.0f / Mth.sqrt(fnLenSq);
		float fnX = wallNormalX * invFn;
		float fnZ = wallNormalZ * invFn;
		float wallYawDeg = (float) Math.toDegrees(Math.atan2(fnX, -fnZ));
		float absRelYaw = Math.abs(Mth.wrapDegrees(lookYawDeg - wallYawDeg));
		float t = Mth.clamp((absRelYaw - 65.0f) / 80.0f, 0.0f, 1.0f);
		float smooth = t * t * (3.0f - 2.0f * t);
		float offsetDist = 0.12f * smooth;
		catLeanOutTargetX = fnX * offsetDist;
		catLeanOutTargetZ = fnZ * offsetDist;
	}

	/**
	 * Called on vertical Wall-Run / Dyno hop from Cat Hang: crisp upward pitch lift, zero lateral roll.
	 */
	public static void onCatDyno() {
		rollSpring.clearTarget();
		yawSpring.clearTarget();
		kongReliefPending = false;
		pitchSpring.setTarget(-2.2f, 0.10f);
		catTraverseSpeed = 0.0f;
		catLeanOutTargetX = 0.0f;
		catLeanOutTargetZ = 0.0f;
	}

	/**
	 * Called on Cat-to-Cat wall kick-off: subtle upward pitch lift + brief FOV pulse, zero lateral roll.
	 */
	public static void onCatToCat() {
		rollSpring.clearTarget();
		kongReliefPending = false;
		pitchSpring.setTarget(-2.4f, 0.10f);
		effortFovPulse = Math.max(effortFovPulse, 0.035f);
		catTraverseSpeed = 0.0f;
		catLeanOutTargetX = 0.0f;
		catLeanOutTargetZ = 0.0f;
	}

	/**
	 * Called on airborne Wall Kick (Tic-Tac): crisp ~6° roll tilting away from the kicked wall + light pitch lift.
	 */
	public static void onWallKick(int kickLegSide) {
		float side = kickLegSide < 0 ? -1.0f : 1.0f;
		kongReliefPending = false;
		rollSpring.setTarget(-side * 6.0f * rollScale(), 0.12f);
		pitchSpring.setTarget(-1.8f, 0.09f);
		yawSpring.clearTarget();
	}

	/**
	 * Updates subtle continuous first-person camera feedback during a Slide (~4 deg roll + light pitch).
	 */
	public static void onSlideState(boolean active, int tuckSide, float slopePitchRad) {
		if (!active) {
			slideRollTargetDeg = 0.0f;
			slidePitchTargetDeg = 0.0f;
			return;
		}
		float side = tuckSide < 0 ? -1.0f : 1.0f;
		slideRollTargetDeg = -side * 4.0f * rollScale();
		float slopeDeg = Float.isFinite(slopePitchRad) ? (slopePitchRad * Mth.RAD_TO_DEG) : 0.0f;
		slidePitchTargetDeg = Mth.clamp(-1.6f + slopeDeg * 0.10f, -2.5f, 3.0f);
	}

	/**
	 * Updates smooth centrifugal first-person camera roll (up to {@code ±10°} leaning away from the pole axis)
	 * proportional to signed angular velocity {@code omegaRadPerTick} during {@code POLE_SPIN}.
	 */
	public static void onPoleSpinState(boolean active, float omegaRadPerTick) {
		if (!active || !Float.isFinite(omegaRadPerTick)) {
			poleSpinRollTargetDeg = 0.0f;
			return;
		}
		float norm = Mth.clamp(omegaRadPerTick / 0.55f, -1.0f, 1.0f);
		poleSpinRollTargetDeg = norm * 10.0f * rollScale();
	}

	/**
	 * Crisp subtle pitch/FOV feedback when ejecting tangentially from {@code POLE_SPIN} or jumping from {@code POLE_HOLD}.
	 */
	public static void onPoleEject(boolean fromSpin) {
		poleSpinRollTargetDeg = 0.0f;
		kongReliefPending = false;
		pitchSpring.setTarget(fromSpin ? -2.0f : -1.8f, 0.10f);
		if (fromSpin) {
			effortFovPulse = Math.max(effortFovPulse, 0.035f);
		}
	}

	/**
	 * Feeds live ceiling-grid traverse distance and speed for subtle rhythmic hand-swap micro-sway.
	 */
	public static void onCeilingGripState(boolean active, float traverseDistBlocks, float speedBps) {
		if (!active || !Float.isFinite(traverseDistBlocks) || !Float.isFinite(speedBps)) {
			ceilingSwayTargetAct = 0.0f;
			return;
		}
		ceilingSwayTargetAct = Mth.clamp(speedBps / 3.1f, 0.0f, 1.0f);
		ceilingSwayPhase = (traverseDistBlocks / 0.45f) * Mth.PI;
	}

	/**
	 * Updates smooth first-person camera roll (~10.0 deg away from the wall) during Horizontal Wall-Run.
	 */
	public static void onWallRunState(boolean active, int wallSide) {
		if (!active) {
			wallRunRollTargetDeg = 0.0f;
			return;
		}
		float side = wallSide < 0 ? -1.0f : 1.0f;
		wallRunRollTargetDeg = -side * 10.0f * rollScale();
	}

	/**
	 * Tactile vertical micro-pulse on {@code stepCompSpring} for each of the 3 Wall-Run strides (ticks 1, 5, 9).
	 */
	public static void onWallRunStep(int stepIndex) {
		float pulse = stepIndex == 2 ? 0.045f : 0.038f;
		stepCompSpring.value = Mth.clamp(stepCompSpring.value - pulse, -0.95f, 0.95f);
		stepCompSpring.vel = 0.0f;
	}

	/**
	 * Explosive Wall-Run Kick-Off feedback: clears wall roll and adds crisp upward pitch + subtle FOV surge.
	 */
	public static void onWallRunKickOff(int wallSide) {
		wallRunRollTargetDeg = 0.0f;
		float side = wallSide < 0 ? -1.0f : 1.0f;
		kongReliefPending = false;
		rollSpring.setTarget(-side * 5.0f * rollScale(), 0.11f);
		pitchSpring.setTarget(-2.2f, 0.10f);
		effortFovPulse = Math.max(effortFovPulse, 0.035f);
	}

	/**
	 * Crisp subtle lift when performing a frontal Lache jump off {@code CEILING_GRIP}.
	 */
	public static void onCeilingLache() {
		ceilingSwayTargetAct = 0.0f;
		kongReliefPending = false;
		pitchSpring.setTarget(-2.2f, 0.10f);
		effortFovPulse = Math.max(effortFovPulse, 0.025f);
	}

	/**
	 * Quick smooth first-person head duck when tucking through an {@code UNDER} aperture.
	 */
	public static void onUnderTriggered() {
		kongReliefPending = false;
		stepCompSpring.value = Mth.clamp(stepCompSpring.value - 0.14f, -0.95f, 0.95f);
		stepCompSpring.vel = 0.0f;
		pitchSpring.setTarget(3.5f, 0.12f);
	}

	/**
	 * Tense horizontal dive camera feedback when threading a confined 1-block window ({@code DIVE_VAULT}).
	 */
	public static void onDiveVaultTriggered(int dominantSide) {
		float side = dominantSide < 0 ? -1.0f : 1.0f;
		kongReliefPending = false;
		yawSpring.clearTarget();
		stepCompSpring.value = Mth.clamp(stepCompSpring.value - 0.16f, -0.95f, 0.95f);
		stepCompSpring.vel = 0.0f;
		pitchSpring.setTarget(5.2f, 0.14f);
		rollSpring.setTarget(-side * 3.5f * rollScale(), 0.14f);
	}

	/**
	 * Heavy vertical & pitch compression when landing from a committed Dive-Vault without rolling ({@code Pitch-Debt Stumble}).
	 */
	public static void onDiveStumbleLanding() {
		kongReliefPending = false;
		stepCompSpring.value = Mth.clamp(stepCompSpring.value - 0.22f, -0.95f, 0.95f);
		stepCompSpring.vel = 0.0f;
		pitchSpring.setTarget(6.5f, 0.11f);
	}

	/**
	 * Subtle kinetic camera punch when bursting through a wooden door/gate or shattering glass at high speed.
	 */
	public static void onImpactBreach(boolean isGlass) {
		kongReliefPending = false;
		if (isGlass) {
			pitchSpring.setTarget(2.6f, 0.08f);
			rollSpring.setTarget(1.8f * rollScale(), 0.07f);
			effortFovPulse = Math.max(effortFovPulse, 0.030f);
		} else {
			pitchSpring.setTarget(1.6f, 0.07f);
			effortFovPulse = Math.max(effortFovPulse, 0.018f);
		}
	}

	/**
	 * First-person Parkour Roll feedback: comfortable diagonal shoulder dive by default
	 * ({@code pitch +22 deg}, {@code roll -side * 11 deg}), or full quintic {@code 0 -> 360 deg}
	 * somersault when {@link #fullFirstPersonRoll} is {@code true}.
	 */
	public static void onRollTriggered(int side) {
		float s = side < 0 ? -1.0f : 1.0f;
		kongReliefPending = false;
		yawSpring.clearTarget();
		stepCompSpring.value = Mth.clamp(stepCompSpring.value - 0.18f, -0.95f, 0.95f);
		stepCompSpring.vel = 0.0f;
		if (fullFirstPersonRoll) {
			fullRollActive = true;
			fullRollElapsed = 0.0f;
			rollSpring.setTarget(-s * 7.0f * rollScale(), 0.24f);
			pitchSpring.clearTarget();
		} else {
			fullRollActive = false;
			fullRollElapsed = 0.0f;
			pitchSpring.setTarget(22.0f, 0.16f);
			rollSpring.setTarget(-s * 11.0f * rollScale(), 0.18f);
		}
	}

	/**
	 * Called when {@code Entity#collide} steps the local player upward or when Slide ground-snap steps downward.
	 * Accepts signed {@code stepDeltaY} clamped to {@code [-0.80, +1.60]} so descending stairs rides smoothly.
	 */
	public static void onStepUp(float stepDeltaY) {
		if (!Float.isFinite(stepDeltaY) || Math.abs(stepDeltaY) <= 0.02f) {
			return;
		}
		float clamped = Mth.clamp(stepDeltaY, -0.80f, 1.60f);
		float absorb = clamped > 0.0f ? Mth.clamp(clamped * 0.55f, 0.0f, 0.85f) : clamped * 0.85f;
		stepCompSpring.value = Mth.clamp(stepCompSpring.value - absorb, -0.95f, 0.95f);
		stepCompSpring.vel = 0.0f;
	}

	/**
	 * Advances camera springs once per render frame using a high-resolution clock.
	 */
	public static void updateFrame() {
		float dt = advanceFrameDt();
		if (dt <= 0.0f) {
			return;
		}

		// 1. Critically damped vertical step / Cat Leap compensation (omega = 30 -> settles in ~0.10s)
		stepCompSpring.step(dt, 30.0f, 30.0f, 5.0e-4f, 5.0e-3f);

		// 2. Roll spring
		rollSpring.tickHold(dt);
		rollSpring.step(dt, 26.0f, 16.0f, 0.02f, 0.05f);

		// 3. Pitch spring
		if (pitchSpring.holdTimer > 0.0f) {
			pitchSpring.holdTimer -= dt;
			if (pitchSpring.holdTimer <= 0.0f) {
				if (kongReliefPending) {
					kongReliefPending = false;
					pitchSpring.setTarget(-2.5f, 0.11f);
				} else {
					pitchSpring.clearTarget();
				}
			}
		}
		pitchSpring.step(dt, 28.0f, 16.0f, 0.02f, 0.05f);

		// 4. Subtle yaw twist spring (LAZY exit)
		yawSpring.tickHold(dt);
		yawSpring.step(dt, 22.0f, 14.0f, 0.02f, 0.05f);

		// 5. Long Kong effort FOV pulse decay (~0.22s)
		if (effortFovPulse > 1.0e-4f) {
			effortFovPulse *= (float) Math.exp(-12.0f * dt);
			if (effortFovPulse < 5.0e-4f) {
				effortFovPulse = 0.0f;
			}
		}

		// 6. Ultra-subtle Cat Hang lateral traverse micro-bob/roll (synced with 3rd-person hand grabs)
		float targetTraverseAct = Mth.clamp(Math.abs(catTraverseSpeed) / 2.0f, 0.0f, 1.0f);
		float traverseActRate = targetTraverseAct > catTraverseActivity ? 14.0f : 10.0f;
		catTraverseActivity += (targetTraverseAct - catTraverseActivity) * (1.0f - (float) Math.exp(-traverseActRate * dt));
		if (targetTraverseAct == 0.0f && catTraverseActivity < 0.004f) {
			catTraverseActivity = 0.0f;
		}
		if (catTraverseActivity > 0.004f && Math.abs(catTraverseSpeed) > 0.05f) {
			catTraversePhase += catTraverseSpeed * dt * 6.8f;
			if (catTraversePhase > Mth.TWO_PI) {
				catTraversePhase -= Mth.TWO_PI;
			} else if (catTraversePhase < -Mth.TWO_PI) {
				catTraversePhase += Mth.TWO_PI;
			}
		}

		// 7. Smooth Cat Hang spotting lean-out offset (avoids wall clipping when looking behind in 1st person)
		float leanRate = (Math.abs(catLeanOutTargetX) + Math.abs(catLeanOutTargetZ)) > 1.0e-4f ? 14.0f : 12.0f;
		float leanAlpha = 1.0f - (float) Math.exp(-leanRate * dt);
		catLeanOutX += (catLeanOutTargetX - catLeanOutX) * leanAlpha;
		catLeanOutZ += (catLeanOutTargetZ - catLeanOutZ) * leanAlpha;
		if (catLeanOutTargetX == 0.0f && Math.abs(catLeanOutX) < 1.0e-4f) {
			catLeanOutX = 0.0f;
		}
		if (catLeanOutTargetZ == 0.0f && Math.abs(catLeanOutZ) < 1.0e-4f) {
			catLeanOutZ = 0.0f;
		}

		// 8. Smooth Slide roll & pitch feedback
		float slideRate = (Math.abs(slideRollTargetDeg) > 0.01f || Math.abs(slidePitchTargetDeg) > 0.01f) ? 16.0f : 12.0f;
		float slideAlpha = 1.0f - (float) Math.exp(-slideRate * dt);
		slideRollDeg += (slideRollTargetDeg - slideRollDeg) * slideAlpha;
		slidePitchDeg += (slidePitchTargetDeg - slidePitchDeg) * slideAlpha;
		if (slideRollTargetDeg == 0.0f && Math.abs(slideRollDeg) < 0.01f) {
			slideRollDeg = 0.0f;
		}
		if (slidePitchTargetDeg == 0.0f && Math.abs(slidePitchDeg) < 0.01f) {
			slidePitchDeg = 0.0f;
		}

		// 8b. Smooth Pole Spin centrifugal roll & Ceiling Grip hand-swap micro-sway
		float poleRate = Math.abs(poleSpinRollTargetDeg) > 0.05f ? 14.0f : 10.0f;
		poleSpinRollDeg += (poleSpinRollTargetDeg - poleSpinRollDeg) * (1.0f - (float) Math.exp(-poleRate * dt));
		if (poleSpinRollTargetDeg == 0.0f && Math.abs(poleSpinRollDeg) < 0.01f) {
			poleSpinRollDeg = 0.0f;
		}
		float ceilRate = ceilingSwayTargetAct > ceilingSwayActivity ? 14.0f : 10.0f;
		ceilingSwayActivity += (ceilingSwayTargetAct - ceilingSwayActivity) * (1.0f - (float) Math.exp(-ceilRate * dt));
		if (ceilingSwayTargetAct == 0.0f && ceilingSwayActivity < 0.004f) {
			ceilingSwayActivity = 0.0f;
		}
		float wallRunRate = Math.abs(wallRunRollTargetDeg) > 0.05f ? 16.0f : 12.0f;
		wallRunRollDeg += (wallRunRollTargetDeg - wallRunRollDeg) * (1.0f - (float) Math.exp(-wallRunRate * dt));
		if (wallRunRollTargetDeg == 0.0f && Math.abs(wallRunRollDeg) < 0.01f) {
			wallRunRollDeg = 0.0f;
		}

		// 9. Optional full 360-degree first-person roll timer
		if (fullRollActive) {
			fullRollElapsed += dt;
			if (fullRollElapsed >= FULL_ROLL_DURATION_SEC) {
				fullRollActive = false;
				fullRollElapsed = 0.0f;
			}
		}
	}

	public static float getLeanOutOffsetX() {
		return catLeanOutX;
	}

	public static float getLeanOutOffsetZ() {
		return catLeanOutZ;
	}

	public static float getStepCompensationY() {
		float traverseMicroBob = catTraverseActivity > 0.004f
			? Math.abs(Mth.sin(catTraversePhase)) * 0.014f * catTraverseActivity
			: 0.0f;
		float ceilingMicroBob = ceilingSwayActivity > 0.004f
			? Math.abs(Mth.sin(ceilingSwayPhase)) * 0.016f * ceilingSwayActivity
			: 0.0f;
		return stepCompSpring.value + traverseMicroBob + ceilingMicroBob;
	}

	public static float getRollRadians() {
		float traverseMicroRollDeg = catTraverseActivity > 0.004f
			? Mth.sin(catTraversePhase) * 0.45f * catTraverseActivity
			: 0.0f;
		float ceilingMicroRollDeg = ceilingSwayActivity > 0.004f
			? Mth.sin(ceilingSwayPhase) * 0.65f * ceilingSwayActivity
			: 0.0f;
		return (rollSpring.value + traverseMicroRollDeg + ceilingMicroRollDeg + slideRollDeg + poleSpinRollDeg + wallRunRollDeg) * Mth.DEG_TO_RAD;
	}

	public static float getPitchRadians() {
		float fullRollRad = 0.0f;
		if (fullRollActive) {
			float u = Mth.clamp(fullRollElapsed / FULL_ROLL_DURATION_SEC, 0.0f, 1.0f);
			float quintic = u * u * u * (10.0f - 15.0f * u + 6.0f * u * u);
			fullRollRad = quintic * Mth.TWO_PI;
		}
		return (pitchSpring.value + slidePitchDeg) * Mth.DEG_TO_RAD + fullRollRad;
	}

	public static float getYawRadians() {
		return yawSpring.value * Mth.DEG_TO_RAD;
	}

	/**
	 * Applies subtle progressive FOV gain proportional to Flow plus transient Long Kong effort surge,
	 * respecting the player's {@code fovEffectScale}.
	 */
	public static float applyFlowFov(float vanillaModifier, float flow, float fovEffectScale) {
		if ((flow <= 0.01f && effortFovPulse <= 1.0e-4f) || fovEffectScale <= 1.0e-4f) {
			return vanillaModifier;
		}
		float boost = 1.0f + (Mth.clamp(flow, 0.0f, 1.40f) * flowFovBoostScale + effortFovPulse) * fovEffectScale;
		return vanillaModifier * boost;
	}

	public static void reset() {
		lastFrameNanos = 0L;
		stepCompSpring.reset();
		rollSpring.reset();
		pitchSpring.reset();
		kongReliefPending = false;
		yawSpring.reset();
		effortFovPulse = 0.0f;
		catTraverseSpeed = 0.0f;
		catTraverseActivity = 0.0f;
		catTraversePhase = 0.0f;
		catLeanOutTargetX = 0.0f;
		catLeanOutTargetZ = 0.0f;
		catLeanOutX = 0.0f;
		catLeanOutZ = 0.0f;
		slideRollTargetDeg = 0.0f;
		slidePitchTargetDeg = 0.0f;
		slideRollDeg = 0.0f;
		slidePitchDeg = 0.0f;
		poleSpinRollTargetDeg = 0.0f;
		poleSpinRollDeg = 0.0f;
		ceilingSwayActivity = 0.0f;
		ceilingSwayPhase = 0.0f;
		ceilingSwayTargetAct = 0.0f;
		wallRunRollTargetDeg = 0.0f;
		wallRunRollDeg = 0.0f;
		fullRollActive = false;
		fullRollElapsed = 0.0f;
	}

	private static float rollScale() {
		return vaultRollDegrees / DEFAULT_VAULT_ROLL_DEGREES;
	}

	private static float advanceFrameDt() {
		long now = System.nanoTime();
		if (Minecraft.getInstance().isPaused()) {
			lastFrameNanos = now;
			return 0.0f;
		}
		float dt;
		if (lastFrameNanos == 0L) {
			dt = 1.0f / 60.0f;
		} else {
			dt = (float) ((now - lastFrameNanos) * NANOS_TO_SECONDS);
			if (!Float.isFinite(dt) || dt < MIN_DT) {
				dt = MIN_DT;
			} else if (dt > MAX_DT) {
				dt = MAX_DT;
			}
		}
		lastFrameNanos = now;
		return dt;
	}

	private static final class DampedSpring {
		float value;
		float vel;
		float target;
		float holdTimer;

		void setTarget(float target, float holdTimer) {
			this.target = target;
			this.holdTimer = holdTimer;
		}

		void clearTarget() {
			this.target = 0.0f;
			this.holdTimer = 0.0f;
		}

		void tickHold(float dt) {
			if (this.holdTimer > 0.0f) {
				this.holdTimer -= dt;
				if (this.holdTimer <= 0.0f) {
					clearTarget();
				}
			}
		}

		void step(float dt, float holdOmega, float releaseOmega, float posEps, float velEps) {
			if (Math.abs(this.value - this.target) <= 1.0e-3f && Math.abs(this.vel) <= 1.0e-3f) {
				return;
			}
			float omega = this.holdTimer > 0.0f ? holdOmega : releaseOmega;
			float exp = (float) Math.exp(-omega * dt);
			float x0 = this.value - this.target;
			float v0 = this.vel;
			this.value = this.target + (x0 + (v0 + omega * x0) * dt) * exp;
			this.vel = (v0 - (v0 + omega * x0) * omega * dt) * exp;
			if (Math.abs(this.value - this.target) < posEps && Math.abs(this.vel) < velEps) {
				this.value = this.target;
				this.vel = 0.0f;
			}
		}

		void reset() {
			this.value = 0.0f;
			this.vel = 0.0f;
			this.target = 0.0f;
			this.holdTimer = 0.0f;
		}
	}
}
