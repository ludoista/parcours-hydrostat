package dev.ludoista.parcours.physics;

import dev.ludoista.parcours.physics.bar.CeilingGripAction;
import dev.ludoista.parcours.physics.bar.PoleAction;
import dev.ludoista.parcours.physics.impact.ImpactBreachAction;
import dev.ludoista.parcours.state.CatState;
import dev.ludoista.parcours.state.ParkourState;
import dev.ludoista.parcours.state.Posture;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import dev.ludoista.parcours.physics.ledge.CatAction;
import dev.ludoista.parcours.physics.vault.DiveVaultAction;
import dev.ludoista.parcours.physics.ground.RollAction;
import dev.ludoista.parcours.physics.ground.SlideAction;
import dev.ludoista.parcours.physics.ground.UnderAction;
import dev.ludoista.parcours.physics.vault.VaultAction;
import dev.ludoista.parcours.physics.wall.WallRunAction;

/**
 * Reactive Flow momentum engine and decoupled posture manager.
 * Operates inside Minecraft's native movement loop without hijacking {@code travel} or using rails.
 */
public final class FlowMotor {
	/** ~2.2 seconds (44 ticks) of clean sprinting to reach full flow (1.0). */
	private static final float FLOW_GAIN_PER_TICK = 1.0f / 44.0f;
	private static final float FLOW_COAST_DECAY_PER_TICK = 0.016f;
	private static final float FLOW_STOP_DECAY_PER_TICK = 0.055f;

	/** Gravitational / kinetic Over-Flow ceiling (~9.8-10.2 b/s) above normal flat sprint cap (1.0). */
	public static final float MAX_OVERFLOW = 1.40f;
	/** Elastic per-tick decay from Over-Flow (1.40) smoothly back to 1.0 when not accelerating on a slope. */
	public static final float OVERFLOW_DECAY_PER_TICK = 0.012f;

	/**
	 * Vanilla sprinting is ~5.61 b/s (0.2806 b/tick).
	 * 1.07x -> ~6.0 b/s at flow=0.0; 1.425x -> ~8.0 b/s at flow=1.0; ~1.745x -> ~9.8 b/s at Over-Flow=1.40.
	 */
	private static final float BASE_SPRINT_MULT = 1.07f;
	private static final float MAX_FLOW_BONUS_MULT = 0.355f;
	private static final float OVERFLOW_EXTRA_MULT_PER_UNIT = 0.80f;
	public static final double VANILLA_SPRINT_BLOCKS_PER_TICK = 0.2806;

	/**
	 * Vertical headroom hysteresis above {@link Posture#STANDING} height ({@code 1.80 + 0.16 = 1.96} blocks)
	 * so players never snap upright at {@code hd = 0.05} while falling or grazing a low lintel,
	 * while still standing cleanly inside standard 2.0-block corridors.
	 */
	public static final double STAND_UP_HEADROOM_HYSTERESIS = 0.16;

	private FlowMotor() {
	}

	/**
	 * Returns {@code true} when parkour physics should yield completely to vanilla movement.
	 */
	public static boolean isBypassed(Player player) {
		return player.isInWater()
			|| player.isInLava()
			|| player.onClimbable()
			|| player.isFallFlying()
			|| player.isPassenger()
			|| player.isSpectator()
			|| player.getAbilities().flying
			|| player.isSleeping();
	}

	/**
	 * Pure speed multiplier curve for Flow ({@code 0..1.0}) and Over-Flow ({@code 1.0..1.40}).
	 */
	public static float computeSpeedMultiplier(float flow) {
		float clamped = Mth.clamp(flow, 0.0f, MAX_OVERFLOW);
		if (clamped <= 1.0f) {
			return BASE_SPRINT_MULT + MAX_FLOW_BONUS_MULT * clamped;
		}
		return BASE_SPRINT_MULT + MAX_FLOW_BONUS_MULT + OVERFLOW_EXTRA_MULT_PER_UNIT * (clamped - 1.0f);
	}

	/**
	 * Pure elastic Over-Flow decay helper: smoothly decays {@code flow > 1.0} back toward {@code 1.0}
	 * at {@link #OVERFLOW_DECAY_PER_TICK} whenever not receiving active downhill slope acceleration.
	 */
	public static float stepOverflowDecay(float flow, boolean onDownhillSlope) {
		return stepOverflowDecay(flow, onDownhillSlope, 1.0f);
	}

