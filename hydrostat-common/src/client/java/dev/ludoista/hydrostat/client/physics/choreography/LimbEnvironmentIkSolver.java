package dev.ludoista.hydrostat.client.physics.choreography;

import dev.ludoista.hydrostat.client.physics.math.HydrostatMath;
import dev.ludoista.hydrostat.client.physics.probe.EnvironmentContextProbe;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;

/**
 * Zero-allocation limb-vs-environment IK solver:
 * analytic grounded leg IK, world-space wall-touching hand spherical IK,
 * and 3D block collision anti-clipping arm projection.
 */
public final class LimbEnvironmentIkSolver {
	private static final float MAX_VISUAL_OFFSET_PX = 4.0f;
	private static final float LEG_LENGTH_PX = 12.0f;
	private static final float ARM_LENGTH_PX = 10.5f;
	private static final float ARM_LENGTH_BLOCKS = ARM_LENGTH_PX / 16.0f;
	private static final float SHOULDER_X_PX = 5.0f;
	private static final float SHOULDER_HEIGHT_BLOCKS = 1.375f;
	private static final float BLOCKS_TO_MODEL_PX = 16.0f;

	// World-space wall-touching hand anchors
	private boolean rightWallAnchorActive;
	private double rightWallAnchorX;
	private double rightWallAnchorY;
	private double rightWallAnchorZ;
	private boolean leftWallAnchorActive;
	private double leftWallAnchorX;
	private double leftWallAnchorY;
	private double leftWallAnchorZ;

	// Scratch outputs (zero allocation)
	public float legIkOutXOff;
	public float legIkOutYOff;
	public float legIkOutZOff;
	public float legIkOutXRot;
	public float legIkOutZRot;

	public float wallIkOutXRot;
	public float wallIkOutZRot;
	public float wallIkOutXOff;
	public float wallIkOutZOff;

	public float antiClipOutXRot;
	public float antiClipOutZRot;

	public void reset() {
		this.rightWallAnchorActive = false;
		this.leftWallAnchorActive = false;
	}

	public void solveGroundedLegIk(
		float hipXSignPx,
		float localRightBlocks,
		float localFwdBlocks,
		float relUpBlocks,
		float crouchModelYOffsetPx,
		float effectiveHipShiftXPx,
		float crouchHipZPx,
		boolean isCrouching,
		float legXPivotShare,
		float maxLegXPivot,
		float fwdPivotShare,
		float backPivotShare,
		float scoopLeadPx,
		float landingKneeFwdPx,
		float kneeTuckZPx,
		float kneeTuckYPx,
		float maxLegZFwdPivot,
		float maxLegZBackPivot,
		float maxLegXRotAsin,
		float maxLegZRotAsin
	) {
		float footModelX = -localRightBlocks * BLOCKS_TO_MODEL_PX;
		float footModelZ = -localFwdBlocks * BLOCKS_TO_MODEL_PX;
		float footModelY = 24.0f - crouchModelYOffsetPx - relUpBlocks * BLOCKS_TO_MODEL_PX;

		float dxPx = footModelX - (hipXSignPx + effectiveHipShiftXPx);
		float dzPx = footModelZ - crouchHipZPx;
		float legXOff = clamp(effectiveHipShiftXPx + dxPx * legXPivotShare, -maxLegXPivot, maxLegXPivot);
		float baseZOff = dzPx < 0.0f ? (dzPx * fwdPivotShare) : (dzPx * backPivotShare);
		float legZOff = isCrouching
			? clamp(-MAX_VISUAL_OFFSET_PX + (footModelZ - 2.0f) * 0.12f, -MAX_VISUAL_OFFSET_PX, -2.6f)
			: clamp(baseZOff + scoopLeadPx - landingKneeFwdPx + kneeTuckZPx, -maxLegZFwdPivot, maxLegZBackPivot);
		float remX = footModelX - (hipXSignPx + legXOff);
		float remZ = dzPx - legZOff;
		float legXRot = (float) Math.asin(clamp(remZ / LEG_LENGTH_PX, -maxLegXRotAsin, maxLegXRotAsin));
		float legZRot = (float) -Math.asin(clamp(remX / LEG_LENGTH_PX, -maxLegZRotAsin, maxLegZRotAsin));
		float vertProj = LEG_LENGTH_PX * Mth.cos(legXRot) * Mth.cos(legZRot);
		float legYOff = clamp((footModelY - vertProj) - 12.0f + kneeTuckYPx, -MAX_VISUAL_OFFSET_PX, MAX_VISUAL_OFFSET_PX);

		this.legIkOutXOff = legXOff;
		this.legIkOutYOff = legYOff;
		this.legIkOutZOff = legZOff;
		this.legIkOutXRot = legXRot;
		this.legIkOutZRot = legZRot;
	}

