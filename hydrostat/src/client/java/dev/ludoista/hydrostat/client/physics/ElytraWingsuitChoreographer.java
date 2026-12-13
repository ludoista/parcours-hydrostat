package dev.ludoista.hydrostat.client.physics;

import net.minecraft.util.Mth;

/**
 * Zero-allocation aerodynamic wingsuit choreographer for Elytra flight.
 * Provides smooth hip-centered entry/exit transitions, speed-scaled dive tucking,
 * turn banking, Shift-triggered spread-eagle ("X") wingsuit airbrake/flare,
 * firework/G-force acceleration response, and mid-air kinetic impact jolts.
 */
public final class ElytraWingsuitChoreographer {
	// Smooth renderer rotation state read by AvatarRendererMixin
	public float smoothElytraBlend;
	public float smoothElytraPitchDeg;
	public float elytraBankRollDeg;

	// Smooth wingsuit airbrake (Shift in flight) & low-speed ground landing-flare blends [0..1]
	public float airbrakeBlend;
	public float landingFlareBlend;
	private float hipFlareBlend;

	// Predictive cone obstacle avoidance ("dodge & knife-edge threading") state
	public float avoidShiftX;
	public float avoidShiftY;
	public float avoidShiftZ;
	private float smoothAvoidBankDeg;
	private float smoothAvoidTuck;
	private float smoothAvoidVert;
	private float smoothAvoidLatBias;
	private float knifeEdgeSign = 1.0f;

	// Natural circular mouse-driven Air Roll (with magnetic completion) + toggleable 180 Inverted Glide easter egg
	public float airRollDeg;
	public float invertedGlideBlend;
	private float baseBankRollDeg;
	private float baseBankRollVelDeg;
	private float airRollCommitSign;
	private float mouseSpinTimer;
	private float airRollFinishCooldown;
	private float prevYawRateRad;
	private boolean wasShiftHeld;
	private float shiftHeldTime;
	private boolean invertedFlightToggle;
	private boolean invertedClockwiseNext;
	private float invertedActiveSign = 1.0f;
	private float invertedProgressDeg;
	private float invertedAngleDeg;
	private float cornerHoldTimer;
	private float heldLatBias;
	private float heldCorridorSqueeze;

	// Wall-splat ("pregado na parede") & predictive pre-impact anti-clipping state
	public float wallSplatBlend;
	public float wallSplatPushX;
	public float wallSplatPushZ;
	public float wallSplatNormalX;
	public float wallSplatNormalZ;
	private boolean wallSplatActive;
	private float wallSplatTimer;
	private float wallSplatDuration = 0.65f;
	private float wallSplatCooldown;
	private float wallSplatSeverity;
	private float wallSplatRollSign = 1.0f;
	private float wallApproachFlare;
	private float recentWallTimer;
	private float recentWallNormalX;
	private float recentWallNormalZ;
	private float prevVelX;
	private float prevVelZ;

	// Torso & head deltas
	public float torsoPitchRad;
	public float torsoRollRad;
	public float torsoYawRad;
	public float torsoYOffPx;
	public float headPitchRad;
	public float headRollRad;

	// Arm targets (wingsuit glide / dive tuck / Shift spread-eagle / impact fling)
	public float rightArmXRot;
	public float rightArmYRot;
	public float rightArmZRot;
	public float leftArmXRot;
	public float leftArmYRot;
	public float leftArmZRot;

	// Leg targets (streamlined dive / Shift spread-eagle V / wind flutter / impact)
	public float rightLegXRot;
	public float rightLegZRot;
	public float rightLegYOff;
	public float rightLegZOff;
	public float leftLegXRot;
	public float leftLegZRot;
	public float leftLegYOff;
	public float leftLegZOff;

	// One-frame touchdown impact severity [0..1] when exiting Elytra directly onto ground
	public float touchdownImpactSeverity;

	// Internal physics history & elastic impact/G-force dampers
	private float prevSpeed3D;
	private float peakFlightSpeed;
	private boolean wasFallFlying;
	private int prevHurtTime;
	private float impactCooldown;
	private float boostCooldown;

	private final MuscleJoint impactPitch = new MuscleJoint(-0.55f, 0.55f);
	private final MuscleJoint impactRoll = new MuscleJoint(-0.45f, 0.45f);
	private final MuscleJoint impactSquash = new MuscleJoint(-1.4f, 2.8f);
	private final MuscleJoint gForceLag = new MuscleJoint(-0.45f, 0.55f);

	public void reset() {
		this.smoothElytraBlend = 0.0f;
		this.smoothElytraPitchDeg = 0.0f;
		this.elytraBankRollDeg = 0.0f;
		this.airbrakeBlend = 0.0f;
		this.landingFlareBlend = 0.0f;
		this.hipFlareBlend = 0.0f;
		this.avoidShiftX = 0.0f;
		this.avoidShiftY = 0.0f;
		this.avoidShiftZ = 0.0f;
		this.smoothAvoidBankDeg = 0.0f;
		this.smoothAvoidTuck = 0.0f;
		this.smoothAvoidVert = 0.0f;
		this.smoothAvoidLatBias = 0.0f;
		this.airRollDeg = 0.0f;
		this.invertedGlideBlend = 0.0f;
		this.baseBankRollDeg = 0.0f;
		this.baseBankRollVelDeg = 0.0f;
		this.airRollCommitSign = 0.0f;
		this.mouseSpinTimer = 0.0f;
		this.airRollFinishCooldown = 0.0f;
		this.prevYawRateRad = 0.0f;
		this.wasShiftHeld = false;
		this.shiftHeldTime = 0.0f;
		this.invertedFlightToggle = false;
		this.invertedClockwiseNext = false;
		this.invertedActiveSign = 1.0f;
		this.invertedProgressDeg = 0.0f;
		this.invertedAngleDeg = 0.0f;
		this.cornerHoldTimer = 0.0f;
		this.heldLatBias = 0.0f;
		this.heldCorridorSqueeze = 0.0f;
		this.wallSplatBlend = 0.0f;
		this.wallSplatPushX = 0.0f;
		this.wallSplatPushZ = 0.0f;
		this.wallSplatActive = false;
		this.wallSplatTimer = 0.0f;
		this.wallSplatCooldown = 0.0f;
		this.wallSplatSeverity = 0.0f;
		this.wallSplatNormalX = 0.0f;
		this.wallSplatNormalZ = 0.0f;
		this.wallApproachFlare = 0.0f;
		this.recentWallTimer = 0.0f;
		this.recentWallNormalX = 0.0f;
		this.recentWallNormalZ = 0.0f;
		this.prevVelX = 0.0f;
		this.prevVelZ = 0.0f;
		this.prevSpeed3D = 0.0f;
		this.peakFlightSpeed = 0.0f;
		this.wasFallFlying = false;
		this.prevHurtTime = 0;
		this.impactCooldown = 0.0f;
		this.boostCooldown = 0.0f;
		this.impactPitch.reset();
		this.impactRoll.reset();
		this.impactSquash.reset();
		this.gForceLag.reset();
		clearOutputs();
	}

