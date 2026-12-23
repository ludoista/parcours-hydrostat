package dev.ludoista.parcours.physics.bar;

import dev.ludoista.parcours.physics.FlowMotor;
import dev.ludoista.parcours.physics.wall.WallRunAction;
import dev.ludoista.parcours.physics.ParkourMath2D;
import dev.ludoista.parcours.state.BarPoleState;
import dev.ludoista.parcours.state.CatState;
import dev.ludoista.parcours.state.ParkourMode;
import dev.ludoista.parcours.state.ParkourState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Authoritative physics solver for vertical poles: centrifugal {@code POLE_SPIN} (conserving
 * {@code v -> omega -> v} and feeding {@code Over-Flow} up to {@code 1.35f}, with {@code ±32°}
 * aim-assisted tangential ejection) and {@code POLE_HOLD} (climb, zero-fall-damage Fireman Slide, Pole Jump).
 */
public final class PoleAction {
	public static final double ORBIT_RADIUS = PoleProbe.ORBIT_RADIUS;
	public static final double HOLD_RADIUS = 0.55;
	public static final double MIN_SPIN_DIST = 0.28;
	public static final double MAX_SPIN_DIST = 0.88;
	public static final double MIN_SPIN_ENTRY_SPEED_BPS = 4.2;
	public static final double MIN_ANGULAR_MOMENTUM_CROSS = 0.006;
	public static final double MIN_OMEGA_RAD_PER_TICK = 0.14;
	public static final float MAX_OVERFLOW_SPIN = 1.55f;
	public static final int MIN_SPIN_TICKS_FOR_RELEASE = 2;
	public static final double ENTRY_WHIP_EFFICIENCY = 1.08;
	public static final float WHIP_CHARGE_RATE = 0.18f;
	public static final double SLINGSHOT_BASE_MULT = 1.16;
	public static final double SLINGSHOT_CHARGE_BONUS = 0.18;
	public static final int POLE_EXIT_COOLDOWN_TICKS = 7;
	public static final int POLE_EXIT_CEILING_COOLDOWN_TICKS = 7;
	public static final double FIREMAN_SLIDE_STOP_CLEARANCE = 0.08;
	public static final double MAX_EJECT_AIM_BLEND_RAD = 68.0 * Mth.DEG_TO_RAD;
	public static final double CLIMB_UP_BPT = 3.4 / 20.0;
	public static final double CLIMB_DOWN_BPT = 3.2 / 20.0;
	public static final double FIREMAN_SLIDE_BPT = 7.5 / 20.0;
	private static final double SPIN_BOOST_ACCEL_OMEGA = 0.048;
	private static final double SPIN_DECAY_MULT = 0.9965;

	private PoleAction() {
	}

	/** Pure entry gate for centrifugal {@code POLE_SPIN}. */
	public static boolean canEnterPoleSpin(
		boolean orbitalClearance, double dist, double horizSpeedBps,
		double relX, double relZ, double vxBpt, double vzBpt
	) {
		return orbitalClearance && dist >= MIN_SPIN_DIST && dist <= MAX_SPIN_DIST
			&& horizSpeedBps >= MIN_SPIN_ENTRY_SPEED_BPS
			&& Math.abs(relX * vzBpt - relZ * vxBpt) > MIN_ANGULAR_MOMENTUM_CROSS;
	}

	/** Pure conversion conserving total horizontal kinetic energy into signed angular velocity. */
	public static double computeInitialOmega(
		double relX, double relZ, double vxBpt, double vzBpt, double lookX, double lookZ, double radius
	) {
		double speedBpt = Math.hypot(vxBpt, vzBpt);
		double cross = relX * vzBpt - relZ * vxBpt;
		if (Math.abs(cross) < 0.015) cross = relX * lookZ - relZ * lookX;
		double sign = cross >= 0.0 ? 1.0 : -1.0;
		return sign * Math.max(MIN_OMEGA_RAD_PER_TICK, (speedBpt * ENTRY_WHIP_EFFICIENCY) / Math.max(radius, 0.35));
	}

