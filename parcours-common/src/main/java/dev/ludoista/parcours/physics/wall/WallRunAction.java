package dev.ludoista.parcours.physics.wall;

import dev.ludoista.parcours.state.CatState;
import dev.ludoista.parcours.state.ParkourMode;
import dev.ludoista.parcours.state.ParkourState;
import dev.ludoista.parcours.state.WallRunState;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import dev.ludoista.parcours.physics.FlowMotor;

/**
 * Biomechanical Horizontal Wall-Run physics controller (2 to 3 rapid parabolic strides, max {@value #MAX_WALL_RUN_TICKS} ticks).
 * Normal friction only retards gravity progressively across the arc ({@code gravityScale = lerp(u^2, 0.28, 1.0)})
 * so gravity naturally reclaims the player by the 3rd stride.
 */
public final class WallRunAction {
	public static final int MAX_WALL_RUN_TICKS = 12; // 0.60s -> ~2.5 to 3.8 blocks horizontal
	public static final int WALL_RUN_COOLDOWN_TICKS = 6;
	public static final float MIN_ENTRY_SPEED_BPS = 5.5f;
	public static final float MIN_ENTRY_FLOW = 0.25f;
	public static final float MIN_ACTIVE_SPEED_BPS = 4.2f;
	public static final double TANGENTIAL_CONSERVATION = 0.96;
	public static final double WALL_ADHESION_VEL = 0.04;
	public static final double GRAVITY_PER_TICK = 0.08;
	public static final double AIR_DRAG_Y = 0.98;
	public static final float MIN_GRAVITY_SCALE = 0.28f;
	public static final float MAX_GRAVITY_SCALE = 1.0f;
	public static final int MIN_TICKS_FOR_LOOK_RELEASE_KICK = 3;
	public static final double LOOK_OUTWARD_DOT_THRESHOLD = 0.22;
	public static final float KICK_OFF_FLOW_BONUS = 0.10f;
	public static final double KICK_OFF_TANGENT_RETENTION = 0.85;
	private static final double MAX_SAFE_FALL_RESET_BLOCKS = 10.0;

	private WallRunAction() {
	}

	/** Pure entry vertical impulse converting initial stride into a slight upward rise proportional to Flow. */
	public static double computeEntryVy(double currentVy, float flow) {
		float clampedFlow = Mth.clamp(flow, 0.0f, FlowMotor.MAX_OVERFLOW);
		return Math.max(currentVy, 0.16 + 0.08 * Math.min(clampedFlow, 1.25f));
	}

	/** Pure progressive gravity scale across the 12-tick parabolic arc: {@code lerp((tick/12)^2, 0.28, 1.0)}. */
	public static float computeGravityScale(int tick) {
		float u = Mth.clamp((float) tick / (float) MAX_WALL_RUN_TICKS, 0.0f, 1.0f);
		return Mth.lerp(u * u, MIN_GRAVITY_SCALE, MAX_GRAVITY_SCALE);
	}

	/** Pure single-tick parabolic vertical velocity step matching Minecraft's {@code (vy - g) * 0.98} integration. */
	public static double stepParabolicVy(double currentVy, int tick) {
		return (currentVy - GRAVITY_PER_TICK * computeGravityScale(tick)) * AIR_DRAG_Y;
	}

	/** Pure Wall-Run Kick-Off solver integrating {@link WallKickAction#computeWallKickVelocity} with 85% tangent retention. */
	public static void computeWallRunKickOffVelocity(
		float wallNormalX, float wallNormalZ, float wallTangentX, float wallTangentZ,
		double tangentialSpeed, double lookDirX, double lookDirZ, float flow, double[] outVel
	) {
		WallKickAction.computeWallKickVelocity(wallNormalX, wallNormalZ, lookDirX, lookDirZ, Math.min(flow, 1.0f), outVel);
		double kickOut = Math.max(0.24, outVel[0] * wallNormalX + outVel[2] * wallNormalZ);
		double tanKeep = Math.max(0.22, Math.abs(tangentialSpeed) * KICK_OFF_TANGENT_RETENTION);
		outVel[0] = wallTangentX * tanKeep + wallNormalX * kickOut;
		outVel[1] = Math.max(outVel[1], 0.44 + 0.03 * Mth.clamp(flow, 0.0f, 1.0f));
		outVel[2] = wallTangentZ * tanKeep + wallNormalZ * kickOut;
	}

	/** Pure body-yaw solver aligning the player's torso along the wall tangent direction. */
	public static float computeTangentBodyYaw(float tangentX, float tangentZ) {
		return (float) (Math.atan2(-tangentX, tangentZ) * Mth.RAD_TO_DEG);
	}

