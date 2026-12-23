package dev.ludoista.parcours.client.debug;

import dev.ludoista.parcours.physics.VoxelColumnProbe;
import dev.ludoista.parcours.state.CatState;
import dev.ludoista.parcours.state.ParkourState;
import dev.ludoista.parcours.state.VaultType;
import java.util.Locale;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;

/**
 * Evaluates 3rd-person {@code PlayerModel} forward kinematics from Hydrostat's 64-float debug snapshot:
 * world-space body/head/foot/hand positions, visual block clipping, hand-to-anchor 3D error for grip
 * maneuvers (Pole, Ceiling Grip, Cat Hang, Vault), and tick-to-tick pose discontinuity/snap detection.
 */
final class TelemetryPoseEvaluator {
	private static final float SNAP_ROT_THRESHOLD_RAD = 0.55f;
	private static final float SNAP_OFF_THRESHOLD_PX = 3.5f;
	static final double HAND_DETACH_THRESHOLD_BLOCKS = 0.48;

	// World coordinates computed on the current tick
	double headTopX, headTopY, headTopZ;
	double neckX, neckY, neckZ;
	double waistX, waistY, waistZ;
	double footRX, footRY, footRZ;
	double footLX, footLY, footLZ;
	double handRX, handRY, handRZ;
	double handLX, handLY, handLZ;

	// Hand-to-anchor diagnostics (NaN when no grip anchor is active)
	double rightHandAnchorErr = Double.NaN;
	double leftHandAnchorErr = Double.NaN;
	String activeAnchorLabel = "";

	// Tick-to-tick pose snap diagnostics
	float maxRotJumpRad;
	float maxOffJumpPx;
	String snapDetail = "";

	// Clipping output
	String visClipStr = "";

	private final float[] prevPose = new float[36];
	private boolean hasPrevPose;
	private final BlockPos.MutableBlockPos scanPos = new BlockPos.MutableBlockPos();
	private final StringBuilder sb = new StringBuilder(256);

	void reset() {
		this.hasPrevPose = false;
		this.maxRotJumpRad = 0.0f;
		this.maxOffJumpPx = 0.0f;
		this.snapDetail = "";
		this.visClipStr = "";
		this.rightHandAnchorErr = Double.NaN;
		this.leftHandAnchorErr = Double.NaN;
		this.activeAnchorLabel = "";
	}