	/** Legacy overload delegating to full-energy whip omega solver. */
	public static double computeInitialOmega(double relX, double relZ, double vxBpt, double vzBpt, double radius) {
		return computeInitialOmega(relX, relZ, vxBpt, vzBpt, vxBpt, vzBpt, radius);
	}

	/** Pure single-tick orbital step. Writes {@code [nextTheta, nextOmega, nextFlow, nextCharge]} into {@code out4}. */
	public static void stepOrbitKinematics(
		double theta, double omega, boolean boosting, float flow, float whipCharge, double[] out4
	) {
		float nextCharge = boosting
			? Math.min(1.0f, whipCharge + WHIP_CHARGE_RATE)
			: Math.max(0.0f, whipCharge - 0.012f);
		double dynRadius = Mth.lerp(nextCharge, 0.48, 0.64);
		double absOmega = Math.abs(omega);
		double sign = omega >= 0.0 ? 1.0 : -1.0;
		double maxOmega = (FlowMotor.VANILLA_SPRINT_BLOCKS_PER_TICK
			* FlowMotor.computeSpeedMultiplier(MAX_OVERFLOW_SPIN)) / Math.max(dynRadius, 0.35);
		absOmega = boosting
			? Math.min(maxOmega, absOmega + SPIN_BOOST_ACCEL_OMEGA * (1.0 + 0.5 * nextCharge))
			: absOmega * SPIN_DECAY_MULT;
		float nextFlow = boosting ? Math.min(MAX_OVERFLOW_SPIN, flow + 0.065f) : flow;
		double nextOmega = sign * absOmega;
		out4[0] = wrapRadians(theta + nextOmega);
		out4[1] = nextOmega;
		out4[2] = nextFlow;
		out4[3] = nextCharge;
	}

	/** Legacy 3-output overload delegating to whip-charge kinematics. */
	public static void stepOrbitKinematics(double theta, double omega, boolean boosting, float flow, double[] out3) {
		float nextCharge = boosting ? WHIP_CHARGE_RATE : 0.0f;
		double dynRadius = Mth.lerp(nextCharge, 0.48, 0.64);
		double absOmega = Math.abs(omega);
		double sign = omega >= 0.0 ? 1.0 : -1.0;
		double maxOmega = (FlowMotor.VANILLA_SPRINT_BLOCKS_PER_TICK
			* FlowMotor.computeSpeedMultiplier(MAX_OVERFLOW_SPIN)) / Math.max(dynRadius, 0.35);
		absOmega = boosting
			? Math.min(maxOmega, absOmega + SPIN_BOOST_ACCEL_OMEGA * (1.0 + 0.5 * nextCharge))
			: absOmega * SPIN_DECAY_MULT;
		float nextFlow = boosting ? Math.min(MAX_OVERFLOW_SPIN, flow + 0.065f) : flow;
		double nextOmega = sign * absOmega;
		out3[0] = wrapRadians(theta + nextOmega);
		out3[1] = nextOmega;
		out3[2] = nextFlow;
	}

	/** Pure slingshot ejection with whip charge bonus, wide {@code ±68°} frontal aim blend, and optional jump pop. */
	public static void computeEjectionVelocity(
		double theta, double omega, double radius, float whipCharge,
		double lookX, double lookZ, boolean jumpPop, double[] outVxVyVz
	) {
		double speed = Math.abs(omega) * radius * (SLINGSHOT_BASE_MULT + SLINGSHOT_CHARGE_BONUS * whipCharge);
		double sign = omega >= 0.0 ? 1.0 : -1.0;
		double tx = -Math.sin(theta) * sign, tz = Math.cos(theta) * sign;
		double lookLen = Math.hypot(lookX, lookZ);
		if (lookLen > 1.0e-5) {
			double lx = lookX / lookLen, lz = lookZ / lookLen;
			double dot = tx * lx + tz * lz;
			if (dot > -0.20) {
				double clamped = Mth.clamp(Math.atan2(tx * lz - tz * lx, dot), -MAX_EJECT_AIM_BLEND_RAD, MAX_EJECT_AIM_BLEND_RAD);
				double c = Math.cos(clamped), s = Math.sin(clamped);
				double ex = tx * c - tz * s;
				tz = tx * s + tz * c;
				tx = ex;
			}
		}
		outVxVyVz[0] = tx * speed;
		outVxVyVz[1] = jumpPop ? (0.16 + 0.11 * whipCharge) : 0.05;
		outVxVyVz[2] = tz * speed;
	}

