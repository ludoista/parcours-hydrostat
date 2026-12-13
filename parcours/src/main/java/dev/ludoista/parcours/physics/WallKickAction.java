package dev.ludoista.parcours.physics;

import dev.ludoista.parcours.state.CatState;
import dev.ludoista.parcours.state.ParkourState;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;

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
		double fnLen = Math.hypot(wallNormalX, wallNormalZ);
		double fnX = fnLen > 1.0e-5 ? wallNormalX / fnLen : 0.0;
		double fnZ = fnLen > 1.0e-5 ? wallNormalZ / fnLen : 1.0;

		double lookLen = Math.hypot(lookDirX, lookDirZ);
		double lx = lookLen > 1.0e-5 ? lookDirX / lookLen : fnX;
		double lz = lookLen > 1.0e-5 ? lookDirZ / lookLen : fnZ;

		// Remove inward component so the player can never kick into the wall
		double lookDotNormal = lx * fnX + lz * fnZ;
		double outLookX = lookDotNormal < 0.0 ? (lx - fnX * lookDotNormal) : lx;
		double outLookZ = lookDotNormal < 0.0 ? (lz - fnZ * lookDotNormal) : lz;
		double outLookLen = Math.hypot(outLookX, outLookZ);
		if (outLookLen > 1.0e-4) {
			outLookX /= outLookLen;
			outLookZ /= outLookLen;
		} else {
			outLookX = fnX;
			outLookZ = fnZ;
		}

		// Combine wall repulsion (58%) with outward look intent (42%), guaranteeing >= 0.45 normal separation
		double dirX = fnX * 0.58 + outLookX * 0.42;
		double dirZ = fnZ * 0.58 + outLookZ * 0.42;
		double dirLen = Math.hypot(dirX, dirZ);
		if (dirLen > 1.0e-5) {
			dirX /= dirLen;
			dirZ /= dirLen;
		} else {
			dirX = fnX;
			dirZ = fnZ;
		}

		double sepDot = dirX * fnX + dirZ * fnZ;
		if (sepDot < 0.45) {
			dirX += fnX * (0.45 - sepDot);
			dirZ += fnZ * (0.45 - sepDot);
			double nLen = Math.hypot(dirX, dirZ);
			if (nLen > 1.0e-5) {
				dirX /= nLen;
				dirZ /= nLen;
			}
		}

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
			|| state.catState != CatState.NONE
			|| state.wallKickCount >= MAX_WALL_KICKS_PER_AIR
			|| state.wallKickCooldownTicks > 0) {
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
			state.wallKickCount,
			state.lastWallKickNormalX,
			state.lastWallKickNormalZ,
			res
		)) {
			return false;
		}

		double[] vel = state.scratchVel3;
		computeWallKickVelocity(res.wallNormalX, res.wallNormalZ, lookDirX, lookDirZ, state.flow, vel);

		state.wallKickCount++;
		state.wallKickCooldownTicks = WALL_KICK_COOLDOWN_TICKS;
		state.lastWallKickNormalX = res.wallNormalX;
		state.lastWallKickNormalZ = res.wallNormalZ;
		state.wallKickLegSide = res.kickLegSide;
		state.wallKickContactX = res.contactX;
		state.wallKickContactY = res.contactY;
		state.wallKickContactZ = res.contactZ;
		state.wallKickEventPending = true;

		state.flow = Math.min(1.0f, state.flow + WALL_KICK_FLOW_BONUS);
		state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 14);
		state.suppressJumpTicks = 2;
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
