package dev.ludoista.hydrostat.client.physics.math;

/**
 * Zero-allocation Pose-Space Inertialization solver implementing David Bollo's GDC 2018
 * quintic {@code C^2} polynomial decay across all 36 channels (6 {@code ModelPart}s &times;
 * 6 channels: {@code x, y, z, xRot, yRot, zRot}).
 * <p>
 * On {@link #triggerTransition(float)}, captures the instantaneous discontinuity
 * {@code (dx0 = prevOut - newTarget, dv0 = prevOutVel - newTargetVel)} and decays it smoothly
 * to exact {@code 0} at {@code t >= t1} with guaranteed {@code C^1} entry/exit continuity,
 * {@code C^2} exit continuity, and mathematically zero overshoot.
 */
public final class PoseInertializer {
	public static final int CHANNELS_PER_PART = 6;
	public static final int PART_COUNT = 6;
	public static final int CHANNEL_COUNT = PART_COUNT * CHANNELS_PER_PART;

	public static final int BODY = 0;
	public static final int HEAD = 6;
	public static final int RIGHT_ARM = 12;
	public static final int LEFT_ARM = 18;
	public static final int RIGHT_LEG = 24;
	public static final int LEFT_LEG = 30;

	public static final int CH_X = 0;
	public static final int CH_Y = 1;
	public static final int CH_Z = 2;
	public static final int CH_XROT = 3;
	public static final int CH_YROT = 4;
	public static final int CH_ZROT = 5;

	public static final float DEFAULT_TRANSITION_DURATION = 0.24f;
	private static final float MIN_DURATION = 0.02f;
	private static final float MAX_TRACKED_VEL = 48.0f;

	private final float[] target = new float[CHANNEL_COUNT];
	private final float[] prevTarget = new float[CHANNEL_COUNT];
	private final float[] prevOut = new float[CHANNEL_COUNT];
	private final float[] prevOutVel = new float[CHANNEL_COUNT];
	private final float[] offsetX0 = new float[CHANNEL_COUNT];
	private final float[] offsetV0 = new float[CHANNEL_COUNT];
	private final float[] channelDuration = new float[CHANNEL_COUNT];
	private final float[] out = new float[CHANNEL_COUNT];

	private boolean hasHistory;
	private boolean transitionPending;
	private float pendingDuration;
	private boolean active;
	private float elapsed;
	private float maxDuration;

	public void reset() {
		this.hasHistory = false;
		this.transitionPending = false;
		this.pendingDuration = 0.0f;
		this.active = false;
		this.elapsed = 0.0f;
		this.maxDuration = 0.0f;
		for (int i = 0; i < CHANNEL_COUNT; i++) {
			this.target[i] = 0.0f;
			this.prevTarget[i] = 0.0f;
			this.prevOut[i] = 0.0f;
			this.prevOutVel[i] = 0.0f;
			this.offsetX0[i] = 0.0f;
			this.offsetV0[i] = 0.0f;
			this.channelDuration[i] = 0.0f;
			this.out[i] = 0.0f;
		}
	}

	/**
	 * Schedules an inertialized transition of {@code durationSeconds} to capture the pose
	 * discontinuity on the next {@link #step(float)} call.
	 */
	public void triggerTransition(float durationSeconds) {
		if (!this.hasHistory) {
			return;
		}
		float d = Float.isFinite(durationSeconds) ? Math.max(MIN_DURATION, durationSeconds) : DEFAULT_TRANSITION_DURATION;
		if (!this.transitionPending || d < this.pendingDuration) {
			this.pendingDuration = d;
		}
		this.transitionPending = true;
	}

	public void setPartTarget(int partBase, float x, float y, float z, float xRot, float yRot, float zRot) {
		this.target[partBase + CH_X] = x;
		this.target[partBase + CH_Y] = y;
		this.target[partBase + CH_Z] = z;
		this.target[partBase + CH_XROT] = xRot;
		this.target[partBase + CH_YROT] = yRot;
		this.target[partBase + CH_ZROT] = zRot;
	}

	public float getOut(int channelIndex) {
		return this.out[channelIndex];
	}

	public boolean isActive() {
		return this.active;
	}

	public float getRemainingSeconds() {
		return this.active ? Math.max(0.0f, this.maxDuration - this.elapsed) : 0.0f;
	}

