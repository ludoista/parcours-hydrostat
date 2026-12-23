package dev.ludoista.parcours.physics.impact;

import dev.ludoista.parcours.physics.FlowMotor;
import dev.ludoista.parcours.state.CatState;
import dev.ludoista.parcours.state.ParkourState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.Vec3;
import dev.ludoista.parcours.registry.ParcoursGameRules;

/**
 * Executes non-destructive high-speed kinetic breaches through wooden doors (including paired double doors),
 * fence gates, and glass blocks/panes with client-side zero-bump prediction and server-authoritative restoration.
 */
public final class ImpactBreachAction {
	public static final int DOOR_AUTO_CLOSE_TICKS = 70; // 3.5s
	public static final int GLASS_RESTORE_TICKS = 100; // 5.0s
	public static final double DOOR_SPEED_RETENTION = 0.88;
	public static final double GLASS_SPEED_RETENTION = 0.86;
	private static final float SERVER_MIN_SPEED_BPS = 5.2f;
	private static final float SERVER_MIN_FLOW = 0.50f;

	private ImpactBreachAction() {
	}

	/**
	 * Runs inside {@code FlowMotor#beforeTravelInAir} BEFORE {@code Entity#collide} so the player
	 * passes straight through doors/glass on the exact same tick without a ping-induced stop.
	 */
	public static boolean tryBreachBeforeTravel(Player player, ParkourState state) {
		if (state.cat.state != CatState.NONE
			|| FlowMotor.isBypassed(player)
			|| !player.mayBuild()
			|| player.isSpectator()
			|| !ParcoursGameRules.isEnabled(player.level())) {
			return false;
		}
		if (state.impactBreachCooldownTicks > 0) {
			return false;
		}

		Vec3 vel = player.getDeltaMovement();
		double velHorizBps = Math.hypot(vel.x, vel.z) * 20.0;
		float effectiveSpeedBps = Math.max(state.currentHorizontalSpeed, (float) velHorizBps);
		boolean highSpeedManeuver = state.slide.active || state.rollUnder.rollActive || state.rollUnder.underActive;
		if (!ImpactBreachDetector.meetsKineticThreshold(state.flow, highSpeedManeuver, effectiveSpeedBps)) {
			return false;
		}

		double dirX = velHorizBps > 0.5 ? vel.x : state.smoothedDirX;
		double dirZ = velHorizBps > 0.5 ? vel.z : state.smoothedDirZ;
		double probeDist = ImpactBreachDetector.computeProbeDistance(vel);

		if (!ImpactBreachDetector.scanFrontalBreach(player, state, dirX, dirZ, probeDist)) {
			return false;
		}

		ImpactBreachDetector.Result res = state.impactProbeResult;
		boolean breached = executeBreach(player, res);
		if (!breached) {
			return false;
		}

		// Light kinetic tax while preserving sprint and Flow momentum
		double retention = res.isGlass ? GLASS_SPEED_RETENTION : DOOR_SPEED_RETENTION;
		player.setDeltaMovement(vel.x * retention, vel.y, vel.z * retention);
		FlowMotor.preserveSprint(player);
		state.impactBreachCooldownTicks = 2;
		state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 10);

