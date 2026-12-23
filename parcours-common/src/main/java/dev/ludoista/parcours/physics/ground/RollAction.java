package dev.ludoista.parcours.physics.ground;

import dev.ludoista.parcours.state.CatState;
import dev.ludoista.parcours.state.ParkourMode;
import dev.ludoista.parcours.state.ParkourState;
import dev.ludoista.parcours.state.RollUnderState;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import dev.ludoista.parcours.physics.FlowMotor;
import dev.ludoista.parcours.physics.ParkourMath2D;

/**
 * Biomechanical Parkour Roll landing solver: converts vertical impact into forward flow while
 * mitigating fall damage (strictly requiring horizontal velocity so vertical shaft drops never roll).
 */
public final class RollAction {
	public static final int ROLL_DURATION_TICKS = 10;
	public static final int ROLL_ARM_WINDOW_TICKS = 8;
	public static final float MIN_ROLL_FALL_DISTANCE = 2.8f;
	public static final float MIN_DIVE_ROLL_DROP = 0.70f;
	public static final double MIN_ROLL_HORIZ_SPEED_BPT = 0.15;
	public static final double MIN_ROLL_FORWARD_SPEED_BPT = 0.105;
	public static final float SAFE_ROLL_FALL_BLOCKS = 7.0f;
	public static final float ROLL_OVERFLOW_CAP = 1.18f;
	public static final float DIVE_ROLL_OVERFLOW_CAP = 1.28f;
	public static final float MIN_ROLL_SPEED_BPT = 0.25f;
	public static final float MAX_ROLL_SPEED_BPT = 0.44f;
	public static final float MIN_DIVE_ROLL_SPEED_BPT = 0.30f;
	public static final float MAX_DIVE_ROLL_SPEED_BPT = 0.45f;

	private RollAction() {
	}

	/**
	 * Pure landing predicate enforcing fall distance and horizontal-velocity anti-abuse invariants.
	 */
	public static boolean canTriggerRoll(
		boolean armed,
		boolean bypassed,
		boolean inCat,
		boolean slideActive,
		boolean rollActive,
		double fallDistance,
		double preLandingHorizSpeedBpt,
		boolean holdingForward
	) {
		return canTriggerRoll(
			armed, bypassed, inCat, slideActive, rollActive, fallDistance, preLandingHorizSpeedBpt, holdingForward, false
		);
	}

	/**
	 * Pure landing predicate enforcing fall distance (relaxed to {@value #MIN_DIVE_ROLL_DROP} when
	 * {@code diveCommitted} is true) and horizontal-velocity anti-abuse invariants.
	 */
	public static boolean canTriggerRoll(
		boolean armed,
		boolean bypassed,
		boolean inCat,
		boolean slideActive,
		boolean rollActive,
		double fallDistance,
		double preLandingHorizSpeedBpt,
		boolean holdingForward,
		boolean diveCommitted
	) {
		// Biomechanically, a horizontal Dive-Vault cannot whip legs forward in < 0.25s:
		// continuing forward (or holding Shift) commits directly into a Dive Roll on touchdown.
		boolean effectiveArmed = armed || (diveCommitted && holdingForward);
		if (!effectiveArmed || bypassed || inCat || slideActive || rollActive) {
			return false;
		}
		float minDrop = diveCommitted ? MIN_DIVE_ROLL_DROP : MIN_ROLL_FALL_DISTANCE;
		if (!Double.isFinite(fallDistance) || fallDistance < minDrop) {
			return false;
		}
		if (!Double.isFinite(preLandingHorizSpeedBpt)) {
			return false;
		}
		return preLandingHorizSpeedBpt >= MIN_ROLL_HORIZ_SPEED_BPT
			|| (holdingForward && preLandingHorizSpeedBpt >= MIN_ROLL_FORWARD_SPEED_BPT);
	}

