package dev.ludoista.hydrostat.client.physics.choreography;

import net.minecraft.util.Mth;
import dev.ludoista.hydrostat.client.physics.math.HydrostatMath;
import dev.ludoista.hydrostat.client.physics.math.MuscleJoint;

/**
 * Simple, organic, zero-allocation procedural damage reaction solver (independent of Better Combat).
 *
 * <p>Uses rising-edge detection on {@code hurtTime} (handles consecutive hits before {@code hurtTime}
 * returns to 0), attenuates rapid DoT ticks (fire, poison, cactus) to prevent violent jitter,
 * and projects impact direction into the player's local body frame to produce pure impulse outputs
 * for Hydrostat's existing {@link MuscleJoint}s.
 */
public final class HurtReactionSolver {
	/** Interval (seconds) below which repeated hits are treated as rapid DoT and attenuated. */
	public static final float DOT_WINDOW_SECONDS = 0.55f;
	/** Attenuation factor applied during rapid DoT ticks (40% = middle of 35%..45% range). */
	public static final float DOT_ATTENUATION = 0.40f;

	private int prevHurtTime;
	private float timeSinceLastHit = 10.0f;
	private float altRollSign = 1.0f;

	// Per-frame impulse outputs (non-zero only on the single edge-triggered hurt frame)
	public boolean triggered;
	public float torsoPitchImpulse;
	public float torsoRollImpulse;
	public float torsoYawImpulse;
	public float squashImpulse;
	public float headPitchImpulse;
	public float headYawImpulse;
	public float armPitchImpulse;
	public float armRollImpulse;

	public void reset(int initialHurtTime) {
		this.prevHurtTime = Math.max(0, initialHurtTime);
		this.timeSinceLastHit = 10.0f;
		this.altRollSign = 1.0f;
		clearOutputs();
	}

	/**
	 * Evaluates damage edge-trigger and directional impact impulses for one frame.
	 *
	 * @param hurtTime current {@code LivingEntity#hurtTime}
	 * @param hurtDirDeg current {@code LivingEntity#getHurtDir()} (degrees; {@code 0} when non-directional)
	 * @param velDeltaLocalFwd sudden horizontal velocity delta along body forward (+forward, -backward)
	 * @param velDeltaLocalRight sudden horizontal velocity delta along body right (+right, -left)
	 * @param hurtReactionIntensity config multiplier in {@code [0.0, 1.5]}
	 * @param poseWeight active Hydrostat pose weight in {@code [0.0, 1.0]}
	 * @param validContext false when dead, spectator, sleeping, or otherwise invalid
	 * @param dt clamped frame delta in seconds
	 */
	public void evaluate(
		int hurtTime,
		float hurtDirDeg,
		float velDeltaLocalFwd,
		float velDeltaLocalRight,
		float hurtReactionIntensity,
		float poseWeight,
		boolean validContext,
		float dt
	) {
		clearOutputs();
		float safeDt = (!Float.isFinite(dt) || dt < 0.0f) ? 0.0f : Math.min(dt, MuscleJoint.MAX_DT);
		this.timeSinceLastHit = Math.min(10.0f, this.timeSinceLastHit + safeDt);

		boolean justHurt = hurtTime > 0 && hurtTime > this.prevHurtTime;
		this.prevHurtTime = Math.max(0, hurtTime);

		if (!justHurt || !validContext) {
			return;
		}

		float safeIntensity = clamp(hurtReactionIntensity, 0.0f, 1.5f);
		float safePose = clamp(poseWeight, 0.0f, 1.0f);
		float masterScale = safeIntensity * safePose;
		if (masterScale <= 1.0e-4f) {
			return;
		}

		// Anti-jitter DoT attenuation for rapid consecutive ticks (fire, poison, cactus, magma)
		float dotScale = this.timeSinceLastHit < DOT_WINDOW_SECONDS ? DOT_ATTENUATION : 1.0f;
		this.timeSinceLastHit = 0.0f;
		float scale = masterScale * dotScale;

		// Resolve local push direction: (pushFwd, pushRight) = direction the impact pushes the torso.
		// Priority 1: actual horizontal knockback delta (most physically accurate in world space).
		// Priority 2: Player#getHurtDir() relative damage yaw (non-zero on directional hits).
		// Priority 3: non-directional fallback (fire/poison/fall) -> short backward recoil + alternating roll.
		float pushFwd;
		float pushRight;
		float safeDvFwd = Float.isFinite(velDeltaLocalFwd) ? velDeltaLocalFwd : 0.0f;
		float safeDvRight = Float.isFinite(velDeltaLocalRight) ? velDeltaLocalRight : 0.0f;
		float kbMag = Mth.sqrt(safeDvFwd * safeDvFwd + safeDvRight * safeDvRight);

		if (kbMag > 0.65f) {
			pushFwd = safeDvFwd / kbMag;
			pushRight = safeDvRight / kbMag;
		} else if (Float.isFinite(hurtDirDeg) && Math.abs(hurtDirDeg) > 0.01f) {
			// In Minecraft, hurtDir is the relative yaw angle (deg) from look direction toward the attacker:
			// 0 = front (pushes back), +90 = right (pushes left), -90 = left (pushes right), 180 = back (pushes forward).
			float rad = hurtDirDeg * Mth.DEG_TO_RAD;
			pushFwd = -Mth.cos(rad);
			pushRight = -Mth.sin(rad);
		} else {
			pushFwd = -0.85f;
			pushRight = this.altRollSign * 0.45f;
			this.altRollSign = -this.altRollSign;
		}

		// ModelPart axes: +body.xRot pitches forward, -body.xRot pitches backward;
		// negative torsoRoll leans right, positive torsoRoll leans left.
		// Therefore pushing torso forward (+pushFwd) -> +pitch, pushing back (-pushFwd) -> -pitch.
		this.triggered = true;
		this.torsoPitchImpulse = clamp(pushFwd * 3.8f, -4.4f, 4.4f) * scale;
		this.torsoRollImpulse = clamp(-pushRight * 2.4f, -2.8f, 2.8f) * scale;
		this.torsoYawImpulse = clamp(pushRight * 1.9f, -2.2f, 2.2f) * scale;
		this.squashImpulse = 10.5f * scale;

		// Reactive head jolt (opposes torso kick slightly for natural whiplash)
		this.headPitchImpulse = clamp(-pushFwd * 2.4f, -2.8f, 2.8f) * scale;
		this.headYawImpulse = clamp(-pushRight * 1.5f, -1.8f, 1.8f) * scale;

		// Involuntary slight arm flare (strictly gated by free-arm & non-combat masks in HydrostatEntityState)
		this.armPitchImpulse = clamp(-0.85f + pushFwd * 0.45f, -1.4f, 0.8f) * scale;
		this.armRollImpulse = 2.1f * scale;
	}

	private void clearOutputs() {
		this.triggered = false;
		this.torsoPitchImpulse = 0.0f;
		this.torsoRollImpulse = 0.0f;
		this.torsoYawImpulse = 0.0f;
		this.squashImpulse = 0.0f;
		this.headPitchImpulse = 0.0f;
		this.headYawImpulse = 0.0f;
		this.armPitchImpulse = 0.0f;
		this.armRollImpulse = 0.0f;
	}

	private static float clamp(float value, float min, float max) {
		return HydrostatMath.clampFiniteZero(value, min, max);
	}
}
