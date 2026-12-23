package dev.ludoista.hydrostat.client.physics.locomotion;

import dev.ludoista.hydrostat.client.physics.math.HydrostatMath;
import dev.ludoista.hydrostat.client.physics.probe.EnvironmentContextProbe;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;

/**
 * Zero-allocation ladder/vine/scaffolding world-space rung anchor stepper and climbing leg IK solver.
 * Holds pre-allocated per-entity hand/foot rung anchors and backing-wall geometry.
 */
public final class ClimbRungSolver {
	private static final float BLOCKS_TO_MODEL_PX = 16.0f;
	private static final float HIP_HALF_WIDTH_PX = 1.9f;
	private static final float LEG_LENGTH_PX = 12.0f;

	public boolean anchorsInit;
	public double rightHandX, rightHandY, rightHandZ;
	private double rightHandStartX, rightHandStartY, rightHandStartZ;
	private double rightHandTargetX, rightHandTargetY, rightHandTargetZ;
	public float rightHandProg = 1.0f;
	public boolean rightHandStepping;

	public double leftHandX, leftHandY, leftHandZ;
	private double leftHandStartX, leftHandStartY, leftHandStartZ;
	private double leftHandTargetX, leftHandTargetY, leftHandTargetZ;
	public float leftHandProg = 1.0f;
	public boolean leftHandStepping;

	public double rightFootX, rightFootY, rightFootZ;
	private double rightFootStartX, rightFootStartY, rightFootStartZ;
	private double rightFootTargetX, rightFootTargetY, rightFootTargetZ;
	public float rightFootProg = 1.0f;
	public boolean rightFootStepping;

	public double leftFootX, leftFootY, leftFootZ;
	private double leftFootStartX, leftFootStartY, leftFootStartZ;
	private double leftFootTargetX, leftFootTargetY, leftFootTargetZ;
	public float leftFootProg = 1.0f;
	public boolean leftFootStepping;

	public double wallCenterX, wallCenterZ;
	public float wallNormalX, wallNormalZ;
	public boolean hasBackingWall;

	private double interpX;
	private double interpY;
	private double interpZ;

	public float legOutZOff;
	public float legOutXRot;
	public float legOutZRot;
	public float legOutYOff;

	public void reset() {
		this.hasBackingWall = false;
		this.anchorsInit = false;
		this.rightHandStepping = false;
		this.leftHandStepping = false;
		this.rightFootStepping = false;
		this.leftFootStepping = false;
		this.rightHandProg = 1.0f;
		this.leftHandProg = 1.0f;
		this.rightFootProg = 1.0f;
		this.leftFootProg = 1.0f;
	}

	public void invalidateAnchors() {
		this.anchorsInit = false;
	}

	public void clearBackingWall() {
		this.hasBackingWall = false;
	}