	/** Legacy 2D overload writing {@code [vx, vz]} into {@code outVxVz}. */
	public static void computeEjectionVelocity(
		double theta, double omega, double radius, double lookX, double lookZ, double[] outVxVz
	) {
		double speed = Math.abs(omega) * radius * SLINGSHOT_BASE_MULT;
		double sign = omega >= 0.0 ? 1.0 : -1.0;
		double tx = -Math.sin(theta) * sign, tz = Math.cos(theta) * sign;
		double lookLen = Math.hypot(lookX, lookZ);
		if (lookLen > 1.0e-5) {
			double lx = lookX / lookLen, lz = lookZ / lookLen;
			double dot = tx * lx + tz * lz;
			if (dot > -0.20) {
				double clamped = Mth.clamp(Math.atan2(tx * lz - tz * lx, dot), -MAX_EJECT_AIM_BLEND_RAD, MAX_EJECT_AIM_BLEND_RAD);
				double c = Math.cos(clamped), s = Math.sin(clamped);
				double ex = tx * c - tz * s;
				tz = tx * s + tz * c;
				tx = ex;
			}
		}
		outVxVz[0] = tx * speed;
		outVxVz[1] = tz * speed;
	}

	public static float computePoleFacingYaw(double px, double pz, double poleX, double poleZ) {
		return (float) Math.toDegrees(Math.atan2(-(poleX - px), poleZ - pz));
	}

	public static float computeSpinTangentYaw(double theta, double omega) {
		double sign = omega >= 0.0 ? 1.0 : -1.0;
		return (float) Math.toDegrees(Math.atan2(Math.sin(theta) * sign, Math.cos(theta) * sign));
	}

	/** Attempts to grab a nearby axial pole into {@code POLE_SPIN} or {@code POLE_HOLD}. */
	public static boolean tryGrabPole(Player player, ParkourState state, double hintVelX, double hintVelZ, boolean allowSpin) {
		BarPoleState bar = state.bar;
		if (FlowMotor.isBypassed(player) || bar.poleCooldownTicks > 0 || bar.isAnyActive()
			|| state.cat.state != CatState.NONE || state.slide.active || state.rollUnder.rollActive) {
			return false;
		}
		PoleProbe.Result res = state.poleProbeResult;
		boolean airborneAboveGround = !player.onGround() && state.coyoteTicks <= 0;
		if (!PoleProbe.probe(player.level(), player.getX(), player.getY(), player.getZ(), player.getBbHeight(), airborneAboveGround, res)) {
			return false;
		}
		double relX = player.getX() - res.poleX, relZ = player.getZ() - res.poleZ;
		Vec3 dm = player.getDeltaMovement();
		double vx = dm.x, vz = dm.z;
		if (Math.hypot(hintVelX, hintVelZ) > Math.hypot(vx, vz)) {
			vx = Mth.clamp(hintVelX, -0.75, 0.75);
			vz = Mth.clamp(hintVelZ, -0.75, 0.75);
		}
		double speedBps = Math.max(state.currentHorizontalSpeed, (float) (Math.hypot(vx, vz) * 20.0));

		bar.poleBlockX = res.blockX;
		bar.poleBlockZ = res.blockZ;
		bar.poleX = res.poleX;
		bar.poleZ = res.poleZ;
		bar.poleTopY = res.topY;
		bar.poleBottomY = res.bottomY;
		bar.orbitTheta = Math.atan2(relZ, relX);
		bar.spinTicks = 0;
		bar.whipCharge = 0.0f;
		bar.dynamicOrbitRadius = ORBIT_RADIUS;
		bar.firemanSliding = false;
		bar.firemanSlideDist = 0.0;
		bar.lastFiremanSoundDist = 0.0;
		bar.climbInput = 0.0f;
		bar.holdTurnInput = 0.0f;
		bar.holdAngularVel = 0.0;
		bar.requireSpaceRelease = true;
		if (state.wallRun.active) {
			WallRunAction.stopWallRun(player, state);
		}
		state.wallRun.resetAirborneHistory();
		player.fallDistance = 0.0f;

		if (allowSpin && canEnterPoleSpin(res.orbitalClearance, res.dist, speedBps, relX, relZ, vx, vz)) {
			float yawRad = player.getYRot() * Mth.DEG_TO_RAD;
			double lookX = -Mth.sin(yawRad);
			double lookZ = Mth.cos(yawRad);
			double omega = computeInitialOmega(relX, relZ, vx, vz, lookX, lookZ, ORBIT_RADIUS);
			if (Math.abs(omega) >= MIN_OMEGA_RAD_PER_TICK) {
				bar.poleSpinActive = true;
				state.dive.clearCommitment();
				bar.poleHoldActive = false;
				bar.orbitOmega = omega;
				bar.dynamicOrbitRadius = 0.46;
				bar.spinBoostInput = true;
				state.activeMode = ParkourMode.POLE_SPIN;
				state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 12);
				state.maneuverSyncDirty = true;
				return true;
			}
		}

