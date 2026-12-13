package dev.ludoista.parcours.physics;

import dev.ludoista.parcours.state.ParkourState;
import dev.ludoista.parcours.state.Posture;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Reactive Flow momentum engine and decoupled posture manager.
 * Operates inside Minecraft's native movement loop without hijacking {@code travel} or using rails.
 */
public final class FlowMotor {
	/** ~2.2 seconds (44 ticks) of clean sprinting to reach full flow (1.0). */
	private static final float FLOW_GAIN_PER_TICK = 1.0f / 44.0f;
	private static final float FLOW_COAST_DECAY_PER_TICK = 0.016f;
	private static final float FLOW_STOP_DECAY_PER_TICK = 0.055f;

	/**
	 * Vanilla sprinting is ~5.61 b/s (0.2806 b/tick).
	 * 1.07x -> ~6.0 b/s at flow=0.0; 1.425x -> ~8.0 b/s at flow=1.0.
	 */
	private static final float BASE_SPRINT_MULT = 1.07f;
	private static final float MAX_FLOW_BONUS_MULT = 0.355f;
	public static final double VANILLA_SPRINT_BLOCKS_PER_TICK = 0.2806;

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
	 * Speed multiplier applied cleanly in {@code Player#getSpeed()} and {@code Player#getFlyingSpeed()}.
	 * Scales proportionally with potions and attribute modifiers without attribute packet desync.
	 */
	public static float getSpeedMultiplier(Player player, ParkourState state) {
		if (!player.isSprinting() || player.isCrouching() || isBypassed(player)) {
			return 1.0f;
		}
		return BASE_SPRINT_MULT + MAX_FLOW_BONUS_MULT * Mth.clamp(state.flow, 0.0f, 1.0f);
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
		if (state.stepHeightTicks > 0) {
			if (player.getY() >= state.obstacleTopY - 0.05) {
				state.stepHeightTicks = 0;
				state.tempStepHeight = 0.0f;
			} else {
				state.stepHeightTicks--;
				if (state.stepHeightTicks == 0) {
					state.tempStepHeight = 0.0f;
				}
			}
		}
		if (state.suppressJumpTicks > 0) {
			state.suppressJumpTicks--;
		}
		if (state.catCooldownTicks > 0) {
			state.catCooldownTicks--;
		}
		if (state.catIgnoreWallTicks > 0) {
			state.catIgnoreWallTicks--;
		}
		if (state.wallKickCooldownTicks > 0) {
			state.wallKickCooldownTicks--;
		}
		if (state.vaultCooldownTicks > 0) {
			state.vaultCooldownTicks--;
		}
		if (state.vaultActiveTicks > 0) {
			state.vaultActiveTicks--;
			if (state.vaultActiveTicks == 0) {
				state.activeVaultType = dev.ludoista.parcours.state.VaultType.NONE;
				state.kongPushPending = false;
				state.vaultEffortEligible = false;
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

		// Compute real horizontal speed (blocks/second) from tick displacement
		double dx = player.getX() - player.xo;
		double dz = player.getZ() - player.zo;
		double tickHorizSpeed = Math.hypot(dx, dz);
		float blocksPerSec = (float) (tickHorizSpeed * 20.0);
		state.currentHorizontalSpeed = blocksPerSec;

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

		// Update Flow curve
		if (bypassed) {
			state.flow = Math.max(0.0f, state.flow - FLOW_STOP_DECAY_PER_TICK * 1.5f);
		} else if (player.isSprinting() && !player.isCrouching() && blocksPerSec > 2.2f) {
			// Frontal collision outside vault window reduces flow gently without harsh snapping
			if (player.horizontalCollision && !player.minorHorizontalCollision && state.vaultActiveTicks == 0 && state.stepHeightTicks == 0) {
				state.flow = Math.max(0.0f, state.flow * 0.78f - 0.04f);
			} else {
				state.flow = Math.min(1.0f, state.flow + FLOW_GAIN_PER_TICK);
			}
		} else if (!player.onGround() && blocksPerSec > 3.0f) {
			// Preserve most momentum mid-air
			state.flow = Math.max(0.0f, state.flow - FLOW_COAST_DECAY_PER_TICK * 0.5f);
		} else if (blocksPerSec > 2.0f) {
			state.flow = Math.max(0.0f, state.flow - FLOW_COAST_DECAY_PER_TICK);
		} else {
			state.flow = Math.max(0.0f, state.flow - FLOW_STOP_DECAY_PER_TICK);
		}

		// Keep high-flow players within server move validation grace
		if (state.flow > 0.25f && player.isSprinting()) {
			state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 4);
		}

		// Silent posture restoration (never alters deltaMovement or cancels sprinting)
		if (state.posture == Posture.COMPACT) {
			if (bypassed || (state.compactMinTicks == 0 && canStandUp(player))) {
				state.posture = Posture.STANDING;
				player.refreshDimensions();
				state.syncDirty = true;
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
		if (!player.onGround()) {
			Vec3 vel = player.getDeltaMovement();
			double hSpeed = Math.hypot(vel.x, vel.z);
			if (hSpeed > state.preLandingHorizSpeed) {
				state.preLandingHorizSpeed = hSpeed;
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
		if (state.catState != dev.ludoista.parcours.state.CatState.NONE) {
			state.wasOnGround = false;
			return;
		}

		// Check if a vault stepUp just lifted the player onto the obstacle
		VaultAction.onPostMoveStepCheck(player, state);
		if (state.stepHeightTicks > 0 && player.getY() >= state.obstacleTopY - 0.05) {
			state.stepHeightTicks = 0;
			state.tempStepHeight = 0.0f;
		}

		boolean nowOnGround = player.onGround();

		// Track airborne post-vault state (foundation for future Kong-to-Pre precision landings)
		// and reset airborne Wall Kick counters on landing
		if (nowOnGround) {
			state.airborneFromVault = false;
			state.vaultAirTicks = 0;
			state.wallKickCount = 0;
			state.lastWallKickNormalX = 0.0f;
			state.lastWallKickNormalZ = 0.0f;
		} else {
			if (state.vaultStepConsumed && state.passThrough && state.vaultActiveTicks > 0) {
				state.airborneFromVault = true;
			}
			if (state.airborneFromVault) {
				state.vaultAirTicks++;
			}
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
	 * Checks whether the player has unobstructed space to restore {@link Posture#STANDING}.
	 */
	public static boolean canStandUp(Player player) {
		AABB standingBox = Posture.STANDING.dimensions.makeBoundingBox(player.position());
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
