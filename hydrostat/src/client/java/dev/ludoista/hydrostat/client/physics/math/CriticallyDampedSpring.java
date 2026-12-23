package dev.ludoista.hydrostat.client.physics.math;

/**
 * Zero-allocation analytical critically damped harmonic oscillator.
 * Unconditionally stable for any non-negative {@code dt} and natural frequency {@code omega}.
 */
public final class CriticallyDampedSpring {
	public float value;
	public float velocity;

	public float step(float target, float omega, float dt) {
		if (!Float.isFinite(dt) || dt <= 0.0f || !Float.isFinite(omega) || omega <= 0.0f) {
			return this.value;
		}
		if (!Float.isFinite(target)) {
			target = 0.0f;
		}
		float exp = (float) Math.exp(-omega * dt);
		float delta = this.value - target;
		float newVal = target + (delta + (this.velocity + omega * delta) * dt) * exp;
		float newVel = (this.velocity - omega * (this.velocity + omega * delta) * dt) * exp;
		this.value = Float.isFinite(newVal) ? newVal : target;
		this.velocity = Float.isFinite(newVel) ? newVel : 0.0f;
		return this.value;
	}

	public float stepWithSnap(float target, float omega, float dt, float posEps, float velEps) {
		step(target, omega, dt);
		if (Math.abs(this.value - target) < posEps && Math.abs(this.velocity) < velEps) {
			this.value = target;
			this.velocity = 0.0f;
		}
		return this.value;
	}

	public boolean isActive(float target, float posEps, float velEps) {
		return Math.abs(this.value - target) > posEps || Math.abs(this.velocity) > velEps;
	}

	public void snap(float value) {
		this.value = Float.isFinite(value) ? value : 0.0f;
		this.velocity = 0.0f;
	}

	public void reset() {
		this.value = 0.0f;
		this.velocity = 0.0f;
	}
}
