package dev.ludoista.hydrostat.client.physics.choreography;

import dev.ludoista.hydrostat.client.physics.math.HydrostatMath;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.equine.AbstractHorse;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseRailBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.RailShape;

/**
 * Zero-allocation mounted vehicle &amp; animal kinematics solver:
 * minecart rail-axis yaw resolution, phase-locked boat rowing torques,
 * horse/generic mount inertia, and enclosed vs. straddle seating leg offsets.
 */
public final class MountVehicleSolver {
	private static final float DEG_TO_RAD = Mth.PI / 180.0f;

	private final BlockPos.MutableBlockPos scratchBlockPos = new BlockPos.MutableBlockPos();

	private float mountRidePhase = 0.0f;
	private float mountMinecartYawDeg = 0.0f;
	private boolean hasMinecartYaw;
	private float prevMountVelFwd = 0.0f;
	private float cartBrakeImpulseCooldown = 0.0f;

	private float boatRowRightBlend = 0.0f;
	private float boatRowLeftBlend = 0.0f;
	private float boatLastSweepR = 0.0f;
	private float boatLastDipR = 0.0f;
	private float boatLastSweepL = 0.0f;
	private float boatLastDipL = 0.0f;

	// Direct phase-locked boat rowing outputs read by HydrostatEntityState#bakeDeltas
	public float boatRowTorsoPitch = 0.0f;
	public float boatRowTorsoYaw = 0.0f;
	public float boatRowRightArmXRot = 0.0f;
	public float boatRowRightArmYRot = 0.0f;
	public float boatRowRightArmZRot = 0.0f;
	public float boatRowRightArmZOff = 0.0f;
	public float boatRowLeftArmXRot = 0.0f;
	public float boatRowLeftArmYRot = 0.0f;
	public float boatRowLeftArmZRot = 0.0f;
	public float boatRowLeftArmZOff = 0.0f;

	// Scratch outputs from evaluateMountedKinematics (zero allocation)
	public float outTorsoPitch;
	public float outTorsoRoll;
	public float outTorsoYaw;
	public float outHeadPitch;
	public float outArmPitch;
	public float outArmRoll;
	public float outSquashExtra;
	public float outRightArmX;
	public float outLeftArmX;
	public float outRightArmY;
	public float outLeftArmY;
	public float outRightArmZ;
	public float outLeftArmZ;
	public float outRightArmZOff;
	public float outLeftArmZOff;
	public float outCtxTorsoZOffAdd;
	public float outCtxTorsoYOffAdd;
	public boolean outCartBrakeJolt;
	public float outCartBrakeJoltSign;
	public float outCartBrakeJoltStrength;

	public float outRightLegXOffAdd;
	public float outLeftLegXOffAdd;
	public float outRightLegYOffAdd;
	public float outLeftLegYOffAdd;
	public float outRightLegZOffAdd;
	public float outLeftLegZOffAdd;
	public float outRightLegXRotAdd;
	public float outLeftLegXRotAdd;
	public float outRightLegYRotAdd;
	public float outLeftLegYRotAdd;
	public float outRightLegZRotAdd;
	public float outLeftLegZRotAdd;

	public void reset(float bodyRotDeg) {
		this.mountRidePhase = 0.0f;
		this.mountMinecartYawDeg = bodyRotDeg;
		this.hasMinecartYaw = false;
		this.prevMountVelFwd = 0.0f;
		this.cartBrakeImpulseCooldown = 0.0f;
		this.boatRowRightBlend = 0.0f;
		this.boatRowLeftBlend = 0.0f;
		this.boatRowTorsoPitch = 0.0f;
		this.boatRowTorsoYaw = 0.0f;
		this.boatRowRightArmXRot = 0.0f;
		this.boatRowRightArmYRot = 0.0f;
		this.boatRowRightArmZRot = 0.0f;
		this.boatRowRightArmZOff = 0.0f;
		this.boatRowLeftArmXRot = 0.0f;
		this.boatRowLeftArmYRot = 0.0f;
		this.boatRowLeftArmZRot = 0.0f;
		this.boatRowLeftArmZOff = 0.0f;
	}