	/** Attempts to start a biomechanical Horizontal Wall-Run while airborne with real speed and oblique angle. */
	public static boolean tryStartWallRun(Player player, ParkourState state, double hintDirX, double hintDirZ) {
		WallRunState wr = state.wallRun;
		if (FlowMotor.isBypassed(player) || player.onGround() || state.activeMode != ParkourMode.NONE
			|| state.cat.state != CatState.NONE || state.slide.active || state.rollUnder.rollActive
			|| state.rollUnder.underActive || state.bar.isAnyActive() || wr.active
			|| wr.cooldownTicks > 0 || state.flow < MIN_ENTRY_FLOW) {
			return false;
		}
		Vec3 dm = player.getDeltaMovement();
		double dmHoriz = Math.hypot(dm.x, dm.z);
		float speedBps = Math.max(state.currentHorizontalSpeed, (float) (dmHoriz * 20.0));
		double moveX = dmHoriz > 0.05 ? dm.x : hintDirX;
		double moveZ = dmHoriz > 0.05 ? dm.z : hintDirZ;
		double moveLen = Math.hypot(moveX, moveZ);
		if (speedBps < MIN_ENTRY_SPEED_BPS || moveLen < 1.0e-4) {
			return false;
		}
		WallRunProbe.Result res = state.wallRunProbeResult;
		if (!WallRunProbe.probe(
			player.level(), player.getX(), player.getY(), player.getZ(), moveX, moveZ,
			wr.hasLastWallNormal, wr.lastWallNormalX, wr.lastWallNormalZ, res
		)) {
			return false;
		}
		double rawTan = Math.abs((moveX / moveLen) * res.wallTangentX + (moveZ / moveLen) * res.wallTangentZ);
		double tanSpeed = Math.max(dmHoriz, speedBps / 20.0) * rawTan * TANGENTIAL_CONSERVATION;
		if (tanSpeed * 20.0 < MIN_ACTIVE_SPEED_BPS) {
			return false;
		}

		wr.active = true;
		state.dive.clearCommitment();
		wr.ticks = 0;
		wr.requireSpaceRelease = true;
		wr.wallNormalX = res.wallNormalX;
		wr.wallNormalZ = res.wallNormalZ;
		wr.wallTangentX = res.wallTangentX;
		wr.wallTangentZ = res.wallTangentZ;
		wr.wallSide = res.wallSide;
		wr.tangentialSpeed = tanSpeed;
		wr.contactX = res.contactX;
		wr.contactY = res.contactY;
		wr.contactZ = res.contactZ;
		wr.hasLastWallNormal = true;
		wr.lastWallNormalX = res.wallNormalX;
		wr.lastWallNormalZ = res.wallNormalZ;
		wr.stepPulsePending = false;
		wr.lastStepPulseIndex = 0;
		wr.kickOffEventPending = false;

		state.activeMode = ParkourMode.WALL_RUN;
		state.vault.suppressJumpTicks = 2;
		state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 16);
		state.maneuverSyncDirty = true;
		state.syncDirty = true;

