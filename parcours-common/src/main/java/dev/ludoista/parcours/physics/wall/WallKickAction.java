package dev.ludoista.parcours.physics.wall;

import dev.ludoista.parcours.state.CatState;
import dev.ludoista.parcours.state.ParkourState;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import dev.ludoista.parcours.physics.FlowMotor;
import dev.ludoista.parcours.physics.ParkourMath2D;

/**
 * Airborne Wall Kick (Tic-Tac) physics controller.
 * Triggers on a fresh {@code Space} rising edge while airborne next to a solid wall
 * when no grabable {@code CAT_HANG} ledge is present.
 * <ul>
 *   <li>Maximum {@value #MAX_WALL_KICKS_PER_AIR} consecutive kicks before touching ground or grabbing a ledge.</li>
 *   <li>Never allows two consecutive kicks off the same wall face (blocks infinite single-wall climbing while
 *       enabling Tic-Tac → Cat Leap and opposite Wall-to-Wall kicks).</li>
 *   <li>Projects look direction outward from the wall normal so players can never kick "into" the block.</li>
 * </ul>
 */
public final class WallKickAction {
	public static final int MAX_WALL_KICKS_PER_AIR = 2;
	public static final int WALL_KICK_COOLDOWN_TICKS = 4;
	public static final float WALL_KICK_FLOW_BONUS = 0.12f;
	private static final double MAX_SAFE_FALL_RESET_BLOCKS = 12.0;

	private WallKickAction() {
	}

	/**
	 * Pure deterministic velocity solver for Wall Kick (Tic-Tac), writing {@code [vx, vy, vz]} into {@code outVel}.
	 */
	public static void computeWallKickVelocity(
		float wallNormalX,
		float wallNormalZ,
		double lookDirX,
		double lookDirZ,
		float flow,
		double[] outVel
	) {
		ParkourMath2D.normalizeOrDefault(wallNormalX, wallNormalZ, 0.0, 1.0, outVel);
		double fnX = outVel[0];
		double fnZ = outVel[1];

		ParkourMath2D.normalizeOrDefault(lookDirX, lookDirZ, fnX, fnZ, outVel);
		double lx = outVel[0];
		double lz = outVel[1];

		// Remove inward component so the player can never kick into the wall
		double lookDotNormal = lx * fnX + lz * fnZ;
		double rawOutX = lookDotNormal < 0.0 ? (lx - fnX * lookDotNormal) : lx;
		double rawOutZ = lookDotNormal < 0.0 ? (lz - fnZ * lookDotNormal) : lz;
		ParkourMath2D.normalizeOrDefault(rawOutX, rawOutZ, fnX, fnZ, outVel);
		double outLookX = outVel[0];
		double outLookZ = outVel[1];

		// Combine wall repulsion (58%) with outward look intent (42%), guaranteeing >= 0.45 normal separation
		ParkourMath2D.normalizeOrDefault(fnX * 0.58 + outLookX * 0.42, fnZ * 0.58 + outLookZ * 0.42, fnX, fnZ, outVel);
		ParkourMath2D.clampOutwardDirection(outVel[0], outVel[1], fnX, fnZ, 0.45, outVel);
		double dirX = outVel[0];
		double dirZ = outVel[1];

		float clampedFlow = Mth.clamp(flow, 0.0f, 1.0f);
		double hSpeed = 0.38 + 0.08 * clampedFlow; // ~7.6..9.2 b/s responsive kick-off
		double vy = 0.45 + 0.03 * clampedFlow;     // 0.45..0.48 dry vertical pop

		outVel[0] = dirX * hSpeed;
		outVel[1] = vy;
		outVel[2] = dirZ * hSpeed;
	}

	/**
	 * Attempts to execute an airborne Wall Kick (Tic-Tac) on a fresh Space rising edge.
	 */
	public static boolean tryWallKick(Player player, ParkourState state, double lookDirX, double lookDirZ) {
		if (FlowMotor.isBypassed(player)
			|| player.onGround()
			|| state.cat.state != CatState.NONE
			|| state.wallKick.count >= MAX_WALL_KICKS_PER_AIR
			|| state.wallKick.cooldownTicks > 0) {
			return false;
		}

		WallProbe.Result res = state.wallProbeResult;
		if (!WallProbe.probe(
			player.level(),
			player.getX(),
			player.getY(),
			player.getZ(),
			lookDirX,
			lookDirZ,
			state.wallKick.count,
			state.wallKick.lastNormalX,
			state.wallKick.lastNormalZ,
			res
		)) {
			return false;
		}

		double[] vel = state.scratchVel3;
		computeWallKickVelocity(res.wallNormalX, res.wallNormalZ, lookDirX, lookDirZ, state.flow, vel);

		state.wallKick.count++;
		state.dive.clearCommitment();
		state.wallKick.cooldownTicks = WALL_KICK_COOLDOWN_TICKS;
		state.wallKick.lastNormalX = res.wallNormalX;
		state.wallKick.lastNormalZ = res.wallNormalZ;
		state.wallKick.legSide = res.kickLegSide;
		state.wallKick.contactX = res.contactX;
		state.wallKick.contactY = res.contactY;
		state.wallKick.contactZ = res.contactZ;
		state.wallKick.eventPending = true;

		state.flow = Math.min(1.0f, state.flow + WALL_KICK_FLOW_BONUS);
		state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 14);
		state.vault.suppressJumpTicks = 2;
		state.syncDirty = true;

		player.setDeltaMovement(vel[0], vel[1], vel[2]);
		// Athletic fall absorption without negating extreme lethal drops
		if (player.fallDistance <= MAX_SAFE_FALL_RESET_BLOCKS) {
			player.resetFallDistance();
		} else {
			player.fallDistance = Math.max(0.0, player.fallDistance - 6.0);
		}
		return true;
	}
}