	public float solveWallHandIk(
		EnvironmentContextProbe envProbe,
		boolean right,
		float nonSwimWeight,
		float climbBlend,
		boolean emptyFree,
		float horizSpeed,
		float ctxScale,
		double curX,
		double curY,
		double curZ,
		float forwardX,
		float forwardZ,
		float rightX,
		float rightZ,
		float armTargetXRot,
		float armTargetZRot,
		float armTargetXOff,
		float armTargetZOff
	) {
		this.wallIkOutXRot = armTargetXRot;
		this.wallIkOutZRot = armTargetZRot;
		this.wallIkOutXOff = armTargetXOff;
		this.wallIkOutZOff = armTargetZOff;

		boolean anchorActive = right ? this.rightWallAnchorActive : this.leftWallAnchorActive;
		boolean hasSideWall = right ? envProbe.hasRightWall : envProbe.hasLeftWall;
		float sideWallDist = right ? envProbe.rightWallDist : envProbe.leftWallDist;
		float wallDistGate = anchorActive ? 0.80f : 0.64f;
		float wallSpeedGate = anchorActive ? 4.2f : 3.4f;
		boolean wantWall = nonSwimWeight > 0.40f
			&& climbBlend < 0.20f
			&& emptyFree
			&& ((hasSideWall && sideWallDist < wallDistGate)
				|| (envProbe.hasFrontWall && envProbe.frontWallDist < wallDistGate && horizSpeed < wallSpeedGate));

		if (!wantWall) {
			if (right) {
				this.rightWallAnchorActive = false;
			} else {
				this.leftWallAnchorActive = false;
			}
			return 0.0f;
		}

		boolean useFront = envProbe.hasFrontWall
			&& horizSpeed < wallSpeedGate
			&& (!hasSideWall || envProbe.frontWallDist < sideWallDist + 0.08f);

		double targetHitX = useFront ? envProbe.frontWallHitX : (right ? envProbe.rightWallHitX : envProbe.leftWallHitX);
		double targetHitY = useFront ? envProbe.frontWallHitY : (right ? envProbe.rightWallHitY : envProbe.leftWallHitY);
		double targetHitZ = useFront ? envProbe.frontWallHitZ : (right ? envProbe.rightWallHitZ : envProbe.leftWallHitZ);
		float prox = useFront
			? envProbe.frontWallProximity * (1.0f - clamp(horizSpeed / wallSpeedGate, 0.0f, 1.0f))
			: (right ? envProbe.rightWallProximity : envProbe.leftWallProximity);

		double anchorX = right ? this.rightWallAnchorX : this.leftWallAnchorX;
		double anchorY = right ? this.rightWallAnchorY : this.leftWallAnchorY;
		double anchorZ = right ? this.rightWallAnchorZ : this.leftWallAnchorZ;
		if (!anchorActive || (sq(targetHitX - anchorX) + sq(targetHitY - anchorY) + sq(targetHitZ - anchorZ)) > 0.34 * 0.34) {
			anchorX = targetHitX;
			anchorY = targetHitY;
			anchorZ = targetHitZ;
			if (right) {
				this.rightWallAnchorX = anchorX;
				this.rightWallAnchorY = anchorY;
				this.rightWallAnchorZ = anchorZ;
				this.rightWallAnchorActive = true;
			} else {
				this.leftWallAnchorX = anchorX;
				this.leftWallAnchorY = anchorY;
				this.leftWallAnchorZ = anchorZ;
				this.leftWallAnchorActive = true;
			}
		}

		float sideSign = right ? 1.0f : -1.0f;
		float wallBlend = clamp(prox * ctxScale * nonSwimWeight, 0.0f, 1.0f);
		float shWorldX = (float) (curX + sideSign * rightX * (SHOULDER_X_PX / BLOCKS_TO_MODEL_PX));
		float shWorldY = (float) (curY + SHOULDER_HEIGHT_BLOCKS);
		float shWorldZ = (float) (curZ + sideSign * rightZ * (SHOULDER_X_PX / BLOCKS_TO_MODEL_PX));

		float dWX = (float) (anchorX - shWorldX);
		float dWY = (float) (anchorY - shWorldY);
		float dWZ = (float) (anchorZ - shWorldZ);

		float localFwdPx = (dWX * forwardX + dWZ * forwardZ) * BLOCKS_TO_MODEL_PX;
		float localRightPx = (dWX * rightX + dWZ * rightZ) * BLOCKS_TO_MODEL_PX;
		float localDownPx = -dWY * BLOCKS_TO_MODEL_PX;

		float vx = -localRightPx;
		float vy = localDownPx;
		float vz = -localFwdPx;

		if (useFront) {
			float safeFwdPx = clamp(localFwdPx - 1.85f, 1.4f, ARM_LENGTH_PX * 0.78f);
			vz = -safeFwdPx;
			float remSq = Math.max(4.0f, ARM_LENGTH_PX * ARM_LENGTH_PX - safeFwdPx * safeFwdPx);
			float remLen = Mth.sqrt(remSq);
			vx = -sideSign * remLen * 0.38f;
			vy = remLen * 0.92f;
		} else if (Math.abs(vx) < ARM_LENGTH_PX * 0.85f) {
			float safeSide = Math.copySign(Math.max(1.4f, Math.abs(vx) - 1.6f), vx);
			vx = safeSide;
			float neededTangent = Mth.sqrt(Math.max(1.0f, ARM_LENGTH_PX * ARM_LENGTH_PX - vx * vx));
			float curTangent = Mth.sqrt(vy * vy + vz * vz);
			if (curTangent < neededTangent) {
				vz = -neededTangent * 0.62f;
				vy = neededTangent * 0.78f;
			}
		}

		float len = Mth.sqrt(vx * vx + vy * vy + vz * vz);
		if (len > 1.0e-3f) {
			float ux = vx / len;
			float uy = vy / len;
			float uz = vz / len;
			float ikXRot = (float) Math.asin(clamp(uz, -0.92f, 0.92f));
			float ikZRot = right
				? clamp((float) Math.atan2(-ux, uy), -0.35f, 1.35f)
				: clamp((float) Math.atan2(-ux, uy), -1.35f, 0.35f);
			this.wallIkOutXRot = Mth.lerp(wallBlend, armTargetXRot, ikXRot);
			this.wallIkOutZRot = Mth.lerp(wallBlend, armTargetZRot, ikZRot);
			this.wallIkOutXOff = armTargetXOff + (useFront ? 0.0f : -sideSign * 0.35f) * wallBlend;
			this.wallIkOutZOff = armTargetZOff + (useFront ? 0.55f : -0.25f) * wallBlend;
		}
		return wallBlend;
	}

