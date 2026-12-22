package dev.ludoista.hydrostat.client.physics.parkour;

import dev.ludoista.hydrostat.client.physics.ClimbPoseHelper;
import dev.ludoista.hydrostat.client.physics.CriticallyDampedSpring;
import dev.ludoista.hydrostat.client.physics.GroundedGaitChoreographer;
import dev.ludoista.hydrostat.client.physics.HydrostatMath;
import dev.ludoista.hydrostat.client.physics.ParkourReactiveSolver;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Zero-allocation 3rd-person biomechanical choreographer for vertical poles ({@code POLE_SPIN},
 * {@code POLE_HOLD} / Fireman Slide) and overhead ceiling-grid traverse ({@code CEILING_GRIP}).
 * Reuses {@link ClimbPoseHelper#solveSphericalArmToHold} for all hand-to-pole and overhead-grip IK.
 */
public final class BarPoleChoreographer {
	public static final int MODE_NONE = 0;
	public static final int MODE_POLE_SPIN = 4;
	public static final int MODE_POLE_HOLD = 5;
	public static final int MODE_CEILING_GRIP = 6;
	public static final int FLAG_POLE_FIREMAN_SLIDE = 1 << 3;

	private static final float SHOULDER_SIDE_BLOCKS = 5.0f / 16.0f;
	private static final float SHOULDER_SIDE_PX = 5.0f;
	private static final float SHOULDER_Y_PX = 2.0f;
	private static final float HIP_SIDE_PX = 1.9f;
	private static final float HIP_Y_PX = 12.0f;
	private static final float SHOULDER_Y_OFFSET = 1.375f;
	private static final float POLE_STEP_DURATION_SEC = 0.15f;
	private static final float POLE_TURN_STEP_DURATION_SEC = 0.14f;
	private static final float CEILING_SWING_DURATION_SEC = 0.17f;
	private static final float HANDOFF_TRANSITION_DURATION_SEC = 0.12f;
	private static final double POLE_SHELL_RADIAL_OFFSET = 0.13;
	private static final double POLE_HAND_LATERAL_OFFSET = 0.08;
	private static final double POLE_HAND_THETA_OFFSET = 0.28;
	private static final float VANILLA_CROUCH_BODY_XROT = 0.50f;
	private static final float VANILLA_CROUCH_BODY_Y = 3.2f;
	private static final float VANILLA_CROUCH_HEAD_Y = 4.2f;
	private static final float VANILLA_CROUCH_LEG_Z = 4.0f;

	private int activeMode, prevMode, renderMode, lastAppliedMode, flags;
	private float paramA, paramB, dirX, dirZ, prevHorizVelX, prevHorizVelZ, lastDt;
	private double anchorX, anchorY, anchorZ;
	private boolean transitionTriggered;
	private boolean pendingHandoffTransition;

	// World-space hand-locking & spotting state for MODE_POLE_HOLD
	private double rHandWorldY, lHandWorldY;
	private double rHandTheta, lHandTheta;
	private byte steppingHand;
	private float stepU;
	private double stepFromY, stepToY;
	private byte turnSteppingHand;
	private float turnStepU;
	private double turnStepFromTheta, turnStepToTheta;
	private double prevHoldTheta;
	private boolean hasPrevHoldTheta;
	private float poleSmoothHeadYawRad;
	private boolean poleHeadYawInit;
	private boolean poleAnchorsInit;
	private double prevEx, prevEy, prevEz;
	private boolean hasPrevPos;

	// World-space hand-locking state for MODE_CEILING_GRIP
	private double rGripX, rGripY, rGripZ, lGripX, lGripY, lGripZ;
	private byte swingArm;
	private float swingU;
	private double swingFromX, swingFromY, swingFromZ, swingToX, swingToY, swingToZ;
	private boolean ceilingAnchorsInit;
	private double snapOutX, snapOutY, snapOutZ;
	private float simTime;
	private float lastPullSign = 1.0f;

	// 2-stage underdamped flight-style pendulum state for MODE_CEILING_GRIP
	private float chestSwingPitch, chestSwingPitchVel;
	private float chestSwingRoll, chestSwingRollVel;
	private float legFollowPitch, legFollowPitchVel;
	private float legFollowRoll, legFollowRollVel;
	private float prevCeilVx, prevCeilVz;
	private boolean hasPrevCeilVel;

	// Shared last 3D world-space hand positions for POLE_HOLD <-> CEILING_GRIP handoff
	private double lastRHandX, lastRHandY, lastRHandZ;
	private double lastLHandX, lastLHandY, lastLHandZ;
	private boolean hasLastHandPos;

	// Pre-allocated scratch for ZYX shoulder compensation, world probing & spotting
	private double shOutX, shOutY, shOutZ;
	private final BlockPos.MutableBlockPos blockScratch = new BlockPos.MutableBlockPos();
	private final ClimbPoseHelper.SpottingResult spottingOut = new ClimbPoseHelper.SpottingResult();

	private final CriticallyDampedSpring weightSpring = new CriticallyDampedSpring();
	private final ClimbPoseHelper.ArmIkResult armIk = new ClimbPoseHelper.ArmIkResult();

	public void submit(
		int modeOrdinal, int flags, float paramA, float paramB, float dirX, float dirZ,
		double anchorX, double anchorY, double anchorZ
	) {
		if (modeOrdinal == MODE_POLE_SPIN || modeOrdinal == MODE_POLE_HOLD || modeOrdinal == MODE_CEILING_GRIP) {
			this.activeMode = modeOrdinal;
			this.renderMode = modeOrdinal;
			this.flags = flags;
			this.paramA = Float.isFinite(paramA) ? paramA : 0.0f;
			this.paramB = Float.isFinite(paramB) ? paramB : 0.0f;
			this.dirX = Float.isFinite(dirX) ? dirX : 0.0f;
			this.dirZ = Float.isFinite(dirZ) ? dirZ : 0.0f;
			this.anchorX = Double.isFinite(anchorX) ? anchorX : 0.0;
			this.anchorY = Double.isFinite(anchorY) ? anchorY : 0.0;
			this.anchorZ = Double.isFinite(anchorZ) ? anchorZ : 0.0;
		} else {
			this.activeMode = MODE_NONE;
		}
	}

	public void clear() {
		this.activeMode = MODE_NONE;
	}

	public void step(float dt, boolean bypassed, float fwdX, float fwdZ, float rightX, float rightZ) {
		if (bypassed) {
			clear();
		}
		if (this.activeMode != this.prevMode) {
			if (this.prevMode != MODE_NONE && this.activeMode != MODE_NONE) {
				this.pendingHandoffTransition = true;
			}
			if (this.activeMode == MODE_NONE) {
				this.poleAnchorsInit = false;
				this.ceilingAnchorsInit = false;
				this.hasLastHandPos = false;
				this.hasPrevPos = false;
				this.hasPrevHoldTheta = false;
				this.poleHeadYawInit = false;
				this.hasPrevCeilVel = false;
				this.lastAppliedMode = MODE_NONE;
				this.steppingHand = 0;
				this.stepU = 0.0f;
				this.turnSteppingHand = 0;
				this.turnStepU = 0.0f;
				this.swingArm = 0;
				this.swingU = 0.0f;
			}
			this.transitionTriggered = true;
			this.prevMode = this.activeMode;
		}
		if (dt <= 0.0f) {
			this.lastDt = 0.0f;
			return;
		}
		this.lastDt = dt;
		this.simTime = (this.simTime + dt) % 1000.0f;
		float targetW = this.activeMode != MODE_NONE ? 1.0f : 0.0f;
		this.weightSpring.stepWithSnap(targetW, targetW > 0.5f ? 22.0f : 14.0f, dt, 0.004f, 0.01f);

		if (this.renderMode != MODE_CEILING_GRIP || this.activeMode != MODE_CEILING_GRIP) {
			this.prevHorizVelX = 0.0f;
			this.prevHorizVelZ = 0.0f;
			this.hasPrevCeilVel = false;
			stepUnderdamped(0.0f, 34.0f, 6.2f, dt, 0);
			stepUnderdamped(0.0f, 34.0f, 6.2f, dt, 1);
			stepUnderdamped(0.0f, 22.0f, 4.2f, dt, 2);
			stepUnderdamped(0.0f, 22.0f, 4.2f, dt, 3);
		}
	}

	private void stepUnderdamped(float target, float k, float c, float dt, int channel) {
		float val;
		float vel;
		switch (channel) {
			case 0 -> { val = this.chestSwingPitch; vel = this.chestSwingPitchVel; }
			case 1 -> { val = this.chestSwingRoll; vel = this.chestSwingRollVel; }
			case 2 -> { val = this.legFollowPitch; vel = this.legFollowPitchVel; }
			default -> { val = this.legFollowRoll; vel = this.legFollowRollVel; }
		}
		float acc = k * (target - val) - c * vel;
		vel += acc * dt;
		val += vel * dt;
		if (!Float.isFinite(val) || !Float.isFinite(vel)) {
			val = target;
			vel = 0.0f;
		} else if (Math.abs(target - val) < 1.0e-4f && Math.abs(vel) < 1.0e-4f) {
			val = target;
			vel = 0.0f;
		}
		switch (channel) {
			case 0 -> { this.chestSwingPitch = val; this.chestSwingPitchVel = vel; }
			case 1 -> { this.chestSwingRoll = val; this.chestSwingRollVel = vel; }
			case 2 -> { this.legFollowPitch = val; this.legFollowPitchVel = vel; }
			default -> { this.legFollowRoll = val; this.legFollowRollVel = vel; }
		}
	}

	public boolean consumeTransitionTriggered() {
		boolean t = this.transitionTriggered;
		this.transitionTriggered = false;
		return t;
	}

	public float getWeight() {
		return HydrostatMath.clampFiniteZero(this.weightSpring.value, 0.0f, 1.0f);
	}

	public int getActiveMode() {
		return this.activeMode;
	}

	public int getRenderMode() {
		return this.renderMode;
	}

	public float getClimbPhase() {
		return this.stepU * Mth.PI;
	}

	public float getLegPendulumPitch() {
		return this.legFollowPitch;
	}

	public float getLegPendulumRoll() {
		return this.legFollowRoll;
	}

	public void applyTo(
		ParkourReactiveSolver out, double entityX, double entityY, double entityZ,
		float fwdX, float fwdZ, float rightX, float rightZ
	) {
		applyTo(out, null, entityX, entityY, entityZ, fwdX, fwdZ, rightX, rightZ, false, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f);
	}

	public void applyTo(
		ParkourReactiveSolver out, double entityX, double entityY, double entityZ,
		float fwdX, float fwdZ, float rightX, float rightZ, boolean isCrouching
	) {
		applyTo(out, null, entityX, entityY, entityZ, fwdX, fwdZ, rightX, rightZ, isCrouching, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f);
	}

	public void applyTo(
		ParkourReactiveSolver out, double entityX, double entityY, double entityZ,
		float fwdX, float fwdZ, float rightX, float rightZ, boolean isCrouching,
		float vanillaRightArmXRot, float vanillaLeftArmXRot,
		float vanillaRightLegXRot, float vanillaLeftLegXRot
	) {
		applyTo(
			out, null, entityX, entityY, entityZ, fwdX, fwdZ, rightX, rightZ, isCrouching,
			vanillaRightArmXRot, vanillaLeftArmXRot, vanillaRightLegXRot, vanillaLeftLegXRot,
			0.0f, 0.0f, 0.0f, 0.0f
		);
	}

	public void applyTo(
		ParkourReactiveSolver out, Level level, double entityX, double entityY, double entityZ,
		float fwdX, float fwdZ, float rightX, float rightZ, boolean isCrouching,
		float vanillaRightArmXRot, float vanillaLeftArmXRot,
		float vanillaRightLegXRot, float vanillaLeftLegXRot,
		float bodyRotDeg, float relHeadYawDeg, float vanillaHeadYRad, float lookYawRateRad
	) {
		float w = getWeight();
		if (w <= 0.004f) {
			return;
		}
		float dt = this.lastDt;
		this.lastDt = 0.0f;
		if (this.pendingHandoffTransition) {
			out.transitionDuration = HANDOFF_TRANSITION_DURATION_SEC;
			this.pendingHandoffTransition = false;
		}
		double realVx = 0.0;
		double realVy = 0.0;
		double realVz = 0.0;
		boolean warped = false;
		if (this.hasPrevPos) {
			double dx = entityX - this.prevEx;
			double dy = entityY - this.prevEy;
			double dz = entityZ - this.prevEz;
			if (Math.abs(dx) > 1.5 || Math.abs(dy) > 1.5 || Math.abs(dz) > 1.5) {
				warped = true;
			} else if (dt > 1.0e-4f) {
				realVx = dx / dt;
				realVy = dy / dt;
				realVz = dz / dt;
			}
		}
		clearOffsets(out);
		switch (this.renderMode) {
			case MODE_POLE_SPIN -> applyPoleSpin(
				out, w, entityX, entityY, entityZ, fwdX, fwdZ, rightX, rightZ,
				vanillaRightArmXRot, vanillaLeftArmXRot, vanillaRightLegXRot, vanillaLeftLegXRot
			);
			case MODE_POLE_HOLD -> applyPoleHold(
				out, w, dt, warped, realVy, entityX, entityY, entityZ, fwdX, fwdZ, rightX, rightZ, isCrouching,
				vanillaRightArmXRot, vanillaLeftArmXRot, vanillaRightLegXRot, vanillaLeftLegXRot,
				bodyRotDeg, vanillaHeadYRad
			);
			case MODE_CEILING_GRIP -> applyCeilingGrip(
				out, level, w, dt, warped, realVx, realVz, entityX, entityY, entityZ, fwdX, fwdZ, rightX, rightZ,
				vanillaRightArmXRot, vanillaLeftArmXRot, vanillaRightLegXRot, vanillaLeftLegXRot,
				lookYawRateRad
			);
			default -> {
			}
		}
		this.prevEx = entityX;
		this.prevEy = entityY;
		this.prevEz = entityZ;
		this.hasPrevPos = true;
		this.lastAppliedMode = this.renderMode;
	}

	private void applyPoleSpin(
		ParkourReactiveSolver out, float w, double ex, double ey, double ez,
		float fwdX, float fwdZ, float rightX, float rightZ,
		float vanillaRightArmXRot, float vanillaLeftArmXRot,
		float vanillaRightLegXRot, float vanillaLeftLegXRot
	) {
		float omega = this.paramA;
		float whipCharge = HydrostatMath.clampFiniteZero(this.paramB, 0.0f, 1.0f);
		double poleOnRight = (this.anchorX - ex) * rightX + (this.anchorZ - ez) * rightZ;
		boolean rightIsInner = Math.abs(poleOnRight) > 0.02 ? (poleOnRight >= 0.0) : (omega >= 0.0f);
		float innerSign = rightIsInner ? 1.0f : -1.0f;
		float outerSign = -innerSign;

		// Asymmetric one-hand grip: torso turned 0.45 rad toward the pole with outward centrifugal lean
		float lean = Mth.clamp(omega * omega * 1.35f, 0.15f, 0.68f);
		out.bodyXRot = (0.14f + 0.12f * whipCharge) * w;
		out.bodyYRot = (innerSign * 0.45f) * w;
		out.bodyZRot = -innerSign * lean * w;
		out.bodyXOffsetPx = (innerSign * (0.8f + 1.2f * whipCharge)) * w;
		out.bodyYOffsetPx = 0.0f;
		out.bodyZOffsetPx = 0.0f;
		out.headZRot = innerSign * lean * 0.55f * w;

		double shY = ey + SHOULDER_Y_OFFSET;
		double holdY = shY + 0.12;
		float rArmExtraZ = 0.0f;
		float lArmExtraZ = 0.0f;
		if (rightIsInner) {
			computeCompensatedShoulder(out, ex, ey, ez, fwdX, fwdZ, rightX, rightZ, 1.0f);
			ClimbPoseHelper.solveSphericalArmToHold(
				this.shOutX, this.shOutY, this.shOutZ,
				this.anchorX, holdY, this.anchorZ,
				fwdX, fwdZ, rightX, rightZ, 1.0f, 0.0f, this.armIk
			);
			out.rightArmXRot = (this.armIk.xRot - vanillaRightArmXRot) * w;
			out.rightArmZRot = this.armIk.zRot * w;
			rArmExtraZ = this.armIk.zOffPx * w;

			out.leftArmXRot = (0.30f - vanillaLeftArmXRot) * w;
			out.leftArmZRot = outerSign * 0.55f * w;
		} else {
			computeCompensatedShoulder(out, ex, ey, ez, fwdX, fwdZ, rightX, rightZ, -1.0f);
			ClimbPoseHelper.solveSphericalArmToHold(
				this.shOutX, this.shOutY, this.shOutZ,
				this.anchorX, holdY, this.anchorZ,
				fwdX, fwdZ, rightX, rightZ, -1.0f, 0.0f, this.armIk
			);
			out.leftArmXRot = (this.armIk.xRot - vanillaLeftArmXRot) * w;
			out.leftArmZRot = this.armIk.zRot * w;
			lArmExtraZ = this.armIk.zOffPx * w;

			out.rightArmXRot = (0.30f - vanillaRightArmXRot) * w;
			out.rightArmZRot = outerSign * 0.55f * w;
		}
		out.rightArmOverrideWeight = w;
		out.leftArmOverrideWeight = w;
		recordLastHands(this.anchorX, holdY, this.anchorZ, this.anchorX, holdY, this.anchorZ);

		float legSweepX = 0.35f + 0.30f * whipCharge;
		out.rightLegXRot = (legSweepX - vanillaRightLegXRot) * w;
		out.leftLegXRot = ((legSweepX + 0.08f) - vanillaLeftLegXRot) * w;
		out.rightLegZRot = (innerSign * (0.28f + 0.24f * whipCharge)) * w;
		out.leftLegZRot = (innerSign * (0.22f + 0.20f * whipCharge)) * w;
		out.legOverrideWeight = w;

		propagateTorsoToSiblings(out, rArmExtraZ, lArmExtraZ, 0.0f, 0.0f);
		out.hasExplicitArmOffsets = true;
		out.preCancelledVanilla = true;
	}

	private void applyPoleHold(
		ParkourReactiveSolver out, float w, float dt, boolean warped, double realVy,
		double ex, double ey, double ez,
		float fwdX, float fwdZ, float rightX, float rightZ, boolean isCrouching,
		float vanillaRightArmXRot, float vanillaLeftArmXRot,
		float vanillaRightLegXRot, float vanillaLeftLegXRot,
		float bodyRotDeg, float vanillaHeadYRad
	) {
		boolean sliding = (this.flags & FLAG_POLE_FIREMAN_SLIDE) != 0 || this.paramB > 0.5f;
		double shY = ey + SHOULDER_Y_OFFSET;
		double curTheta = Math.atan2(ez - this.anchorZ, ex - this.anchorX);
		float omegaHold = (this.hasPrevHoldTheta && !warped && dt > 1.0e-4f)
			? wrapRadians((float) (curTheta - this.prevHoldTheta)) / dt
			: 0.0f;
		this.prevHoldTheta = curTheta;
		this.hasPrevHoldTheta = true;

		if (!this.poleAnchorsInit || this.lastAppliedMode != MODE_POLE_HOLD || warped) {
			if (this.hasLastHandPos && !warped && this.lastAppliedMode != MODE_NONE && this.lastAppliedMode != MODE_POLE_HOLD) {
				this.rHandWorldY = Mth.clamp(this.lastRHandY, shY - 0.35, shY + 0.55);
				this.lHandWorldY = Mth.clamp(this.lastLHandY, shY - 0.35, shY + 0.55);
			} else {
				this.rHandWorldY = ey + 1.48;
				this.lHandWorldY = ey + 1.20;
			}
			this.rHandTheta = curTheta - POLE_HAND_THETA_OFFSET;
			this.lHandTheta = curTheta + POLE_HAND_THETA_OFFSET;
			this.steppingHand = 0;
			this.stepU = 0.0f;
			this.turnSteppingHand = 0;
			this.turnStepU = 0.0f;
			this.poleHeadYawInit = false;
			this.poleAnchorsInit = true;
		}

		if (sliding) {
			this.rHandWorldY = shY + 0.22;
			this.lHandWorldY = shY + 0.14;
			this.steppingHand = 0;
			this.stepU = 0.0f;
		} else {
			if (this.steppingHand != 0 && dt > 0.0f) {
				this.stepU += dt / POLE_STEP_DURATION_SEC;
				if (this.stepU >= 1.0f) {
					if (this.steppingHand > 0) {
						this.rHandWorldY = this.stepToY;
					} else {
						this.lHandWorldY = this.stepToY;
					}
					this.steppingHand = 0;
					this.stepU = 0.0f;
				} else {
					float sU = this.stepU * this.stepU * (3.0f - 2.0f * this.stepU);
					double curY = Mth.lerp(sU, this.stepFromY, this.stepToY);
					if (this.steppingHand > 0) {
						this.rHandWorldY = curY;
					} else {
						this.lHandWorldY = curY;
					}
				}
			}

			if (this.steppingHand == 0) {
				if (realVy > 0.01) {
					boolean rightLower = this.rHandWorldY <= this.lHandWorldY;
					double lowestY = rightLower ? this.rHandWorldY : this.lHandWorldY;
					if (lowestY < shY - 0.14) {
						this.steppingHand = (byte) (rightLower ? 1 : -1);
						this.stepU = 0.0f;
						this.stepFromY = lowestY;
						this.stepToY = shY + 0.44;
					}
				} else if (realVy < -0.01) {
					boolean rightHigher = this.rHandWorldY >= this.lHandWorldY;
					double highestY = rightHigher ? this.rHandWorldY : this.lHandWorldY;
					if (highestY > shY + 0.48) {
						this.steppingHand = (byte) (rightHigher ? 1 : -1);
						this.stepU = 0.0f;
						this.stepFromY = highestY;
						this.stepToY = shY - 0.08;
					}
				}
			}
			this.rHandWorldY = Mth.clamp(this.rHandWorldY, shY - 0.48, shY + 0.62);
			this.lHandWorldY = Mth.clamp(this.lHandWorldY, shY - 0.48, shY + 0.62);
		}

		// Circumferential hand-locking around the pole when stationary (and synced on climb/slide)
		boolean stationaryTurn = !sliding && Math.abs(realVy) <= 0.20;
		if (stationaryTurn) {
			if (this.turnSteppingHand != 0 && dt > 0.0f) {
				this.turnStepU += dt / POLE_TURN_STEP_DURATION_SEC;
				if (this.turnStepU >= 1.0f) {
					if (this.turnSteppingHand > 0) {
						this.rHandTheta = this.turnStepToTheta;
					} else {
						this.lHandTheta = this.turnStepToTheta;
					}
					this.turnSteppingHand = 0;
					this.turnStepU = 0.0f;
				} else {
					float sU = this.turnStepU * this.turnStepU * (3.0f - 2.0f * this.turnStepU);
					double delta = wrapRadians((float) (this.turnStepToTheta - this.turnStepFromTheta));
					double curHandTheta = this.turnStepFromTheta + delta * sU;
					if (this.turnSteppingHand > 0) {
						this.rHandTheta = curHandTheta;
					} else {
						this.lHandTheta = curHandTheta;
					}
				}
			}
			if (this.turnSteppingHand == 0) {
				double idealR = curTheta - POLE_HAND_THETA_OFFSET;
				double idealL = curTheta + POLE_HAND_THETA_OFFSET;
				float rErr = Math.abs(wrapRadians((float) (idealR - this.rHandTheta)));
				float lErr = Math.abs(wrapRadians((float) (idealL - this.lHandTheta)));
				if (rErr > 0.48f || lErr > 0.48f) {
					boolean stepRight = rErr >= lErr;
					double leadTheta = Mth.clamp(omegaHold * 0.09f, -0.24f, 0.24f);
					this.turnSteppingHand = (byte) (stepRight ? 1 : -1);
					this.turnStepU = 0.0f;
					this.turnStepFromTheta = stepRight ? this.rHandTheta : this.lHandTheta;
					this.turnStepToTheta = (stepRight ? idealR : idealL) + leadTheta;
				}
			}
		} else {
			this.rHandTheta = curTheta - POLE_HAND_THETA_OFFSET;
			this.lHandTheta = curTheta + POLE_HAND_THETA_OFFSET;
			this.turnSteppingHand = 0;
			this.turnStepU = 0.0f;
		}

		// Rotate torso to face the pole axis & recalculate local basis before spherical arm IK
		float bodyYawRad = (float) Math.atan2(-fwdX, fwdZ);
		double toPoleX = this.anchorX - ex;
		double toPoleZ = this.anchorZ - ez;
		float yawDelta = (toPoleX * toPoleX + toPoleZ * toPoleZ) > 1.0e-6
			? wrapRadians((float) Math.atan2(-toPoleX, toPoleZ) - bodyYawRad)
			: 0.0f;
		float effYawRad = bodyYawRad + yawDelta;
		float effFwdX = -Mth.sin(effYawRad);
		float effFwdZ = Mth.cos(effYawRad);
		float effRightX = -Mth.cos(effYawRad);
		float effRightZ = -Mth.sin(effYawRad);

		// Anatomical look-behind spotting (identical language to CAT_HANG)
		float poleFacingYawDeg = (float) Math.toDegrees(Math.atan2(-(this.anchorX - ex), this.anchorZ - ez));
		float poleRelHeadYawDeg = Mth.wrapDegrees((bodyRotDeg + vanillaHeadYRad * Mth.RAD_TO_DEG) - poleFacingYawDeg);
		float spottingWeight = sliding ? 0.35f : Mth.clamp(1.0f - (float) (Math.max(0.0, realVy) * 0.35), 0.25f, 1.0f);
		ClimbPoseHelper.solveSpotting(poleRelHeadYawDeg, spottingWeight, this.spottingOut);
		if (!this.poleHeadYawInit) {
			this.poleSmoothHeadYawRad = this.spottingOut.clampedHeadYawRad;
			this.poleHeadYawInit = true;
		} else if (dt > 0.0f) {
			// Linear interpolation without wrap behind the neck
			this.poleSmoothHeadYawRad += (this.spottingOut.clampedHeadYawRad - this.poleSmoothHeadYawRad)
				* Mth.clamp(dt * 12.0f, 0.0f, 1.0f);
		}
		out.headYRot = (this.poleSmoothHeadYawRad - vanillaHeadYRad) * spottingWeight * w;

		// Keep torso athletic & slightly pulled back from the pole surface; cancel vanilla Shift-crouch if present
		float crouchCancelXRot = isCrouching ? -VANILLA_CROUCH_BODY_XROT : 0.0f;
		float crouchCancelBodyY = isCrouching ? -VANILLA_CROUCH_BODY_Y : 0.0f;
		float crouchCancelHeadExtraY = isCrouching ? -(VANILLA_CROUCH_HEAD_Y - VANILLA_CROUCH_BODY_Y) : 0.0f;
		float crouchCancelLegZ = isCrouching ? -VANILLA_CROUCH_LEG_Z : 0.0f;

		boolean spiralDescending = sliding || realVy < -0.20;
		float helixRoll = spiralDescending ? Mth.clamp(-omegaHold * 0.12f, -0.30f, 0.30f) : 0.0f;

		float torsoPullY = Mth.clamp((float) (((0.5 * (this.rHandWorldY + this.lHandWorldY)) - (shY + 0.18)) * -3.5), -2.5f, 2.5f);
		out.bodyXRot = ((sliding ? 0.08f : 0.10f) + crouchCancelXRot + this.spottingOut.torsoPitchDeltaRad) * w;
		out.bodyYRot = (yawDelta + this.spottingOut.torsoYawRad) * w;
		out.bodyZRot = (this.spottingOut.torsoRollDeltaRad + helixRoll) * w;
		out.bodyXOffsetPx = 0.0f;
		out.bodyYOffsetPx = (crouchCancelBodyY + torsoPullY) * w;
		out.bodyZOffsetPx = (-0.35f + this.spottingOut.torsoZOffDeltaPx) * w;

		// Place hands on the pole's outer shell (circumferential world angles when stationary, or radial+lateral when climbing/sliding)
		double rx, rz, lx, lz;
		float rArc = this.steppingHand > 0 ? (float) Math.sin(Math.PI * this.stepU) : 0.0f;
		float lArc = this.steppingHand < 0 ? (float) Math.sin(Math.PI * this.stepU) : 0.0f;
		if (stationaryTurn) {
			double turnRadialArc = this.turnSteppingHand != 0 ? Math.sin(Math.PI * this.turnStepU) * 0.09 : 0.0;
			double rShellR = POLE_SHELL_RADIAL_OFFSET + (this.turnSteppingHand > 0 ? turnRadialArc : 0.0);
			double lShellR = POLE_SHELL_RADIAL_OFFSET + (this.turnSteppingHand < 0 ? turnRadialArc : 0.0);
			rx = this.anchorX + Math.cos(this.rHandTheta) * rShellR;
			rz = this.anchorZ + Math.sin(this.rHandTheta) * rShellR;
			lx = this.anchorX + Math.cos(this.lHandTheta) * lShellR;
			lz = this.anchorZ + Math.sin(this.lHandTheta) * lShellR;
			if (this.turnSteppingHand > 0) {
				rArc = Math.max(rArc, (float) Math.sin(Math.PI * this.turnStepU));
			} else if (this.turnSteppingHand < 0) {
				lArc = Math.max(lArc, (float) Math.sin(Math.PI * this.turnStepU));
			}
		} else {
			double toPlayerX = ex - this.anchorX;
			double toPlayerZ = ez - this.anchorZ;
			double radialLen = Math.hypot(toPlayerX, toPlayerZ);
			double radX = radialLen > 1.0e-4 ? (toPlayerX / radialLen) : -effFwdX;
			double radZ = radialLen > 1.0e-4 ? (toPlayerZ / radialLen) : -effFwdZ;
			double shellX = this.anchorX + radX * POLE_SHELL_RADIAL_OFFSET;
			double shellZ = this.anchorZ + radZ * POLE_SHELL_RADIAL_OFFSET;

			double radialOff = this.steppingHand != 0 ? Math.sin(Math.PI * this.stepU) * 0.11 : 0.0;
			double rRad = this.steppingHand > 0 ? radialOff : 0.0;
			double lRad = this.steppingHand < 0 ? radialOff : 0.0;
			rx = shellX + radX * rRad + effRightX * POLE_HAND_LATERAL_OFFSET;
			rz = shellZ + radZ * rRad + effRightZ * POLE_HAND_LATERAL_OFFSET;
			lx = shellX + radX * lRad - effRightX * POLE_HAND_LATERAL_OFFSET;
			lz = shellZ + radZ * lRad - effRightZ * POLE_HAND_LATERAL_OFFSET;
		}

		// Solve compensated arm IK with 3-point spotting release on the look-side arm (>105 deg)
		computeCompensatedShoulder(out, ex, ey, ez, fwdX, fwdZ, rightX, rightZ, 1.0f);
		ClimbPoseHelper.solveSphericalArmToHold(
			this.shOutX, this.shOutY, this.shOutZ,
			rx, this.rHandWorldY, rz, effFwdX, effFwdZ, effRightX, effRightZ, 1.0f, rArc, this.armIk
		);
		float armXR = this.armIk.xRot;
		float armZR = this.armIk.zRot;
		float armZOffR = this.armIk.zOffPx;
		float rRel = this.spottingOut.rightArmRelease;
		if (rRel > 0.005f) {
			armXR = Mth.lerp(rRel, armXR, ClimbPoseHelper.SPOTTING_RELEASED_ARM_X_ROT);
			armZR = Mth.lerp(rRel, armZR, ClimbPoseHelper.SPOTTING_RELEASED_ARM_Z_ROT);
			armZOffR += ClimbPoseHelper.SPOTTING_RELEASED_ARM_Z_OFF_PX * rRel;
		}
		out.rightArmXRot = (armXR - vanillaRightArmXRot) * w;
		out.rightArmZRot = armZR * w;
		out.rightArmZOffsetPx = armZOffR * w;
		out.rightArmOverrideWeight = w;

		computeCompensatedShoulder(out, ex, ey, ez, fwdX, fwdZ, rightX, rightZ, -1.0f);
		ClimbPoseHelper.solveSphericalArmToHold(
			this.shOutX, this.shOutY, this.shOutZ,
			lx, this.lHandWorldY, lz, effFwdX, effFwdZ, effRightX, effRightZ, -1.0f, lArc, this.armIk
		);
		float armXL = this.armIk.xRot;
		float armZL = this.armIk.zRot;
		float armZOffL = this.armIk.zOffPx;
		float lRel = this.spottingOut.leftArmRelease;
		if (lRel > 0.005f) {
			armXL = Mth.lerp(lRel, armXL, ClimbPoseHelper.SPOTTING_RELEASED_ARM_X_ROT);
			armZL = Mth.lerp(lRel, armZL, -ClimbPoseHelper.SPOTTING_RELEASED_ARM_Z_ROT);
			armZOffL += ClimbPoseHelper.SPOTTING_RELEASED_ARM_Z_OFF_PX * lRel;
		}
		out.leftArmXRot = (armXL - vanillaLeftArmXRot) * w;
		out.leftArmZRot = armZL * w;
		out.leftArmZOffsetPx = armZOffL * w;
		out.leftArmOverrideWeight = w;

		recordLastHands(rx, this.rHandWorldY, rz, lx, this.lHandWorldY, lz);

		// Axial pole hug + counter-phase leg drive (or helical scissor when spiral descending / counter-rotation when turning)
		float rArmHigh = Mth.clamp((float) ((this.rHandWorldY - this.lHandWorldY + 0.30) / 0.60), 0.0f, 1.0f);
		float rLegX = sliding ? -0.22f : Mth.lerp(rArmHigh, -0.72f, -0.15f);
		float lLegX = sliding ? -0.26f : Mth.lerp(rArmHigh, -0.15f, -0.72f);
		if (spiralDescending && Math.abs(omegaHold) > 0.08f) {
			float scissor = Mth.clamp(omegaHold * 0.08f, -0.22f, 0.22f);
			rLegX += scissor;
			lLegX -= scissor;
		}
		out.rightLegXRot = (rLegX - vanillaRightLegXRot) * w;
		out.leftLegXRot = (lLegX - vanillaLeftLegXRot) * w;
		if (spiralDescending) {
			float tangY = Mth.clamp(-omegaHold * 0.11f, -0.32f, 0.32f);
			out.rightLegYRot = tangY * w;
			out.leftLegYRot = tangY * w;
			out.rightLegZRot = -0.18f * w;
			out.leftLegZRot = 0.18f * w;
		} else {
			float counterY = stationaryTurn ? Mth.clamp(-omegaHold * 0.07f, -0.20f, 0.20f) : 0.0f;
			out.rightLegYRot = counterY * w;
			out.leftLegYRot = counterY * w;
			out.rightLegZRot = -0.16f * w;
			out.leftLegZRot = 0.16f * w;
		}
		out.legOverrideWeight = w;

		propagateTorsoToSiblings(
			out, out.rightArmZOffsetPx, out.leftArmZOffsetPx,
			crouchCancelHeadExtraY * w, crouchCancelLegZ * w
		);
		out.hasExplicitArmOffsets = true;
		out.preCancelledVanilla = true;
	}

	private void applyCeilingGrip(
		ParkourReactiveSolver out, Level level, float w, float dt, boolean warpedPos, double realVx, double realVz,
		double ex, double ey, double ez,
		float fwdX, float fwdZ, float rightX, float rightZ,
		float vanillaRightArmXRot, float vanillaLeftArmXRot,
		float vanillaRightLegXRot, float vanillaLeftLegXRot,
		float lookYawRateRad
	) {
		int axisMask = this.flags & 0x03;
		double barY = ((this.anchorY > ey + 1.20) ? this.anchorY : (ey + 1.84)) + 0.06;
		float realHorizSpeed = (float) Math.hypot(realVx, realVz);
		float horizSpeed = Math.max(Math.abs(this.paramB), realHorizSpeed);
		float mvLen = Mth.sqrt(this.dirX * this.dirX + this.dirZ * this.dirZ);
		float mvX = mvLen > 1.0e-3f ? (this.dirX / mvLen) : (realHorizSpeed > 0.05f ? (float) (realVx / realHorizSpeed) : fwdX);
		float mvZ = mvLen > 1.0e-3f ? (this.dirZ / mvLen) : (realHorizSpeed > 0.05f ? (float) (realVz / realHorizSpeed) : fwdZ);

		double baseShY = ey + SHOULDER_Y_OFFSET;
		double rShX = ex + rightX * SHOULDER_SIDE_BLOCKS;
		double rShZ = ez + rightZ * SHOULDER_SIDE_BLOCKS;
		double lShX = ex - rightX * SHOULDER_SIDE_BLOCKS;
		double lShZ = ez - rightZ * SHOULDER_SIDE_BLOCKS;

		boolean warped = warpedPos || (this.ceilingAnchorsInit
			&& (Math.hypot(this.rGripX - ex, this.rGripZ - ez) > 2.2 || Math.hypot(this.lGripX - ex, this.lGripZ - ez) > 2.2));

		if (!this.ceilingAnchorsInit || this.lastAppliedMode != MODE_CEILING_GRIP || warped) {
			snapHandToRealCeilingBlock(level, ex + mvX * 0.12, barY, ez + mvZ * 0.12, axisMask, 1.0f, rightX, rightZ);
			this.rGripX = this.snapOutX;
			this.rGripY = this.snapOutY;
			this.rGripZ = this.snapOutZ;
			snapHandToRealCeilingBlock(level, ex - mvX * 0.12, barY, ez - mvZ * 0.12, axisMask, -1.0f, rightX, rightZ);
			this.lGripX = this.snapOutX;
			this.lGripY = this.snapOutY;
			this.lGripZ = this.snapOutZ;
			this.swingArm = 0;
			this.swingU = 0.0f;
			this.hasPrevCeilVel = false;
			this.ceilingAnchorsInit = true;
		}

		// Advance active hand swing; planted hand stays strictly frozen in world coordinates
		if (this.swingArm != 0 && dt > 0.0f) {
			this.swingU += dt / CEILING_SWING_DURATION_SEC;
			if (this.swingU >= 1.0f) {
				if (this.swingArm > 0) {
					this.rGripX = this.swingToX;
					this.rGripY = this.swingToY;
					this.rGripZ = this.swingToZ;
				} else {
					this.lGripX = this.swingToX;
					this.lGripY = this.swingToY;
					this.lGripZ = this.swingToZ;
				}
				this.swingArm = 0;
				this.swingU = 0.0f;
			} else {
				double curX = Mth.lerp(this.swingU, this.swingFromX, this.swingToX);
				double curZ = Mth.lerp(this.swingU, this.swingFromZ, this.swingToZ);
				double baseArcY = Mth.lerp(this.swingU, this.swingFromY, this.swingToY);
				double curY = Math.max(baseShY, baseArcY - 0.14 * Math.sin(Math.PI * this.swingU));
				if (this.swingArm > 0) {
					this.rGripX = curX;
					this.rGripY = curY;
					this.rGripZ = curZ;
				} else {
					this.lGripX = curX;
					this.lGripY = curY;
					this.lGripZ = curZ;
				}
			}
		}

		// Evaluate trailing distance and 3D shoulder-to-grip distance
		double rBehind = -((this.rGripX - ex) * mvX + (this.rGripZ - ez) * mvZ);
		double lBehind = -((this.lGripX - ex) * mvX + (this.lGripZ - ez) * mvZ);
		double rDist = dist3d(rShX, baseShY, rShZ, this.rGripX, this.rGripY, this.rGripZ);
		double lDist = dist3d(lShX, baseShY, lShZ, this.lGripX, this.lGripY, this.lGripZ);

		if (this.swingArm == 0) {
			boolean rNeeds = (horizSpeed > 0.05f && rBehind > 0.36) || rDist > 0.60;
			boolean lNeeds = (horizSpeed > 0.05f && lBehind > 0.36) || lDist > 0.60;
			if (rNeeds || lNeeds) {
				boolean pickRight = (rNeeds && !lNeeds)
					|| (rNeeds && lNeeds && (rBehind > lBehind || (Math.abs(rBehind - lBehind) < 0.02 && rDist >= lDist)));
				this.swingArm = (byte) (pickRight ? 1 : -1);
				this.lastPullSign = pickRight ? 1.0f : -1.0f;
				this.swingU = 0.0f;
				this.swingFromX = pickRight ? this.rGripX : this.lGripX;
				this.swingFromY = pickRight ? this.rGripY : this.lGripY;
				this.swingFromZ = pickRight ? this.rGripZ : this.lGripZ;
				double lead = horizSpeed > 0.05f ? 0.38 : 0.14;
				snapHandToRealCeilingBlock(level, ex + mvX * lead, barY, ez + mvZ * lead, axisMask, pickRight ? 1.0f : -1.0f, rightX, rightZ);
				this.swingToX = this.snapOutX;
				this.swingToY = this.snapOutY;
				this.swingToZ = this.snapOutZ;
			}
		}

		// 2-stage underdamped flight-style pendulum from chest down
		float velX = realHorizSpeed > 0.02f ? (float) realVx : (this.dirX * this.paramB);
		float velZ = realHorizSpeed > 0.02f ? (float) realVz : (this.dirZ * this.paramB);
		float accX = 0.0f;
		float accZ = 0.0f;
		if (dt > 0.0f) {
			if (this.hasPrevCeilVel && !warped) {
				float invDt = 1.0f / Math.max(dt, 0.016f);
				accX = HydrostatMath.clampFiniteZero((velX - this.prevCeilVx) * invDt, -22.0f, 22.0f);
				accZ = HydrostatMath.clampFiniteZero((velZ - this.prevCeilVz) * invDt, -22.0f, 22.0f);
			}
			this.prevCeilVx = velX;
			this.prevCeilVz = velZ;
			this.hasPrevCeilVel = true;

			float localVelFwd = velX * fwdX + velZ * fwdZ;
			float localVelRight = velX * rightX + velZ * rightZ;
			float localAccFwd = accX * fwdX + accZ * fwdZ;
			float localAccRight = accX * rightX + accZ * rightZ;

			float chestPitchTarget = HydrostatMath.clampFiniteZero(localVelFwd * 0.085f + localAccFwd * 0.038f, -0.46f, 0.50f);
			float chestRollTarget = HydrostatMath.clampFiniteZero(
				-localVelRight * 0.080f - localAccRight * 0.034f + lookYawRateRad * 0.095f, -0.42f, 0.42f
			);
			stepUnderdamped(chestPitchTarget, 34.0f, 6.2f, dt, 0);
			stepUnderdamped(chestRollTarget, 34.0f, 6.2f, dt, 1);

			float legPitchTarget = HydrostatMath.clampFiniteZero(
				this.chestSwingPitch * 1.15f + localVelFwd * 0.040f + localAccFwd * 0.022f, -0.58f, 0.62f
			);
			float legRollTarget = HydrostatMath.clampFiniteZero(
				this.chestSwingRoll * 1.10f + lookYawRateRad * 0.11f, -0.48f, 0.48f
			);
			stepUnderdamped(legPitchTarget, 22.0f, 4.2f, dt, 2);
			stepUnderdamped(legRollTarget, 22.0f, 4.2f, dt, 3);
		}

		// Joint visual lift of all 6 parts when gripY - shY > 0.44, applied BEFORE spherical IK
		double avgGripY = 0.5 * (this.rGripY + this.lGripY);
		float liftPx = (avgGripY - baseShY > 0.44)
			? -Mth.clamp((float) ((avgGripY - baseShY - 0.44) * 16.0), 0.0f, 6.5f)
			: 0.0f;
		float swingSin = this.swingArm != 0 ? (float) Math.sin(Math.PI * this.swingU) : 0.0f;
		float idleBreath = Mth.sin(this.simTime * 2.4f);

		// Stage 1: Chest/Torso suspended from shoulders
		out.bodyXRot = (this.chestSwingPitch + idleBreath * 0.03f) * w;
		out.bodyYRot = (-this.swingArm * 0.26f * swingSin + Mth.clamp(lookYawRateRad * 0.08f, -0.22f, 0.22f)) * w;
		out.bodyZRot = (this.chestSwingRoll + this.swingArm * 0.14f * swingSin) * w;
		out.bodyXOffsetPx = 0.0f;
		out.bodyYOffsetPx = liftPx * w;
		out.bodyZOffsetPx = 0.0f;

		// Head counter-rotation
		out.headXRot = (-0.18f - out.bodyXRot * 0.45f) * w;
		out.headYRot = -out.bodyYRot * 0.65f;
		out.headZRot = -out.bodyZRot * 0.55f;

		float rArc = this.swingArm > 0 ? swingSin : 0.0f;
		float lArc = this.swingArm < 0 ? swingSin : 0.0f;
		solveBothArmsCompensated(
			out, w, ex, ey, ez,
			this.rGripX, this.rGripY, this.rGripZ,
			this.lGripX, this.lGripY, this.lGripZ,
			fwdX, fwdZ, rightX, rightZ, rArc, lArc,
			vanillaRightArmXRot, vanillaLeftArmXRot
		);
		recordLastHands(this.rGripX, this.rGripY, this.rGripZ, this.lGripX, this.lGripY, this.lGripZ);

		// Stage 2: Loose hips & legs in chain (flight-style asymmetric stride split + tail-drag)
		float splitMag = Mth.clamp(horizSpeed * 0.065f, 0.05f, 0.24f);
		float activeSplit = splitMag * (this.swingArm != 0 ? (this.swingArm * (0.45f + 0.55f * swingSin)) : (this.lastPullSign * 0.35f));
		float tailDragY = Mth.clamp(lookYawRateRad * 0.11f, -0.28f, 0.28f);
		float rLegX = Mth.clamp(this.legFollowPitch + activeSplit, -0.70f, 0.65f);
		float lLegX = Mth.clamp(this.legFollowPitch - activeSplit, -0.70f, 0.65f);
		out.rightLegXRot = (rLegX - vanillaRightLegXRot) * w;
		out.leftLegXRot = (lLegX - vanillaLeftLegXRot) * w;
		out.rightLegYRot = tailDragY * w;
		out.leftLegYRot = tailDragY * w;
		out.rightLegZRot = (this.legFollowRoll + 0.06f) * w;
		out.leftLegZRot = (this.legFollowRoll - 0.06f) * w;
		out.legOverrideWeight = w;

		propagateTorsoToSiblings(out, out.rightArmZOffsetPx, out.leftArmZOffsetPx, 0.0f, 0.0f);
		out.hasExplicitArmOffsets = true;
		out.preCancelledVanilla = true;
	}

	private void snapHandToRealCeilingBlock(
		Level level, double wantX, double barY, double wantZ, int axisMask, float sideSign, float rightX, float rightZ
	) {
		if (level != null) {
			int baseBx = Mth.floor(wantX);
			int baseBy = Mth.floor(barY - 0.04);
			int baseBz = Mth.floor(wantZ);
			int hitBx = baseBx;
			int hitBy = baseBy;
			int hitBz = baseBz;
			VoxelShape hitShape = sampleNonEmptyShape(level, baseBx, baseBy, baseBz);

			if (hitShape == null) {
				double bestDistSq = Double.MAX_VALUE;
				for (int dy = 0; dy >= -1 && hitShape == null; dy--) {
					int cy = baseBy + dy;
					if (dy == -1) {
						VoxelShape s0 = sampleNonEmptyShape(level, baseBx, cy, baseBz);
						if (s0 != null) {
							hitShape = s0;
							hitBx = baseBx;
							hitBy = cy;
							hitBz = baseBz;
							break;
						}
					}
					for (int i = 0; i < 4; i++) {
						int nx = baseBx + (i == 0 ? 1 : (i == 1 ? -1 : 0));
						int nz = baseBz + (i == 2 ? 1 : (i == 3 ? -1 : 0));
						VoxelShape s = sampleNonEmptyShape(level, nx, cy, nz);
						if (s != null) {
							double dSq = (wantX - (nx + 0.5)) * (wantX - (nx + 0.5)) + (wantZ - (nz + 0.5)) * (wantZ - (nz + 0.5));
							if (dSq < bestDistSq) {
								bestDistSq = dSq;
								hitShape = s;
								hitBx = nx;
								hitBy = cy;
								hitBz = nz;
							}
						}
					}
				}
			}

			if (hitShape != null) {
				double minX = hitShape.min(Direction.Axis.X);
				double maxX = hitShape.max(Direction.Axis.X);
				double minZ = hitShape.min(Direction.Axis.Z);
				double maxZ = hitShape.max(Direction.Axis.Z);
				double minY = hitShape.min(Direction.Axis.Y);
				this.snapOutY = hitBy + minY + 0.05;

				double spanX = maxX - minX;
				double spanZ = maxZ - minZ;
				double cx = hitBx + 0.5 * (minX + maxX);
				double cz = hitBz + 0.5 * (minZ + maxZ);

				if (spanX > 0.55 && spanZ <= 0.45) {
					this.snapOutX = Mth.clamp(Math.round(wantX * 4.0) * 0.25, hitBx + minX + 0.06, hitBx + maxX - 0.06);
					this.snapOutZ = cz;
				} else if (spanZ > 0.55 && spanX <= 0.45) {
					this.snapOutX = cx;
					this.snapOutZ = Mth.clamp(Math.round(wantZ * 4.0) * 0.25, hitBz + minZ + 0.06, hitBz + maxZ - 0.06);
				} else if (spanX > 0.55 && spanZ > 0.55) {
					double px = wantX + sideSign * rightX * 0.14;
					double pz = wantZ + sideSign * rightZ * 0.14;
					if (Math.abs(px - cx) < Math.abs(pz - cz)) {
						this.snapOutX = cx;
						this.snapOutZ = Math.round(pz * 4.0) * 0.25;
					} else {
						this.snapOutX = Math.round(px * 4.0) * 0.25;
						this.snapOutZ = cz;
					}
					this.snapOutX = Mth.clamp(this.snapOutX, hitBx + minX + 0.05, hitBx + maxX - 0.05);
					this.snapOutZ = Mth.clamp(this.snapOutZ, hitBz + minZ + 0.05, hitBz + maxZ - 0.05);
				} else {
					double padX = Math.min(0.04, spanX * 0.25);
					double padZ = Math.min(0.04, spanZ * 0.25);
					this.snapOutX = Mth.clamp(wantX, hitBx + minX + padX, hitBx + maxX - padX);
					this.snapOutZ = Mth.clamp(wantZ, hitBz + minZ + padZ, hitBz + maxZ - padZ);
				}
				return;
			}
		}

		// Fallback when level is null (unit tests) or no solid shape found
		this.snapOutY = barY;
		if (axisMask == 1) {
			this.snapOutX = Math.round(wantX * 4.0) * 0.25;
			this.snapOutZ = this.anchorZ;
		} else if (axisMask == 2) {
			this.snapOutX = this.anchorX;
			this.snapOutZ = Math.round(wantZ * 4.0) * 0.25;
		} else {
			this.snapOutX = Math.round(wantX * 4.0) * 0.25 + sideSign * rightX * 0.16;
			this.snapOutZ = Math.round(wantZ * 4.0) * 0.25 + sideSign * rightZ * 0.16;
		}
	}

	private VoxelShape sampleNonEmptyShape(Level level, int bx, int by, int bz) {
		this.blockScratch.set(bx, by, bz);
		BlockState state = level.getBlockState(this.blockScratch);
		if (state.isAir()) {
			return null;
		}
		VoxelShape shape = state.getCollisionShape(level, this.blockScratch);
		return shape.isEmpty() ? null : shape;
	}

	private void solveBothArmsCompensated(
		ParkourReactiveSolver out, float w, double ex, double ey, double ez,
		double rx, double ry, double rz, double lx, double ly, double lz,
		float fwdX, float fwdZ, float rightX, float rightZ, float rArc, float lArc,
		float vanillaRightArmXRot, float vanillaLeftArmXRot
	) {
		computeCompensatedShoulder(out, ex, ey, ez, fwdX, fwdZ, rightX, rightZ, 1.0f);
		ClimbPoseHelper.solveSphericalArmToHold(
			this.shOutX, this.shOutY, this.shOutZ,
			rx, ry, rz, fwdX, fwdZ, rightX, rightZ, 1.0f, rArc, this.armIk
		);
		out.rightArmXRot = (this.armIk.xRot - vanillaRightArmXRot) * w;
		out.rightArmZRot = this.armIk.zRot * w;
		out.rightArmZOffsetPx = this.armIk.zOffPx * w;
		out.rightArmOverrideWeight = w;

		computeCompensatedShoulder(out, ex, ey, ez, fwdX, fwdZ, rightX, rightZ, -1.0f);
		ClimbPoseHelper.solveSphericalArmToHold(
			this.shOutX, this.shOutY, this.shOutZ,
			lx, ly, lz, fwdX, fwdZ, rightX, rightZ, -1.0f, lArc, this.armIk
		);
		out.leftArmXRot = (this.armIk.xRot - vanillaLeftArmXRot) * w;
		out.leftArmZRot = this.armIk.zRot * w;
		out.leftArmZOffsetPx = this.armIk.zOffPx * w;
		out.leftArmOverrideWeight = w;
	}

	/**
	 * Propagates torso translation plus exact ZYX rotational offsets of shoulders and hips to all sibling ModelParts.
	 */
	private static void propagateTorsoToSiblings(
		ParkourReactiveSolver out,
		float rArmExtraZ,
		float lArmExtraZ,
		float headExtraY,
		float legExtraZ
	) {
		float sinX = Mth.sin(out.bodyXRot), cosX = Mth.cos(out.bodyXRot);
		float sinY = Mth.sin(out.bodyYRot), cosY = Mth.cos(out.bodyYRot);
		float sinZ = Mth.sin(out.bodyZRot), cosZ = Mth.cos(out.bodyZRot);

		out.headXOffsetPx = out.bodyXOffsetPx;
		out.headYOffsetPx = out.bodyYOffsetPx + headExtraY;
		out.headZOffsetPx = out.bodyZOffsetPx;

		out.rightArmXOffsetPx = out.bodyXOffsetPx + GroundedGaitChoreographer.shoulderDeltaX(-SHOULDER_SIDE_PX, SHOULDER_Y_PX, sinX, cosX, sinY, cosY, sinZ, cosZ);
		out.rightArmYOffsetPx = out.bodyYOffsetPx + GroundedGaitChoreographer.shoulderDeltaY(-SHOULDER_SIDE_PX, SHOULDER_Y_PX, sinX, cosX, sinY, cosY, sinZ, cosZ);
		out.rightArmZOffsetPx = out.bodyZOffsetPx + GroundedGaitChoreographer.shoulderDeltaZ(-SHOULDER_SIDE_PX, SHOULDER_Y_PX, sinX, sinY, cosY) + rArmExtraZ;

		out.leftArmXOffsetPx = out.bodyXOffsetPx + GroundedGaitChoreographer.shoulderDeltaX(SHOULDER_SIDE_PX, SHOULDER_Y_PX, sinX, cosX, sinY, cosY, sinZ, cosZ);
		out.leftArmYOffsetPx = out.bodyYOffsetPx + GroundedGaitChoreographer.shoulderDeltaY(SHOULDER_SIDE_PX, SHOULDER_Y_PX, sinX, cosX, sinY, cosY, sinZ, cosZ);
		out.leftArmZOffsetPx = out.bodyZOffsetPx + GroundedGaitChoreographer.shoulderDeltaZ(SHOULDER_SIDE_PX, SHOULDER_Y_PX, sinX, sinY, cosY) + lArmExtraZ;

		out.rightLegXOffsetPx = out.bodyXOffsetPx + GroundedGaitChoreographer.shoulderDeltaX(-HIP_SIDE_PX, HIP_Y_PX, sinX, cosX, sinY, cosY, sinZ, cosZ);
		out.rightLegYOffsetPx = out.bodyYOffsetPx + GroundedGaitChoreographer.shoulderDeltaY(-HIP_SIDE_PX, HIP_Y_PX, sinX, cosX, sinY, cosY, sinZ, cosZ);
		out.rightLegZOffsetPx = out.bodyZOffsetPx + GroundedGaitChoreographer.shoulderDeltaZ(-HIP_SIDE_PX, HIP_Y_PX, sinX, sinY, cosY) + legExtraZ;

		out.leftLegXOffsetPx = out.bodyXOffsetPx + GroundedGaitChoreographer.shoulderDeltaX(HIP_SIDE_PX, HIP_Y_PX, sinX, cosX, sinY, cosY, sinZ, cosZ);
		out.leftLegYOffsetPx = out.bodyYOffsetPx + GroundedGaitChoreographer.shoulderDeltaY(HIP_SIDE_PX, HIP_Y_PX, sinX, cosX, sinY, cosY, sinZ, cosZ);
		out.leftLegZOffsetPx = out.bodyZOffsetPx + GroundedGaitChoreographer.shoulderDeltaZ(HIP_SIDE_PX, HIP_Y_PX, sinX, sinY, cosY) + legExtraZ;
	}

	private static float wrapRadians(float rad) {
		float wrapped = rad % Mth.TWO_PI;
		if (wrapped > Mth.PI) {
			wrapped -= Mth.TWO_PI;
		} else if (wrapped < -Mth.PI) {
			wrapped += Mth.TWO_PI;
		}
		return wrapped;
	}

	/**
	 * Computes world-space shoulder pivot after applying the torso's exact ZYX rotation
	 * ({@code Rz(bodyZRot) * Ry(bodyYRot) * Rx(bodyXRot)}) and translation offsets.
	 */
	private void computeCompensatedShoulder(
		ParkourReactiveSolver out, double ex, double ey, double ez,
		float fwdX, float fwdZ, float rightX, float rightZ, float sideSign
	) {
		float sx = -sideSign * SHOULDER_SIDE_PX;
		float sy = SHOULDER_Y_PX;
		float cosX = Mth.cos(out.bodyXRot), sinX = Mth.sin(out.bodyXRot);
		float cosY = Mth.cos(out.bodyYRot), sinY = Mth.sin(out.bodyYRot);
		float cosZ = Mth.cos(out.bodyZRot), sinZ = Mth.sin(out.bodyZRot);

		float y1 = sy * cosX;
		float z1 = sy * sinX;
		float x2 = sx * cosY + z1 * sinY;
		float z2 = -sx * sinY + z1 * cosY;
		float x3 = x2 * cosZ - y1 * sinZ;
		float y3 = x2 * sinZ + y1 * cosZ;

		double dxPx = (x3 - sx) + out.bodyXOffsetPx;
		double dyPx = (y3 - sy) + out.bodyYOffsetPx;
		double dzPx = z2 + out.bodyZOffsetPx;

		this.shOutX = ex + sideSign * rightX * SHOULDER_SIDE_BLOCKS + (-dxPx * rightX - dzPx * fwdX) / 16.0;
		this.shOutY = (ey + SHOULDER_Y_OFFSET) - (dyPx / 16.0);
		this.shOutZ = ez + sideSign * rightZ * SHOULDER_SIDE_BLOCKS + (-dxPx * rightZ - dzPx * fwdZ) / 16.0;
	}

	private void recordLastHands(double rx, double ry, double rz, double lx, double ly, double lz) {
		this.lastRHandX = rx;
		this.lastRHandY = ry;
		this.lastRHandZ = rz;
		this.lastLHandX = lx;
		this.lastLHandY = ly;
		this.lastLHandZ = lz;
		this.hasLastHandPos = true;
	}

	private static double dist3d(double ax, double ay, double az, double bx, double by, double bz) {
		double dx = bx - ax;
		double dy = by - ay;
		double dz = bz - az;
		return Math.sqrt(dx * dx + dy * dy + dz * dz);
	}

	private static void clearOffsets(ParkourReactiveSolver out) {
		out.bodyXRot = out.bodyYRot = out.bodyZRot = 0.0f;
		out.bodyXOffsetPx = out.bodyYOffsetPx = out.bodyZOffsetPx = 0.0f;
		out.headXRot = out.headYRot = out.headZRot = 0.0f;
		out.headXOffsetPx = out.headYOffsetPx = out.headZOffsetPx = 0.0f;
		out.rightLegYRot = out.leftLegYRot = 0.0f;
		out.rightLegXOffsetPx = out.rightLegYOffsetPx = out.rightLegZOffsetPx = 0.0f;
		out.leftLegXOffsetPx = out.leftLegYOffsetPx = out.leftLegZOffsetPx = 0.0f;
	}

	public void reset() {
		this.activeMode = this.prevMode = this.renderMode = this.lastAppliedMode = MODE_NONE;
		this.flags = 0;
		this.paramA = this.paramB = this.dirX = this.dirZ = 0.0f;
		this.prevHorizVelX = this.prevHorizVelZ = this.lastDt = 0.0f;
		this.anchorX = this.anchorY = this.anchorZ = 0.0;
		this.transitionTriggered = false;
		this.pendingHandoffTransition = false;
		this.rHandWorldY = this.lHandWorldY = 0.0;
		this.rHandTheta = this.lHandTheta = 0.0;
		this.steppingHand = 0;
		this.stepU = 0.0f;
		this.stepFromY = this.stepToY = 0.0;
		this.turnSteppingHand = 0;
		this.turnStepU = 0.0f;
		this.turnStepFromTheta = this.turnStepToTheta = 0.0;
		this.prevHoldTheta = 0.0;
		this.hasPrevHoldTheta = false;
		this.poleSmoothHeadYawRad = 0.0f;
		this.poleHeadYawInit = false;
		this.poleAnchorsInit = false;
		this.prevEx = this.prevEy = this.prevEz = 0.0;
		this.hasPrevPos = false;
		this.rGripX = this.rGripY = this.rGripZ = 0.0;
		this.lGripX = this.lGripY = this.lGripZ = 0.0;
		this.swingArm = 0;
		this.swingU = 0.0f;
		this.swingFromX = this.swingFromY = this.swingFromZ = this.swingToX = this.swingToY = this.swingToZ = 0.0;
		this.ceilingAnchorsInit = false;
		this.simTime = 0.0f;
		this.lastPullSign = 1.0f;
		this.chestSwingPitch = this.chestSwingPitchVel = 0.0f;
		this.chestSwingRoll = this.chestSwingRollVel = 0.0f;
		this.legFollowPitch = this.legFollowPitchVel = 0.0f;
		this.legFollowRoll = this.legFollowRollVel = 0.0f;
		this.prevCeilVx = this.prevCeilVz = 0.0f;
		this.hasPrevCeilVel = false;
		this.hasLastHandPos = false;
		this.weightSpring.reset();
	}
}