	public void clearMinecartYaw() {
		this.hasMinecartYaw = false;
	}

	public float resolveVehicleYawDeg(
		Level level,
		Entity vehicle,
		float bodyRotDeg,
		float lookYawOffsetDeg,
		float filteredVelX,
		float filteredVelZ,
		float horizSpeed,
		float dt
	) {
		if (vehicle instanceof LivingEntity livingMount) {
			return livingMount.yBodyRot;
		}
		if (vehicle instanceof AbstractMinecart minecart) {
			// Determine the exact rail axis even for a freshly-placed stationary minecart (whose yRot defaults to 0):
			// probe the BaseRailBlock shape under the cart first, fall back to travel velocity or yRot + 90 deg,
			// lock to exact forward or exact opposite on mount, and keep strict persistence when stopped/off-rail!
			if (!this.hasMinecartYaw) {
				float cartAxisYaw = resolveMinecartAxisYaw(level, minecart, filteredVelX, filteredVelZ, horizSpeed);
				float playerLookYaw = bodyRotDeg + lookYawOffsetDeg;
				float dFwd = Math.abs(Mth.wrapDegrees(playerLookYaw - cartAxisYaw));
				float dBack = Math.abs(Mth.wrapDegrees(playerLookYaw - (cartAxisYaw + 180.0f)));
				this.mountMinecartYawDeg = Mth.wrapDegrees(dBack < dFwd ? (cartAxisYaw + 180.0f) : cartAxisYaw);
				this.hasMinecartYaw = true;
			} else if (horizSpeed > 0.35f) {
				float travelYaw = (float) Math.toDegrees(Math.atan2(-filteredVelX, filteredVelZ));
				float candA = Mth.wrapDegrees(travelYaw);
				float candB = Mth.wrapDegrees(travelYaw + 180.0f);
				float chosen = Math.abs(Mth.wrapDegrees(candA - this.mountMinecartYawDeg))
					<= Math.abs(Mth.wrapDegrees(candB - this.mountMinecartYawDeg)) ? candA : candB;
				float diff = Mth.wrapDegrees(chosen - this.mountMinecartYawDeg);
				this.mountMinecartYawDeg = Mth.wrapDegrees(this.mountMinecartYawDeg + diff * clamp(dt * 14.0f, 0.0f, 1.0f));
			}
			return this.mountMinecartYawDeg;
		}
		return vehicle.getYRot();
	}

	public float resolveMinecartAxisYaw(
		Level level,
		AbstractMinecart minecart,
		float filteredVelX,
		float filteredVelZ,
		float horizSpeed
	) {
		if (horizSpeed > 0.35f) {
			return (float) Math.toDegrees(Math.atan2(-filteredVelX, filteredVelZ));
		}
		if (level != null) {
			int bx = Mth.floor(minecart.getX());
			int by = Mth.floor(minecart.getY());
			int bz = Mth.floor(minecart.getZ());
			BlockState railState = level.getBlockState(this.scratchBlockPos.set(bx, by, bz));
			if (!(railState.getBlock() instanceof BaseRailBlock)) {
				railState = level.getBlockState(this.scratchBlockPos.set(bx, by - 1, bz));
			}
			if (railState.getBlock() instanceof BaseRailBlock railBlock) {
				RailShape shape = railState.getValue(railBlock.getShapeProperty());
				return switch (shape) {
					case NORTH_SOUTH, ASCENDING_NORTH, ASCENDING_SOUTH -> 0.0f;
					case EAST_WEST, ASCENDING_EAST, ASCENDING_WEST -> 90.0f;
					case NORTH_EAST, SOUTH_WEST -> 45.0f;
					case NORTH_WEST, SOUTH_EAST -> 135.0f;
				};
			}
		}
		return Mth.wrapDegrees(minecart.getYRot() + 90.0f);
	}