		bar.poleSpinActive = false;
		bar.poleHoldActive = true;
		state.dive.clearCommitment();
		bar.orbitOmega = 0.0;
		state.activeMode = ParkourMode.POLE_HOLD;
		state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 10);
		state.maneuverSyncDirty = true;
		return true;
	}

	public static void beforeTravelInAir(Player player, ParkourState state) {
		BarPoleState bar = state.bar;
		if (!bar.poleSpinActive && !bar.poleHoldActive) {
			return;
		}
		if (FlowMotor.isBypassed(player)) {
			stopPole(player, state);
			return;
		}
		state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 8);
		player.fallDistance = 0.0f;

		int checkY = Mth.floor(Mth.clamp(player.getY() + 0.85, bar.poleBottomY, bar.poleTopY - 0.1));
		state.poleProbeResult.mpos.set(bar.poleBlockX, checkY, bar.poleBlockZ);
		if (!PoleProbe.isPoleColumnSegment(player.level(), state.poleProbeResult.mpos, state.poleProbeResult.scratchPos)) {
			stopPole(player, state);
			return;
		}

		if (bar.poleSpinActive) {
			bar.spinTicks++;
			double[] out4 = state.poleProbeResult.scratchOrbit4;
			stepOrbitKinematics(bar.orbitTheta, bar.orbitOmega, bar.spinBoostInput, state.flow, bar.whipCharge, out4);
			bar.orbitTheta = out4[0];
			bar.orbitOmega = out4[1];
			state.flow = (float) out4[2];
			bar.whipCharge = (float) out4[3];
			bar.dynamicOrbitRadius = Mth.lerp(0.20, bar.dynamicOrbitRadius, Mth.lerp(bar.whipCharge, 0.48, 0.64));
			if (Math.abs(bar.orbitOmega) < MIN_OMEGA_RAD_PER_TICK) {
				bar.poleSpinActive = false;
				bar.poleHoldActive = true;
				state.dive.clearCommitment();
				bar.orbitOmega = 0.0;
				bar.whipCharge = 0.0f;
				bar.dynamicOrbitRadius = ORBIT_RADIUS;
				state.activeMode = ParkourMode.POLE_HOLD;
				state.maneuverSyncDirty = true;
				return;
			}
			double targetX = bar.poleX + Math.cos(bar.orbitTheta) * bar.dynamicOrbitRadius;
			double targetZ = bar.poleZ + Math.sin(bar.orbitTheta) * bar.dynamicOrbitRadius;
			player.setDeltaMovement(targetX - player.getX(), Mth.clamp(player.getDeltaMovement().y * 0.25, -0.06, 0.06), targetZ - player.getZ());
			FlowMotor.preserveSprint(player);
			return;
		}

		if (bar.climbInput <= 0.1f) {
			double maxRate = (bar.firemanSliding || bar.climbInput < -0.1f) ? 0.135 : 0.095;
			bar.holdAngularVel = Mth.lerp(0.38, bar.holdAngularVel, Mth.clamp(bar.holdTurnInput, -1.0f, 1.0f) * maxRate);
			if (Math.abs(bar.holdAngularVel) > 1.0e-4) {
				double nextTheta = wrapRadians(bar.orbitTheta + bar.holdAngularVel);
				if (canOccupyHoldAngle(
					player.level(), bar.poleBlockX, bar.poleBlockZ, bar.poleX, bar.poleZ,
					nextTheta, player.getY(), player.getBbHeight(), state.poleProbeResult.mpos
				)) {
					bar.orbitTheta = nextTheta;
				} else {
					bar.holdAngularVel = 0.0;
				}
			}
		} else {
			bar.holdAngularVel *= 0.45;
		}

		float facePoleYaw = (float) (Mth.atan2(-(bar.poleX - player.getX()), bar.poleZ - player.getZ()) * Mth.RAD_TO_DEG);
		player.setYBodyRot(Mth.rotLerp(0.45f, player.yBodyRot, facePoleYaw));

		double targetX = bar.poleX + Math.cos(bar.orbitTheta) * HOLD_RADIUS;
		double targetZ = bar.poleZ + Math.sin(bar.orbitTheta) * HOLD_RADIUS;
		double dx = Mth.clamp((targetX - player.getX()) * 0.65, -0.22, 0.22);
		double dz = Mth.clamp((targetZ - player.getZ()) * 0.65, -0.22, 0.22);
		double vy = 0.0;
		if (bar.firemanSliding) {
			double floorY = findFloorYBelow(player.level(), state.poleProbeResult.mpos, player.getX(), player.getY(), player.getZ());
			double distToFloor = Double.isNaN(floorY) ? Double.POSITIVE_INFINITY : (player.getY() - floorY);
			if (distToFloor <= FIREMAN_SLIDE_STOP_CLEARANCE) {
				player.setDeltaMovement(0.0, Math.min(0.0, floorY - player.getY()), 0.0);
				if (bar.firemanSlideDist > 0.35) {
					state.lastStepUpDeltaY = 0.24f;
					state.stepUpEventPending = true;
				}
				stopPole(player, state);
				return;
			}
			double maxStepDown = Math.max(0.0, distToFloor - 0.05);
			vy = -Math.min(FIREMAN_SLIDE_BPT, maxStepDown);
			bar.firemanSlideDist += -vy;
		} else if (bar.climbInput > 0.1f && player.getY() < bar.poleTopY - 0.85) {
			vy = Math.min(CLIMB_UP_BPT, (bar.poleTopY - 0.85) - player.getY());
		} else if (bar.climbInput < -0.1f) {
			double floorY = findFloorYBelow(player.level(), state.poleProbeResult.mpos, player.getX(), player.getY(), player.getZ());
			double distToFloor = Double.isNaN(floorY) ? Double.POSITIVE_INFINITY : (player.getY() - floorY);
			if (distToFloor <= FIREMAN_SLIDE_STOP_CLEARANCE) {
				player.setDeltaMovement(0.0, Math.min(0.0, floorY - player.getY()), 0.0);
				stopPole(player, state);
				return;
			}
			double maxStepDown = Math.max(0.0, distToFloor - 0.05);
			vy = -Math.min(CLIMB_DOWN_BPT, maxStepDown);
		}
		player.setDeltaMovement(dx, vy, dz);
	}

	/** Direct seamless transition from {@code POLE_HOLD} top junction to overhead {@code CEILING_GRIP}. */
	public static boolean tryTransitionToCeiling(Player player, ParkourState state, double moveWorldX, double moveWorldZ) {
		BarPoleState bar = state.bar;
		if (!bar.poleHoldActive || FlowMotor.isBypassed(player)) {
			return false;
		}
		if (player.getY() + 1.85 < bar.poleTopY - 0.45) {
			return false;
		}
		if (bar.climbInput <= 0.1f && (moveWorldX * moveWorldX + moveWorldZ * moveWorldZ) <= 0.04) {
			return false;
		}
		int topBy = Mth.floor(bar.poleTopY - 0.05);
		double dirX = moveWorldX;
		double dirZ = moveWorldZ;
		if (dirX * dirX + dirZ * dirZ <= 0.01) {
			float yawRad = player.getYRot() * Mth.DEG_TO_RAD;
			dirX = -Mth.sin(yawRad);
			dirZ = Mth.cos(yawRad);
		}
		CeilingGripProbe.Result res = state.ceilingProbeResult;
		if (!CeilingGripProbe.probeFromPoleJunction(player.level(), bar.poleBlockX, topBy, bar.poleBlockZ, dirX, dirZ, res)) {
			return false;
		}
		bar.poleHoldActive = false;
		bar.poleSpinActive = false;
		bar.firemanSliding = false;
		bar.orbitOmega = 0.0;
		bar.climbInput = 0.0f;
		bar.holdTurnInput = 0.0f;
		bar.holdAngularVel = 0.0;
		bar.spinBoostInput = false;
		bar.whipCharge = 0.0f;
		bar.dynamicOrbitRadius = ORBIT_RADIUS;
		bar.ceilingCooldownTicks = 0;
		bar.requireSpaceRelease = false;
		CeilingGripAction.enterFromPole(player, state, res);
		return true;
	}

	private static double findFloorYBelow(Level level, BlockPos.MutableBlockPos mpos, double wx, double feetY, double wz) {
		int bx = Mth.floor(wx);
		int bz = Mth.floor(wz);
		double lx = wx - bx;
		double lz = wz - bz;
		int startY = Mth.floor(feetY + 0.05);
		int endY = Mth.floor(feetY - 1.25);
		for (int by = startY; by >= endY; by--) {
			mpos.set(bx, by, bz);
			BlockState st = level.getBlockState(mpos);
			if (st.isAir()) {
				continue;
			}
			VoxelShape shape = st.getCollisionShape(level, mpos);
			if (shape.isEmpty()) {
				continue;
			}
			double localTop = shape.max(Direction.Axis.Y, lz, lx);
			if (localTop != Double.NEGATIVE_INFINITY) {
				double worldTop = by + localTop;
				if (worldTop <= feetY + 0.08) {
					return worldTop;
				}
			}
		}
		return Double.NaN;
	}

	public static void afterTravelInAir(Player player, ParkourState state) {
		BarPoleState bar = state.bar;
		if (!bar.poleSpinActive && !bar.poleHoldActive) {
			return;
		}
		player.fallDistance = 0.0f;
		if (bar.poleHoldActive && bar.firemanSliding && player.onGround()) {
			player.setDeltaMovement(0.0, 0.0, 0.0);
			if (bar.firemanSlideDist > 0.35) {
				state.lastStepUpDeltaY = 0.24f;
				state.stepUpEventPending = true;
			}
			stopPole(player, state);
		} else if (bar.poleSpinActive && player.horizontalCollision) {
			bar.poleSpinActive = false;
			bar.poleHoldActive = true;
		state.dive.clearCommitment();
			bar.orbitOmega = 0.0;
			state.activeMode = ParkourMode.POLE_HOLD;
			state.maneuverSyncDirty = true;
		}
	}

	public static boolean ejectOrJump(Player player, ParkourState state, double lookX, double lookZ) {
		return ejectOrJump(player, state, lookX, lookZ, true);
	}

	public static boolean ejectOrJump(Player player, ParkourState state, double lookX, double lookZ, boolean jumpPop) {
		BarPoleState bar = state.bar;
		if (bar.poleSpinActive) {
			computeEjectionVelocity(
				bar.orbitTheta, bar.orbitOmega, bar.dynamicOrbitRadius, bar.whipCharge,
				lookX, lookZ, jumpPop, state.scratchVel3
			);
			double ejectVx = state.scratchVel3[0];
			double ejectVz = state.scratchVel3[2];
			player.setDeltaMovement(ejectVx, state.scratchVel3[1], ejectVz);
			player.fallDistance = 0.0f;
			FlowMotor.preserveSprint(player);
			bar.poleSpinEjectEventPending = true;
			stopPole(player, state);
			bar.poleSlingshotCarryTicks = 18;
			bar.poleSlingshotHorizBpt = Math.hypot(ejectVx, ejectVz);
			state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 12);
			return true;
		}
		if (bar.poleHoldActive) {
			ParkourMath2D.normalizeOrDefault(lookX, lookZ, Math.cos(bar.orbitTheta), Math.sin(bar.orbitTheta), state.scratchVel3);
			player.setDeltaMovement(state.scratchVel3[0] * 0.34, 0.46, state.scratchVel3[1] * 0.34);
			player.fallDistance = 0.0f;
			state.flow = Math.min(Math.max(1.0f, state.flow), state.flow + 0.10f);
			FlowMotor.preserveSprint(player);
			stopPole(player, state);
			state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 10);
			return true;
		}
		return false;
	}

	/** Applies cross-cooldowns and Space-release gating when exiting {@code POLE_SPIN}/{@code POLE_HOLD}. */
	public static void applyExitCooldowns(BarPoleState bar) {
		bar.poleCooldownTicks = Math.max(bar.poleCooldownTicks, POLE_EXIT_COOLDOWN_TICKS);
		bar.ceilingCooldownTicks = Math.max(bar.ceilingCooldownTicks, POLE_EXIT_CEILING_COOLDOWN_TICKS);
		bar.requireSpaceRelease = true;
	}

	public static void stopPole(Player player, ParkourState state) {
		BarPoleState bar = state.bar;
		bar.poleSpinActive = false;
		bar.poleHoldActive = false;
		bar.firemanSliding = false;
		bar.orbitOmega = 0.0;
		bar.whipCharge = 0.0f;
		bar.dynamicOrbitRadius = ORBIT_RADIUS;
		bar.climbInput = 0.0f;
		bar.holdTurnInput = 0.0f;
		bar.holdAngularVel = 0.0;
		bar.spinBoostInput = false;
		applyExitCooldowns(bar);
		if (state.activeMode == ParkourMode.POLE_SPIN || state.activeMode == ParkourMode.POLE_HOLD) {
			state.activeMode = ParkourMode.NONE;
		}
		state.maneuverSyncDirty = true;
	}

	/** Checks if a 0.50 x bodyHeight x 0.50 box at HOLD_RADIUS around the pole is clear of solid blocks. */
	public static boolean canOccupyHoldAngle(
		Level level, int poleBlockX, int poleBlockZ, double poleX, double poleZ,
		double theta, double bodyBottomY, double bodyHeight, BlockPos.MutableBlockPos mpos
	) {
		double cx = poleX + Math.cos(theta) * HOLD_RADIUS;
		double cz = poleZ + Math.sin(theta) * HOLD_RADIUS;
		double bMinX = cx - 0.25, bMaxX = cx + 0.25;
		double bMinZ = cz - 0.25, bMaxZ = cz + 0.25;
		double minY = bodyBottomY + 0.10, maxY = bodyBottomY + Math.max(0.60, bodyHeight) - 0.05;
		int yStart = Mth.floor(minY), yEnd = Mth.floor(maxY);

		for (int bx = Mth.floor(bMinX); bx <= Mth.floor(bMaxX); bx++) {
			for (int bz = Mth.floor(bMinZ); bz <= Mth.floor(bMaxZ); bz++) {
				if (bx == poleBlockX && bz == poleBlockZ) {
					continue;
				}
				for (int by = yStart; by <= yEnd; by++) {
					mpos.set(bx, by, bz);
					VoxelShape s = level.getBlockState(mpos).getCollisionShape(level, mpos);
					if (!s.isEmpty()
						&& bx + s.max(Direction.Axis.X) > bMinX && bx + s.min(Direction.Axis.X) < bMaxX
						&& by + s.max(Direction.Axis.Y) > minY && by + s.min(Direction.Axis.Y) < maxY
						&& bz + s.max(Direction.Axis.Z) > bMinZ && bz + s.min(Direction.Axis.Z) < bMaxZ) {
						return false;
					}
				}
			}
		}
		return true;
	}

	private static double wrapRadians(double a) {
		while (a > Math.PI) a -= Math.PI * 2.0;
		while (a < -Math.PI) a += Math.PI * 2.0;
		return a;
	}
}
