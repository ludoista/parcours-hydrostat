package dev.ludoista.hydrostat.client.physics.math;

/**
 * Zero-allocation 1-DOF damped spring representing a muscular hydrostat joint.
 * Uses semi-implicit Euler integration with strict internal fixed sub-stepping
 * so extreme stiffness/damping values or low frame rates never diverge or produce NaN.
 */
public final class MuscleJoint {
	public static final float MAX_DT = 0.05f;
	public static final float MAX_SUB_STEP = 0.01f;
	private static final float BOUNDARY_VELOCITY_DAMPING = 0.25f;

	private final float minLimit;
	private final float maxLimit;

	private float value;
	private float velocity;

	public MuscleJoint(float minLimit, float maxLimit) {
		this.minLimit = minLimit;
		this.maxLimit = maxLimit;
	}

	/**
	 * Advances the joint toward {@code target} over {@code dt} seconds using fixed sub-steps {@code <= 0.01f}.
	 */
	public void step(float target, float stiffness, float damping, float dt) {
		if (!Float.isFinite(target) || !Float.isFinite(stiffness) || !Float.isFinite(damping) || !Float.isFinite(dt)) {
			reset();
			return;
		}
		if (dt <= 0.0f) {
			return;
		}

		float clampedDt = dt > MAX_DT ? MAX_DT : dt;
		float clampedTarget = clamp(target, minLimit, maxLimit);
		float safeStiffness = stiffness < 0.0f ? 0.0f : stiffness;
		float safeDamping = damping < 0.0f ? 0.0f : damping;

		int steps = (int) Math.ceil(clampedDt / MAX_SUB_STEP);
		float subDt = clampedDt / steps;

		float val = this.value;
		float vel = this.velocity;

		for (int i = 0; i < steps; i++) {
			float acc = safeStiffness * (clampedTarget - val) - safeDamping * vel;
			vel += acc * subDt;
			val += vel * subDt;

			if (val > maxLimit) {
				val = maxLimit;
				if (vel > 0.0f) {
					vel = -vel * BOUNDARY_VELOCITY_DAMPING;
				}
			} else if (val < minLimit) {
				val = minLimit;
				if (vel < 0.0f) {
					vel = -vel * BOUNDARY_VELOCITY_DAMPING;
				}
			}
		}

		if (!Float.isFinite(val) || !Float.isFinite(vel)) {
			reset();
			return;
		}

		this.value = val;
		this.velocity = vel;
	}

	/**
	 * Applies an instantaneous velocity impulse (e.g., landing impact).
	 */
	public void addImpulse(float impulse) {
		if (Float.isFinite(impulse)) {
			this.velocity += impulse;
		}
	}

	/**
	 * Shifts the joint's current position by {@code delta} (clamped to limits),
	 * used to absorb instantaneous Vanilla pose snaps and smoothly ease them back to zero.
	 */
	public void addValue(float delta) {
		if (Float.isFinite(delta)) {
			this.value = clamp(this.value + delta, minLimit, maxLimit);
		}
	}

	public float value() {
		return this.value;
	}

	public float velocity() {
		return this.velocity;
	}

	public void zeroVelocity() {
		this.velocity = 0.0f;
	}

	/**
	 * Immediately positions the joint at {@code target} (clamped to limits) with zero velocity,
	 * used to seed clean steady-state poses (e.g., Elytra flight snapshot across chunk hitches).
	 */
	public void snapTo(float target) {
		this.value = clamp(target, minLimit, maxLimit);
		this.velocity = 0.0f;
	}

	public void reset() {
		this.value = 0.0f;
		this.velocity = 0.0f;
	}

	private static float clamp(float v, float min, float max) {
		return HydrostatMath.clampFiniteZero(v, min, max);
	}
}
