package dev.ludoista.parcours.physics.vault;

import dev.ludoista.parcours.state.CatState;
import dev.ludoista.parcours.state.ParkourState;
import dev.ludoista.parcours.state.Posture;
import dev.ludoista.parcours.state.VaultType;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import dev.ludoista.parcours.physics.FlowMotor;

/**
 * Taxonomy-aware reactive Vault impulse engine ({@code STEP}, {@code SPEED}, {@code LAZY}, {@code KONG})
 * with deterministic {@code Space}-hold effort mechanics ({@code <= 2} ticks = short/tight,
 * {@code >= 3} ticks = full-effort Long Kong projection).
 * Never hijacks {@code LivingEntity#travel} or locks controls: uses event-terminated {@code maxUpStep},
 * vanilla {@code jumpFromGround()} suppression on the vault tick, and type-specific physics profiles.
 */
public final class VaultAction {
	public static final int EFFORT_HOLD_THRESHOLD_TICKS = 3;

	private static final float FLOW_BONUS_STEP = 0.06f;
	private static final float FLOW_BONUS_SPEED = 0.16f;
	private static final float FLOW_BONUS_LAZY = 0.14f;
	private static final float FLOW_BONUS_KONG = 0.20f;
	private static final float FLOW_BONUS_KONG_EFFORT = 0.06f;

	/** Soft horizontal speed floor for SPEED/LAZY vaults (~5.8 b/s = 0.29 b/tick; never boosts fast players). */
	private static final double BASE_VAULT_FLOOR_PER_TICK = 5.8 / 20.0;
	/** Maximum vertical velocity allowed on STEP/SPEED/LAZY vault ticks (prevents fence catapulting). */
	private static final double MAX_NON_KONG_VY = 0.02;

	private static final int VAULT_ACTIVE_TICKS = 7;
	private static final int VAULT_COOLDOWN_TICKS = 4;
	private static final int MOVE_VALIDATION_GRACE_TICKS = 16;

	private VaultAction() {
	}

	/**
	 * 100% deterministic horizontal Kong push-off speed (blocks/tick).
	 * Short Kong ({@code longEffort=false}): clears ~2.7–3.2 blocks reliably (clears a 2-block wall with controlled landing).
	 * Long Kong ({@code longEffort=true}, Space held >= 3 ticks): clears ~3.7–4.3 blocks reliably for gaps and Kong-Cat.
	 */
	public static double computeKongPushHorizontalSpeed(float obstacleDepth, float launchFlow, boolean longEffort) {
		float clampedDepth = Mth.clamp(obstacleDepth, 0.50f, 2.35f);
		float clampedFlow = Mth.clamp(launchFlow, 0.0f, 1.0f);
		if (longEffort) {
			return 0.38 + 0.048 * clampedDepth + 0.060 * clampedFlow;
		}
		return 0.28 + 0.042 * clampedDepth + 0.045 * clampedFlow;
	}

	/**
	 * 100% deterministic vertical Kong push-off pop (blocks/tick, relative to obstacle top).
	 * Shallow athletic arc (never stacked with vanilla +0.42 jump).
	 */
	public static double computeKongPushVerticalSpeed(float obstacleDepth, boolean longEffort) {
		float clampedDepth = Mth.clamp(obstacleDepth, 0.50f, 2.35f);
		if (longEffort) {
			return 0.19 + 0.018 * clampedDepth;
		}
		return 0.14 + 0.015 * clampedDepth;
	}

	/**
	 * Pure check whether a held Space duration qualifies for the Long Kong effort extension.
	 */
	public static boolean isLongEffortHold(int jumpHoldTicks) {
		return jumpHoldTicks >= EFFORT_HOLD_THRESHOLD_TICKS;
	}