	public void stepClimbRungAnchors(
		EnvironmentContextProbe envProbe,
		Level level,
		double curX,
		double curY,
		double curZ,
		float forwardX,
		float forwardZ,
		float rightX,
		float rightZ,
		float velY,
		boolean shiftLocked,
		float dt
	) {
		// Locate the climbable wall face at waist/knee height (curY + 0.45) so it remains valid all the way to the top lip!
		int bx = Mth.floor(curX);
		int bz = Mth.floor(curZ);
		double checkY = curY + 0.45;
		double wallX = curX + forwardX * 0.34;
		double wallZ = curZ + forwardZ * 0.34;
		float tanX = rightX;
		float tanZ = rightZ;

		if (level != null) {
			boolean posXSolid = envProbe.isPointInsideSolid(level, bx + 1.25, checkY, bz + 0.5);
			boolean negXSolid = envProbe.isPointInsideSolid(level, bx - 0.25, checkY, bz + 0.5);
			boolean posZSolid = envProbe.isPointInsideSolid(level, bx + 0.5, checkY, bz + 1.25);
			boolean negZSolid = envProbe.isPointInsideSolid(level, bx + 0.5, checkY, bz - 0.25);

			// Pick the backing wall most aligned with the player's facing direction (or any single backing wall)
			float bestDot = -2.0f;
			int bestDir = -1;
			if (posXSolid && forwardX > bestDot) {
				bestDot = forwardX;
				bestDir = 0;
			}
			if (negXSolid && -forwardX > bestDot) {
				bestDot = -forwardX;
				bestDir = 1;
			}
			if (posZSolid && forwardZ > bestDot) {
				bestDot = forwardZ;
				bestDir = 2;
			}
			if (negZSolid && -forwardZ > bestDot) {
				bestDir = 3;
			}

			this.hasBackingWall = bestDir != -1;
			if (bestDir == 0) {
				wallX = bx + 0.90;
				wallZ = clamp((float) curZ, bz + 0.22f, bz + 0.78f);
				this.wallNormalX = -1.0f;
				this.wallNormalZ = 0.0f;
			} else if (bestDir == 1) {
				wallX = bx + 0.10;
				wallZ = clamp((float) curZ, bz + 0.22f, bz + 0.78f);
				this.wallNormalX = 1.0f;
				this.wallNormalZ = 0.0f;
			} else if (bestDir == 2) {
				wallX = clamp((float) curX, bx + 0.22f, bx + 0.78f);
				wallZ = bz + 0.90;
				this.wallNormalX = 0.0f;
				this.wallNormalZ = -1.0f;
			} else if (bestDir == 3) {
				wallX = clamp((float) curX, bx + 0.22f, bx + 0.78f);
				wallZ = bz + 0.10;
				this.wallNormalX = 0.0f;
				this.wallNormalZ = 1.0f;
			} else {
				// Freestanding climbable (scaffolding / hanging vines): track smoothly ahead of player with zero block-grid snap
				wallX = curX + forwardX * 0.28;
				wallZ = curZ + forwardZ * 0.28;
				this.wallNormalX = -forwardX;
				this.wallNormalZ = -forwardZ;
			}
			// Always use the wall-facing right vector (normalZ, -normalX) so right hand stays on the right rail even when looking back!
			if (this.hasBackingWall) {
				tanX = this.wallNormalZ;
				tanZ = -this.wallNormalX;
			} else if (tanX * rightX + tanZ * rightZ < 0.0f) {
				tanX = -tanX;
				tanZ = -tanZ;
			}
		}

		this.wallCenterX = wallX;
		this.wallCenterZ = wallZ;

		double idealRHandX = wallX + tanX * 0.22;
		double idealRHandZ = wallZ + tanZ * 0.22;
		double idealLHandX = wallX - tanX * 0.22;
		double idealLHandZ = wallZ - tanZ * 0.22;
		double idealRFootX = wallX + tanX * 0.16;
		double idealRFootZ = wallZ + tanZ * 0.16;
		double idealLFootX = wallX - tanX * 0.16;
		double idealLFootZ = wallZ - tanZ * 0.16;

		if (!this.anchorsInit) {
			// Staggered 1-block holds: right side at block tops (integer Y), left side at block middles (Y + 0.5)
			this.rightHandX = idealRHandX;
			this.rightHandY = quantizeRightHoldY(curY + 1.65);
			this.rightHandZ = idealRHandZ;
			this.leftHandX = idealLHandX;
			this.leftHandY = quantizeLeftHoldY(curY + 1.25);
			this.leftHandZ = idealLHandZ;
			this.rightFootX = idealRFootX;
			this.rightFootY = quantizeRightHoldY(curY + 0.05);
			this.rightFootZ = idealRFootZ;
			this.leftFootX = idealLFootX;
			this.leftFootY = quantizeLeftHoldY(curY + 0.45);
			this.leftFootZ = idealLFootZ;
			this.rightHandStepping = false;
			this.leftHandStepping = false;
			this.rightFootStepping = false;
			this.leftFootStepping = false;
			this.rightHandProg = 1.0f;
			this.leftHandProg = 1.0f;
			this.rightFootProg = 1.0f;
			this.leftFootProg = 1.0f;
			this.anchorsInit = true;
			return;
		}

		// Mirror's Edge snappy hold-to-hold snap (~0.09s) so limbs stay locked onto their holds while torso & head glide smoothly
		float stepRate = 1.0f / 0.09f;

		if (this.rightHandStepping) {
			this.rightHandProg += dt * stepRate;
			if (this.rightHandProg >= 1.0f) {
				this.rightHandProg = 1.0f;
				this.rightHandStepping = false;
				this.rightHandX = this.rightHandTargetX;
				this.rightHandY = this.rightHandTargetY;
				this.rightHandZ = this.rightHandTargetZ;
			} else {
				interpClimbHold(this.rightHandProg, this.rightHandStartX, this.rightHandStartY, this.rightHandStartZ, this.rightHandTargetX, this.rightHandTargetY, this.rightHandTargetZ);
				this.rightHandX = this.interpX;
				this.rightHandY = this.interpY;
				this.rightHandZ = this.interpZ;
			}
		}
		if (this.leftHandStepping) {
			this.leftHandProg += dt * stepRate;
			if (this.leftHandProg >= 1.0f) {
				this.leftHandProg = 1.0f;
				this.leftHandStepping = false;
				this.leftHandX = this.leftHandTargetX;
				this.leftHandY = this.leftHandTargetY;
				this.leftHandZ = this.leftHandTargetZ;
			} else {
				interpClimbHold(this.leftHandProg, this.leftHandStartX, this.leftHandStartY, this.leftHandStartZ, this.leftHandTargetX, this.leftHandTargetY, this.leftHandTargetZ);
				this.leftHandX = this.interpX;
				this.leftHandY = this.interpY;
				this.leftHandZ = this.interpZ;
			}
		}
		if (this.rightFootStepping) {
			this.rightFootProg += dt * stepRate;
			if (this.rightFootProg >= 1.0f) {
				this.rightFootProg = 1.0f;
				this.rightFootStepping = false;
				this.rightFootX = this.rightFootTargetX;
				this.rightFootY = this.rightFootTargetY;
				this.rightFootZ = this.rightFootTargetZ;
			} else {
				interpClimbHold(this.rightFootProg, this.rightFootStartX, this.rightFootStartY, this.rightFootStartZ, this.rightFootTargetX, this.rightFootTargetY, this.rightFootTargetZ);
				this.rightFootX = this.interpX;
				this.rightFootY = this.interpY;
				this.rightFootZ = this.interpZ;
			}
		}
		if (this.leftFootStepping) {
			this.leftFootProg += dt * stepRate;
			if (this.leftFootProg >= 1.0f) {
				this.leftFootProg = 1.0f;
				this.leftFootStepping = false;
				this.leftFootX = this.leftFootTargetX;
				this.leftFootY = this.leftFootTargetY;
				this.leftFootZ = this.leftFootTargetZ;
			} else {
				interpClimbHold(this.leftFootProg, this.leftFootStartX, this.leftFootStartY, this.leftFootStartZ, this.leftFootTargetX, this.leftFootTargetY, this.leftFootTargetZ);
				this.leftFootX = this.interpX;
				this.leftFootY = this.interpY;
				this.leftFootZ = this.interpZ;
			}
		}

		// Shift locks onto current 3D wall holds and ignores all other holds around
		if (shiftLocked) {
			return;
		}

		// Pure distance-from-body triggering (Mirror's Edge style, 2-block spacing per side = 1-block left/right stagger):
		// Each limb stays tightly coupled to its hold (right = even Y: 0,2,4...; left = odd Y: 1,3,5...)
		// until it stretches too far from the body, then snaps fast to the next hold 2 blocks ahead.
		double travelBias = clamp(velY * 0.35f, -0.75f, 0.75f);
		double handIdealY = curY + 1.45;
		double footIdealY = curY + 0.25;
		double maxHoldStretch = 1.08;
		double maxHorizStretchSq = 0.60 * 0.60;

		boolean rHandHorizFar = (sq(this.rightHandX - idealRHandX) + sq(this.rightHandZ - idealRHandZ)) > maxHorizStretchSq;
		if (!this.rightHandStepping && (Math.abs(this.rightHandY - handIdealY) > maxHoldStretch || rHandHorizFar)) {
			double targetY = quantizeRightHoldY(handIdealY + travelBias);
			if (Math.abs(targetY - this.rightHandY) >= 1.50 || rHandHorizFar) {
				this.rightHandStartX = this.rightHandX;
				this.rightHandStartY = this.rightHandY;
				this.rightHandStartZ = this.rightHandZ;
				this.rightHandTargetX = idealRHandX;
				this.rightHandTargetY = rHandHorizFar ? this.rightHandY : targetY;
				this.rightHandTargetZ = idealRHandZ;
				this.rightHandProg = 0.0f;
				this.rightHandStepping = true;
			}
		}
		boolean lHandHorizFar = (sq(this.leftHandX - idealLHandX) + sq(this.leftHandZ - idealLHandZ)) > maxHorizStretchSq;
		if (!this.leftHandStepping && (Math.abs(this.leftHandY - handIdealY) > maxHoldStretch || lHandHorizFar)) {
			double targetY = quantizeLeftHoldY(handIdealY + travelBias);
			if (Math.abs(targetY - this.leftHandY) >= 1.50 || lHandHorizFar) {
				this.leftHandStartX = this.leftHandX;
				this.leftHandStartY = this.leftHandY;
				this.leftHandStartZ = this.leftHandZ;
				this.leftHandTargetX = idealLHandX;
				this.leftHandTargetY = lHandHorizFar ? this.leftHandY : targetY;
				this.leftHandTargetZ = idealLHandZ;
				this.leftHandProg = 0.0f;
				this.leftHandStepping = true;
			}
		}

		boolean rFootHorizFar = (sq(this.rightFootX - idealRFootX) + sq(this.rightFootZ - idealRFootZ)) > maxHorizStretchSq;
		if (!this.rightFootStepping && (Math.abs(this.rightFootY - footIdealY) > maxHoldStretch || rFootHorizFar)) {
			double targetY = quantizeRightHoldY(footIdealY + travelBias);
			if (Math.abs(targetY - this.rightFootY) >= 1.50 || rFootHorizFar) {
				this.rightFootStartX = this.rightFootX;
				this.rightFootStartY = this.rightFootY;
				this.rightFootStartZ = this.rightFootZ;
				this.rightFootTargetX = idealRFootX;
				this.rightFootTargetY = rFootHorizFar ? this.rightFootY : targetY;
				this.rightFootTargetZ = idealRFootZ;
				this.rightFootProg = 0.0f;
				this.rightFootStepping = true;
			}
		}
		boolean lFootHorizFar = (sq(this.leftFootX - idealLFootX) + sq(this.leftFootZ - idealLFootZ)) > maxHorizStretchSq;
		if (!this.leftFootStepping && (Math.abs(this.leftFootY - footIdealY) > maxHoldStretch || lFootHorizFar)) {
			double targetY = quantizeLeftHoldY(footIdealY + travelBias);
			if (Math.abs(targetY - this.leftFootY) >= 1.50 || lFootHorizFar) {
				this.leftFootStartX = this.leftFootX;
				this.leftFootStartY = this.leftFootY;
				this.leftFootStartZ = this.leftFootZ;
				this.leftFootTargetX = idealLFootX;
				this.leftFootTargetY = lFootHorizFar ? this.leftFootY : targetY;
				this.leftFootTargetZ = idealLFootZ;
				this.leftFootProg = 0.0f;
				this.leftFootStepping = true;
			}
		}
	}