	void evaluate(LocalPlayer player, ParkourState state, float[] pose) {
		Level level = player.level();
		double px = player.getX();
		double py = player.getY();
		double pz = player.getZ();

		boolean crouch = player.isCrouching();
		float crouchBodyY = crouch ? 3.2f : 0.0f;
		float crouchHeadY = crouch ? 4.2f : 0.0f;
		float crouchShift = crouch ? 2.0f : 0.0f;
		float crouchBodyXRot = crouch ? 0.50f : 0.0f;
		float crouchArmXRot = crouch ? 0.40f : 0.0f;
		float crouchLegZ = crouch ? 4.0f : 0.0f;

		// PlayerModel basis in world space (verified in AGENTS.md §3):
		// forward = (-sin(yaw), +cos(yaw)), right = (-cos(yaw), -sin(yaw))
		// local -X = right, local +Y = down, local -Z = forward
		float bodyYawRad = pose[47] * Mth.DEG_TO_RAD;
		double fwdX = -Mth.sin(bodyYawRad);
		double fwdZ = Mth.cos(bodyYawRad);
		double rightX = -Mth.cos(bodyYawRad);
		double rightZ = -Mth.sin(bodyYawRad);

		// 1. Neck & Waist (Body pivot at (0, 0, 0), length 12 px along +Y)
		float bodyX = pose[0];
		float bodyY = crouchShift + crouchBodyY + pose[1];
		float bodyZ = pose[2];
		float finalBodyX = crouchBodyXRot + pose[3];
		float finalBodyY = pose[4];
		float finalBodyZ = pose[5];
		toWorld(px, py, pz, fwdX, fwdZ, rightX, rightZ, bodyX, bodyY, bodyZ, 0);

		float[] vec = rotateZYX(0.0f, 12.0f, 0.0f, finalBodyX, finalBodyY, finalBodyZ);
		toWorld(px, py, pz, fwdX, fwdZ, rightX, rightZ, bodyX + vec[0], bodyY + vec[1], bodyZ + vec[2], 1);

		// 2. Head Top (Head pivot at (0, 0, 0), top at (0, -8, 0))
		float headX = pose[6];
		float headY = crouchShift + crouchHeadY + pose[7];
		float headZ = pose[8];
		float finalHeadX = player.getXRot() * Mth.DEG_TO_RAD + pose[9];
		float finalHeadY = Mth.wrapDegrees(player.yHeadRot - pose[47]) * Mth.DEG_TO_RAD + pose[10];
		float finalHeadZ = pose[11];
		float[] headVec = rotateZYX(0.0f, -8.0f, 0.0f, finalHeadX, finalHeadY, finalHeadZ);
		toWorld(px, py, pz, fwdX, fwdZ, rightX, rightZ, headX + headVec[0], headY + headVec[1], headZ + headVec[2], 2);

		// 3. Right & Left Hands (RightArm pivot (-5, 2, 0), LeftArm pivot (+5, 2, 0), tip at (0, +10, 0))
		float rArmX = -5.0f + pose[12];
		float rArmY = crouchShift + 2.0f + crouchBodyY + pose[13];
		float rArmZ = pose[14];
		float[] rHandVec = rotateZYX(0.0f, 10.0f, 0.0f, crouchArmXRot + pose[15], pose[16], pose[17]);
		toWorld(px, py, pz, fwdX, fwdZ, rightX, rightZ, rArmX + rHandVec[0], rArmY + rHandVec[1], rArmZ + rHandVec[2], 3);

		float lArmX = 5.0f + pose[18];
		float lArmY = crouchShift + 2.0f + crouchBodyY + pose[19];
		float lArmZ = pose[20];
		float[] lHandVec = rotateZYX(0.0f, 10.0f, 0.0f, crouchArmXRot + pose[21], pose[22], pose[23]);
		toWorld(px, py, pz, fwdX, fwdZ, rightX, rightZ, lArmX + lHandVec[0], lArmY + lHandVec[1], lArmZ + lHandVec[2], 4);

		// 4. Right & Left Feet (RightLeg pivot (-1.9, 12, 0), LeftLeg pivot (+1.9, 12, 0), tip at (0, +12, 0))
		float vanillaRLegX = pose[42];
		float rLegX = -1.9f + pose[24];
		float rLegY = crouchShift + 12.0f + pose[25];
		float rLegZ = crouchLegZ + pose[26];
		float[] rFootVec = rotateZYX(0.0f, 12.0f, 0.0f, vanillaRLegX + pose[27], pose[28], pose[29]);
		toWorld(px, py, pz, fwdX, fwdZ, rightX, rightZ, rLegX + rFootVec[0], rLegY + rFootVec[1], rLegZ + rFootVec[2], 5);

		float lLegX = 1.9f + pose[30];
		float lLegY = crouchShift + 12.0f + pose[31];
		float lLegZ = crouchLegZ + pose[32];
		float[] lFootVec = rotateZYX(0.0f, 12.0f, 0.0f, -vanillaRLegX + pose[33], pose[34], pose[35]);
		toWorld(px, py, pz, fwdX, fwdZ, rightX, rightZ, lLegX + lFootVec[0], lLegY + lFootVec[1], lLegZ + lFootVec[2], 6);

		// 5. Visual clipping scan
		this.sb.setLength(0);
		checkVisPoint(level, "HEAD_TOP", this.headTopX, this.headTopY, this.headTopZ);
		checkVisPoint(level, "NECK", this.neckX, this.neckY, this.neckZ);
		checkVisPoint(level, "WAIST", this.waistX, this.waistY, this.waistZ);
		checkVisPoint(level, "FOOT_R", this.footRX, this.footRY, this.footRZ);
		checkVisPoint(level, "FOOT_L", this.footLX, this.footLY, this.footLZ);
		this.visClipStr = this.sb.toString();

		// 6. Hand-to-anchor 3D error for active grip maneuvers
		evaluateHandAnchorError(state);

		// 7. Tick-to-tick pose snap / discontinuity check
		evaluatePoseSnap(pose);
	}