	/**
	 * Pure fall-distance mitigation curve for {@code LivingEntity#calculateFallDamage(DF)I}:
	 * <ul>
	 *   <li>{@code <= 7.0} blocks -> {@code 0.0} (zero fall damage)</li>
	 *   <li>{@code 7.0..18.0} blocks -> scales excess fall by {@code 0.45}</li>
	 *   <li>{@code > 22.0} blocks -> heavy / lethal fall damage preserved</li>
	 * </ul>
	 */
	public static double computeMitigatedFallDistance(double fallDistance) {
		if (!Double.isFinite(fallDistance) || fallDistance <= SAFE_ROLL_FALL_BLOCKS) {
			return 0.0;
		}
		if (fallDistance <= 18.0) {
			return 3.0 + (fallDistance - SAFE_ROLL_FALL_BLOCKS) * 0.45;
		}
		double at18 = 3.0 + (18.0 - SAFE_ROLL_FALL_BLOCKS) * 0.45; // 7.95
		if (fallDistance <= 22.0) {
			return at18 + (fallDistance - 18.0) * 2.5;
		}
		double at22 = at18 + (22.0 - 18.0) * 2.5; // 17.95
		return at22 + (fallDistance - 22.0) * 2.0;
	}

	/**
	 * Converts part of vertical impact speed into forward roll velocity ({@code 0.25..0.44} b/tick).
	 */
	public static float computeRollSpeedBpt(double preLandingHorizSpeedBpt, double impactVy) {
		double base = Double.isFinite(preLandingHorizSpeedBpt) ? Math.max(0.0, preLandingHorizSpeedBpt) : 0.0;
		double down = Double.isFinite(impactVy) ? Math.abs(Math.min(0.0, impactVy)) : 0.0;
		double combined = Math.max(base * 0.96, 0.22) + Math.min(down * 0.20, 0.16);
		return (float) Mth.clamp(combined, MIN_ROLL_SPEED_BPT, MAX_ROLL_SPEED_BPT);
	}

	/**
	 * Arms the landing Roll for {@link #ROLL_ARM_WINDOW_TICKS} ticks while airborne.
	 */
	public static void armRoll(ParkourState state) {
		state.rollUnder.rollArmedTicks = ROLL_ARM_WINDOW_TICKS;
	}

	/**
	 * Attempts to trigger a Parkour Roll on touchdown, converting fall energy into horizontal flow.
	 */
	public static boolean tryTriggerOnLanding(
		Player player,
		ParkourState state,
		double fallDistance,
		double impactVy,
		boolean holdingForward
	) {
		RollUnderState ru = state.rollUnder;
		boolean armed = ru.rollArmedTicks > 0 || player.isShiftKeyDown();
		boolean fromDive = state.dive.diveCommitted;
		double effectiveFall = Math.max(fallDistance, ru.peakAirFallDistance);
		if (fromDive) {
			effectiveFall = Math.max(effectiveFall, state.dive.diveSillTopY - player.getY());
		}
		double effectiveDownVy = Math.min(impactVy, ru.peakDownwardVy);

		if (!canTriggerRoll(
			armed,
			FlowMotor.isBypassed(player),
			state.cat.state != CatState.NONE,
			state.slide.active,
			ru.rollActive,
			effectiveFall,
			Math.max(state.preLandingHorizSpeed, fromDive ? state.dive.diveSpeedBpt : 0.0),
			holdingForward,
			fromDive
		)) {
			return false;
		}

		// Cleanly end Under-bar or Dive-Vault if transitioning straight into a landing Roll
		if (ru.underActive) {
			ru.underActive = false;
			ru.underTicks = 0;
		}
		float diveSpeedCarry = fromDive ? state.dive.diveSpeedBpt : 0.0f;
		if (fromDive || state.dive.active) {
			state.dive.reset();
		}

		Vec3 vel = player.getDeltaMovement();
		double velLen = Math.hypot(vel.x, vel.z);
		float yawRad = player.getYRot() * Mth.DEG_TO_RAD;
		double lookX = -Mth.sin(yawRad);
		double lookZ = Mth.cos(yawRad);
		double rawX = velLen > 0.04 ? vel.x : (state.smoothedDirX * state.smoothedDirX + state.smoothedDirZ * state.smoothedDirZ > 0.01f ? state.smoothedDirX : lookX);
		double rawZ = velLen > 0.04 ? vel.z : (state.smoothedDirX * state.smoothedDirX + state.smoothedDirZ * state.smoothedDirZ > 0.01f ? state.smoothedDirZ : lookZ);
		ParkourMath2D.normalizeOrDefault(rawX, rawZ, lookX, lookZ, state.scratchVel3);
		float dirX = (float) state.scratchVel3[0];
		float dirZ = (float) state.scratchVel3[1];
		if (dirX * dirX + dirZ * dirZ < 1.0e-4f) {
			dirX = (float) lookX;
			dirZ = (float) lookZ;
		}

		ru.rollActive = true;
		ru.rollTicks = 0;
		ru.rollArmedTicks = 0;
		ru.rollSide = player.getMainArm() == HumanoidArm.RIGHT ? 1 : -1;
		ru.rollDirX = dirX;
		ru.rollDirZ = dirZ;
		ru.rollFromDive = fromDive;
		if (fromDive) {
			double carry = Math.max(state.preLandingHorizSpeed, diveSpeedCarry);
			ru.rollSpeedBpt = (float) Mth.clamp(Math.max(computeRollSpeedBpt(carry, effectiveDownVy), carry * 1.02), MIN_DIVE_ROLL_SPEED_BPT, MAX_DIVE_ROLL_SPEED_BPT);
		} else {
			ru.rollSpeedBpt = computeRollSpeedBpt(state.preLandingHorizSpeed, effectiveDownVy);
		}
		ru.rollImpactFallDistance = effectiveFall;
		ru.rollStartEventPending = true;

		state.activeMode = ParkourMode.ROLL;
		FlowMotor.enterCompact(player, state, ROLL_DURATION_TICKS);
		FlowMotor.preserveSprint(player);

		float overflowCap = fromDive ? DIVE_ROLL_OVERFLOW_CAP : ROLL_OVERFLOW_CAP;
		float flowGain = (fromDive ? 0.20f : 0.16f) + (float) Math.min(0.14, effectiveFall * 0.015);
		if (state.flow < overflowCap) {
			state.flow = Math.min(overflowCap, state.flow + flowGain);
		}
		state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 12);
		state.maneuverSyncDirty = true;
		state.syncDirty = true;