		player.setDeltaMovement(
			wr.wallTangentX * tanSpeed - wr.wallNormalX * WALL_ADHESION_VEL,
			computeEntryVy(dm.y, state.flow),
			wr.wallTangentZ * tanSpeed - wr.wallNormalZ * WALL_ADHESION_VEL
		);
		if (player.fallDistance <= MAX_SAFE_FALL_RESET_BLOCKS) {
			player.resetFallDistance();
		} else {
			player.fallDistance = Math.max(0.0, player.fallDistance - 5.0);
		}
		FlowMotor.preserveSprint(player);
		return true;
	}

	/** Applies tangential velocity + gentle wall adhesion before {@code LivingEntity#travelInAir}. */
	public static void beforeTravelInAir(Player player, ParkourState state) {
		WallRunState wr = state.wallRun;
		if (!wr.active) {
			return;
		}
		Vec3 dm = player.getDeltaMovement();
		player.setDeltaMovement(
			wr.wallTangentX * wr.tangentialSpeed - wr.wallNormalX * WALL_ADHESION_VEL,
			dm.y,
			wr.wallTangentZ * wr.tangentialSpeed - wr.wallNormalZ * WALL_ADHESION_VEL
		);
	}

	/** Advances one parabolic Wall-Run tick after {@code LivingEntity#travelInAir}, emitting stride beats on ticks 1, 5, 9. */
	public static void afterTravelInAir(Player player, ParkourState state) {
		WallRunState wr = state.wallRun;
		if (!wr.active) {
			return;
		}
		wr.ticks++;
		if (wr.ticks == 1 || wr.ticks == 5 || wr.ticks == 9) {
			wr.stepPulsePending = true;
			wr.lastStepPulseIndex = wr.ticks == 1 ? 1 : (wr.ticks == 5 ? 2 : 3);
		}
		Vec3 dm = player.getDeltaMovement();
		double actualTanSpeed = Math.abs(dm.x * wr.wallTangentX + dm.z * wr.wallTangentZ);
		wr.tangentialSpeed *= 0.992;
		boolean frontalBlocked = player.horizontalCollision && actualTanSpeed < (MIN_ACTIVE_SPEED_BPS / 20.0) * 0.75;
		boolean hasWall = WallRunProbe.hasWallSupport(
			player.level(), state.wallRunProbeResult.scratchPos,
			player.getX(), player.getY(), player.getZ(), wr.wallNormalX, wr.wallNormalZ
		);
		wr.contactX = player.getX() - wr.wallNormalX * 0.34;
		wr.contactY = player.getY() + 0.85;
		wr.contactZ = player.getZ() - wr.wallNormalZ * 0.34;

		if (player.onGround() || wr.ticks >= MAX_WALL_RUN_TICKS || !hasWall || frontalBlocked
			|| wr.tangentialSpeed * 20.0 < MIN_ACTIVE_SPEED_BPS) {
			stopWallRun(player, state);
			return;
		}
		float gScale = computeGravityScale(wr.ticks);
		double adjustedVy = player.verticalCollision ? dm.y : (dm.y + (1.0 - gScale) * GRAVITY_PER_TICK * AIR_DRAG_Y);
		player.setDeltaMovement(
			wr.wallTangentX * wr.tangentialSpeed - wr.wallNormalX * WALL_ADHESION_VEL,
			adjustedVy,
			wr.wallTangentZ * wr.tangentialSpeed - wr.wallNormalZ * WALL_ADHESION_VEL
		);
		if (player.fallDistance > 0.0 && adjustedVy > -0.15) {
			player.resetFallDistance();
		}
		state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 10);
		state.maneuverSyncDirty = true;
	}

	/** Executes an explosive Wall-Run Kick-Off preserving 85% tangential speed + outward/vertical pop + Flow bonus. */
	public static boolean performKickOff(Player player, ParkourState state, double lookDirX, double lookDirZ) {
		WallRunState wr = state.wallRun;
		if (!wr.active) {
			return false;
		}
		double[] vel = state.scratchVel3;
		computeWallRunKickOffVelocity(
			wr.wallNormalX, wr.wallNormalZ, wr.wallTangentX, wr.wallTangentZ,
			wr.tangentialSpeed, lookDirX, lookDirZ, state.flow, vel
		);
		state.wallKick.lastNormalX = wr.wallNormalX;
		state.wallKick.lastNormalZ = wr.wallNormalZ;
		state.wallKick.count = Math.max(state.wallKick.count, 1);
		state.wallKick.cooldownTicks = WallKickAction.WALL_KICK_COOLDOWN_TICKS;
		state.wallKick.legSide = wr.wallSide;
		state.wallKick.contactX = wr.contactX;
		state.wallKick.contactY = wr.contactY;
		state.wallKick.contactZ = wr.contactZ;
		state.wallKick.eventPending = true;

		wr.active = false;
		wr.cooldownTicks = WALL_RUN_COOLDOWN_TICKS;
		wr.kickOffEventPending = true;
		state.activeMode = ParkourMode.NONE;
		state.flow = Math.min(FlowMotor.MAX_OVERFLOW, state.flow + KICK_OFF_FLOW_BONUS);
		state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 14);
		state.vault.suppressJumpTicks = 2;
		state.maneuverSyncDirty = true;
		state.syncDirty = true;

		player.setDeltaMovement(vel[0], vel[1], vel[2]);
		player.resetFallDistance();
		return true;
	}

	/** Smoothly terminates Wall-Run without zeroing tangential momentum so gravity takes over naturally. */
	public static void stopWallRun(Player player, ParkourState state) {
		WallRunState wr = state.wallRun;
		if (!wr.active) {
			return;
		}
		wr.active = false;
		wr.cooldownTicks = WALL_RUN_COOLDOWN_TICKS;
		if (state.activeMode == ParkourMode.WALL_RUN) {
			state.activeMode = ParkourMode.NONE;
		}
		if (player != null) {
			Vec3 dm = player.getDeltaMovement();
			if (Math.hypot(dm.x, dm.z) > 0.05) {
				player.setDeltaMovement(wr.wallTangentX * wr.tangentialSpeed, dm.y, wr.wallTangentZ * wr.tangentialSpeed);
			}
		}
		state.maneuverSyncDirty = true;
		state.syncDirty = true;
	}
}