	public void solveClimbLegIk(
		double footX,
		double safeFootY,
		double footZ,
		double curX,
		double curY,
		double curZ,
		float climbFwdX,
		float climbFwdZ,
		float climbRightX,
		float climbRightZ,
		float sideSign,
		float stepArc,
		float maxFootDownY
	) {
		float fwdPx = (float) ((footX - curX) * climbFwdX + (footZ - curZ) * climbFwdZ) * BLOCKS_TO_MODEL_PX;
		float rightPx = (float) ((footX - curX) * climbRightX + (footZ - curZ) * climbRightZ) * BLOCKS_TO_MODEL_PX;
		float upPx = clamp((float) ((safeFootY - curY) * BLOCKS_TO_MODEL_PX), -4.0f, 9.5f);

		float hipX = -sideSign * HIP_HALF_WIDTH_PX;
		float footDx = clamp(-rightPx - hipX, -6.5f, 6.5f);
		float footDz = clamp(-fwdPx, -8.5f, 5.5f);
		float zOff = clamp(footDz * 0.35f - upPx * 0.16f - stepArc * 0.85f, -3.1f, 1.2f);
		float xRot = clamp((float) Math.asin(clamp((footDz - zOff) / LEG_LENGTH_PX, -0.82f, 0.72f)) - upPx * 0.055f - stepArc * 0.22f, -1.02f, 0.48f);
		float zRot = clamp((float) -Math.asin(clamp(footDx / LEG_LENGTH_PX, -0.42f, 0.42f)) + sideSign * (0.08f + stepArc * 0.10f), -0.45f, 0.45f);
		float yOff = clamp(-upPx * 0.48f - stepArc * 0.90f, -3.4f, maxFootDownY);

		this.legOutZOff = zOff;
		this.legOutXRot = xRot;
		this.legOutZRot = zRot;
		this.legOutYOff = yOff;
	}

	private void interpClimbHold(float prog, double startX, double startY, double startZ, double targetX, double targetY, double targetZ) {
		float s = HydrostatMath.smooth01(prog);
		float offWall = Mth.sin(prog * Mth.PI) * 0.10f;
		this.interpX = Mth.lerp(s, startX, targetX) + this.wallNormalX * offWall;
		this.interpY = Mth.lerp(s, startY, targetY);
		this.interpZ = Mth.lerp(s, startZ, targetZ) + this.wallNormalZ * offWall;
	}

	private static double quantizeRightHoldY(double worldY) {
		// 1 hold every 2 blocks on right side (..., 0.0, 2.0, 4.0, ...)
		return Math.round(worldY * 0.5) * 2.0;
	}

	private static double quantizeLeftHoldY(double worldY) {
		// 1 hold every 2 blocks on left side, staggered 1 block from right (..., 1.0, 3.0, 5.0, ...)
		return Math.floor(worldY * 0.5) * 2.0 + 1.0;
	}

	private static double sq(double v) {
		return v * v;
	}

	private static float clamp(float value, float min, float max) {
		return HydrostatMath.clampFiniteZero(value, min, max);
	}
}