	/**
	 * Attempts to classify and execute a parkour vault in the given horizontal movement direction.
	 *
	 * @return {@code true} if a valid vault ({@code STEP}, {@code SPEED}, {@code LAZY}, or {@code KONG}) was applied;
	 *         {@code false} to let vanilla jumping run completely untouched.
	 */
	public static boolean tryTriggerVault(
		Player player,
		ParkourState state,
		double moveDirX,
		double moveDirZ,
		int preferredHandSide
	) {
		if (FlowMotor.isBypassed(player) || player.isCrouching() || state.cat.state != CatState.NONE) {
			return false;
		}
		if (state.vault.vaultCooldownTicks > 0) {
			return false;
		}
		if (!player.onGround() && state.coyoteTicks <= 0) {
			return false;
		}

		double dirLenSq = moveDirX * moveDirX + moveDirZ * moveDirZ;
		if (dirLenSq < 1.0e-4) {
			return false;
		}
		double invLen = 1.0 / Math.sqrt(dirLenSq);
		double nx = moveDirX * invLen;
		double nz = moveDirZ * invLen;

		Vec3 vel = player.getDeltaMovement();
		double curHoriz = Math.hypot(vel.x, vel.z);
		float effectiveSpeedBps = Math.max(state.currentHorizontalSpeed, (float) (curHoriz * 20.0));

		ObstacleProbe.Result res = state.probeResult;
		if (!ObstacleProbe.probe(
			player.level(),
			player.getX(),
			player.getY(),
			player.getZ(),
			nx,
			nz,
			preferredHandSide,
			player.isSprinting(),
			effectiveSpeedBps,
			state.flow,
			res
		)) {
			return false;
		}

		VaultType type = res.vaultType;
		if (type == VaultType.NONE) {
			return false;
		}

		// Snapshot deterministic flow before adding vault bonus (used by Short/Long Kong push-off)
		float preBonusFlow = state.flow;

		// 1. Suppress vanilla jumpFromGround() on this vault window so +0.42 never stacks on top of stepUp
		state.vault.suppressJumpTicks = 2;

		// 2. Event-terminated maxUpStep (shut off immediately as soon as entity.getY() >= obstacleTopY - 0.05)
		state.vault.tempStepHeight = (float) (res.obstacleHeight + 0.12);
		state.vault.stepHeightTicks = (type == VaultType.KONG && res.distToFace > 0.85) ? 3 : 2;
		state.vault.kongPushPending = false;
		state.vault.vaultEffortEligible = (type == VaultType.SPEED || type == VaultType.KONG);
		state.vault.vaultEffortApplied = false;
		state.vault.vaultJumpHoldTicks = 1;
		state.vault.kongObstacleDepth = (float) res.obstacleDepth;
		state.vault.kongDirX = (float) nx;
		state.vault.kongDirZ = (float) nz;
		state.vault.kongLaunchFlow = preBonusFlow;

		// 3. Apply vault-type-specific physics profile
		double outVx = vel.x;
		double outVz = vel.z;
		double outVy;

		switch (type) {
			case STEP -> {
				state.flow = Math.min(1.0f, state.flow + FLOW_BONUS_STEP);
				if (!res.hasStandingClearance) {
					enterCompact(player, state, 2);
				}
				outVy = resolveGroundOrCoyoteVy(player, vel.y, res.obstacleTopY);
			}
			case SPEED -> {
				state.flow = Math.min(1.0f, state.flow + FLOW_BONUS_SPEED);
				preserveSprint(player);
				enterCompact(player, state, 3);
				double targetHoriz = Math.max(curHoriz, BASE_VAULT_FLOOR_PER_TICK);
				outVx = nx * targetHoriz;
				outVz = nz * targetHoriz;
				outVy = resolveGroundOrCoyoteVy(player, vel.y, res.obstacleTopY);
			}
			case LAZY -> {
				state.flow = Math.min(1.0f, state.flow + FLOW_BONUS_LAZY);
				preserveSprint(player);
				enterCompact(player, state, 3);
				double targetHoriz = Math.max(curHoriz, BASE_VAULT_FLOOR_PER_TICK);
				double inwardX = -res.faceNormalX;
				double inwardZ = -res.faceNormalZ;
				double bx = nx * 0.82 + inwardX * 0.18;
				double bz = nz * 0.82 + inwardZ * 0.18;
				double bLen = Math.hypot(bx, bz);
				if (bLen > 1.0e-4) {
					bx /= bLen;
					bz /= bLen;
				} else {
					bx = nx;
					bz = nz;
				}
				outVx = bx * targetHoriz;
				outVz = bz * targetHoriz;
				outVy = resolveGroundOrCoyoteVy(player, vel.y, res.obstacleTopY);
			}
			case KONG -> {
				state.flow = Math.min(1.0f, state.flow + FLOW_BONUS_KONG);
				preserveSprint(player);
				enterCompact(player, state, 4);
				double diveFloor = res.distToFace > 0.85 ? 0.36 : Math.max(BASE_VAULT_FLOOR_PER_TICK, 0.31);
				double targetHoriz = Math.max(curHoriz, diveFloor);
				outVx = nx * targetHoriz;
				outVz = nz * targetHoriz;
				outVy = resolveGroundOrCoyoteVy(player, vel.y, res.obstacleTopY);
				state.vault.kongPushPending = true;
			}
			default -> {
				return false;
			}
		}

		player.setDeltaMovement(outVx, outVy, outVz);
		player.resetFallDistance();

		// 4. Store live world-space anchor & transient state (including Kong-to-Pre tracking hooks)
		state.vault.activeVaultType = type;
		state.vault.lastVaultType = type;
		state.vault.airborneFromVault = false;
		state.vault.vaultAirTicks = 0;
		state.vault.handSide = res.handSide;
		if (res.handSide != 0) {
			state.vault.nextHandSide = -res.handSide;
		}
		state.vault.anchorX = res.anchorX;
		state.vault.anchorY = res.anchorY;
		state.vault.anchorZ = res.anchorZ;
		state.vault.obstacleTopY = res.obstacleTopY;
		state.vault.passThrough = res.passThrough;
		state.vault.faceNormalX = res.faceNormalX;
		state.vault.faceNormalZ = res.faceNormalZ;
		state.vault.vaultActiveTicks = VAULT_ACTIVE_TICKS;
		state.vault.vaultCooldownTicks = VAULT_COOLDOWN_TICKS;
		state.vault.vaultStepConsumed = false;
		state.moveValidationGraceTicks = MOVE_VALIDATION_GRACE_TICKS;
		state.preLandingHorizSpeed = Math.hypot(outVx, outVz);
		state.syncDirty = true;

		return true;
	}