	public void projectArmOutOfBlocks(
		EnvironmentContextProbe envProbe,
		Level level,
		double shWorldX,
		double shWorldY,
		double shWorldZ,
		float forwardX,
		float forwardZ,
		float rightX,
		float rightZ,
		float desiredXRot,
		float desiredZRot,
		boolean isRight
	) {
		this.antiClipOutXRot = desiredXRot;
		this.antiClipOutZRot = desiredZRot;
		if (level == null) {
			return;
		}

		if (isArmPoseClear(envProbe, level, shWorldX, shWorldY, shWorldZ, forwardX, forwardZ, rightX, rightZ, desiredXRot, desiredZRot)) {
			return;
		}

		// Try resting the hand cleanly on top of a waist-high surface if headroom above is clear
		float cosX = Mth.cos(desiredXRot);
		float sinX = Mth.sin(desiredXRot);
		float cosZ = Mth.cos(desiredZRot);
		float sinZ = Mth.sin(desiredZRot);
		float localRight = ARM_LENGTH_BLOCKS * cosX * sinZ;
		float localFwd = -ARM_LENGTH_BLOCKS * sinX;
		float localUp = -ARM_LENGTH_BLOCKS * cosX * cosZ;
		double handWX = shWorldX + forwardX * localFwd + rightX * localRight;
		double handWY = shWorldY + localUp;
		double handWZ = shWorldZ + forwardZ * localFwd + rightZ * localRight;

		double topY = envProbe.sampleSolidTopY(level, handWX, handWY, handWZ);
		if (!Double.isNaN(topY) && topY <= shWorldY + 0.16 && !envProbe.isPointInsideSolid(level, handWX, topY + 0.14, handWZ)) {
			float neededUp = (float) ((topY + 0.08) - shWorldY);
			float liftAngle = clamp((neededUp - localUp) * 1.85f, 0.25f, 1.15f);
			float candX = clamp(desiredXRot - liftAngle, -1.55f, 0.85f);
			if (isArmPoseClear(envProbe, level, shWorldX, shWorldY, shWorldZ, forwardX, forwardZ, rightX, rightZ, candX, desiredZRot)) {
				this.antiClipOutXRot = candX;
				this.antiClipOutZRot = desiredZRot;
				return;
			}
		}

		// Reposition the hand across collision-free escape directions (retracting down, outward, inward, or behind hip)
		float outSign = isRight ? 1.0f : -1.0f;
		// 1. Retract slightly down & outward along the wall face
		float c1X = clamp(desiredXRot * 0.35f + 0.08f, -0.45f, 0.45f);
		float c1Z = outSign * clamp(Math.abs(desiredZRot) + 0.28f, 0.24f, 0.72f);
		if (isArmPoseClear(envProbe, level, shWorldX, shWorldY, shWorldZ, forwardX, forwardZ, rightX, rightZ, c1X, c1Z)) {
			this.antiClipOutXRot = c1X;
			this.antiClipOutZRot = c1Z;
			return;
		}
		// 2. Drop hand cleanly beside the hip (zero forward penetration)
		float c2X = 0.12f;
		float c2Z = outSign * 0.14f;
		if (isArmPoseClear(envProbe, level, shWorldX, shWorldY, shWorldZ, forwardX, forwardZ, rightX, rightZ, c2X, c2Z)) {
			this.antiClipOutXRot = c2X;
			this.antiClipOutZRot = c2Z;
			return;
		}
		// 3. Tuck hand close to torso / slightly behind hip (escapes tight side walls and front corners)
		float c3X = 0.36f;
		float c3Z = outSign * 0.06f;
		if (isArmPoseClear(envProbe, level, shWorldX, shWorldY, shWorldZ, forwardX, forwardZ, rightX, rightZ, c3X, c3Z)) {
			this.antiClipOutXRot = c3X;
			this.antiClipOutZRot = c3Z;
			return;
		}
		// 4. Fallback: pull hand cleanly back beside/behind the body
		this.antiClipOutXRot = 0.28f;
		this.antiClipOutZRot = outSign * 0.10f;
	}

