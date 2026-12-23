package dev.ludoista.hydrostat.client.physics.locomotion;

import net.minecraft.util.Mth;
import dev.ludoista.hydrostat.client.physics.math.HydrostatMath;

/**
 * Shared zero-allocation biomechanical helpers for both vanilla ladder climbing
 * ({@code HydrostatEntityState}) and parkour wall-hang / traverse / climb-up
 * ({@link ParkourReactiveSolver}).
 * <p>
 * Centralizes wall-facing yaw conversion, 3D spherical shoulder-to-hold IK,
 * top-out drape constants, and anatomical look-behind ("spotting") torso/head/arm
 * decomposition so ladders and {@code CAT_HANG}/{@code CAT_TRAVERSE}/{@code CAT_CLIMB}
 * share identical body-to-wall geometry and visual language.
 */
public final class ClimbPoseHelper {
	// Shared ladder / Cat Hang body-to-wall geometry
	public static final float WALL_TORSO_PITCH_RAD = 0.12f;
	public static final float WALL_TORSO_Z_OFF_PX = 0.45f;

	// Shared ladder top-out / Cat Climb-Up drape constants
	public static final float TOP_OUT_TORSO_PITCH_RAD = 0.44f;
	public static final float TOP_OUT_TORSO_Y_OFF_PX = 1.15f;
	public static final float TOP_OUT_TORSO_Z_OFF_PX = -2.35f;
	public static final float TOP_OUT_HEAD_PITCH_RAD = -0.20f;
	public static final float TOP_OUT_ARM_X_ROT = -0.88f;
	public static final float TOP_OUT_ARM_Z_ROT = 0.26f;
	public static final float TOP_OUT_ARM_Z_OFF_PX = -1.15f;

	public static final float TOP_OUT_LEAD_LEG_X_ROT = -0.84f;
	public static final float TOP_OUT_LEAD_LEG_Y_OFF_PX = -2.4f;
	public static final float TOP_OUT_LEAD_LEG_Z_OFF_PX = -2.2f;
	public static final float TOP_OUT_TRAIL_LEG_X_ROT = 0.26f;
	public static final float TOP_OUT_TRAIL_LEG_Y_OFF_PX = 0.35f;
	public static final float TOP_OUT_TRAIL_LEG_Z_OFF_PX = 0.8f;

	// Anatomical look-behind ("spotting") thresholds (degrees)
	public static final float SPOTTING_START_DEG = 65.0f;
	public static final float SPOTTING_FULL_DEG = 145.0f;
	public static final float SPOTTING_ARM_RELEASE_START_DEG = 105.0f;
	public static final float SPOTTING_ARM_RELEASE_FULL_DEG = 145.0f;
	public static final float MAX_ANATOMICAL_HEAD_YAW_DEG = 80.0f;
	public static final float MAX_SPOTTING_TORSO_YAW_RAD = 45.0f * Mth.DEG_TO_RAD;

	// Shared 3-point released-arm pose when looking behind over a shoulder
	public static final float SPOTTING_RELEASED_ARM_X_ROT = 0.56f;
	public static final float SPOTTING_RELEASED_ARM_Z_ROT = 0.88f;
	public static final float SPOTTING_RELEASED_ARM_Z_OFF_PX = 1.35f;

	private ClimbPoseHelper() {
	}

	/**
	 * Pre-allocated output holder for {@link #solveSphericalArmToHold} (zero heap allocation).
	 */
	public static final class ArmIkResult {
		public float xRot;
		public float zRot;
		public float zOffPx;
	}

	/**
	 * Pre-allocated output holder for {@link #solveSpotting} (zero heap allocation).
	 */
	public static final class SpottingResult {
		public float clampedHeadYawRad;
		public float torsoYawRad;
		public float torsoPitchDeltaRad;
		public float torsoRollDeltaRad;
		public float torsoZOffDeltaPx;
		public float rightArmRelease;
		public float leftArmRelease;
	}

	/**
	 * Converts an outward wall normal {@code (faceNormalX, faceNormalZ)} into the Minecraft yaw (degrees)
	 * facing directly into the wall ({@code -faceNormal}).
	 */
	public static float computeWallFacingYawDeg(float faceNormalX, float faceNormalZ) {
		return (float) Math.toDegrees(Math.atan2(faceNormalX, -faceNormalZ));
	}

