package dev.ludoista.hydrostat.client.physics.parkour;

import dev.ludoista.hydrostat.client.physics.CriticallyDampedSpring;
import dev.ludoista.hydrostat.client.physics.HydrostatMath;
import dev.ludoista.hydrostat.client.physics.ParkourReactiveSolver;
import net.minecraft.util.Mth;

/**
 * Zero-allocation 3rd-person biomechanical choreographer for Horizontal Wall-Run (2 to 3 rapid strides over 0.60s).
 * Tilts the torso outward ({@code ~16°}), stabilizes the head, opens the wall-side arm to graze the block face
 * while pumping the outer arm in counter-phase, and plants 3 rhythmic angled strides against the wall.
 * Cleanly triggers {@code PoseInertializer} ($C^2$) on entry and exit.
 */
public final class WallRunChoreographer {
	public static final int MODE_WALL_RUN = 7;
	public static final int FLAG_WALL_RUN_LEFT_WALL = 1 << 5;
	public static final float WALL_RUN_DURATION_SEC = 0.60f;
	private static final float TORSO_LEAN_OUT_RAD = 16.0f * Mth.DEG_TO_RAD; // ~0.279 rad

	private boolean active;
	private boolean prevActive;
	private boolean transitionTriggered;
	private int wallSide = 1; // +1 = wall on player's right, -1 = wall on player's left
	private float progress; // 0..1 across 0.60s (3 strides)

	private final CriticallyDampedSpring weightSpring = new CriticallyDampedSpring();

	public void submit(boolean active, int flags, float progressParam, float wallSideParam) {
		this.active = active;
		if (active) {
			if ((flags & FLAG_WALL_RUN_LEFT_WALL) != 0 || wallSideParam < 0.0f) {
				this.wallSide = -1;
			} else {
				this.wallSide = 1;
			}
			if (Float.isFinite(progressParam) && progressParam >= 0.0f) {
				float clamped = HydrostatMath.clampFiniteZero(progressParam, 0.0f, 1.0f);
				// Sync with server/local tick progress without jittering backward mid-frame
				if (!this.prevActive || clamped > this.progress || Math.abs(clamped - this.progress) > 0.18f) {
					this.progress = clamped;
				}
			}
		}
	}

	public void clear() {
		this.active = false;
	}

	public void step(float dt, boolean bypassed) {
		if (bypassed) {
			this.active = false;
		}
		if (this.active != this.prevActive) {
			this.transitionTriggered = true;
			if (this.active) {
				this.progress = 0.0f;
			}
			this.prevActive = this.active;
		}
		if (dt <= 0.0f) {
			return;
		}
		float targetW = this.active ? 1.0f : 0.0f;
		this.weightSpring.stepWithSnap(targetW, this.active ? 26.0f : 16.0f, dt, 0.004f, 0.01f);
		if (this.active) {
			this.progress = HydrostatMath.clampFiniteZero(this.progress + dt / WALL_RUN_DURATION_SEC, 0.0f, 1.0f);
		}
	}

	public boolean consumeTransitionTriggered() {
		boolean t = this.transitionTriggered;
		this.transitionTriggered = false;
		return t;
	}

	public boolean isActive() {
		return this.active;
	}

	public float getWeight() {
		return HydrostatMath.clampFiniteZero(this.weightSpring.value, 0.0f, 1.0f);
	}

	public float getProgress() {
		return this.progress;
	}

	public void applyTo(ParkourReactiveSolver out) {
		float w = getWeight();
		if (w <= 0.004f) {
			return;
		}

		// Clear unused offsets cleanly (zero allocation)
		out.bodyXOffsetPx = 0.0f;
		out.bodyYOffsetPx = 0.0f;
		out.bodyZOffsetPx = 0.0f;
		out.headXOffsetPx = 0.0f;
		out.headYOffsetPx = 0.0f;
		out.headZOffsetPx = 0.0f;
		out.rightLegYRot = 0.0f;
		out.leftLegYRot = 0.0f;
		out.rightLegXOffsetPx = 0.0f;
		out.rightLegYOffsetPx = 0.0f;
		out.rightLegZOffsetPx = 0.0f;
		out.leftLegXOffsetPx = 0.0f;
		out.leftLegYOffsetPx = 0.0f;
		out.leftLegZOffsetPx = 0.0f;

		float s = this.wallSide < 0 ? -1.0f : 1.0f;
		// 3 rapid alternating strides across 0.60s (half-cycles peak near u = 0.17, 0.50, 0.83)
		float stridePhase = this.progress * 3.0f * Mth.PI;
		float legSwing = Mth.sin(stridePhase);
		float absSwing = Math.abs(legSwing);

		// Torso: ~16 deg outward lean away from wall + athletic forward sprint pitch + slight counter-yaw
		out.bodyZRot = -s * TORSO_LEAN_OUT_RAD * w;
		out.bodyXRot = (0.20f + 0.05f * absSwing) * w;
		out.bodyYRot = (-s * 0.12f) * w;
		out.bodyXOffsetPx = (-s * 0.85f) * w;
		out.bodyYOffsetPx = (-0.55f * absSwing) * w;

		// Head: horizon stabilization counter-rolling against torso lean
		out.headZRot = (s * TORSO_LEAN_OUT_RAD * 0.58f) * w;
		out.headXRot = -0.10f * w;
		out.headYRot = 0.0f;

		// Arms: wall-side arm opened gently grazing near the block face; outer arm pumping in counter-phase
		float wallArmXRot = (-0.48f + 0.14f * legSwing) * w;
		float wallArmZRot = (s * 0.44f) * w;
		float outerArmXRot = (-0.32f - 0.56f * legSwing) * w;
		float outerArmZRot = (-s * 0.28f) * w;
		if (s > 0.0f) {
			out.rightArmXRot = wallArmXRot;
			out.rightArmZRot = wallArmZRot;
			out.rightArmZOffsetPx = 0.0f;
			out.rightArmOverrideWeight = 0.92f * w;
			out.leftArmXRot = outerArmXRot;
			out.leftArmZRot = outerArmZRot;
			out.leftArmZOffsetPx = 0.0f;
			out.leftArmOverrideWeight = 0.90f * w;
		} else {
			out.leftArmXRot = wallArmXRot;
			out.leftArmZRot = wallArmZRot;
			out.leftArmZOffsetPx = 0.0f;
			out.leftArmOverrideWeight = 0.92f * w;
			out.rightArmXRot = outerArmXRot;
			out.rightArmZRot = outerArmZRot;
			out.rightArmZOffsetPx = 0.0f;
			out.rightArmOverrideWeight = 0.90f * w;
		}

		// Legs: 3 rapid strides angled in zRot toward the wall face (+s moves feet toward wall)
		out.rightLegXRot = (-0.16f + 0.64f * legSwing) * w;
		out.leftLegXRot = (-0.16f - 0.64f * legSwing) * w;
		out.rightLegZRot = (s * (0.30f + 0.10f * Math.max(0.0f, legSwing))) * w;
		out.leftLegZRot = (s * (0.30f + 0.10f * Math.max(0.0f, -legSwing))) * w;
		out.rightLegYOffsetPx = (-1.1f * Math.max(0.0f, -legSwing)) * w;
		out.leftLegYOffsetPx = (-1.1f * Math.max(0.0f, legSwing)) * w;
		out.legOverrideWeight = w;
	}

	public void reset() {
		this.active = false;
		this.prevActive = false;
		this.transitionTriggered = false;
		this.wallSide = 1;
		this.progress = 0.0f;
		this.weightSpring.reset();
	}
}