	public boolean isArmPoseClear(
		EnvironmentContextProbe envProbe,
		Level level,
		double shWorldX,
		double shWorldY,
		double shWorldZ,
		float forwardX,
		float forwardZ,
		float rightX,
		float rightZ,
		float xRot,
		float zRot
	) {
		float cosX = Mth.cos(xRot);
		float sinX = Mth.sin(xRot);
		float cosZ = Mth.cos(zRot);
		float sinZ = Mth.sin(zRot);

		float dirRight = cosX * sinZ;
		float dirFwd = -sinX;
		float dirUp = -cosX * cosZ;

		double midLen = ARM_LENGTH_BLOCKS * 0.62;
		if (envProbe.isPointInsideSolid(
			level,
			shWorldX + (forwardX * dirFwd + rightX * dirRight) * midLen,
			shWorldY + dirUp * midLen,
			shWorldZ + (forwardZ * dirFwd + rightZ * dirRight) * midLen
		)) {
			return false;
		}
		return !envProbe.isPointInsideSolid(
			level,
			shWorldX + (forwardX * dirFwd + rightX * dirRight) * ARM_LENGTH_BLOCKS,
			shWorldY + dirUp * ARM_LENGTH_BLOCKS,
			shWorldZ + (forwardZ * dirFwd + rightZ * dirRight) * ARM_LENGTH_BLOCKS
		);
	}

	private static double sq(double v) {
		return v * v;
	}

	private static float clamp(float value, float min, float max) {
		return HydrostatMath.clampFiniteZero(value, min, max);
	}
}