	/**
	 * Pure elastic Over-Flow decay helper with scalable decay rate.
	 */
	public static float stepOverflowDecay(float flow, boolean onDownhillSlope, float decayScale) {
		if (flow > 1.0f && !onDownhillSlope) {
			return Math.max(1.0f, flow - OVERFLOW_DECAY_PER_TICK * decayScale);
		}
		return Mth.clamp(flow, 0.0f, MAX_OVERFLOW);
	}

	/**
	 * Speed multiplier applied cleanly in {@code Player#getSpeed()} and {@code Player#getFlyingSpeed()}.
	 * Scales proportionally with potions and attribute modifiers without attribute packet desync.
	 */
	public static float getSpeedMultiplier(Player player, ParkourState state) {
		boolean agileCompact = state.slide.active || state.rollUnder.rollActive || state.rollUnder.underActive || state.dive.active;
		if ((!player.isSprinting() && !agileCompact) || (player.isCrouching() && !agileCompact) || isBypassed(player)) {
			return 1.0f;
		}
		return computeSpeedMultiplier(state.flow);
	}

	/**
	 * Advances Flow, timers, coyote window, and silent posture restoration once per player tick.
	 */
	public static void tickPlayer(Player player, ParkourState state) {
		boolean bypassed = isBypassed(player);

		// Decrement transient timers
		if (state.compactMinTicks > 0) {
			state.compactMinTicks--;
		}
		if (state.vault.stepHeightTicks > 0) {
			if (player.getY() >= state.vault.obstacleTopY - 0.05) {
				state.vault.stepHeightTicks = 0;
				state.vault.tempStepHeight = 0.0f;
			} else {
				state.vault.stepHeightTicks--;
				if (state.vault.stepHeightTicks == 0) {
					state.vault.tempStepHeight = 0.0f;
				}
			}
		}
		if (state.vault.suppressJumpTicks > 0) {
			state.vault.suppressJumpTicks--;
		}
		if (state.cat.cooldownTicks > 0) {
			state.cat.cooldownTicks--;
		}
		if (state.cat.ignoreWallTicks > 0) {
			state.cat.ignoreWallTicks--;
		}
		if (state.wallKick.cooldownTicks > 0) {
			state.wallKick.cooldownTicks--;
		}
		if (state.slide.cooldownTicks > 0) {
			state.slide.cooldownTicks--;
		}
		if (state.rollUnder.underCooldownTicks > 0) {
			state.rollUnder.underCooldownTicks--;
		}
		if (state.rollUnder.rollArmedTicks > 0) {
			state.rollUnder.rollArmedTicks--;
		}
		if (state.impactBreachCooldownTicks > 0) {
			state.impactBreachCooldownTicks--;
		}
		if (state.bar.poleCooldownTicks > 0) {
			state.bar.poleCooldownTicks--;
		}
		if (state.bar.ceilingCooldownTicks > 0) {
			state.bar.ceilingCooldownTicks--;
		}
		if (state.wallRun.cooldownTicks > 0) {
			state.wallRun.cooldownTicks--;
		}
		if (state.dive.cooldownTicks > 0) {
			state.dive.cooldownTicks--;
		}
		if (state.dive.diveCommitted && !state.dive.active) {
			if (!player.onGround()) {
				state.dive.diveCommitAirTicks++;
				if (state.dive.diveCommitAirTicks >= DiveVaultAction.MAX_DIVE_COMMIT_AIR_TICKS) {
					state.dive.clearCommitment();
				}
			} else if (!player.level().isClientSide() && !state.rollUnder.rollActive && state.wasOnGround) {
				state.dive.clearCommitment();
			}
		}
		// ServerPlayer does not execute LivingEntity#travelInAir: advance server-side under/roll/wall-run/dive timers here
		if (!player.level().isClientSide()) {
			if (state.dive.active) {
				state.dive.diveTicks++;
				if (state.dive.diveTicks >= DiveVaultAction.computeDiveDurationTicks(state.dive.diveEndDist, state.dive.diveSpeedBpt) + 2) {
					DiveVaultAction.stopDive(state);
				}
			}
			if (state.rollUnder.underActive) {
				state.rollUnder.underTicks++;
				if (state.rollUnder.underTicks >= UnderAction.UNDER_DURATION_TICKS + 2) {
					UnderAction.stopUnder(state);
				}
			}
			if (state.rollUnder.rollActive) {
				state.rollUnder.rollTicks++;
				if (state.rollUnder.rollTicks >= RollAction.ROLL_DURATION_TICKS + 2) {
					RollAction.stopRoll(state);
				}
			}
			if (state.wallRun.active) {
				state.wallRun.ticks++;
				if (state.wallRun.ticks >= WallRunAction.MAX_WALL_RUN_TICKS + 2 || player.onGround()) {
					WallRunAction.stopWallRun(player, state);
				}
			}
		}
		if (bypassed) {
			if (state.wallRun.active) {
			WallRunAction.afterTravelInAir(player, state);
			state.wasOnGround = player.onGround();
			return;
		}

		if (state.slide.active) {
				SlideAction.stopSlide(player, state, false);
			}
			if (state.rollUnder.rollActive) {
				RollAction.stopRoll(state);
			}
			if (state.rollUnder.underActive) {
				UnderAction.stopUnder(state);
			}
			if (state.dive.active) {
				DiveVaultAction.stopDive(state);
			}
			state.dive.clearCommitment();
			if (state.bar.poleSpinActive || state.bar.poleHoldActive) {
				PoleAction.stopPole(player, state);
			}
			if (state.bar.ceilingGripActive) {
				CeilingGripAction.releaseCeiling(player, state);
			}
			if (state.wallRun.active) {
				WallRunAction.stopWallRun(player, state);
			}
		}
		if (state.vault.vaultCooldownTicks > 0) {
			state.vault.vaultCooldownTicks--;
		}
		if (state.vault.vaultActiveTicks > 0) {
			state.vault.vaultActiveTicks--;
			if (state.vault.vaultActiveTicks == 0) {
				state.vault.activeVaultType = dev.ludoista.parcours.state.VaultType.NONE;
				state.vault.kongPushPending = false;
				state.vault.vaultEffortEligible = false;
				state.syncDirty = true;
			}
		}
		if (state.moveValidationGraceTicks > 0) {
			state.moveValidationGraceTicks--;
		}
		if (state.landingPreserveTicks > 0) {
			state.landingPreserveTicks--;
		}

		// Coyote time (2 ticks after stepping off an edge)
		if (player.onGround()) {
			state.coyoteTicks = 2;
		} else if (state.coyoteTicks > 0) {
			state.coyoteTicks--;
		}

		// Compute real horizontal speed (blocks/second) from tick displacement.
		// On ServerPlayer in 26.3, Entity#commonTick() calls setOldPosAndRot() before ServerPlayer#doTick(),
		// making (getX() - xo) always 0.0 on the server; track prevTickX/prevTickZ per state instead.
		double curX = player.getX();
		double curZ = player.getZ();
		double dx;
		double dz;
		if (player.level().isClientSide()) {
			dx = curX - player.xo;
			dz = curZ - player.zo;
		} else if (state.hasPrevTickPos) {
			dx = curX - state.prevTickX;
			dz = curZ - state.prevTickZ;
			if (dx * dx + dz * dz > 16.0) {
				// Ignore teleports / dimension transitions (> 4 blocks in a single tick)
				dx = 0.0;
				dz = 0.0;
			}
		} else {
			dx = 0.0;
			dz = 0.0;
		}
		state.prevTickX = curX;
		state.prevTickZ = curZ;
		state.hasPrevTickPos = true;
		double tickHorizSpeed = Math.hypot(dx, dz);
		float blocksPerSec = (float) (tickHorizSpeed * 20.0);
		state.currentHorizontalSpeed = blocksPerSec;
		if (!player.onGround()) {
			if (tickHorizSpeed > state.preLandingHorizSpeed) {
				state.preLandingHorizSpeed = tickHorizSpeed;
			}
		} else if (!player.level().isClientSide() && !state.rollUnder.rollActive) {
			state.preLandingHorizSpeed = 0.0;
		}

		if (tickHorizSpeed > 0.02) {
			float nx = (float) (dx / tickHorizSpeed);
			float nz = (float) (dz / tickHorizSpeed);
			state.smoothedDirX = Mth.lerp(0.35f, state.smoothedDirX, nx);
			state.smoothedDirZ = Mth.lerp(0.35f, state.smoothedDirZ, nz);
			float dLen = Mth.sqrt(state.smoothedDirX * state.smoothedDirX + state.smoothedDirZ * state.smoothedDirZ);
			if (dLen > 1.0e-4f) {
				state.smoothedDirX /= dLen;
				state.smoothedDirZ /= dLen;
			}
		}

		// Update Flow curve (flat sprint caps at 1.0; Over-Flow 1.0..1.40 decays elastically when off downhill slope)
		float overflowDecayScale = state.bar.poleSlingshotCarryTicks > 0 ? 0.25f : 1.0f;
		if (bypassed) {
			state.flow = Math.max(0.0f, state.flow - FLOW_STOP_DECAY_PER_TICK * 1.5f);
		} else if (state.bar.poleSpinActive) {
			// PoleAction actively feeds Over-Flow up to 1.35f during centrifugal spin
		} else if (state.wallRun.active) {
			// Preserve Flow momentum along the wall without horizontalCollision penalty
			if (state.flow > 1.0f) {
				state.flow = stepOverflowDecay(state.flow, false, overflowDecayScale);
			}
		} else if (state.bar.poleHoldActive || state.bar.ceilingGripActive) {
			if (state.flow > 1.0f) {
				state.flow = stepOverflowDecay(state.flow, false, overflowDecayScale);
			} else {
				state.flow = Math.max(0.0f, state.flow - 0.004f);
			}
		} else if (state.slide.active || state.rollUnder.rollActive || state.rollUnder.underActive || state.dive.active) {
			if (!state.slide.onDownhillSlope) {
				if (state.flow > 1.0f) {
					state.flow = stepOverflowDecay(state.flow, false, overflowDecayScale);
				} else {
					state.flow = Math.max(0.0f, state.flow - 0.004f);
				}
			}
		} else if (player.isSprinting() && !player.isCrouching() && blocksPerSec > 2.2f) {
			// Frontal collision outside vault window reduces flow gently without harsh snapping
			if (player.horizontalCollision && !player.minorHorizontalCollision && state.vault.vaultActiveTicks == 0 && state.vault.stepHeightTicks == 0) {
				state.flow = Math.max(0.0f, state.flow * 0.78f - 0.04f);
			} else if (state.flow > 1.0f) {
				state.flow = stepOverflowDecay(state.flow, false, overflowDecayScale);
			} else {
				state.flow = Math.min(1.0f, state.flow + FLOW_GAIN_PER_TICK);
			}
		} else if (!player.onGround() && blocksPerSec > 3.0f) {
			// Preserve most momentum mid-air (and decay Over-Flow smoothly toward 1.0)
			if (state.flow > 1.0f) {
				state.flow = stepOverflowDecay(state.flow, false, overflowDecayScale);
			} else {
				state.flow = Math.max(0.0f, state.flow - FLOW_COAST_DECAY_PER_TICK * 0.5f);
			}
		} else if (blocksPerSec > 2.0f) {
			state.flow = Math.max(0.0f, state.flow - FLOW_COAST_DECAY_PER_TICK);
		} else {
			state.flow = Math.max(0.0f, state.flow - FLOW_STOP_DECAY_PER_TICK);
		}

		// Keep high-flow players within server move validation grace
		if (state.flow > 0.25f && player.isSprinting()) {
			state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 4);
		}