	public void zeroVelocities() {
		this.impactPitch.zeroVelocity();
		this.impactRoll.zeroVelocity();
		this.impactSquash.zeroVelocity();
		this.gForceLag.zeroVelocity();
	}

	/**
	 * Initializes flight state directly in-air (e.g. after a chunk-generation lag spike or teleport while already flying)
	 * so the avatar never flashes upright and re-enters Elytra.
	 */
	public void snapToFlight(float lookPitchDeg) {
		reset();
		this.smoothElytraBlend = 1.0f;
		this.smoothElytraPitchDeg = -90.0f - clamp(lookPitchDeg, -75.0f, 75.0f);
		this.wasFallFlying = true;
	}

	/**
	 * Advances wingsuit flight physics and outputs per-limb targets (without wall-splat context).
	 */
	public void evaluate(
		boolean isFallFlying,
		boolean onGround,
		boolean shiftHeld,
		float lookPitchDeg,
		float yawRateRad,
		float velX,
		float velY,
		float velZ,
		int hurtTime,
		float simTime,
		float turnLeanIntensity,
		float globalIntensity,
		float stiffness,
		float damping,
		float dt
	) {
		evaluate(
			isFallFlying, onGround, shiftHeld, lookPitchDeg, yawRateRad,
			velX, velY, velZ, hurtTime,
			false, 0.0f, 0.0f, 10.0f, 10.0f, 0.0f, 0.0f,
			1.0f, 1.0f, 1.0f, 1.0f, 0.0f, 0.0f,
			simTime, turnLeanIntensity, globalIntensity, stiffness, damping, dt
		);
	}

	/**
	 * Advances wingsuit flight physics and outputs per-limb targets (without cone avoidance inputs).
	 */
	public void evaluate(
		boolean isFallFlying,
		boolean onGround,
		boolean shiftHeld,
		float lookPitchDeg,
		float yawRateRad,
		float velX,
		float velY,
		float velZ,
		int hurtTime,
		boolean hasFrontWall,
		float wallNormalX,
		float wallNormalZ,
		float wallDistBlocks,
		float groundDistBlocks,
		float lookDirX,
		float lookDirZ,
		float simTime,
		float turnLeanIntensity,
		float globalIntensity,
		float stiffness,
		float damping,
		float dt
	) {
		evaluate(
			isFallFlying, onGround, shiftHeld, lookPitchDeg, yawRateRad,
			velX, velY, velZ, hurtTime,
			hasFrontWall, wallNormalX, wallNormalZ, wallDistBlocks, groundDistBlocks, lookDirX, lookDirZ,
			1.0f, 1.0f, 1.0f, 1.0f, 0.0f, 0.0f,
			simTime, turnLeanIntensity, globalIntensity, stiffness, damping, dt
		);
	}