	private void evaluateHandAnchorError(ParkourState state) {
		this.rightHandAnchorErr = Double.NaN;
		this.leftHandAnchorErr = Double.NaN;
		this.activeAnchorLabel = "";

		if (state.bar.poleHoldActive || state.bar.poleSpinActive) {
			// Distance from each hand to the vertical pole axis at the hand's own Y (radial grip error)
			this.activeAnchorLabel = state.bar.poleSpinActive ? "POLE_SPIN" : "POLE_HOLD";
			this.rightHandAnchorErr = Math.hypot(this.handRX - state.bar.poleX, this.handRZ - state.bar.poleZ);
			this.leftHandAnchorErr = Math.hypot(this.handLX - state.bar.poleX, this.handLZ - state.bar.poleZ);
		} else if (state.bar.ceilingGripActive) {
			// Vertical distance from each hand tip to ceilingGripY
			this.activeAnchorLabel = "CEILING_GRIP";
			this.rightHandAnchorErr = Math.abs(this.handRY - state.bar.ceilingGripY);
			this.leftHandAnchorErr = Math.abs(this.handLY - state.bar.ceilingGripY);
		} else if (state.cat.state != CatState.NONE) {
			this.activeAnchorLabel = "CAT_" + state.cat.state;
			this.rightHandAnchorErr = dist3(this.handRX, this.handRY, this.handRZ, state.cat.ledgeAnchorX, state.cat.ledgeAnchorY, state.cat.ledgeAnchorZ);
			this.leftHandAnchorErr = dist3(this.handLX, this.handLY, this.handLZ, state.cat.ledgeAnchorX, state.cat.ledgeAnchorY, state.cat.ledgeAnchorZ);
		} else if (state.vault.vaultActiveTicks > 0 && state.vault.activeVaultType != VaultType.NONE) {
			this.activeAnchorLabel = "VAULT_" + state.vault.activeVaultType;
			if (state.vault.handSide >= 0) {
				this.rightHandAnchorErr = dist3(this.handRX, this.handRY, this.handRZ, state.vault.anchorX, state.vault.anchorY, state.vault.anchorZ);
			}
			if (state.vault.handSide <= 0) {
				this.leftHandAnchorErr = dist3(this.handLX, this.handLY, this.handLZ, state.vault.anchorX, state.vault.anchorY, state.vault.anchorZ);
			}
		}
	}

	private void evaluatePoseSnap(float[] pose) {
		this.maxRotJumpRad = 0.0f;
		this.maxOffJumpPx = 0.0f;
		this.snapDetail = "";
		if (this.hasPrevPose) {
			String worstPart = "";
			String worstChan = "";
			float worstVal = 0.0f;
			boolean worstIsRot = false;
			for (int part = 0; part < 6; part++) {
				int base = part * 6;
				for (int c = 0; c < 3; c++) {
					float dOff = Math.abs(pose[base + c] - this.prevPose[base + c]);
					if (dOff > this.maxOffJumpPx) {
						this.maxOffJumpPx = dOff;
						if (dOff > SNAP_OFF_THRESHOLD_PX && (!worstIsRot || dOff > worstVal * 5.0f)) {
							worstPart = partName(part);
							worstChan = offChanName(c);
							worstVal = dOff;
							worstIsRot = false;
						}
					}
				}
				for (int c = 3; c < 6; c++) {
					float diff = wrapRadians(pose[base + c] - this.prevPose[base + c]);
					float dRot = Math.abs(diff);
					if (dRot > this.maxRotJumpRad) {
						this.maxRotJumpRad = dRot;
						if (dRot > SNAP_ROT_THRESHOLD_RAD) {
							worstPart = partName(part);
							worstChan = rotChanName(c);
							worstVal = dRot;
							worstIsRot = true;
						}
					}
				}
			}
			if (!worstPart.isEmpty()) {
				this.snapDetail = String.format(
					Locale.ROOT, "%s.%s=%+.2f%s",
					worstPart, worstChan, worstVal, worstIsRot ? "rad" : "px"
				);
			}
		}
		System.arraycopy(pose, 0, this.prevPose, 0, 36);
		this.hasPrevPose = true;
	}

	boolean hasHandDetachAnomaly() {
		if (this.activeAnchorLabel.isEmpty()) {
			return false;
		}
		if ("POLE_SPIN".equals(this.activeAnchorLabel)) {
			// During POLE_SPIN only the inner arm grips the pole
			double minErr = Math.min(
				Double.isNaN(this.rightHandAnchorErr) ? 99.0 : this.rightHandAnchorErr,
				Double.isNaN(this.leftHandAnchorErr) ? 99.0 : this.leftHandAnchorErr
			);
			return minErr > HAND_DETACH_THRESHOLD_BLOCKS;
		}
		boolean rBad = !Double.isNaN(this.rightHandAnchorErr) && this.rightHandAnchorErr > HAND_DETACH_THRESHOLD_BLOCKS;
		boolean lBad = !Double.isNaN(this.leftHandAnchorErr) && this.leftHandAnchorErr > HAND_DETACH_THRESHOLD_BLOCKS;
		return rBad || lBad;
	}