		// Silent posture restoration (never alters deltaMovement or cancels sprinting).
		// Whenever headroom is insufficient (!canStandUp), remain continuously in Posture.COMPACT
		// (h = 0.85, smooth crouch/low-crawl) both on the ground and mid-air. NEVER downgrade to
		// Posture.STANDING + Pose.SWIMMING on dry land (which causes dry belly-flop & head clipping).
		if (state.posture == Posture.COMPACT) {
			boolean activeCompactManeuver = state.slide.active
				|| state.rollUnder.rollActive
				|| state.rollUnder.underActive
				|| state.dive.active
				|| state.vault.vaultActiveTicks > 0
				|| state.cat.state != CatState.NONE;
			boolean forceRestore = player.isSpectator() || player.isPassenger();
			if (forceRestore) {
				state.posture = Posture.STANDING;
				player.refreshDimensions();
				state.syncDirty = true;
			} else if (bypassed) {
				if (canStandUp(player)) {
					state.posture = Posture.STANDING;
					player.refreshDimensions();
					state.syncDirty = true;
				}
			} else if (state.compactMinTicks == 0 && !activeCompactManeuver) {
				if (canStandUp(player)) {
					state.posture = Posture.STANDING;
					player.refreshDimensions();
					state.syncDirty = true;
				} else if (player.getPose() == Pose.SWIMMING && !shouldAllowDrySwimmingPose(player.isInWater(), player.isSwimming())) {
					player.setPose(player.isShiftKeyDown() ? Pose.CROUCHING : Pose.STANDING);
				}
			}
		}

