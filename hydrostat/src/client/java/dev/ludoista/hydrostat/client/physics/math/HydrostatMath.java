package dev.ludoista.hydrostat.client.physics.math;

/**
 * Pure zero-allocation math helpers shared across Hydrostat client solvers and bridges.
 * Provides explicit non-finite ({@code NaN}/infinity) clamping contracts, safe smoothstep,
 * and framerate-independent exponential smoothing.
 */
public final class HydrostatMath {
	private static final float SMOOTHSTEP_EPS = 1.0e-6f;

	private HydrostatMath() {
	}

	/**
	 * Clamps {@code value} to {@code [min, max]}, returning {@code 0.0f} when {@code value} is non-finite.
	 */
	public static float clampFiniteZero(float value, float min, float max) {
		if (!Float.isFinite(value)) {
			return 0.0f;
		}
		return Math.clamp(value, min, max);
	}

	/**
	 * Clamps {@code value} to {@code [min, max]}, returning {@code min} when {@code value} is non-finite.
	 */
	public static float clampFiniteMin(float value, float min, float max) {
		if (!Float.isFinite(value)) {
			return min;
		}
		return Math.clamp(value, min, max);
	}

	/**
	 * Clamps {@code value} to {@code [min, max]}, returning {@code fallback} when {@code value} is non-finite.
	 */
	public static float clampFinite(float value, float fallback, float min, float max) {
		if (!Float.isFinite(value)) {
			return fallback;
		}
		return Math.clamp(value, min, max);
	}

	/**
	 * Clamps {@code value} to {@code [0, 1]}, returning {@code 0.0f} when {@code value} is non-finite.
	 */
	public static float clamp01(float value) {
		return clampFiniteZero(value, 0.0f, 1.0f);
	}

	/**
	 * Hermite smoothstep on {@code t} in {@code [0, 1]}.
	 */
	public static float smooth01(float t) {
		float c = clamp01(t);
		return c * c * (3.0f - 2.0f * c);
	}

	/**
	 * Safe Hermite smoothstep between {@code edge0} and {@code edge1} with degenerate-span guard.
	 */
	public static float smoothstep(float edge0, float edge1, float x) {
		float span = edge1 - edge0;
		if (!Float.isFinite(span) || Math.abs(span) <= SMOOTHSTEP_EPS) {
			return x >= edge1 ? 1.0f : 0.0f;
		}
		return smooth01((x - edge0) / span);
	}

	/**
	 * Sanitizes frame delta time into {@code [0, maxDt]}, returning {@code 0.0f} for non-finite or non-positive inputs.
	 */
	public static float sanitizeDt(float dt, float maxDt) {
		if (!Float.isFinite(dt) || dt <= 0.0f) {
			return 0.0f;
		}
		return Math.min(dt, maxDt);
	}

	/**
	 * Framerate-independent exponential smoothing factor {@code 1 - exp(-rate * dt)} in {@code [0, 1]}.
	 */
	public static float expAlpha(float rate, float dt) {
		if (!Float.isFinite(rate) || !Float.isFinite(dt) || rate <= 0.0f || dt <= 0.0f) {
			return 0.0f;
		}
		return 1.0f - (float) Math.exp(-rate * dt);
	}

	/**
	 * Approaches {@code target} from {@code current} using framerate-independent exponential decay.
	 */
	public static float expApproach(float current, float target, float rate, float dt) {
		float alpha = expAlpha(rate, dt);
		return current + (target - current) * alpha;
	}

	/**
	 * Approaches {@code target} from {@code current} and snaps to {@code 0.0f} when {@code target == 0}
	 * and the residual magnitude drops below {@code snapThreshold}.
	 */
	public static float expApproachSnapZero(float current, float target, float rate, float dt, float snapThreshold) {
		float next = expApproach(current, target, rate, dt);
		if (target == 0.0f && Math.abs(next) < snapThreshold) {
			return 0.0f;
		}
		return next;
	}
}