	public void decayBoatRowingIfNotBoat(boolean isMounted, Entity vehicle, float dt) {
		if (!(isMounted && vehicle instanceof AbstractBoat)) {
			this.boatRowRightBlend = HydrostatMath.expApproachSnapZero(this.boatRowRightBlend, 0.0f, 12.0f, dt, 0.004f);
			this.boatRowLeftBlend = HydrostatMath.expApproachSnapZero(this.boatRowLeftBlend, 0.0f, 12.0f, dt, 0.004f);
			this.boatRowTorsoPitch = HydrostatMath.expApproachSnapZero(this.boatRowTorsoPitch, 0.0f, 12.0f, dt, 0.002f);
			this.boatRowTorsoYaw = HydrostatMath.expApproachSnapZero(this.boatRowTorsoYaw, 0.0f, 12.0f, dt, 0.002f);
		}
	}

	public void evaluateMountedKinematics(
		Entity vehicle,
		boolean wasMounted,
		boolean vehicleOnGround,
		float mb,
		float poseWeight,
		float bodyRotDeg,
		float climbBodyYawDeltaDeg,
		float mountLookAwayDeg,
		float filteredVelX,
		float filteredVelY,
		float filteredVelZ,
		float horizSpeed,
		float accX,
		float accY,
		float accZ,
		float yawRateRad,
		float accelScale,
		float turnScale,
		float armScale,
		float g,
		float idleBreathPitch,
		float spineFollowPitch,
		float spineFollowYaw,
		float rightFreeWeight,
		float leftFreeWeight,
		float simTime,
		float partialTick,
		float dt
	) {
		this.outCtxTorsoZOffAdd = 0.0f;
		this.outCtxTorsoYOffAdd = 0.0f;
		this.outCartBrakeJolt = false;
		this.outCartBrakeJoltSign = 0.0f;
		this.outCartBrakeJoltStrength = 0.0f;
		this.outRightLegXOffAdd = 0.0f;
		this.outLeftLegXOffAdd = 0.0f;
		this.outRightLegYOffAdd = 0.0f;
		this.outLeftLegYOffAdd = 0.0f;
		this.outRightLegZOffAdd = 0.0f;
		this.outLeftLegZOffAdd = 0.0f;
		this.outRightLegXRotAdd = 0.0f;
		this.outLeftLegXRotAdd = 0.0f;
		this.outRightLegYRotAdd = 0.0f;
		this.outLeftLegYRotAdd = 0.0f;
		this.outRightLegZRotAdd = 0.0f;
		this.outLeftLegZRotAdd = 0.0f;

		this.mountRidePhase += dt * (3.2f + clamp(horizSpeed * 0.95f, 0.0f, 9.5f));

		// Project vehicle acceleration into the mount-locked body frame (not Vanilla's spinning camera bodyRot)
		float mountYawRad = (bodyRotDeg + climbBodyYawDeltaDeg) * DEG_TO_RAD;
		float mountFwdX = -Mth.sin(mountYawRad);
		float mountFwdZ = Mth.cos(mountYawRad);
		float mountRightX = -Mth.cos(mountYawRad);
		float mountRightZ = -Mth.sin(mountYawRad);
		float mountAccFwd = accX * mountFwdX + accZ * mountFwdZ;
		float mountAccRight = accX * mountRightX + accZ * mountRightZ;

		float mountLookBackRight = HydrostatMath.smoothstep(72.0f, 132.0f, mountLookAwayDeg) * mb;
		float mountLookBackLeft = HydrostatMath.smoothstep(72.0f, 132.0f, -mountLookAwayDeg) * mb;

		// True passenger inertia: forward acceleration pushes torso back (-xRot), braking pitches torso forward (+xRot)
		float mountAccelPitch = clamp(-mountAccFwd * 0.018f, -0.24f, 0.26f) * accelScale;
		float mountVertPitch = clamp(-filteredVelY * 0.016f - accY * 0.005f, -0.18f, 0.20f) * accelScale;
		float mountTurnRoll = clamp(-yawRateRad * 0.068f - mountAccRight * 0.018f, -0.32f, 0.32f) * turnScale;
		float mountTurnYaw = clamp(-yawRateRad * 0.036f, -0.22f, 0.22f) * turnScale;
		float lookBackTwistYaw = (mountLookBackRight - mountLookBackLeft) * 0.46f * g;

		float mountTorsoPitch = mountAccelPitch + mountVertPitch + idleBreathPitch + spineFollowPitch;
		float mountTorsoRoll = mountTurnRoll;
		float mountTorsoYaw = mountTurnYaw + lookBackTwistYaw + spineFollowYaw * (1.0f - Math.max(mountLookBackRight, mountLookBackLeft));
		float mountArmPitch = clamp(-mountAccFwd * 0.014f, -0.18f, 0.22f) * armScale;
		float mountArmRoll = clamp(Math.abs(yawRateRad) * 0.025f, 0.0f, 0.18f) * armScale;
		float mountRightArmX = 0.0f;
		float mountLeftArmX = 0.0f;
		float mountRightArmY = 0.0f;
		float mountLeftArmY = 0.0f;
		float mountRightArmZ = 0.04f;
		float mountLeftArmZ = -0.04f;
		float mountRightArmZOff = 0.0f;
		float mountLeftArmZOff = 0.0f;
		float mountSquashExtra = 0.0f;

		if (vehicle instanceof AbstractBoat boat) {
			boolean padL = boat.getPaddleState(AbstractBoat.PADDLE_LEFT);
			boolean padR = boat.getPaddleState(AbstractBoat.PADDLE_RIGHT);
			float targetRowL = (padL ? 1.0f : 0.0f) * mb;
			float targetRowR = (padR ? 1.0f : 0.0f) * mb;
			this.boatRowLeftBlend += (targetRowL - this.boatRowLeftBlend) * clamp(dt * (padL ? 8.5f : 7.0f), 0.0f, 1.0f);
			this.boatRowRightBlend += (targetRowR - this.boatRowRightBlend) * clamp(dt * (padR ? 8.5f : 7.0f), 0.0f, 1.0f);
			if (!padL && this.boatRowLeftBlend < 0.004f) {
				this.boatRowLeftBlend = 0.0f;
			}
			if (!padR && this.boatRowRightBlend < 0.004f) {
				this.boatRowRightBlend = 0.0f;
			}

			// Exact zero-lag phase directly from AbstractBoat#getRowingTime(side, partialTick),
			// holding the last valid phase during fade-out so starting/stopping NEVER clicks!
			if (padL) {
				float timeL = boat.getRowingTime(AbstractBoat.PADDLE_LEFT, partialTick);
				this.boatLastSweepL = Mth.sin(-timeL + 1.0f);
				this.boatLastDipL = Mth.sin(-timeL);
			}
			if (padR) {
				float timeR = boat.getRowingTime(AbstractBoat.PADDLE_RIGHT, partialTick);
				this.boatLastSweepR = Mth.sin(-timeR + 1.0f);
				this.boatLastDipR = Mth.sin(-timeR);
			}

			float smoothR = HydrostatMath.smooth01(this.boatRowRightBlend);
			float smoothL = HydrostatMath.smooth01(this.boatRowLeftBlend);
			float bR = smoothR * rightFreeWeight * (1.0f - mountLookBackRight);
			float bL = smoothL * leftFreeWeight * (1.0f - mountLookBackLeft);

			// Direct phase-locked arm stroke (zero spring lag!) applied cleanly in bakeDeltas():
			// sweep = -1 (catch): arm reaches forward (-xRot, -zOff); sweep = +1 (drive): arm pulls back (+xRot, +zOff)
			this.boatRowRightArmXRot = (-0.06f + this.boatLastSweepR * 0.42f - this.boatLastDipR * 0.10f) * bR;
			this.boatRowRightArmYRot = (-0.10f + this.boatLastSweepR * 0.16f) * bR;
			this.boatRowRightArmZRot = (0.06f + this.boatLastDipR * 0.05f) * bR;
			this.boatRowRightArmZOff = (-0.25f + this.boatLastSweepR * 1.15f) * bR;

			this.boatRowLeftArmXRot = (-0.06f + this.boatLastSweepL * 0.42f - this.boatLastDipL * 0.10f) * bL;
			this.boatRowLeftArmYRot = (0.10f - this.boatLastSweepL * 0.16f) * bL;
			this.boatRowLeftArmZRot = (-0.06f - this.boatLastDipL * 0.05f) * bL;
			this.boatRowLeftArmZOff = (-0.25f + this.boatLastSweepL * 1.15f) * bL;

			// Biomechanical primary rowing power in the TORSO with smooth S-curve entry & exit (zero click!)
			float sumW = smoothL + smoothR;
			float activeRow = Math.max(smoothL, smoothR);
			float rowSweep = sumW > 1.0e-4f
				? ((this.boatLastSweepL * smoothL + this.boatLastSweepR * smoothR) / sumW)
				: 0.0f;
			float rowTwist = this.boatLastSweepL * smoothL - this.boatLastSweepR * smoothR;
			this.boatRowTorsoPitch = (0.08f - rowSweep * 0.30f) * activeRow * g;
			this.boatRowTorsoYaw = rowTwist * 0.24f * g;

			// Calm resting boat posture when not paddling
			mountRightArmZ = 0.08f * rightFreeWeight;
			mountLeftArmZ = -0.08f * leftFreeWeight;
			if (!padL && !padR) {
				float waveRoll = Mth.sin(simTime * 1.9f) * 0.026f * g;
				mountTorsoRoll += waveRoll;
			}
		} else if (vehicle instanceof AbstractHorse horse) {
			float standAnim = clamp(horse.getStandAnim(partialTick), 0.0f, 1.0f);
			float gallop = vehicleOnGround ? HydrostatMath.smoothstep(2.0f, 8.5f, horizSpeed) : 0.0f;
			float gallopWave = Mth.sin(this.mountRidePhase);
			// Athletic forward lean when galloping or rearing, plus rhythmic saddle posting
			mountTorsoPitch += (0.14f * gallop + gallopWave * 0.055f * gallop + standAnim * 0.34f) * g;
			mountSquashExtra = (gallopWave * 0.38f * gallop + standAnim * 0.55f) * g;
			mountRightArmX = (-0.10f * gallop - 0.24f * standAnim - gallopWave * 0.06f * gallop) * rightFreeWeight;
			mountLeftArmX = (-0.10f * gallop - 0.24f * standAnim - gallopWave * 0.06f * gallop) * leftFreeWeight;
			mountRightArmY = -0.16f * rightFreeWeight;
			mountLeftArmY = 0.16f * leftFreeWeight;
			mountRightArmZ = 0.08f * rightFreeWeight;
			mountLeftArmZ = -0.08f * leftFreeWeight;
		} else if (vehicle instanceof AbstractMinecart) {
			// Clean velocity-opposing inertial lean (no noisy 20-TPS accel wobble), plus spring-driven
			// braking / impact jolt when decelerating or hitting a stop abruptly.
			float mountVelFwd = filteredVelX * mountFwdX + filteredVelZ * mountFwdZ;
			float mountVelRight = filteredVelX * mountRightX + filteredVelZ * mountRightZ;

			this.cartBrakeImpulseCooldown = Math.max(0.0f, this.cartBrakeImpulseCooldown - dt);
			float dvFwd = mountVelFwd - this.prevMountVelFwd;
			float decelRate = dvFwd / dt;
			boolean isBrakingHard = wasMounted
				&& this.cartBrakeImpulseCooldown <= 0.0f
				&& Math.abs(this.prevMountVelFwd) > 1.8f
				&& (dvFwd * this.prevMountVelFwd) < 0.0f
				&& Math.abs(decelRate) > 8.5f;
			if (isBrakingHard && accelScale > 1.0e-4f) {
				this.outCartBrakeJolt = true;
				this.outCartBrakeJoltStrength = clamp((Math.abs(decelRate) - 6.0f) / 22.0f, 0.25f, 1.0f) * accelScale;
				this.outCartBrakeJoltSign = this.prevMountVelFwd > 0.0f ? 1.0f : -1.0f; // moving forward + brake -> pitch forward (+xRot)
				this.cartBrakeImpulseCooldown = 0.14f;
			}
			this.prevMountVelFwd = mountVelFwd;

			float velLeanPitch = clamp(-mountVelFwd * 0.026f, -0.24f, 0.24f) * accelScale;
			float velLeanRoll = clamp(-mountVelRight * 0.030f - yawRateRad * 0.055f, -0.28f, 0.28f) * turnScale;
			mountTorsoPitch = velLeanPitch + idleBreathPitch + spineFollowPitch;
			mountTorsoRoll = velLeanRoll;
			mountArmPitch = clamp(-mountVelFwd * 0.014f, -0.14f, 0.14f) * armScale;

			float dropExcite = HydrostatMath.smoothstep(2.2f, 8.0f, -filteredVelY) * g;
			mountRightArmX = (0.08f - 0.30f * dropExcite) * rightFreeWeight;
			mountLeftArmX = (0.08f - 0.30f * dropExcite) * leftFreeWeight;
			mountRightArmZ = (0.34f + 0.28f * dropExcite) * rightFreeWeight;
			mountLeftArmZ = (-0.34f - 0.28f * dropExcite) * leftFreeWeight;
			// Seat player slightly further back (+Z) and slightly higher (-Y) inside the minecart
			this.outCtxTorsoZOffAdd = 1.55f * mb;
			this.outCtxTorsoYOffAdd = -1.25f * mb;
		} else {
			// Generic rideables (camels, pigs, striders, happy ghasts, modded mounts)
			float stride = vehicleOnGround ? HydrostatMath.smoothstep(1.2f, 6.0f, horizSpeed) : 0.0f;
			float rideWave = Mth.sin(this.mountRidePhase);
			mountTorsoPitch += (0.09f * stride + rideWave * 0.04f * stride) * g;
			mountSquashExtra = rideWave * 0.25f * stride * g;
			mountRightArmY = -0.12f * rightFreeWeight;
			mountLeftArmY = 0.12f * leftFreeWeight;
		}

		// Looking far back over the shoulder: release & sweep the look-side arm naturally with the torso twist
		if (mountLookBackRight > 0.01f) {
			mountRightArmX = Mth.lerp(mountLookBackRight, mountRightArmX, 0.36f * rightFreeWeight);
			mountRightArmZ = Mth.lerp(mountLookBackRight, mountRightArmZ, 0.34f * rightFreeWeight);
			mountRightArmY = Mth.lerp(mountLookBackRight, mountRightArmY, 0.25f * rightFreeWeight);
			mountRightArmZOff = Mth.lerp(mountLookBackRight, mountRightArmZOff, 0.55f * rightFreeWeight);
		}
		if (mountLookBackLeft > 0.01f) {
			mountLeftArmX = Mth.lerp(mountLookBackLeft, mountLeftArmX, 0.36f * leftFreeWeight);
			mountLeftArmZ = Mth.lerp(mountLookBackLeft, mountLeftArmZ, -0.34f * leftFreeWeight);
			mountLeftArmY = Mth.lerp(mountLookBackLeft, mountLeftArmY, -0.25f * leftFreeWeight);
			mountLeftArmZOff = Mth.lerp(mountLookBackLeft, mountLeftArmZOff, 0.55f * leftFreeWeight);
		}

		this.outTorsoPitch = mountTorsoPitch;
		this.outTorsoRoll = mountTorsoRoll;
		this.outTorsoYaw = mountTorsoYaw;
		this.outHeadPitch = clamp(-mountTorsoPitch * 0.42f, -0.18f, 0.18f);
		this.outArmPitch = mountArmPitch;
		this.outArmRoll = mountArmRoll;
		this.outSquashExtra = mountSquashExtra;
		this.outRightArmX = mountRightArmX;
		this.outLeftArmX = mountLeftArmX;
		this.outRightArmY = mountRightArmY;
		this.outLeftArmY = mountLeftArmY;
		this.outRightArmZ = mountRightArmZ;
		this.outLeftArmZ = mountLeftArmZ;
		this.outRightArmZOff = mountRightArmZOff;
		this.outLeftArmZOff = mountLeftArmZOff;

		float mountLegW = mb * poseWeight;
		if (vehicle instanceof AbstractBoat || vehicle instanceof AbstractMinecart) {
			// Compact seated leg tuck inside enclosed vehicles (boats & minecarts):
			// pull legs inward & back so they sit neatly inside the hull/cart instead of poking out in a wide V
			float cartSeatExtraY = (vehicle instanceof AbstractMinecart) ? -1.25f : 0.0f;
			float cartSeatExtraZ = (vehicle instanceof AbstractMinecart) ? 1.55f : 0.0f;
			this.outRightLegXOffAdd = 0.55f * mountLegW;
			this.outLeftLegXOffAdd = -0.55f * mountLegW;
			this.outRightLegYOffAdd = (-1.05f + cartSeatExtraY) * mountLegW;
			this.outLeftLegYOffAdd = (-1.05f + cartSeatExtraY) * mountLegW;
			this.outRightLegZOffAdd = (1.45f + cartSeatExtraZ) * mountLegW;
			this.outLeftLegZOffAdd = (1.45f + cartSeatExtraZ) * mountLegW;
			this.outRightLegXRotAdd = 0.18f * mountLegW;
			this.outLeftLegXRotAdd = 0.18f * mountLegW;
			this.outRightLegYRotAdd = -0.25f * mountLegW;
			this.outLeftLegYRotAdd = 0.25f * mountLegW;
			this.outRightLegZRotAdd = -0.10f * mountLegW;
			this.outLeftLegZRotAdd = 0.10f * mountLegW;
		} else if (vehicle != null) {
			// Straddle mounts (horses, pigs, striders, camels, happy ghasts, etc.): splay legs OUTWARD
			// around the mount's actual body width so legs wrap outside its flanks instead of clipping inside.
			float bodyHalfPx = clamp(vehicle.getBbWidth() * 8.0f, 4.5f, 16.0f);
			float outShiftPx = clamp((bodyHalfPx - 4.0f) * 0.28f, 0.90f, 2.90f);
			float splayZRot = clamp((bodyHalfPx - 2.0f) * 0.072f, 0.36f, 0.80f);
			float wideFactor = HydrostatMath.smoothstep(10.0f, 16.0f, bodyHalfPx);
			// Vanilla sets leg.xRot = -1.4137 rad (~-81 deg horizontal forward); lower down along the flanks
			float legPitchDownDelta = Mth.lerp(wideFactor, 0.68f, 0.28f);

			this.outRightLegXOffAdd = -outShiftPx * mountLegW;
			this.outLeftLegXOffAdd = outShiftPx * mountLegW;
			this.outRightLegXRotAdd = legPitchDownDelta * mountLegW;
			this.outLeftLegXRotAdd = legPitchDownDelta * mountLegW;
			this.outRightLegZRotAdd = splayZRot * mountLegW;
			this.outLeftLegZRotAdd = -splayZRot * mountLegW;
			this.outRightLegYRotAdd = -0.14f * mountLegW;
			this.outLeftLegYRotAdd = 0.14f * mountLegW;
		}
	}

	private static float clamp(float value, float min, float max) {
		return HydrostatMath.clampFiniteZero(value, min, max);
	}
}