		player.setDeltaMovement(dirX * ru.rollSpeedBpt, vel.y, dirZ * ru.rollSpeedBpt);
		return true;
	}

	/**
	 * Projects roll horizontal momentum before {@code LivingEntity#travelInAir}.
	 */
	public static void beforeTravelInAir(Player player, ParkourState state) {
		RollUnderState ru = state.rollUnder;
		if (!ru.rollActive) {
			return;
		}
		if (FlowMotor.isBypassed(player) || state.cat.state != CatState.NONE) {
			stopRoll(state);
			return;
		}
		Vec3 vel = player.getDeltaMovement();
		player.setDeltaMovement(ru.rollDirX * ru.rollSpeedBpt, vel.y, ru.rollDirZ * ru.rollSpeedBpt);
	}

	/**
	 * Advances roll duration, preserves sprint/compact posture, and exits smoothly into Flow.
	 */
	public static void afterTravelInAir(Player player, ParkourState state) {
		RollUnderState ru = state.rollUnder;
		if (!ru.rollActive) {
			return;
		}
		ru.rollTicks++;
		ru.rollSpeedBpt = Math.max(0.24f, ru.rollSpeedBpt * 0.985f);
		FlowMotor.enterCompact(player, state, 2);
		FlowMotor.preserveSprint(player);
		state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 6);

		Vec3 vel = player.getDeltaMovement();
		player.setDeltaMovement(ru.rollDirX * ru.rollSpeedBpt, vel.y, ru.rollDirZ * ru.rollSpeedBpt);

		if (ru.rollTicks >= ROLL_DURATION_TICKS) {
			stopRoll(state);
		}
	}

	public static void stopRoll(ParkourState state) {
		RollUnderState ru = state.rollUnder;
		if (!ru.rollActive) {
			return;
		}
		ru.rollActive = false;
		ru.rollTicks = 0;
		ru.rollFromDive = false;
		state.compactMinTicks = 0;
		if (state.activeMode == ParkourMode.ROLL) {
			state.activeMode = ParkourMode.NONE;
			state.maneuverSyncDirty = true;
		}
		state.syncDirty = true;
	}
}
