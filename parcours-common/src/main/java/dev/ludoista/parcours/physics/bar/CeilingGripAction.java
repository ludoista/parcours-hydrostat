package dev.ludoista.parcours.physics.bar;

import dev.ludoista.parcours.physics.FlowMotor;
import dev.ludoista.parcours.physics.ParkourMath2D;
import dev.ludoista.parcours.state.BarPoleState;
import dev.ludoista.parcours.state.CatState;
import dev.ludoista.parcours.state.ParkourMode;
import dev.ludoista.parcours.state.ParkourState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Authoritative physics solver for Smart Moving overhead ceiling-grid traverse ({@code CEILING_GRIP}).
 * Neutralizes gravity beneath {@code parcours:ceiling_grips} blocks, supports 360-degree horizontal
 * traversal with automatic edge stopping, clean {@code Shift} drop, and light frontal {@code Space} Lache.
 */
public final class CeilingGripAction {
	public static final double BASE_TRAVERSE_SPEED_BPS = 3.1;
	public static final double MAX_TRAVERSE_SPEED_BPS = 3.8;
	public static final float HAND_SWAP_STRIDE_BLOCKS = 0.45f;
	public static final float LACHE_FLOW_BONUS = 0.10f;
	public static final int CEILING_EXIT_COOLDOWN_TICKS = 8;
	public static final int CEILING_EXIT_POLE_COOLDOWN_TICKS = 6;
	public static final double HANG_FEET_BELOW_GRIP = 1.78;
	private static final double LACHE_BASE_SPEED_BPT = 0.36;
	private static final double LACHE_FLOW_SPEED_BPT = 0.08;
	private static final double LACHE_VERTICAL_BPT = 0.34;

	private CeilingGripAction() {
	}

	/** Pure horizontal traverse speed curve (blocks/tick): {@code ~3.1 b/s} up to {@code ~3.8 b/s} with Flow. */
	public static double computeTraverseSpeedBpt(float flow) {
		return Mth.lerp(Mth.clamp(flow, 0.0f, 1.0f), BASE_TRAVERSE_SPEED_BPS, MAX_TRAVERSE_SPEED_BPS) / 20.0;
	}

	/** Pure Lache exit velocity solver. Writes {@code [vx, vy, vz]} into {@code out3}. */
	public static void computeLacheVelocity(double moveX, double moveZ, double lookX, double lookZ, float flow, double[] out3) {
		boolean hasMove = Math.hypot(moveX, moveZ) > 0.15;
		ParkourMath2D.normalizeOrDefault(hasMove ? moveX : lookX, hasMove ? moveZ : lookZ, 0.0, 1.0, out3);
		double speed = LACHE_BASE_SPEED_BPT + LACHE_FLOW_SPEED_BPT * Mth.clamp(flow, 0.0f, 1.0f);
		out3[0] *= speed;
		out3[2] = out3[1] * speed;
		out3[1] = LACHE_VERTICAL_BPT;
	}

	/** Pure boundary clamping helper for 360-degree ceiling traverse: full move, X-slide, Z-slide, or stop. */
	public static void resolveTraverseStep(
		double vx, double vz, boolean fullValid, boolean xOnlyValid, boolean zOnlyValid, double[] outVxVz
	) {
		if (fullValid) {
			outVxVz[0] = vx;
			outVxVz[1] = vz;
		} else if (xOnlyValid) {
			outVxVz[0] = vx;
			outVxVz[1] = 0.0;
		} else if (zOnlyValid) {
			outVxVz[0] = 0.0;
			outVxVz[1] = vz;
		} else {
			outVxVz[0] = 0.0;
			outVxVz[1] = 0.0;
		}
	}