	/**
	 * Advances the inertializer by {@code dt} seconds and computes all 36 output channels in-place.
	 */
	public void step(float dt) {
		if (!this.hasHistory) {
			for (int i = 0; i < CHANNEL_COUNT; i++) {
				float tVal = sanitize(this.target[i]);
				this.target[i] = tVal;
				this.prevTarget[i] = tVal;
				this.prevOut[i] = tVal;
				this.prevOutVel[i] = 0.0f;
				this.out[i] = tVal;
			}
			this.hasHistory = true;
			this.transitionPending = false;
			this.active = false;
			this.elapsed = 0.0f;
			return;
		}

		boolean hasDt = dt > 1.0e-5f && Float.isFinite(dt);
		float invDt = hasDt ? (1.0f / dt) : 0.0f;

		if (this.transitionPending) {
			float dur = Math.max(MIN_DURATION, this.pendingDuration);
			for (int i = 0; i < CHANNEL_COUNT; i++) {
				float tVal = sanitize(this.target[i]);
				this.target[i] = tVal;
				boolean isRot = (i % CHANNELS_PER_PART) >= CH_XROT;
				float deltaTarget = isRot ? wrapRadians(tVal - this.prevTarget[i]) : (tVal - this.prevTarget[i]);
				float targetVel = hasDt ? clamp(deltaTarget * invDt, -MAX_TRACKED_VEL, MAX_TRACKED_VEL) : 0.0f;
				float dx0 = isRot ? wrapRadians(this.prevOut[i] - tVal) : (this.prevOut[i] - tVal);
				float dv0 = clamp(this.prevOutVel[i] - targetVel, -MAX_TRACKED_VEL, MAX_TRACKED_VEL);
				this.offsetX0[i] = dx0;
				this.offsetV0[i] = dv0;
				this.channelDuration[i] = effectiveDuration(dx0, dv0, dur);
			}
			this.elapsed = 0.0f;
			this.maxDuration = dur;
			this.active = true;
			this.transitionPending = false;
		}

		boolean wasActive = this.active;
		if (wasActive && hasDt) {
			this.elapsed += dt;
		}
		float t = this.elapsed;
		for (int i = 0; i < CHANNEL_COUNT; i++) {
			float tVal = sanitize(this.target[i]);
			this.target[i] = tVal;
			float nextOut = wasActive
				? tVal + evaluateOffset(this.offsetX0[i], this.offsetV0[i], this.channelDuration[i], t)
				: tVal;
			this.out[i] = nextOut;
			if (hasDt) {
				boolean isRot = (i % CHANNELS_PER_PART) >= CH_XROT;
				float deltaOut = isRot ? wrapRadians(nextOut - this.prevOut[i]) : (nextOut - this.prevOut[i]);
				this.prevOutVel[i] = clamp(deltaOut * invDt, -MAX_TRACKED_VEL, MAX_TRACKED_VEL);
			}
			this.prevOut[i] = nextOut;
			this.prevTarget[i] = tVal;
		}
		if (wasActive && this.elapsed >= this.maxDuration) {
			this.active = false;
		}
	}

	/**
	 * Computes Bollo's overshoot-preventing effective transition duration {@code t1 <= requestedDuration}.
	 * When {@code x0} and {@code v0} have opposite signs (moving toward 0), clamps {@code t1 <= -5 * x0 / v0}.
	 */
	public static float effectiveDuration(float x0, float v0, float requestedDuration) {
		float dur = Math.max(MIN_DURATION, requestedDuration);
		if (x0 * v0 < -1.0e-7f) {
			float maxSafe = -5.0f * x0 / v0;
			if (Float.isFinite(maxSafe) && maxSafe > 0.0f && maxSafe < dur) {
				return Math.max(1.0e-4f, maxSafe);
			}
		}
		return dur;
	}

	/**
	 * Evaluates the Bollo GDC 2018 quintic {@code C^2} inertialization offset at time {@code t}:
	 * <pre>
	 * f(u) = (1 - u)^4 * (x0 + (4 * x0 + v0 * t1) * u),  u = t / t1
	 * </pre>
	 * Satisfies {@code f(0) = x0}, {@code f'(0) = v0}, {@code f(t1) = 0}, {@code f'(t1) = 0},
	 * {@code f''(t1) = 0}, and never overshoots 0 when {@code t1 = effectiveDuration(x0, v0, T)}.
	 */
	public static float evaluateOffset(float x0, float v0, float effectiveDuration, float t) {
		if (t <= 0.0f) {
			return x0;
		}
		if (effectiveDuration <= 1.0e-6f || t >= effectiveDuration) {
			return 0.0f;
		}
		float u = t / effectiveDuration;
		float w = 1.0f - u;
		float w2 = w * w;
		float w4 = w2 * w2;
		return w4 * (x0 + (4.0f * x0 + v0 * effectiveDuration) * u);
	}

	/**
	 * Evaluates the exact first time-derivative {@code f'(t)} of {@link #evaluateOffset}.
	 */
	public static float evaluateDerivative(float x0, float v0, float effectiveDuration, float t) {
		if (t <= 0.0f) {
			return v0;
		}
		if (effectiveDuration <= 1.0e-6f || t >= effectiveDuration) {
			return 0.0f;
		}
		float u = t / effectiveDuration;
		float w = 1.0f - u;
		float w3 = w * w * w;
		float q = v0 * effectiveDuration;
		return (w3 * (q - 5.0f * (4.0f * x0 + q) * u)) / effectiveDuration;
	}

	/**
	 * Wraps an angle in radians to the shortest-arc interval {@code [-PI, +PI]}.
	 */
	public static float wrapRadians(float rad) {
		if (!Float.isFinite(rad)) {
			return 0.0f;
		}
		float twoPi = (float) (Math.PI * 2.0);
		float wrapped = rad % twoPi;
		if (wrapped > (float) Math.PI) {
			wrapped -= twoPi;
		} else if (wrapped < -(float) Math.PI) {
			wrapped += twoPi;
		}
		return wrapped;
	}

	private static float sanitize(float v) {
		return Float.isFinite(v) ? v : 0.0f;
	}

	private static float clamp(float value, float min, float max) {
		return HydrostatMath.clampFiniteZero(value, min, max);
	}
}