	private void toWorld(
		double px, double py, double pz,
		double fwdX, double fwdZ, double rightX, double rightZ,
		float modelX, float modelY, float modelZ, int targetSlot
	) {
		double rBlocks = -modelX / 16.0;
		double fBlocks = -modelZ / 16.0;
		double wx = px + rightX * rBlocks + fwdX * fBlocks;
		double wy = py + (24.0 - modelY) / 16.0;
		double wz = pz + rightZ * rBlocks + fwdZ * fBlocks;
		switch (targetSlot) {
			case 0 -> { this.neckX = wx; this.neckY = wy; this.neckZ = wz; }
			case 1 -> { this.waistX = wx; this.waistY = wy; this.waistZ = wz; }
			case 2 -> { this.headTopX = wx; this.headTopY = wy; this.headTopZ = wz; }
			case 3 -> { this.handRX = wx; this.handRY = wy; this.handRZ = wz; }
			case 4 -> { this.handLX = wx; this.handLY = wy; this.handLZ = wz; }
			case 5 -> { this.footRX = wx; this.footRY = wy; this.footRZ = wz; }
			case 6 -> { this.footLX = wx; this.footLY = wy; this.footLZ = wz; }
			default -> { }
		}
	}

	private final float[] rotScratch = new float[3];

	/** Applies Minecraft {@code ModelPart#translateAndRotate} rotation order {@code R_z(zRot) * R_y(yRot) * R_x(xRot)}. */
	private float[] rotateZYX(float x, float y, float z, float xRot, float yRot, float zRot) {
		float cx = Mth.cos(xRot), sx = Mth.sin(xRot);
		float y1 = y * cx - z * sx;
		float z1 = y * sx + z * cx;
		float x1 = x;

		float cy = Mth.cos(yRot), sy = Mth.sin(yRot);
		float x2 = x1 * cy + z1 * sy;
		float z2 = -x1 * sy + z1 * cy;
		float y2 = y1;

		float cz = Mth.cos(zRot), sz = Mth.sin(zRot);
		this.rotScratch[0] = x2 * cz - y2 * sz;
		this.rotScratch[1] = x2 * sz + y2 * cz;
		this.rotScratch[2] = z2;
		return this.rotScratch;
	}

	private void checkVisPoint(Level level, String label, double wx, double wy, double wz) {
		if (VoxelColumnProbe.isPointSolidAt(level, this.scanPos, wx, wy, wz)) {
			if (this.sb.length() > 0) {
				this.sb.append(", ");
			}
			this.scanPos.set(Mth.floor(wx), Mth.floor(wy), Mth.floor(wz));
			String name = BuiltInRegistries.BLOCK.getKey(level.getBlockState(this.scanPos).getBlock()).getPath();
			this.sb.append(String.format(Locale.ROOT, "%s@%s(%.2f,%.2f,%.2f)", label, name, wx, wy, wz));
		}
	}

	private static double dist3(double ax, double ay, double az, double bx, double by, double bz) {
		double dx = ax - bx;
		double dy = ay - by;
		double dz = az - bz;
		return Math.sqrt(dx * dx + dy * dy + dz * dz);
	}

	private static float wrapRadians(float a) {
		while (a > Mth.PI) a -= Mth.TWO_PI;
		while (a < -Mth.PI) a += Mth.TWO_PI;
		return a;
	}

	private static String partName(int idx) {
		return switch (idx) {
			case 0 -> "body";
			case 1 -> "head";
			case 2 -> "rArm";
			case 3 -> "lArm";
			case 4 -> "rLeg";
			case 5 -> "lLeg";
			default -> "p" + idx;
		};
	}

	private static String offChanName(int c) {
		return switch (c) {
			case 0 -> "offX";
			case 1 -> "offY";
			case 2 -> "offZ";
			default -> "off" + c;
		};
	}

	private static String rotChanName(int c) {
		return switch (c) {
			case 3 -> "rotX";
			case 4 -> "rotY";
			case 5 -> "rotZ";
			default -> "rot" + c;
		};
	}
}