	public static boolean tryGrabCeiling(Player player, ParkourState state) {
		BarPoleState bar = state.bar;
		if (player.onGround() || FlowMotor.isBypassed(player) || bar.ceilingCooldownTicks > 0
			|| bar.isAnyActive() || state.cat.state != CatState.NONE
			|| state.slide.active || state.rollUnder.rollActive) {
			return false;
		}
		CeilingGripProbe.Result res = state.ceilingProbeResult;
		if (!CeilingGripProbe.probe(player.level(), player.getX(), player.getY(), player.getZ(), player.getBbHeight(), res)) {
			return false;
		}
		bar.ceilingGripActive = true;
		state.dive.clearCommitment();
		bar.ceilingGripY = res.gripBottomY;
		bar.ceilingRailX = res.railCenterX;
		bar.ceilingRailZ = res.railCenterZ;
		bar.ceilingRailAxisMask = res.axisMask;
		bar.ceilingMoveX = 0.0f;
		bar.ceilingMoveZ = 0.0f;
		bar.ceilingSpeedBps = 0.0f;
		bar.ceilingTraverseDist = 0.0f;
		bar.ceilingLastSoundDist = 0.0f;
		bar.requireSpaceRelease = true;
		state.activeMode = ParkourMode.CEILING_GRIP;
		state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 10);
		state.maneuverSyncDirty = true;
		player.fallDistance = 0.0f;
		player.setDeltaMovement(0.0, 0.0, 0.0);
		return true;
	}

	/** Seamless entry into {@code CEILING_GRIP} from a vertical {@code POLE_HOLD} junction. */
	public static void enterFromPole(Player player, ParkourState state, CeilingGripProbe.Result res) {
		BarPoleState bar = state.bar;
		bar.ceilingGripActive = true;
		state.dive.clearCommitment();
		bar.ceilingGripY = res.gripBottomY;
		bar.ceilingRailX = res.railCenterX;
		bar.ceilingRailZ = res.railCenterZ;
		bar.ceilingRailAxisMask = res.axisMask;
		bar.ceilingMoveX = 0.0f;
		bar.ceilingMoveZ = 0.0f;
		bar.ceilingSpeedBps = 0.0f;
		bar.ceilingTraverseDist = 0.0f;
		bar.ceilingLastSoundDist = 0.0f;
		bar.requireSpaceRelease = false;
		state.activeMode = ParkourMode.CEILING_GRIP;
		state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 10);
		state.maneuverSyncDirty = true;
		player.fallDistance = 0.0f;
		double vx = Mth.clamp((res.railCenterX - player.getX()) * 0.45, -0.25, 0.25);
		double vy = Mth.clamp(((res.gripBottomY - HANG_FEET_BELOW_GRIP) - player.getY()) * 0.55, -0.18, 0.20);
		double vz = Mth.clamp((res.railCenterZ - player.getZ()) * 0.45, -0.25, 0.25);
		player.setDeltaMovement(vx, vy, vz);
	}

	private static final double[] HOLD_ANGLE_OFFSETS = {0.0, 0.55, -0.55, 1.10, -1.10, 1.65, -1.65, Math.PI};

	/** Direct seamless transition from {@code CEILING_GRIP} down onto an underlying axial pole ({@code POLE_HOLD}). */
	public static boolean tryTransitionToPole(
		Player player, ParkourState state, boolean descendIntent, boolean blockedAtEdge
	) {
		return tryTransitionToPole(player, state, descendIntent, blockedAtEdge, 0.0, 0.0);
	}

	/** Direct seamless transition from {@code CEILING_GRIP} onto an underlying or edge-adjacent axial pole ({@code POLE_HOLD}). */
	public static boolean tryTransitionToPole(
		Player player, ParkourState state, boolean descendIntent, boolean blockedAtEdge,
		double hintDirX, double hintDirZ
	) {
		BarPoleState bar = state.bar;
		if (!bar.ceilingGripActive || FlowMotor.isBypassed(player) || (!descendIntent && !blockedAtEdge)) {
			return false;
		}
		PoleProbe.Result res = state.poleProbeResult;
		BlockPos.MutableBlockPos mpos = res.mpos;
		BlockPos.MutableBlockPos scratch = res.scratchPos;
		int gripBy = Mth.floor(bar.ceilingGripY);
		int baseBx = Mth.floor(player.getX());
		int baseBz = Mth.floor(player.getZ());
		double hintLen = Math.hypot(hintDirX, hintDirZ);
		double hnx = hintLen > 0.05 ? (hintDirX / hintLen) : 0.0;
		double hnz = hintLen > 0.05 ? (hintDirZ / hintLen) : 0.0;

		int poleBx = Integer.MIN_VALUE;
		int poleHitY = Integer.MIN_VALUE;
		int poleBz = Integer.MIN_VALUE;
		double bestScore = Double.MAX_VALUE;

		for (int dx = -1; dx <= 1; dx++) {
			for (int dz = -1; dz <= 1; dz++) {
				int cx = baseBx + dx;
				int cz = baseBz + dz;
				double toX = (cx + 0.5) - player.getX();
				double toZ = (cz + 0.5) - player.getZ();
				double dist = Math.hypot(toX, toZ);
				if (dist > 1.08) {
					continue;
				}
				for (int yOff = 0; yOff >= -2; yOff--) {
					int cy = gripBy + yOff;
					mpos.set(cx, cy, cz);
					if (!PoleProbe.isPoleColumnSegment(player.level(), mpos, scratch)) {
						continue;
					}
					boolean hasRealAxial = false;
					for (int k = -4; k <= 4; k++) {
						scratch.set(cx, cy + k, cz);
						if (PoleProbe.isAxialPoleBlock(player.level(), scratch)) {
							hasRealAxial = true;
							break;
						}
					}
					if (!hasRealAxial) {
						continue;
					}
					double dirBonus = (hintLen > 0.05 && dist > 1.0e-3) ? ((toX / dist) * hnx + (toZ / dist) * hnz) * 0.22 : 0.0;
					double score = dist - dirBonus;
					if (score < bestScore) {
						bestScore = score;
						poleBx = cx;
						poleHitY = cy;
						poleBz = cz;
					}
					break;
				}
			}
		}
		if (poleBx == Integer.MIN_VALUE) {
			return false;
		}

		int topBlockY = poleHitY;
		for (int dy = 1; dy <= 12; dy++) {
			mpos.set(poleBx, poleHitY + dy, poleBz);
			if (PoleProbe.isPoleColumnSegment(player.level(), mpos, scratch)) topBlockY = poleHitY + dy; else break;
		}
		mpos.set(poleBx, topBlockY, poleBz);
		VoxelShape topShape = player.level().getBlockState(mpos).getCollisionShape(player.level(), mpos);
		double topY = topBlockY + (topShape.isEmpty() ? 1.0 : topShape.max(Direction.Axis.Y));

		double bottomY = poleHitY;
		for (int dy = 1; dy <= 12; dy++) {
			mpos.set(poleBx, poleHitY - dy, poleBz);
			if (PoleProbe.isPoleColumnSegment(player.level(), mpos, scratch)) bottomY = poleHitY - dy; else break;
		}

		double poleX = poleBx + 0.5;
		double poleZ = poleBz + 0.5;
		double baseTheta = Math.atan2(player.getZ() - poleZ, player.getX() - poleX);
		double chosenTheta = baseTheta;
		for (double offset : HOLD_ANGLE_OFFSETS) {
			double candTheta = baseTheta + offset;
			if (PoleAction.canOccupyHoldAngle(
				player.level(), poleBx, poleBz, poleX, poleZ, candTheta, player.getY(), player.getBbHeight(), mpos
			)) {
				chosenTheta = candTheta;
				break;
			}
		}

		bar.ceilingGripActive = false;
		bar.ceilingMoveX = 0.0f;
		bar.ceilingMoveZ = 0.0f;
		bar.ceilingSpeedBps = 0.0f;
		bar.poleCooldownTicks = 0;
		bar.requireSpaceRelease = false;

		bar.poleBlockX = poleBx;
		bar.poleBlockZ = poleBz;
		bar.poleX = poleX;
		bar.poleZ = poleZ;
		bar.poleTopY = topY;
		bar.poleBottomY = bottomY;
		bar.orbitTheta = chosenTheta;
		bar.orbitOmega = 0.0;
		bar.whipCharge = 0.0f;
		bar.dynamicOrbitRadius = PoleAction.ORBIT_RADIUS;
		bar.spinTicks = 0;
		bar.firemanSliding = false;
		bar.firemanSlideDist = 0.0;
		bar.lastFiremanSoundDist = 0.0;
		bar.climbInput = descendIntent ? -1.0f : 0.0f;
		bar.holdTurnInput = 0.0f;
		bar.holdAngularVel = 0.0;
		bar.poleSpinActive = false;
		bar.poleHoldActive = true;
		state.dive.clearCommitment();
		state.activeMode = ParkourMode.POLE_HOLD;
		state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 10);
		state.maneuverSyncDirty = true;
		player.fallDistance = 0.0f;
		return true;
	}

	public static void setMoveInput(ParkourState state, float worldMoveX, float worldMoveZ) {
		double len = Math.hypot(worldMoveX, worldMoveZ);
		state.bar.ceilingMoveX = len > 0.05 ? (float) (worldMoveX / len) : 0.0f;
		state.bar.ceilingMoveZ = len > 0.05 ? (float) (worldMoveZ / len) : 0.0f;
	}

	public static void beforeTravelInAir(Player player, ParkourState state) {
		BarPoleState bar = state.bar;
		if (!bar.ceilingGripActive) {
			return;
		}
		if (FlowMotor.isBypassed(player)) {
			releaseCeiling(player, state);
			return;
		}
		state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 8);
		player.fallDistance = 0.0f;

		CeilingGripProbe.Result probe = state.ceilingProbeResult;
		double px = player.getX(), pz = player.getZ();
		if (!CeilingGripProbe.probeTraversePosition(player.level(), px, pz, bar.ceilingGripY, probe)) {
			releaseCeiling(player, state);
			return;
		}
		bar.ceilingGripY = probe.gripBottomY;
		bar.ceilingRailX = probe.railCenterX;
		bar.ceilingRailZ = probe.railCenterZ;
		bar.ceilingRailAxisMask = probe.axisMask;

		double moveMag = Math.hypot(bar.ceilingMoveX, bar.ceilingMoveZ);
		double vx = 0.0, vz = 0.0;
		if (moveMag > 0.05) {
			double speedBpt = computeTraverseSpeedBpt(state.flow);
			double wantVx = (bar.ceilingMoveX / moveMag) * speedBpt;
			double wantVz = (bar.ceilingMoveZ / moveMag) * speedBpt;
			boolean fullOk = CeilingGripProbe.probeTraversePosition(player.level(), px + wantVx, pz + wantVz, bar.ceilingGripY, probe);
			boolean xOk = !fullOk && Math.abs(wantVx) > 1.0e-4
				&& CeilingGripProbe.probeTraversePosition(player.level(), px + wantVx, pz, bar.ceilingGripY, probe);
			boolean zOk = !fullOk && !xOk && Math.abs(wantVz) > 1.0e-4
				&& CeilingGripProbe.probeTraversePosition(player.level(), px, pz + wantVz, bar.ceilingGripY, probe);
			resolveTraverseStep(wantVx, wantVz, fullOk, xOk, zOk, state.scratchVel3);
			vx = state.scratchVel3[0];
			vz = state.scratchVel3[1];
		}

		double stepDist = Math.hypot(vx, vz);
		bar.ceilingSpeedBps = (float) (stepDist * 20.0);
		bar.ceilingTraverseDist += (float) stepDist;
		double targetFeetY = bar.ceilingGripY - 1.805;
		double vy = player.getY() < targetFeetY - 0.005
			? Mth.clamp((targetFeetY - player.getY()) * 0.65, 0.05, 0.28)
			: Mth.clamp((targetFeetY - player.getY()) * 0.55, -0.18, 0.20);
		player.setDeltaMovement(vx, vy, vz);
	}

	public static void afterTravelInAir(Player player, ParkourState state) {
		if (state.bar.ceilingGripActive) {
			player.fallDistance = 0.0f;
		}
	}

	public static boolean performLacheExit(Player player, ParkourState state, double lookX, double lookZ) {
		BarPoleState bar = state.bar;
		if (!bar.ceilingGripActive) {
			return false;
		}
		computeLacheVelocity(bar.ceilingMoveX, bar.ceilingMoveZ, lookX, lookZ, state.flow, state.scratchVel3);
		player.setDeltaMovement(state.scratchVel3[0], state.scratchVel3[1], state.scratchVel3[2]);
		player.fallDistance = 0.0f;
		state.flow = Math.min(Math.max(1.0f, state.flow), state.flow + LACHE_FLOW_BONUS);
		FlowMotor.preserveSprint(player);
		bar.ceilingLacheEventPending = true;
		clearState(state);
		state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 10);
		return true;
	}

	public static void releaseCeiling(Player player, ParkourState state) {
		if (!state.bar.ceilingGripActive) {
			return;
		}
		player.setDeltaMovement(0.0, -0.08, 0.0);
		clearState(state);
	}

	/** Applies cross-cooldowns and Space-release gating when exiting {@code CEILING_GRIP}. */
	public static void applyExitCooldowns(BarPoleState bar) {
		bar.ceilingCooldownTicks = Math.max(bar.ceilingCooldownTicks, CEILING_EXIT_COOLDOWN_TICKS);
		bar.poleCooldownTicks = Math.max(bar.poleCooldownTicks, CEILING_EXIT_POLE_COOLDOWN_TICKS);
		bar.requireSpaceRelease = true;
	}

	private static void clearState(ParkourState state) {
		BarPoleState bar = state.bar;
		bar.ceilingGripActive = false;
		bar.ceilingMoveX = 0.0f;
		bar.ceilingMoveZ = 0.0f;
		bar.ceilingSpeedBps = 0.0f;
		applyExitCooldowns(bar);
		if (state.activeMode == ParkourMode.CEILING_GRIP) {
			state.activeMode = ParkourMode.NONE;
		}
		state.maneuverSyncDirty = true;
	}
}