	/**
	 * Applies the deterministic Long Kong effort extension when the player holds {@code Space}
	 * for {@code >= 3} ticks during a {@code SPEED} or {@code KONG} vault.
	 */
	public static boolean applyKongLongEffort(Player player, ParkourState state) {
		if (!state.vault.vaultEffortEligible || state.vault.vaultEffortApplied || state.cat.state != CatState.NONE) {
			return false;
		}
		state.vault.vaultEffortApplied = true;
		state.vault.vaultEffortEligible = false;
		state.vault.kongPushPending = false;
		if (state.vault.vaultStepConsumed || player.getY() >= state.vault.obstacleTopY - 0.05) {
			state.vault.stepHeightTicks = 0;
			state.vault.tempStepHeight = 0.0f;
		}

		state.vault.activeVaultType = VaultType.KONG;
		state.vault.lastVaultType = VaultType.KONG;
		state.vault.handSide = 0; // Bilateral Kong
		state.flow = Math.min(1.0f, state.flow + FLOW_BONUS_KONG_EFFORT);
		FlowMotor.enterCompact(player, state, 4);

		double pushHoriz = computeKongPushHorizontalSpeed(state.vault.kongObstacleDepth, state.vault.kongLaunchFlow, true);
		double popVy = computeKongPushVerticalSpeed(state.vault.kongObstacleDepth, true);

		Vec3 vel = player.getDeltaMovement();
		player.setDeltaMovement(
			state.vault.kongDirX * pushHoriz,
			Math.max(vel.y, popVy),
			state.vault.kongDirZ * pushHoriz
		);
		player.resetFallDistance();

		state.preLandingHorizSpeed = pushHoriz;
		state.vault.airborneFromVault = true;
		state.vault.vaultAirTicks = 0;
		state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, MOVE_VALIDATION_GRACE_TICKS);
		state.kongEffortEventPending = true;
		state.syncDirty = true;
		return true;
	}

	/**
	 * Runs immediately after {@code LivingEntity#travelInAir} to:
	 * <ol>
	 *   <li>Shut down temporary {@code maxUpStep} the instant the player reaches {@code obstacleTopY - 0.05}</li>
	 *   <li>Emit step-up vertical absorption for Hydrostat and 1st-person camera</li>
	 *   <li>Cap {@code vy <= 0.02} on STEP/SPEED/LAZY, or fire deterministic push-off on KONG</li>
	 * </ol>
	 */
	public static void onPostMoveStepCheck(Player player, ParkourState state) {
		if (state.vault.vaultActiveTicks <= 0 || state.vault.vaultStepConsumed || state.cat.state != CatState.NONE) {
			return;
		}

		double deltaY = player.getY() - state.preMoveY;
		boolean reachedTop = player.getY() >= state.vault.obstacleTopY - 0.05;
		if (reachedTop || deltaY >= 0.40) {
			state.vault.vaultStepConsumed = true;
			// Event-driven immediate shutdown of elevated maxUpStep (prevents bulldozing consecutive blocks)
			state.vault.stepHeightTicks = 0;
			state.vault.tempStepHeight = 0.0f;

			if (deltaY >= 0.25) {
				state.lastStepUpDeltaY = (float) deltaY;
				state.stepUpEventPending = true;
				state.syncDirty = true;
			}
			player.resetFallDistance();

			Vec3 vel = player.getDeltaMovement();
			if (state.vault.activeVaultType == VaultType.KONG && state.vault.kongPushPending) {
				state.vault.kongPushPending = false;
				boolean longEffort = state.vault.vaultEffortApplied || isLongEffortHold(state.vault.vaultJumpHoldTicks);
				if (longEffort) {
					state.vault.vaultEffortApplied = true;
					state.vault.vaultEffortEligible = false;
					state.kongEffortEventPending = true;
				}
				double pushHoriz = computeKongPushHorizontalSpeed(state.vault.kongObstacleDepth, state.vault.kongLaunchFlow, longEffort);
				double popVy = computeKongPushVerticalSpeed(state.vault.kongObstacleDepth, longEffort);

				player.setDeltaMovement(state.vault.kongDirX * pushHoriz, popVy, state.vault.kongDirZ * pushHoriz);
				state.preLandingHorizSpeed = pushHoriz;
				state.vault.airborneFromVault = true;
				state.vault.vaultAirTicks = 0;
				state.kongPushOffEventPending = true;
				state.syncDirty = true;
			} else if (vel.y > MAX_NON_KONG_VY) {
				player.setDeltaMovement(vel.x, MAX_NON_KONG_VY, vel.z);
			}
		}
	}

	private static void enterCompact(Player player, ParkourState state, int minTicks) {
		FlowMotor.enterCompact(player, state, minTicks);
	}

	private static void preserveSprint(Player player) {
		FlowMotor.preserveSprint(player);
	}

	private static double resolveGroundOrCoyoteVy(Player player, double currentVy, double obstacleTopY) {
		if (player.onGround()) {
			return Math.min(currentVy, 0.0);
		}
		double neededLift = Math.max(0.08, obstacleTopY - player.getY() + 0.04);
		double coyoteVy = Math.min(0.24, Math.sqrt(2.0 * 0.08 * neededLift));
		return Math.min(Math.max(currentVy, coyoteVy), 0.24);
	}
}