	/**
	 * Shared 3D spherical shoulder-to-hold solver used by both ladder climbing and Cat Hang/Traverse.
	 * Projects the shoulder-to-hold delta into the wall-facing model frame and converts to
	 * {@code PlayerModel} arm local space ({@code vx = -right, vy = -up, vz = -fwd}).
	 */
	public static void solveSphericalArmToHold(
		double shX,
		double shY,
		double shZ,
		double holdX,
		double holdY,
		double holdZ,
		float fwdX,
		float fwdZ,
		float rightX,
		float rightZ,
		float sideSign,
		float handArc,
		ArmIkResult out
	) {
		double dx = holdX - shX;
		double dy = holdY - shY;
		double dz = holdZ - shZ;

		float fwdPx = clamp((float) (dx * fwdX + dz * fwdZ) * 16.0f, -7.5f, 9.5f);
		float rightPx = clamp((float) (dx * rightX + dz * rightZ) * 16.0f, -9.5f, 9.5f);
		float upPx = clamp((float) (dy * 16.0f), -9.0f, 9.5f);

		float vx = -rightPx;
		float vy = -upPx;
		float vz = -(fwdPx + handArc * 1.4f);
		float yzLen = Math.max(2.0f, Mth.sqrt(vy * vy + vz * vz));

		float rawPitch = (float) Math.atan2(vz, vy);
		if (upPx > 1.5f && rawPitch > 1.25f) {
			rawPitch -= Mth.TWO_PI;
		}
		float minPitch = upPx > 1.5f ? -3.65f : -2.45f;
		out.xRot = clamp(rawPitch, minPitch, 0.95f);
		out.zRot = clamp((float) Math.atan2(-vx, yzLen) + sideSign * (0.08f + handArc * 0.20f), -1.35f, 1.35f);
		out.zOffPx = clamp(-fwdPx * 0.18f, -2.2f, 0.8f);
	}

	/**
	 * Decomposes a player's head yaw relative to the wall ({@code relHeadYawDeg = wrapDegrees(headYaw - wallFacingYaw)})
	 * into an anatomically safe spotting pose:
	 * <ul>
	 *   <li>{@code |relHeadYawDeg| <= 65°}: firm wall-facing posture, zero twist or arm release.</li>
	 *   <li>{@code |relHeadYawDeg| > 65°}: clamps {@code head.yRot} to {@code ±80°}, transfers excess rotation into
	 *       torso twist ({@code body.yRot} up to {@code ±45°}) and slight lean-out away from the wall.</li>
	 *   <li>{@code |relHeadYawDeg| > 105°}: smoothly eases the look-side arm off the ledge into a Cat-to-Cat
	 *       ready/balance posture while keeping the opposite hand anchored and feet braced.</li>
	 * </ul>
	 */
	public static void solveSpotting(float relHeadYawDeg, float activeWeight, SpottingResult out) {
		float wrapped = Mth.wrapDegrees(relHeadYawDeg);
		float absDeg = Math.abs(wrapped);
		float sign = wrapped >= 0.0f ? 1.0f : -1.0f;

		out.clampedHeadYawRad = clamp(wrapped, -MAX_ANATOMICAL_HEAD_YAW_DEG, MAX_ANATOMICAL_HEAD_YAW_DEG) * Mth.DEG_TO_RAD;

		float lookAway = smoothstep(SPOTTING_START_DEG, SPOTTING_FULL_DEG, absDeg) * clamp(activeWeight, 0.0f, 1.0f);
		out.torsoYawRad = sign * MAX_SPOTTING_TORSO_YAW_RAD * lookAway;
		out.torsoPitchDeltaRad = -0.22f * lookAway;
		out.torsoRollDeltaRad = -sign * 0.16f * lookAway;
		out.torsoZOffDeltaPx = 1.45f * lookAway;

		out.rightArmRelease = smoothstep(SPOTTING_ARM_RELEASE_START_DEG, SPOTTING_ARM_RELEASE_FULL_DEG, wrapped)
			* clamp(activeWeight, 0.0f, 1.0f);
		out.leftArmRelease = smoothstep(SPOTTING_ARM_RELEASE_START_DEG, SPOTTING_ARM_RELEASE_FULL_DEG, -wrapped)
			* clamp(activeWeight, 0.0f, 1.0f);
	}

	private static float smoothstep(float edge0, float edge1, float x) {
		return HydrostatMath.smoothstep(edge0, edge1, x);
	}

	private static float clamp(float value, float min, float max) {
		return HydrostatMath.clampFiniteZero(value, min, max);
	}
}