		// Flag sync when flow changed meaningfully on server
		if (!player.level().isClientSide()) {
			if (Math.abs(state.flow - state.lastSyncedFlow) >= 0.08f || state.posture != state.lastSyncedPosture) {
				state.syncDirty = true;
			}
		}
	}

	/**
	 * Captures pre-movement Y and airborne horizontal speed before {@code LivingEntity#travelInAir}.
	 */
	public static void beforeTravelInAir(Player player, ParkourState state) {
		state.preMoveY = player.getY();
		CatAction.beforeTravelInAir(player, state);
		if (state.bar.isAnyActive()) {
			PoleAction.beforeTravelInAir(player, state);
			CeilingGripAction.beforeTravelInAir(player, state);
		} else if (state.wallRun.active) {
			WallRunAction.beforeTravelInAir(player, state);
		} else if (state.cat.state == dev.ludoista.parcours.state.CatState.NONE) {
			SlideAction.beforeTravelInAir(player, state);
			RollAction.beforeTravelInAir(player, state);
			UnderAction.beforeTravelInAir(player, state);
			DiveVaultAction.beforeTravelInAir(player, state);
			ImpactBreachAction.tryBreachBeforeTravel(player, state);
		}
		if (!player.onGround()) {
			Vec3 vel = player.getDeltaMovement();
			double hSpeed = Math.hypot(vel.x, vel.z);
			if (hSpeed > state.preLandingHorizSpeed) {
				state.preLandingHorizSpeed = hSpeed;
			}
			if (player.fallDistance > state.rollUnder.peakAirFallDistance) {
				state.rollUnder.peakAirFallDistance = player.fallDistance;
			}
			if (vel.y < state.rollUnder.peakDownwardVy) {
				state.rollUnder.peakDownwardVy = vel.y;
			}
		}
	}

	/**
	 * Runs after {@code LivingEntity#travelInAir}:
	 * 1. Handles Cat Hang gravity neutralization and Climb-Up top-out completion.
	 * 2. Detects vault step-up lift and triggers absorption + Kong push-off.
	 * 3. Conserves horizontal momentum across landing (anti "floor glue") when continuing forward.
	 */
	public static void afterTravelInAir(Player player, ParkourState state, Vec3 travelInput) {
		if (isBypassed(player)) {
			state.wasOnGround = player.onGround();
			state.preLandingHorizSpeed = 0.0;
			return;
		}

		CatAction.afterTravelInAir(player, state);
		if (state.cat.state != dev.ludoista.parcours.state.CatState.NONE) {
			state.wasOnGround = false;
			return;
		}

		if (state.bar.isAnyActive()) {
			PoleAction.afterTravelInAir(player, state);
			CeilingGripAction.afterTravelInAir(player, state);
			state.wasOnGround = player.onGround();
			return;
		}

		if (state.wallRun.active) {
			WallRunAction.afterTravelInAir(player, state);
			state.wasOnGround = player.onGround();
			return;
		}

		if (state.slide.active) {
			SlideAction.afterTravelInAir(player, state);
			state.wasOnGround = player.onGround();
			return;
		}

		if (state.rollUnder.rollActive) {
			RollAction.afterTravelInAir(player, state);
			state.wasOnGround = player.onGround();
			return;
		}

		if (state.rollUnder.underActive) {
			UnderAction.afterTravelInAir(player, state);
		}
		if (state.dive.active) {
			DiveVaultAction.afterTravelInAir(player, state);
		}

		// Check if a vault stepUp just lifted the player onto the obstacle
		VaultAction.onPostMoveStepCheck(player, state);
		if (state.vault.stepHeightTicks > 0 && player.getY() >= state.vault.obstacleTopY - 0.05) {
			state.vault.stepHeightTicks = 0;
			state.vault.tempStepHeight = 0.0f;
		}

		boolean nowOnGround = player.onGround();

		// Post-ejection pole slingshot momentum carry envelope (compensates vanilla 0.91 air drag progressively)
		if (state.bar.poleSlingshotCarryTicks > 0) {
			state.bar.poleSlingshotCarryTicks--;
			if (!nowOnGround && !player.horizontalCollision) {
				Vec3 vel = player.getDeltaMovement();
				double carry = state.bar.poleSlingshotCarryTicks / 18.0;
				double targetRetain = Mth.lerp(carry * carry, 0.91, 0.988);
				state.bar.poleSlingshotHorizBpt *= targetRetain;
				double curH = Math.hypot(vel.x, vel.z);
				if (curH > 1.0e-4 && curH < state.bar.poleSlingshotHorizBpt) {
					double scale = state.bar.poleSlingshotHorizBpt / curH;
					player.setDeltaMovement(vel.x * scale, vel.y, vel.z * scale);
				}
			}
		}

		// Track airborne post-vault state (foundation for future Kong-to-Pre precision landings)
		// and reset airborne Wall Kick counters on landing
		if (nowOnGround) {
			state.vault.airborneFromVault = false;
			state.vault.vaultAirTicks = 0;
			state.wallKick.count = 0;
			state.wallKick.lastNormalX = 0.0f;
			state.wallKick.lastNormalZ = 0.0f;
			state.wallRun.resetAirborneHistory();
		} else {
			if (state.vault.vaultStepConsumed && state.vault.passThrough && state.vault.vaultActiveTicks > 0) {
				state.vault.airborneFromVault = true;
			}
			if (state.vault.airborneFromVault) {
				state.vault.vaultAirTicks++;
			}
		}

		// Touchdown Parkour Roll check BEFORE Shift precision-stick clears preLandingHorizSpeed
		if (!state.wasOnGround && nowOnGround) {
			double effectiveDiveDrop = state.dive.diveCommitted
				? Math.max(Math.max(player.fallDistance, state.rollUnder.peakAirFallDistance), state.dive.diveSillTopY - player.getY())
				: 0.0;
			boolean rolled = RollAction.tryTriggerOnLanding(
				player, state, player.fallDistance, player.getDeltaMovement().y, travelInput.z > 0.1
			);
			state.rollUnder.peakAirFallDistance = 0.0;
			state.rollUnder.peakDownwardVy = 0.0;
			if (rolled) {
				state.preLandingHorizSpeed = 0.0;
				state.wasOnGround = true;
				return;
			}
			if (state.dive.diveCommitted) {
				if (DiveVaultAction.resolveDiveCommitmentOnLanding(player, state, effectiveDiveDrop)) {
					state.wasOnGround = true;
					return;
				}
			}
		} else if (nowOnGround) {
			state.rollUnder.peakAirFallDistance = 0.0;
			state.rollUnder.peakDownwardVy = 0.0;
		}

		// Precision landing hook: if the player released W or is holding Shift/crouching in mid-air,
		// do NOT force sprint/Flow momentum continuity on touchdown so stick landings stay crisp.
		boolean wantsPrecisionStick = travelInput.z <= 0.1 || player.isShiftKeyDown() || player.isCrouching();
		boolean holdingForward = !wantsPrecisionStick;

		if (wantsPrecisionStick) {
			state.landingPreserveTicks = 0;
			state.preLandingHorizSpeed = 0.0;
		}

		// Landing transition: start brief momentum preservation window only when actively continuing forward
		if (!state.wasOnGround && nowOnGround) {
			if (holdingForward && state.preLandingHorizSpeed > 0.26) {
				state.landingPreserveTicks = 3;
			}
		}

		// Anti floor-glue: smoothly preserve excess landing/vault speed into the next stride
		if (nowOnGround && state.landingPreserveTicks > 0 && holdingForward && !player.horizontalCollision) {
			Vec3 vel = player.getDeltaMovement();
			double curSpeed = Math.hypot(vel.x, vel.z);
			double maxTarget = VANILLA_SPRINT_BLOCKS_PER_TICK * getSpeedMultiplier(player, state) * 1.18;
			double desiredSpeed = Math.min(state.preLandingHorizSpeed * 0.94, maxTarget);

			if (curSpeed > 0.04 && desiredSpeed > curSpeed) {
				double blendedSpeed = Mth.lerp(0.65, curSpeed, desiredSpeed);
				double scale = blendedSpeed / curSpeed;
				player.setDeltaMovement(vel.x * scale, vel.y, vel.z * scale);
				state.preLandingHorizSpeed = blendedSpeed;
			}
		}

		if (nowOnGround && state.landingPreserveTicks == 0) {
			state.preLandingHorizSpeed = 0.0;
		}
		state.wasOnGround = nowOnGround;
	}

	/**
	 * Pure headroom check with vertical safety hysteresis ({@code 1.80 + 0.16 = 1.96} blocks).
	 */
	public static boolean hasStandUpHeadroom(double availableHeadroomBlocks) {
		return Double.isFinite(availableHeadroomBlocks)
			&& availableHeadroomBlocks >= (Posture.STANDING.dimensions.height() + STAND_UP_HEADROOM_HYSTERESIS - 1.0e-4);
	}

	/**
	 * Pure rule: {@link Pose#SWIMMING} is only permitted when legitimately in water or swimming.
	 */
	public static boolean shouldAllowDrySwimmingPose(boolean inWater, boolean isSwimming) {
		return inWater || isSwimming;
	}

	/**
	 * Pure posture persistence rule: stay in {@link Posture#COMPACT} whenever not bypassed and
	 * unobstructed standing headroom (including hysteresis) is unavailable.
	 */
	public static boolean shouldRemainCompact(boolean canStandUp, boolean bypassed) {
		return !bypassed && !canStandUp;
	}

	/**
	 * Builds the standing clearance {@link AABB} extended vertically by {@link #STAND_UP_HEADROOM_HYSTERESIS}.
	 */
	public static AABB buildStandUpCheckBox(Vec3 pos) {
		AABB base = Posture.STANDING.dimensions.makeBoundingBox(pos);
		return base.setMaxY(base.maxY + STAND_UP_HEADROOM_HYSTERESIS);
	}

	/**
	 * Pure server move-validation relaxation gate shared with {@code ServerMoveValidationMixin}.
	 * Includes {@code dive.active}, {@code diveCommitted}, and {@code Posture.COMPACT} so tight
	 * window/sill transitions never trigger server-side {@code moved wrongly!} rubberbanding.
	 */
	public static boolean isMoveValidationRelaxed(ParkourState state) {
		return state.moveValidationGraceTicks > 0
			|| state.vault.vaultActiveTicks > 0
			|| state.cat.state != CatState.NONE
			|| state.slide.active
			|| state.rollUnder.underActive
			|| state.rollUnder.rollActive
			|| state.dive.active
			|| state.dive.diveCommitted
			|| state.posture == Posture.COMPACT
			|| state.bar.isAnyActive()
			|| state.wallRun.active;
	}

	/**
	 * Checks whether the player has unobstructed space (including vertical headroom hysteresis)
	 * to restore {@link Posture#STANDING}.
	 */
	public static boolean canStandUp(Player player) {
		AABB standingBox = buildStandUpCheckBox(player.position());
		return player.level().noCollision(player, standingBox);
	}

	/**
	 * Transitions the player into {@link Posture#COMPACT} for at least {@code minTicks},
	 * refreshing dimensions only on actual posture change.
	 */
	public static void enterCompact(Player player, ParkourState state, int minTicks) {
		if (state.posture != Posture.COMPACT) {
			state.posture = Posture.COMPACT;
			player.refreshDimensions();
		}
		state.compactMinTicks = Math.max(state.compactMinTicks, minTicks);
	}

	/**
	 * Preserves sprinting across parkour maneuvers when food level permits.
	 */
	public static void preserveSprint(Player player) {
		if (!player.isSprinting() && player.getFoodData().getFoodLevel() > 6) {
			player.setSprinting(true);
		}
	}
}