		if (player.level().isClientSide()) {
			state.impactBreachEventPending = true;
			state.impactBreachWasGlass = res.isGlass;
			state.impactBreachDirX = res.dirX;
			state.impactBreachDirZ = res.dirZ;
			state.impactBreachSyncPending = true;
		}
		return true;
	}

	/**
	 * Authoritative server handler invoked via C2S {@code ACTION_IMPACT_BREACH} before the player's
	 * post-breach position packet is validated, ensuring zero rubberbanding and persistent restoration.
	 */
	public static boolean tryBreachOnServer(ServerPlayer player, ParkourState state, float dirX, float dirZ) {
		if (FlowMotor.isBypassed(player)
			|| !player.mayBuild()
			|| player.isSpectator()
			|| !ParcoursGameRules.isEnabled(player.level())) {
			return false;
		}
		double liveSpeedBps = state.hasPrevTickPos
			? Math.hypot(player.getX() - state.prevTickX, player.getZ() - state.prevTickZ) * 20.0
			: 0.0;
		if (liveSpeedBps > 80.0) {
			liveSpeedBps = 0.0;
		}
		float effectiveSpeedBps = Math.max(state.currentHorizontalSpeed, (float) liveSpeedBps);
		boolean highSpeedManeuver = state.slide.active || state.rollUnder.rollActive || state.rollUnder.underActive;
		boolean eligibleServer = (effectiveSpeedBps >= SERVER_MIN_SPEED_BPS || highSpeedManeuver)
			&& (state.flow >= SERVER_MIN_FLOW || highSpeedManeuver);
		if (!eligibleServer) {
			return false;
		}

		if (!ImpactBreachDetector.scanFrontalBreach(player, state, dirX, dirZ, 1.25, -0.35)) {
			return false;
		}
		boolean breached = executeBreach(player, state.impactProbeResult);
		if (breached) {
			state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 12);
		}
		return breached;
	}

	private static boolean executeBreach(Player player, ImpactBreachDetector.Result result) {
		Level level = player.level();
		boolean anyChanged = false;
		if (result.isGlass) {
			for (int i = 0; i < result.targetCount; i++) {
				BlockPos pos = BlockPos.of(result.targetPosLongs[i]);
				anyChanged |= shatterGlassBlock(player, level, pos, result.dirX, result.dirZ);
			}
			return anyChanged;
		}

		Direction impactFacing = Direction.getApproximateNearest(result.dirX, 0.0, result.dirZ);
		for (int i = 0; i < result.targetCount; i++) {
			BlockPos pos = BlockPos.of(result.targetPosLongs[i]);
			anyChanged |= openDoorOrGate(player, level, pos, impactFacing);
		}
		return anyChanged;
	}

	private static boolean openDoorOrGate(Player player, Level level, BlockPos basePos, Direction impactFacing) {
		BlockState state = level.getBlockState(basePos);
		if (state.getBlock() instanceof DoorBlock door) {
			if (!ImpactBreachDetector.isClosedWoodenDoorOrGate(state)) {
				return false;
			}
			// Always operate on the lower half
			if (state.getValue(DoorBlock.HALF) == DoubleBlockHalf.UPPER) {
				basePos = basePos.below();
				state = level.getBlockState(basePos);
				if (!(state.getBlock() instanceof DoorBlock) || !ImpactBreachDetector.isClosedWoodenDoorOrGate(state)) {
					return false;
				}
			}

			Direction doorFacing = state.getValue(DoorBlock.FACING);
			DoorHingeSide doorHinge = state.getValue(DoorBlock.HINGE);

			door.setOpen(player, level, state, basePos, true);
			if (level instanceof ServerLevel serverLevel) {
				ImpactRestorationSavedData.get(serverLevel).scheduleDoorClose(basePos, state, DOOR_AUTO_CLOSE_TICKS);
			}

			// Check for double-door partner leaf on the side opposite the hinge
			Direction partnerOffset = ImpactBreachDetector.computeDoubleDoorPartnerOffset(doorFacing, doorHinge);
			if (partnerOffset != null) {
				BlockPos partnerPos = basePos.relative(partnerOffset);
				BlockState partnerState = level.getBlockState(partnerPos);
				if (partnerState.getBlock() instanceof DoorBlock partnerDoor
					&& ImpactBreachDetector.isClosedWoodenDoorOrGate(partnerState)
					&& partnerState.getValue(DoorBlock.HALF) == DoubleBlockHalf.LOWER
					&& partnerState.getValue(DoorBlock.FACING) == doorFacing
					&& partnerState.getValue(DoorBlock.HINGE) != doorHinge) {
					partnerDoor.setOpen(player, level, partnerState, partnerPos, true);
					if (level instanceof ServerLevel serverLevel) {
						ImpactRestorationSavedData.get(serverLevel)
							.scheduleDoorClose(partnerPos, partnerState, DOOR_AUTO_CLOSE_TICKS);
					}
				}
			}
			return true;
		}

		if (state.getBlock() instanceof FenceGateBlock && ImpactBreachDetector.isClosedWoodenDoorOrGate(state)) {
			BlockState opened = state.setValue(FenceGateBlock.OPEN, true);
			// Align gate swing direction with the player's movement so it bursts outward
			if (impactFacing.getAxis().isHorizontal() && opened.getValue(FenceGateBlock.FACING) == impactFacing.getOpposite()) {
				opened = opened.setValue(FenceGateBlock.FACING, impactFacing);
			}
			level.setBlock(basePos, opened, Block.UPDATE_ALL_IMMEDIATE);
			if (level instanceof ServerLevel serverLevel) {
				serverLevel.playSound(null, basePos, SoundEvents.FENCE_GATE_OPEN, SoundSource.BLOCKS, 1.0f, 1.05f);
				ImpactRestorationSavedData.get(serverLevel).scheduleDoorClose(basePos, state, DOOR_AUTO_CLOSE_TICKS);
			} else {
				level.playLocalSound(
					basePos.getX() + 0.5, basePos.getY() + 0.5, basePos.getZ() + 0.5,
					SoundEvents.FENCE_GATE_OPEN, SoundSource.BLOCKS, 1.0f, 1.05f, false
				);
			}
			return true;
		}
		return false;
	}

	private static boolean shatterGlassBlock(Player player, Level level, BlockPos pos, float dirX, float dirZ) {
		BlockState originalState = level.getBlockState(pos);
		if (!ImpactBreachDetector.isBreachableGlass(originalState)) {
			return false;
		}

		if (level instanceof ServerLevel serverLevel) {
			// Persist original exact BlockState BEFORE removing so crashes cannot lose blocks
			ImpactRestorationSavedData.get(serverLevel).scheduleGlassRestore(pos, originalState, GLASS_RESTORE_TICKS);
			serverLevel.setBlock(
				pos,
				Blocks.AIR.defaultBlockState(),
				Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE
			);
			serverLevel.playSound(
				player,
				pos,
				SoundEvents.GLASS_BREAK,
				SoundSource.BLOCKS,
				1.15f,
				0.92f + serverLevel.getRandom().nextFloat() * 0.16f
			);
			serverLevel.sendParticles(
				new BlockParticleOption(ParticleTypes.BLOCK, originalState),
				pos.getX() + 0.5,
				pos.getY() + 0.5,
				pos.getZ() + 0.5,
				14,
				0.28,
				0.28,
				0.28,
				0.18
			);
		} else {
			// Immediate local prediction: clear collision on this tick + punchy glass shards & sound
			level.setBlock(
				pos,
				Blocks.AIR.defaultBlockState(),
				Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE
			);
			level.playLocalSound(
				pos.getX() + 0.5,
				pos.getY() + 0.5,
				pos.getZ() + 0.5,
				SoundEvents.GLASS_BREAK,
				SoundSource.BLOCKS,
				1.15f,
				0.95f,
				false
			);
			BlockParticleOption shardOption = new BlockParticleOption(ParticleTypes.BLOCK, originalState);
			RandomSource rng = level.getRandom();
			for (int i = 0; i < 12; i++) {
				double px = pos.getX() + 0.2 + rng.nextDouble() * 0.6;
				double py = pos.getY() + 0.15 + rng.nextDouble() * 0.7;
				double pz = pos.getZ() + 0.2 + rng.nextDouble() * 0.6;
				double vx = dirX * (0.22 + rng.nextDouble() * 0.20) + (rng.nextDouble() - 0.5) * 0.14;
				double vy = 0.08 + rng.nextDouble() * 0.18;
				double vz = dirZ * (0.22 + rng.nextDouble() * 0.20) + (rng.nextDouble() - 0.5) * 0.14;
				level.addParticle(shardOption, px, py, pz, vx, vy, vz);
			}
		}
		return true;
	}
}