	/**
	 * Advances wingsuit flight physics and outputs per-limb targets.
	 * Safe under {@code dt == 0.0f}.
	 */
	public void evaluate(
		boolean isFallFlying,
		boolean onGround,
		boolean shiftHeld,
		float lookPitchDeg,
		float yawRateRad,
		float velX,
		float velY,
		float velZ,
		int hurtTime,
		boolean hasFrontWall,
		float wallNormalX,
		float wallNormalZ,
		float wallDistBlocks,
		float groundDistBlocks,
		float lookDirX,
		float lookDirZ,
		float coneLeftClear,
		float coneRightClear,
		float coneUpClear,
		float coneDownClear,
		float coneRightDirX,
		float coneRightDirZ,
		float simTime,
		float turnLeanIntensity,
		float globalIntensity,
		float stiffness,
		float damping,
		float dt
	) {
		this.touchdownImpactSeverity = 0.0f;
		float safeDt = (!Float.isFinite(dt) || dt < 0.0f) ? 0.0f : Math.min(dt, MuscleJoint.MAX_DT);

		float speed3D = Mth.sqrt(velX * velX + velY * velY + velZ * velZ);

		if (safeDt > 1.0e-6f) {
			this.impactCooldown = Math.max(0.0f, this.impactCooldown - safeDt);
			this.boostCooldown = Math.max(0.0f, this.boostCooldown - safeDt);
			this.recentWallTimer = Math.max(0.0f, this.recentWallTimer - safeDt);
			this.wallSplatCooldown = Math.max(0.0f, this.wallSplatCooldown - safeDt);

			if (hasFrontWall && (wallNormalX * wallNormalX + wallNormalZ * wallNormalZ) > 0.01f) {
				this.recentWallNormalX = wallNormalX;
				this.recentWallNormalZ = wallNormalZ;
				this.recentWallTimer = 0.18f;
			}

			// Detect abrupt velocity drop / wall crash (single clean entry, zero re-trigger flicks)
			float speedDrop = Math.max(0.0f, this.prevSpeed3D - speed3D);
			float dvx = velX - this.prevVelX;
			float dvz = velZ - this.prevVelZ;
			float horizVelChange = Mth.sqrt(dvx * dvx + dvz * dvz);
			float decel3D = (this.prevSpeed3D - speed3D) / safeDt;
			float accel3D = (speed3D - this.prevSpeed3D) / safeDt;
			boolean freshHurt = hurtTime > 0 && this.prevHurtTime == 0;
			boolean inFlightOrJustEnded = isFallFlying || this.wasFallFlying;
			boolean wallKnown = (hasFrontWall && wallDistBlocks < 1.20f) || this.recentWallTimer > 0.0f;

			if (inFlightOrJustEnded && !onGround) {
				if (isFallFlying && speed3D > this.peakFlightSpeed) {
					this.peakFlightSpeed = speed3D;
				}
				boolean glancingImpact = freshHurt
					|| (this.prevSpeed3D > 6.0f && (speedDrop > 3.2f || horizVelChange > 4.0f || decel3D > 20.0f));
				// Wall-splat STRICTLY requires actually coming to a stop against the wall (never on glancing corner scrapes!)
				boolean actuallyStoppedAtWall = wallKnown
					&& speed3D < 2.8f
					&& (freshHurt || this.prevSpeed3D > 6.0f || this.peakFlightSpeed > 7.5f);

				if (this.impactCooldown <= 0.0f && (glancingImpact || actuallyStoppedAtWall)) {
					float dropSeverity = clamp(Math.max(speedDrop / 14.0f, horizVelChange / 15.0f), 0.30f, 1.0f);
					float severity = freshHurt ? Math.max(0.60f, dropSeverity) : dropSeverity;
					float rollSign = yawRateRad >= 0.0f ? 1.0f : -1.0f;
					// Corner scrapes feel a light physical jolt while keeping normal flight; full stops enter wall-splat
					float joltScale = actuallyStoppedAtWall ? 1.0f : 0.45f;
					this.impactPitch.addImpulse(5.5f * severity * joltScale);
					this.impactRoll.addImpulse(4.8f * severity * rollSign * joltScale);
					this.impactSquash.addImpulse(24.0f * severity * joltScale);
					this.gForceLag.addImpulse(-3.6f * severity * joltScale);
					this.impactCooldown = 0.28f;

					if (actuallyStoppedAtWall && !this.wallSplatActive && this.wallSplatBlend < 0.12f && this.wallSplatCooldown <= 0.0f) {
						float useNx = hasFrontWall ? wallNormalX : this.recentWallNormalX;
						float useNz = hasFrontWall ? wallNormalZ : this.recentWallNormalZ;
						this.wallSplatNormalX = useNx;
						this.wallSplatNormalZ = useNz;
						this.wallSplatRollSign = rollSign;
						this.wallSplatSeverity = severity;
						this.wallSplatDuration = 0.45f + 0.25f * severity;
						this.wallSplatTimer = this.wallSplatDuration;
						this.wallSplatActive = true;
						this.wallSplatCooldown = 0.75f;
					}
				}
				// Firework rocket boost / sharp dive acceleration G-force surge
				if (isFallFlying && this.boostCooldown <= 0.0f && accel3D > 16.0f && speed3D > 9.0f) {
					float surge = clamp((accel3D - 14.0f) / 30.0f, 0.25f, 1.0f);
					this.gForceLag.addImpulse(4.4f * surge);
					this.impactPitch.addImpulse(-2.4f * surge);
					this.impactSquash.addImpulse(-10.0f * surge);
					this.boostCooldown = 0.35f;
				}
			}

			// Evaluate clean wall-splat release conditions:
			// Release on timer expiry, landing on ground, turning away from wall, or moving away.
			if (this.wallSplatActive) {
				this.wallSplatTimer = Math.max(0.0f, this.wallSplatTimer - safeDt);
				float lookIntoWall = -(lookDirX * this.wallSplatNormalX + lookDirZ * this.wallSplatNormalZ);
				float awayVel = velX * this.wallSplatNormalX + velZ * this.wallSplatNormalZ;
				boolean farFromWall = !hasFrontWall || wallDistBlocks > 1.15f;
				boolean turnedAway = (lookDirX * lookDirX + lookDirZ * lookDirZ) > 0.25f && lookIntoWall < -0.20f;
				boolean movedAway = awayVel > 2.0f || onGround;
				if (this.wallSplatTimer <= 0.0f || (farFromWall && turnedAway) || movedAway || (farFromWall && speed3D > 4.2f)) {
					this.wallSplatActive = false;
					this.wallSplatTimer = 0.0f;
				}
			}

			// Speed-adaptive exit rate: slow/post-crash peels smoothly; fast glancing exit matches momentum
			float speedFactor = clamp((speed3D - 2.5f) / 10.5f, 0.0f, 1.0f);
			float splatExitRate = onGround ? 12.0f : Mth.lerp(speedFactor, 4.5f, 10.5f);
			float targetSplat = this.wallSplatActive
				? smoothstep(0.0f, 0.28f, this.wallSplatTimer / Math.max(0.1f, this.wallSplatDuration))
				: 0.0f;
			float splatRate = targetSplat > this.wallSplatBlend ? 18.0f : splatExitRate;
			this.wallSplatBlend += (targetSplat - this.wallSplatBlend) * clamp(safeDt * splatRate, 0.0f, 1.0f);
			if (targetSplat <= 1.0e-4f && this.wallSplatBlend < 0.003f) {
				this.wallSplatBlend = 0.0f;
			}

			// Predictive pre-impact flare: ONLY when flying head-on into a wall (dot > 0.55)
			float velIntoWallNow = hasFrontWall ? Math.max(0.0f, -(velX * wallNormalX + velZ * wallNormalZ)) : 0.0f;
			float headOnCos = (hasFrontWall && speed3D > 1.0f) ? (velIntoWallNow / speed3D) : 0.0f;
			float approachRange = clamp(0.85f + velIntoWallNow * 0.075f, 0.85f, 1.95f);
			float targetApproachFlare = (isFallFlying && hasFrontWall && headOnCos > 0.55f && wallDistBlocks < approachRange && velIntoWallNow > 2.5f && !this.wallSplatActive && this.wallSplatBlend < 0.15f)
				? clamp((approachRange - wallDistBlocks) / Math.max(0.35f, approachRange - 0.34f), 0.0f, 1.0f) * smoothstep(0.55f, 0.82f, headOnCos)
				: 0.0f;
			float flareApproachRate = targetApproachFlare > this.wallApproachFlare ? 16.0f : 4.2f;
			this.wallApproachFlare += (targetApproachFlare - this.wallApproachFlare) * clamp(safeDt * flareApproachRate, 0.0f, 1.0f);
			if (targetApproachFlare <= 1.0e-4f && this.wallApproachFlare < 0.003f) {
				this.wallApproachFlare = 0.0f;
			}

			// Smoothly filter pushback vector strictly away from solid wall (<= 0.18 blocks)
			float targetPushX = 0.0f;
			float targetPushZ = 0.0f;
			if (this.wallSplatBlend > 0.004f) {
				float splatPush = 0.18f * this.wallSplatBlend;
				targetPushX = this.wallSplatNormalX * splatPush;
				targetPushZ = this.wallSplatNormalZ * splatPush;
			} else if (this.wallApproachFlare > 0.004f && hasFrontWall) {
				float approachPush = 0.16f * this.wallApproachFlare;
				targetPushX = wallNormalX * approachPush;
				targetPushZ = wallNormalZ * approachPush;
			}
			float pushRate = this.wallSplatActive ? 16.0f : splatExitRate;
			float pushAlpha = clamp(safeDt * pushRate, 0.0f, 1.0f);
			this.wallSplatPushX += (targetPushX - this.wallSplatPushX) * pushAlpha;
			this.wallSplatPushZ += (targetPushZ - this.wallSplatPushZ) * pushAlpha;
			if (Math.abs(targetPushX) < 1.0e-4f && Math.abs(this.wallSplatPushX) < 0.001f) {
				this.wallSplatPushX = 0.0f;
			}
			if (Math.abs(targetPushZ) < 1.0e-4f && Math.abs(this.wallSplatPushZ) < 0.001f) {
				this.wallSplatPushZ = 0.0f;
			}

			if (this.wasFallFlying && !isFallFlying && onGround && !this.wallSplatActive) {
				this.touchdownImpactSeverity = clamp((this.peakFlightSpeed - 4.0f) / 18.0f, 0.20f, 1.0f);
				this.peakFlightSpeed = 0.0f;
			} else if (!isFallFlying && !this.wallSplatActive) {
				this.peakFlightSpeed = 0.0f;
			}

			// Keep smoothElytraBlend >= wallSplatBlend so post-splat exit never fights standing/flight blend
			float targetBlend = isFallFlying ? 1.0f : (onGround ? 0.0f : this.wallSplatBlend);
			float blendRate = targetBlend > this.smoothElytraBlend ? 7.5f : (onGround ? 14.0f : Mth.lerp(speedFactor, 5.2f, 11.5f));
			this.smoothElytraBlend += (targetBlend - this.smoothElytraBlend) * clamp(safeDt * blendRate, 0.0f, 1.0f);
			if (targetBlend <= 1.0e-4f && this.smoothElytraBlend < 0.004f) {
				this.smoothElytraBlend = 0.0f;
			}

			float targetAirbrake = (isFallFlying && shiftHeld && !this.wallSplatActive && this.wallSplatBlend < 0.15f) ? 1.0f : 0.0f;
			float brakeRate = targetAirbrake > this.airbrakeBlend ? 6.8f : 5.8f;
			this.airbrakeBlend += (targetAirbrake - this.airbrakeBlend) * clamp(safeDt * brakeRate, 0.0f, 1.0f);
			if (targetAirbrake <= 1.0e-4f && this.airbrakeBlend < 0.004f) {
				this.airbrakeBlend = 0.0f;
			}
			float hipFlareRate = targetAirbrake > this.hipFlareBlend ? 4.6f : 4.0f;
			this.hipFlareBlend += (targetAirbrake - this.hipFlareBlend) * clamp(safeDt * hipFlareRate, 0.0f, 1.0f);
			if (targetAirbrake <= 1.0e-4f && this.hipFlareBlend < 0.004f) {
				this.hipFlareBlend = 0.0f;
			}

			float targetLandingFlare = 0.0f;
			if (isFallFlying && !onGround && !this.wallSplatActive && this.wallSplatBlend < 0.25f && groundDistBlocks < 3.2f && velY < 2.5f) {
				float groundProx = smoothstep(3.2f, 0.45f, groundDistBlocks);
				float slowEnough = smoothstep(13.5f, 5.5f, speed3D);
				float notSteepDive = smoothstep(52.0f, 18.0f, lookPitchDeg);
				targetLandingFlare = groundProx * slowEnough * notSteepDive;
			}
			float landFlareRate = targetLandingFlare > this.landingFlareBlend ? 10.5f : 7.5f;
			this.landingFlareBlend += (targetLandingFlare - this.landingFlareBlend) * clamp(safeDt * landFlareRate, 0.0f, 1.0f);
			if (targetLandingFlare <= 1.0e-4f && this.landingFlareBlend < 0.004f) {
				this.landingFlareBlend = 0.0f;
			}

			// Center-of-mass pitch: flight (-90 - lookPitch) -> landing flare (-22 deg) -> predictive wall flare (+58 deg) -> splat (-14 deg)
			float smoothHipFlare = smoothstep(0.0f, 1.0f, this.hipFlareBlend);
			float flarePitchOffset = smoothHipFlare * 14.0f + this.wallApproachFlare * 58.0f;
			float flightPitchDeg = clamp(-90.0f - clamp(lookPitchDeg, -75.0f, 75.0f) + flarePitchOffset, -165.0f, -12.0f);
			float landFlare = smoothstep(0.0f, 1.0f, this.landingFlareBlend);
			flightPitchDeg = Mth.lerp(landFlare, flightPitchDeg, -22.0f);
			float splatPitchDeg = -14.0f;
			float targetPitchDeg = isFallFlying
				? Mth.lerp(this.wallSplatBlend, flightPitchDeg, splatPitchDeg) * this.smoothElytraBlend
				: (splatPitchDeg * this.wallSplatBlend);
			float pitchRate = this.wallSplatActive
				? 16.0f
				: (this.wallSplatBlend > 0.02f ? Mth.lerp(speedFactor, 5.5f, 11.0f) : (this.wallApproachFlare > 0.1f ? 16.0f : (landFlare > 0.1f ? 11.0f : (isFallFlying ? 8.5f : 10.0f))));
			this.smoothElytraPitchDeg += (targetPitchDeg - this.smoothElytraPitchDeg) * clamp(safeDt * pitchRate, 0.0f, 1.0f);
			if (this.smoothElytraBlend <= 1.0e-4f && Math.abs(this.smoothElytraPitchDeg) < 0.05f) {
				this.smoothElytraPitchDeg = 0.0f;
			}

			float safeLeft = clamp(coneLeftClear, 0.0f, 1.0f);
			float safeRight = clamp(coneRightClear, 0.0f, 1.0f);
			float safeUp = clamp(coneUpClear, 0.0f, 1.0f);
			float safeDown = clamp(coneDownClear, 0.0f, 1.0f);
			boolean coneCompletelyClear = !hasFrontWall
				&& safeLeft > 0.95f && safeRight > 0.95f
				&& safeUp > 0.95f && safeDown > 0.95f;

			// 1. Easter Egg: Simple boolean toggle on quick Shift-tap (high above ground, clear cone).
			// Enters 180 deg in one direction (CCW or CW), exits by continuing to 360 in that SAME direction;
			// flips CW/CCW direction only when stopping flight and flying again!
			if (!isFallFlying && this.wasFallFlying) {
				this.invertedClockwiseNext = !this.invertedClockwiseNext;
			}
			if (isFallFlying && !onGround && !this.wallSplatActive && this.wallSplatBlend < 0.15f) {
				if (shiftHeld) {
					this.shiftHeldTime += safeDt;
					if (this.shiftHeldTime > 0.25f) {
						this.invertedFlightToggle = false;
					}
				} else if (this.wasShiftHeld) {
					if (this.shiftHeldTime > 0.005f && this.shiftHeldTime <= 0.24f) {
						if (this.invertedFlightToggle) {
							this.invertedFlightToggle = false;
						} else if (groundDistBlocks >= 8.0f && coneCompletelyClear && this.landingFlareBlend < 0.15f) {
							this.invertedFlightToggle = true;
						}
					}
					this.shiftHeldTime = 0.0f;
				}
			} else {
				this.shiftHeldTime = 0.0f;
				this.invertedFlightToggle = false;
			}
			this.wasShiftHeld = isFallFlying && shiftHeld;

			if (this.invertedFlightToggle && (!isFallFlying || onGround || groundDistBlocks < 5.5f || !coneCompletelyClear || this.wallSplatActive)) {
				this.invertedFlightToggle = false;
			}

			// Monotonic 0 -> 180 -> 360 -> 0 progression: NEVER rewinds 180 -> 0!
			if (this.invertedFlightToggle) {
				if (this.invertedProgressDeg <= 0.01f) {
					this.invertedActiveSign = this.invertedClockwiseNext ? 1.0f : -1.0f;
				}
				if (this.invertedProgressDeg < 180.0f) {
					float rem = 180.0f - this.invertedProgressDeg;
					float speed = Math.max(150.0f, rem * 5.2f);
					this.invertedProgressDeg += Math.min(rem, speed * safeDt);
				} else if (this.invertedProgressDeg > 180.0f) {
					// If re-toggled while already finishing 180 -> 360, finish the circle forward first
					float rem = 360.0f - this.invertedProgressDeg;
					float speed = Math.max(240.0f, rem * 5.5f);
					this.invertedProgressDeg += Math.min(rem, speed * safeDt);
					if (this.invertedProgressDeg >= 359.9f) {
						this.invertedProgressDeg = 0.0f;
						this.invertedActiveSign = this.invertedClockwiseNext ? 1.0f : -1.0f;
					}
				}
			} else if (this.invertedProgressDeg > 0.01f) {
				// Strictly continue forward from 180 -> 360 in the EXACT same direction
				float rem = 360.0f - this.invertedProgressDeg;
				float minSpeed = isFallFlying ? 210.0f : 360.0f;
				float speed = Math.max(minSpeed, rem * 5.2f);
				this.invertedProgressDeg += Math.min(rem, speed * safeDt);
				if (this.invertedProgressDeg >= 359.9f) {
					this.invertedProgressDeg = 0.0f;
				}
			} else {
				this.invertedProgressDeg = 0.0f;
			}
			this.invertedAngleDeg = this.invertedActiveSign * this.invertedProgressDeg;
			this.invertedGlideBlend = clamp(Math.abs(Mth.wrapDegrees(this.invertedAngleDeg)) / 180.0f, 0.0f, 1.0f);

			this.prevVelX = velX;
			this.prevVelZ = velZ;
			this.prevSpeed3D = speed3D;
			this.wasFallFlying = isFallFlying;
			this.prevHurtTime = hurtTime;

			// 2. Predictive cone obstacle PREPARATION: arrive at corners/obstacles ALREADY at peak dodge angle,
			// hold briefly, then taper smoothly back out once past!
			float avoidGate = (isFallFlying && !onGround && !this.wallSplatActive && this.wallSplatBlend < 0.15f)
				? (1.0f - this.wallSplatBlend) * (1.0f - this.landingFlareBlend * 0.80f) * (1.0f - this.invertedGlideBlend) * smoothstep(2.0f, 5.5f, speed3D)
				: 0.0f;

			float leftThreat = smoothstep(0.95f, 0.25f, safeLeft);
			float rightThreat = smoothstep(0.95f, 0.25f, safeRight);
			float rawLatBias = (leftThreat - rightThreat) * avoidGate;
			float rawCorridor = (leftThreat * rightThreat) * avoidGate;

			if (Math.abs(rawLatBias) > 0.15f || rawCorridor > 0.15f) {
				this.heldLatBias = rawLatBias;
				this.heldCorridorSqueeze = rawCorridor;
				this.cornerHoldTimer = 0.14f;
			} else if (this.cornerHoldTimer > 0.0f) {
				this.cornerHoldTimer = Math.max(0.0f, this.cornerHoldTimer - safeDt);
			}
			float holdTaper = this.cornerHoldTimer > 0.0f ? smoothstep(0.0f, 0.14f, this.cornerHoldTimer) : 0.0f;
			float decayedHeldLat = this.heldLatBias * holdTaper;
			float decayedHeldCorridor = this.heldCorridorSqueeze * holdTaper;
			float latBias = Math.abs(rawLatBias) >= Math.abs(decayedHeldLat) ? rawLatBias : decayedHeldLat;
			float corridorSqueeze = Math.max(rawCorridor, decayedHeldCorridor);

			if (Math.abs(latBias) > 0.06f) {
				this.knifeEdgeSign = latBias >= 0.0f ? 1.0f : -1.0f;
			} else if (Math.abs(yawRateRad) > 0.25f) {
				this.knifeEdgeSign = yawRateRad >= 0.0f ? 1.0f : -1.0f;
			}
			float targetAvoidBankDeg = clamp(latBias * 56.0f + this.knifeEdgeSign * corridorSqueeze * 78.0f, -80.0f, 80.0f);
			float targetAvoidTuck = clamp(Math.max(corridorSqueeze * 1.20f, Math.max(leftThreat, rightThreat) * 0.72f) * avoidGate, 0.0f, 1.0f);
			float targetAvoidVert = clamp((safeUp - safeDown) * avoidGate, -1.0f, 1.0f);

			float avoidBankRate = Math.abs(targetAvoidBankDeg) > Math.abs(this.smoothAvoidBankDeg) ? 14.0f : 3.4f;
			this.smoothAvoidBankDeg += (targetAvoidBankDeg - this.smoothAvoidBankDeg) * clamp(safeDt * avoidBankRate, 0.0f, 1.0f);
			if (Math.abs(targetAvoidBankDeg) < 0.05f && Math.abs(this.smoothAvoidBankDeg) < 0.1f) {
				this.smoothAvoidBankDeg = 0.0f;
			}
			this.smoothAvoidTuck += (targetAvoidTuck - this.smoothAvoidTuck) * clamp(safeDt * (targetAvoidTuck > this.smoothAvoidTuck ? 14.0f : 3.8f), 0.0f, 1.0f);
			if (targetAvoidTuck <= 1.0e-4f && this.smoothAvoidTuck < 0.003f) {
				this.smoothAvoidTuck = 0.0f;
			}
			this.smoothAvoidVert += (targetAvoidVert - this.smoothAvoidVert) * clamp(safeDt * 6.5f, 0.0f, 1.0f);
			if (Math.abs(targetAvoidVert) <= 1.0e-4f && Math.abs(this.smoothAvoidVert) < 0.003f) {
				this.smoothAvoidVert = 0.0f;
			}
			this.smoothAvoidLatBias += (latBias - this.smoothAvoidLatBias) * clamp(safeDt * (Math.abs(latBias) > Math.abs(this.smoothAvoidLatBias) ? 13.0f : 3.6f), 0.0f, 1.0f);
			if (Math.abs(latBias) <= 1.0e-4f && Math.abs(this.smoothAvoidLatBias) < 0.003f) {
				this.smoothAvoidLatBias = 0.0f;
			}

			float targetAvoidShiftX = coneRightDirX * this.smoothAvoidLatBias * 0.21f * avoidGate;
			float targetAvoidShiftZ = coneRightDirZ * this.smoothAvoidLatBias * 0.21f * avoidGate;
			float targetAvoidShiftY = this.smoothAvoidVert * 0.16f * avoidGate;
			float shiftAlpha = clamp(safeDt * 9.5f, 0.0f, 1.0f);
			this.avoidShiftX += (targetAvoidShiftX - this.avoidShiftX) * shiftAlpha;
			this.avoidShiftY += (targetAvoidShiftY - this.avoidShiftY) * shiftAlpha;
			this.avoidShiftZ += (targetAvoidShiftZ - this.avoidShiftZ) * shiftAlpha;
			if (Math.abs(targetAvoidShiftX) < 1.0e-4f && Math.abs(this.avoidShiftX) < 0.001f) {
				this.avoidShiftX = 0.0f;
			}
			if (Math.abs(targetAvoidShiftY) < 1.0e-4f && Math.abs(this.avoidShiftY) < 0.001f) {
				this.avoidShiftY = 0.0f;
			}
			if (Math.abs(targetAvoidShiftZ) < 1.0e-4f && Math.abs(this.avoidShiftZ) < 0.001f) {
				this.avoidShiftZ = 0.0f;
			}

			// 3. Natural Circular Turn Banking with Flick-Acceleration Spin & Magnetic Air-Roll Assist:
			// Normal turns & moderate mouse sweeps stay strictly in normal banking (+-48 deg).
			// Only an intentional, sharp high-accel mouse flick builds spin momentum and latches the magnet
			// at >= 100 deg to complete ONE clean 360 barrel roll without spinning wildly out of control.
			float speedBankScale = clamp(speed3D / 12.0f, 0.50f, 1.35f) * (1.0f - this.airbrakeBlend * 0.35f) * (1.0f - this.wallSplatBlend);
			float intensityScale = clamp(turnLeanIntensity * globalIntensity, 0.5f, 1.5f);
			float turnDriveDeg = clamp(yawRateRad * 20.0f * speedBankScale * turnLeanIntensity * globalIntensity, -48.0f, 48.0f);
			float targetBankWrapped = Mth.wrapDegrees((turnDriveDeg + this.smoothAvoidBankDeg * turnLeanIntensity * globalIntensity) * this.smoothElytraBlend);
			float currentWrapped = Mth.wrapDegrees(this.baseBankRollDeg);
			boolean canSpin = isFallFlying && !onGround && !this.wallSplatActive;
			float yawAccelRad = (yawRateRad - this.prevYawRateRad) / Math.max(1.0e-3f, safeDt);
			this.prevYawRateRad = yawRateRad;
			if (this.airRollFinishCooldown > 0.0f) {
				this.airRollFinishCooldown = Math.max(0.0f, this.airRollFinishCooldown - safeDt);
			}

			boolean highAccelFlick = canSpin
				&& this.airRollFinishCooldown <= 0.0f
				&& Math.abs(yawAccelRad) > 55.0f
				&& yawRateRad * yawAccelRad > 0.0f
				&& Math.abs(yawRateRad) > 3.60f;
			boolean fastMouseWhip = canSpin
				&& this.airRollFinishCooldown <= 0.0f
				&& Math.abs(yawRateRad) > 5.20f;
			boolean hardMouseTurn = highAccelFlick || fastMouseWhip;
			if (!canSpin) {
				this.airRollCommitSign = 0.0f;
				this.mouseSpinTimer = 0.0f;
				this.airRollFinishCooldown = 0.0f;
			} else if (hardMouseTurn) {
				this.mouseSpinTimer = 0.20f;
			} else if (this.mouseSpinTimer > 0.0f) {
				this.mouseSpinTimer = Math.max(0.0f, this.mouseSpinTimer - safeDt);
			}
			float playerSpinVel = clamp(yawRateRad * 95.0f * speedBankScale * intensityScale, -480.0f, 480.0f);

			if (canSpin && this.airRollCommitSign == 0.0f && this.mouseSpinTimer > 0.0f) {
				// Magnetic capture once an intentional sharp flick pushes past 100 deg in the spin direction
				if (Math.abs(currentWrapped) >= 100.0f && currentWrapped * this.baseBankRollVelDeg > 0.0f) {
					this.airRollCommitSign = currentWrapped >= 0.0f ? 1.0f : -1.0f;
				}
			}

			if (canSpin && this.airRollCommitSign != 0.0f) {
				// Release magnetic assist as soon as the player counter-steers strongly OR finishes upright near 0 deg
				if (yawRateRad * this.airRollCommitSign < -1.80f || Math.abs(currentWrapped) <= 14.0f) {
					this.airRollCommitSign = 0.0f;
					this.mouseSpinTimer = 0.0f;
					this.baseBankRollVelDeg *= 0.20f;
					this.airRollFinishCooldown = 0.22f;
				}
			}

			if (canSpin && this.airRollCommitSign != 0.0f) {
				// Magnetic completion pull: carry forward along airRollCommitSign across +-180 to 0 (360)
				float signedPos = currentWrapped * this.airRollCommitSign;
				float forwardRemainingDeg = signedPos >= 0.0f ? (360.0f - signedPos) : (-signedPos);
				float magSpeed = clamp(forwardRemainingDeg * 2.2f, 180.0f, 320.0f);
				float sameDirPlayerSpeed = (yawRateRad * this.airRollCommitSign > 4.20f) ? Math.abs(playerSpinVel) : 0.0f;
				float desiredVel = this.airRollCommitSign * Math.max(magSpeed, sameDirPlayerSpeed);
				this.baseBankRollVelDeg += (desiredVel - this.baseBankRollVelDeg) * clamp(safeDt * 9.0f, 0.0f, 1.0f);
				float stepDeg = this.baseBankRollVelDeg * safeDt;
				this.baseBankRollDeg = Mth.wrapDegrees(currentWrapped + stepDeg);
				if (stepDeg * this.airRollCommitSign >= forwardRemainingDeg) {
					this.airRollCommitSign = 0.0f;
					this.mouseSpinTimer = 0.0f;
					this.baseBankRollVelDeg *= 0.20f;
					this.airRollFinishCooldown = 0.22f;
				}
			} else if (hardMouseTurn) {
				// Controlled roll spin during sharp mouse flicks
				this.baseBankRollVelDeg += (playerSpinVel - this.baseBankRollVelDeg) * clamp(safeDt * 12.0f, 0.0f, 1.0f);
				this.baseBankRollDeg = Mth.wrapDegrees(currentWrapped + this.baseBankRollVelDeg * safeDt);
			} else if (canSpin && this.mouseSpinTimer > 0.0f && Math.abs(this.baseBankRollVelDeg) > 150.0f) {
				// Brief coasting inertia after a short flick so small sharp curves carry into the 100-deg magnetic zone
				this.baseBankRollVelDeg *= (1.0f - clamp(safeDt * 4.5f, 0.0f, 0.85f));
				this.baseBankRollDeg = Mth.wrapDegrees(currentWrapped + this.baseBankRollVelDeg * safeDt);
			} else {
				float circDiff = Mth.wrapDegrees(targetBankWrapped - currentWrapped);
				float stepDeg = circDiff * clamp(safeDt * 7.5f, 0.0f, 1.0f);
				this.baseBankRollDeg = Mth.wrapDegrees(currentWrapped + stepDeg);
				this.baseBankRollVelDeg += ((stepDeg / Math.max(1.0e-3f, safeDt)) - this.baseBankRollVelDeg) * clamp(safeDt * 9.0f, 0.0f, 1.0f);
			}
			if (this.smoothElytraBlend <= 1.0e-4f && Math.abs(this.baseBankRollDeg) < 0.05f) {
				this.baseBankRollDeg = 0.0f;
				this.baseBankRollVelDeg = 0.0f;
			}
			this.airRollDeg = this.baseBankRollDeg;
			this.elytraBankRollDeg = this.baseBankRollDeg + this.invertedAngleDeg;

			this.impactPitch.step(0.0f, stiffness * 0.85f, damping * 0.95f, safeDt);
			this.impactRoll.step(0.0f, stiffness * 0.85f, damping * 0.95f, safeDt);
			this.impactSquash.step(0.0f, stiffness * 0.95f, damping * 1.05f, safeDt);
			this.gForceLag.step(0.0f, stiffness * 0.75f, damping * 1.05f, safeDt);
		}

		float b = this.smoothElytraBlend;
		if (b <= 1.0e-4f) {
			clearOutputs();
			return;
		}

		float brake = smoothstep(0.0f, 1.0f, this.airbrakeBlend);
		float hipBrake = smoothstep(0.0f, 1.0f, this.hipFlareBlend);
		float speedNorm = clamp((speed3D - 4.0f) / 22.0f, 0.0f, 1.0f);
		float diveFactor = smoothstep(8.0f, 52.0f, lookPitchDeg) * speedNorm;
		float climbFactor = smoothstep(-8.0f, -45.0f, lookPitchDeg);
		float gLag = this.gForceLag.value();
		float impP = this.impactPitch.value();
		float impR = this.impactRoll.value();
		float impS = this.impactSquash.value();

		// Subtle aerodynamic wind flutter at high speed
		float flutterFreq = 12.0f + speedNorm * 10.0f;
		float windFlutter = Mth.sin(simTime * flutterFreq) * (0.025f + 0.035f * speedNorm) * (1.0f + brake * 0.55f);
		float windFlutterOpp = Mth.sin(simTime * flutterFreq + 1.35f) * (0.025f + 0.035f * speedNorm) * (1.0f + brake * 0.55f);

		// Turn drag asymmetry (inner wing/arm dips slightly into turns; ignore 180-deg inverted offset)
		float bankNorm = clamp(this.baseBankRollDeg / 38.0f, -1.0f, 1.0f);

		// Torso & head aerodynamic posture (hip/pitch uses extra-smooth hipBrake S-curve)
		this.torsoPitchRad = (0.06f * diveFactor - 0.16f * hipBrake - 0.06f * climbFactor + impP) * b;
		this.torsoRollRad = (bankNorm * 0.12f + impR) * b;
		this.torsoYawRad = (-bankNorm * 0.09f) * b;
		this.torsoYOffPx = (impS - 0.35f * hipBrake) * b;
		// Head looks smoothly forward along the flight trajectory
		this.headPitchRad = (-0.24f * (1.0f - hipBrake) - 0.10f * diveFactor + 0.18f * hipBrake - impP * 0.45f) * b;
		this.headRollRad = (-bankNorm * 0.14f - impR * 0.35f) * b;

		// Arms: sleek swept-back wingsuit delta in dive/glide -> dramatic spread-eagle "X" on Shift airbrake!
		float glideArmX = Mth.lerp(diveFactor, 0.24f, 0.42f) + gLag * 0.45f;
		float glideArmZ = Mth.lerp(diveFactor, 0.34f, 0.16f) + 0.10f * climbFactor;
		float brakeArmX = -0.34f + windFlutter;
		float brakeArmZ = 1.18f + Math.abs(impP) * 0.35f;

		this.rightArmXRot = (Mth.lerp(brake, glideArmX, brakeArmX) + windFlutter + bankNorm * 0.10f - impP * 0.55f) * b;
		this.leftArmXRot = (Mth.lerp(brake, glideArmX, brakeArmX) + windFlutterOpp - bankNorm * 0.10f - impP * 0.55f) * b;
		this.rightArmZRot = (Mth.lerp(brake, glideArmZ, brakeArmZ) + windFlutter * 0.6f + Math.abs(impR) * 0.45f) * b;
		this.leftArmZRot = (-Mth.lerp(brake, glideArmZ, brakeArmZ) - windFlutterOpp * 0.6f - Math.abs(impR) * 0.45f) * b;
		this.rightArmYRot = (-0.18f * diveFactor - 0.24f * brake) * b;
		this.leftArmYRot = (0.18f * diveFactor + 0.24f * brake) * b;

		// Legs: tight streamlined trail in dive/glide -> wide spread-eagle "V/X" airbrake on Shift!
		float glideLegX = Mth.lerp(diveFactor, 0.16f, 0.24f) + gLag * 0.35f;
		float glideLegZ = Mth.lerp(diveFactor, 0.08f, 0.03f);
		float brakeLegX = -0.20f;
		float brakeLegZ = 0.54f;

		float tailDragZ = bankNorm * 0.18f;
		this.rightLegXRot = (Mth.lerp(brake, glideLegX, brakeLegX) + windFlutter * 1.15f + impP * 0.45f) * b;
		this.leftLegXRot = (Mth.lerp(brake, glideLegX, brakeLegX) - windFlutter * 1.15f + impP * 0.45f) * b;
		this.rightLegZRot = (Mth.lerp(brake, glideLegZ, brakeLegZ) + tailDragZ + Math.abs(impR) * 0.30f) * b;
		this.leftLegZRot = (-Mth.lerp(brake, glideLegZ, brakeLegZ) + tailDragZ - Math.abs(impR) * 0.30f) * b;
		this.rightLegYOff = (-0.75f * hipBrake + impS * 0.35f) * b;
		this.leftLegYOff = (-0.75f * hipBrake + impS * 0.35f) * b;
		this.rightLegZOff = (0.45f * diveFactor - 0.90f * hipBrake) * b;
		this.leftLegZOff = (0.45f * diveFactor - 0.90f * hipBrake) * b;

		// Cone obstacle-avoidance limb tucking & shoulder pull-in (pull obstacle-side arm tight; streamline both in narrow gaps)
		float avoidTuck = this.smoothAvoidTuck * (1.0f - this.wallSplatBlend) * (1.0f - this.landingFlareBlend);
		if (avoidTuck > 1.0e-3f || Math.abs(this.smoothAvoidVert) > 1.0e-3f) {
			float rightTuck = clamp(avoidTuck + Math.max(0.0f, -this.smoothAvoidLatBias) * 0.55f, 0.0f, 1.0f);
			float leftTuck = clamp(avoidTuck + Math.max(0.0f, this.smoothAvoidLatBias) * 0.55f, 0.0f, 1.0f);
			this.rightArmXRot = Mth.lerp(rightTuck, this.rightArmXRot, 0.48f * b);
			this.rightArmZRot = Mth.lerp(rightTuck, this.rightArmZRot, 0.04f * b);
			this.leftArmXRot = Mth.lerp(leftTuck, this.leftArmXRot, 0.48f * b);
			this.leftArmZRot = Mth.lerp(leftTuck, this.leftArmZRot, -0.04f * b);
			this.rightLegZRot = Mth.lerp(avoidTuck, this.rightLegZRot, 0.01f * b);
			this.leftLegZRot = Mth.lerp(avoidTuck, this.leftLegZRot, -0.01f * b);
			this.torsoPitchRad += (-this.smoothAvoidVert * 0.14f) * b;
			this.headPitchRad += (this.smoothAvoidVert * 0.10f) * b;
		}

		// Relaxed 180-degree Inverted Glide easter egg (arms comfortably wide, legs lightly relaxed)
		float inv = smoothstep(0.0f, 1.0f, this.invertedGlideBlend);
		if (inv > 1.0e-3f) {
			this.rightArmXRot = Mth.lerp(inv, this.rightArmXRot, (-0.18f + windFlutter * 0.6f) * b);
			this.leftArmXRot = Mth.lerp(inv, this.leftArmXRot, (-0.18f + windFlutterOpp * 0.6f) * b);
			this.rightArmZRot = Mth.lerp(inv, this.rightArmZRot, 0.88f * b);
			this.leftArmZRot = Mth.lerp(inv, this.leftArmZRot, -0.88f * b);
			this.rightLegXRot = Mth.lerp(inv, this.rightLegXRot, -0.10f * b);
			this.leftLegXRot = Mth.lerp(inv, this.leftLegXRot, 0.12f * b);
			this.rightLegZRot = Mth.lerp(inv, this.rightLegZRot, 0.16f * b);
			this.leftLegZRot = Mth.lerp(inv, this.leftLegZRot, -0.16f * b);
			this.headPitchRad = Mth.lerp(inv, this.headPitchRad, 0.16f * b);
		}

		// Low-speed near-ground landing flare: unmistakable feet-first touchdown brace
		float land = smoothstep(0.0f, 1.0f, this.landingFlareBlend) * (1.0f - this.wallSplatBlend);
		if (land > 1.0e-3f) {
			this.torsoPitchRad = Mth.lerp(land, this.torsoPitchRad, 0.20f * b);
			this.headPitchRad = Mth.lerp(land, this.headPitchRad, 0.08f * b);

			// Arms flared wide & slightly forward for aerodynamic balance before feet touch down
			this.rightArmXRot = Mth.lerp(land, this.rightArmXRot, (-0.44f + windFlutter * 0.5f) * b);
			this.leftArmXRot = Mth.lerp(land, this.leftArmXRot, (-0.44f + windFlutterOpp * 0.5f) * b);
			this.rightArmZRot = Mth.lerp(land, this.rightArmZRot, 0.94f * b);
			this.leftArmZRot = Mth.lerp(land, this.leftArmZRot, -0.94f * b);
			this.rightArmYRot = Mth.lerp(land, this.rightArmYRot, -0.18f * b);
			this.leftArmYRot = Mth.lerp(land, this.leftArmYRot, 0.18f * b);

			// Legs clearly braced forward/down to absorb the landing (lead foot ahead, trail foot back for balance)
			this.rightLegXRot = Mth.lerp(land, this.rightLegXRot, -0.46f * b);
			this.leftLegXRot = Mth.lerp(land, this.leftLegXRot, 0.22f * b);
			this.rightLegZRot = Mth.lerp(land, this.rightLegZRot, 0.14f * b);
			this.leftLegZRot = Mth.lerp(land, this.leftLegZRot, -0.14f * b);
			this.rightLegYOff = Mth.lerp(land, this.rightLegYOff, -0.85f * b);
			this.leftLegYOff = Mth.lerp(land, this.leftLegYOff, -0.35f * b);
			this.rightLegZOff = Mth.lerp(land, this.rightLegZOff, -1.15f * b);
			this.leftLegZOff = Mth.lerp(land, this.leftLegZOff, 0.45f * b);
		}

		// Wall-splat ("pregado na parede"): starfish limbs scaled by impact abruptness, pressed flat against the wall with slow peel-off
		float splat = this.wallSplatBlend;
		if (splat > 1.0e-3f) {
			float sev = clamp(this.wallSplatSeverity, 0.35f, 1.0f);
			float peel = 1.0f - clamp(this.wallSplatTimer / Math.max(0.1f, this.wallSplatDuration), 0.0f, 1.0f);
			float dazeWobble = Mth.sin(simTime * 22.0f) * 0.08f * sev * (1.0f - peel);
			float slumpPx = peel * (1.1f + 0.8f * sev);

			this.torsoPitchRad = Mth.lerp(splat, this.torsoPitchRad, (0.12f * sev + impP * 0.30f) * b);
			this.torsoRollRad = Mth.lerp(splat, this.torsoRollRad, (this.wallSplatRollSign * 0.08f * sev + impR * 0.30f) * b);
			this.torsoYOffPx = Mth.lerp(splat, this.torsoYOffPx, (impS * 0.35f + slumpPx) * b);
			this.headPitchRad = Mth.lerp(splat, this.headPitchRad, (-0.28f * sev - impP * 0.22f) * b);
			this.headRollRad = Mth.lerp(splat, this.headRollRad, (this.wallSplatRollSign * 0.26f * sev + dazeWobble) * b);

			float armUp = -1.10f - 0.38f * sev;
			float armWide = 0.72f + 0.32f * sev;
			this.rightArmXRot = Mth.lerp(splat, this.rightArmXRot, (armUp + dazeWobble) * b);
			this.leftArmXRot = Mth.lerp(splat, this.leftArmXRot, (armUp - dazeWobble) * b);
			this.rightArmZRot = Mth.lerp(splat, this.rightArmZRot, armWide * b);
			this.leftArmZRot = Mth.lerp(splat, this.leftArmZRot, -armWide * b);
			this.rightArmYRot = Mth.lerp(splat, this.rightArmYRot, -0.14f * b);
			this.leftArmYRot = Mth.lerp(splat, this.leftArmYRot, 0.14f * b);

			this.rightLegXRot = Mth.lerp(splat, this.rightLegXRot, 0.14f * sev * b);
			this.leftLegXRot = Mth.lerp(splat, this.leftLegXRot, 0.18f * sev * b);
			this.rightLegZRot = Mth.lerp(splat, this.rightLegZRot, (0.20f + 0.14f * sev) * b);
			this.leftLegZRot = Mth.lerp(splat, this.leftLegZRot, -(0.20f + 0.14f * sev) * b);
			this.rightLegYOff = Mth.lerp(splat, this.rightLegYOff, (-0.45f + slumpPx * 0.45f) * b);
			this.leftLegYOff = Mth.lerp(splat, this.leftLegYOff, (-0.45f + slumpPx * 0.45f) * b);
			this.rightLegZOff = Mth.lerp(splat, this.rightLegZOff, 0.20f * b);
			this.leftLegZOff = Mth.lerp(splat, this.leftLegZOff, 0.20f * b);
		}
	}

	private void clearOutputs() {
		this.torsoPitchRad = 0.0f;
		this.torsoRollRad = 0.0f;
		this.torsoYawRad = 0.0f;
		this.torsoYOffPx = 0.0f;
		this.headPitchRad = 0.0f;
		this.headRollRad = 0.0f;
		this.rightArmXRot = 0.0f;
		this.rightArmYRot = 0.0f;
		this.rightArmZRot = 0.0f;
		this.leftArmXRot = 0.0f;
		this.leftArmYRot = 0.0f;
		this.leftArmZRot = 0.0f;
		this.rightLegXRot = 0.0f;
		this.rightLegZRot = 0.0f;
		this.rightLegYOff = 0.0f;
		this.rightLegZOff = 0.0f;
		this.leftLegXRot = 0.0f;
		this.leftLegZRot = 0.0f;
		this.leftLegYOff = 0.0f;
		this.leftLegZOff = 0.0f;
	}

	private static float smoothstep(float edge0, float edge1, float x) {
		if (Math.abs(edge1 - edge0) < 1.0e-5f) {
			return x >= edge1 ? 1.0f : 0.0f;
		}
		float t = clamp((x - edge0) / (edge1 - edge0), 0.0f, 1.0f);
		return t * t * (3.0f - 2.0f * t);
	}

	private static float clamp(float value, float min, float max) {
		if (!Float.isFinite(value)) {
			return 0.0f;
		}
		return value < min ? min : (value > max ? max : value);
	}
}
