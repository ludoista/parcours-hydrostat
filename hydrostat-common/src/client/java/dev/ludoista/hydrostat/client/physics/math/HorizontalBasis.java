package dev.ludoista.hydrostat.client.physics.math;

import net.minecraft.util.Mth;

/**
 * Reusable zero-allocation horizontal orthonormal basis ({@code forward}, {@code right})
 * derived from a Minecraft entity body yaw in degrees ({@code 0=+Z, 90=-X, 180=-Z, 270=+X}).
 */
public final class HorizontalBasis {
	public float sinYaw;
	public float cosYaw;
	public float forwardX;
	public float forwardZ;
	public float rightX;
	public float rightZ;

	public void setFromYawDeg(float yawDeg) {
		float yawRad = yawDeg * Mth.DEG_TO_RAD;
		float sinY = Mth.sin(yawRad);
		float cosY = Mth.cos(yawRad);
		this.sinYaw = sinY;
		this.cosYaw = cosY;
		this.forwardX = -sinY;
		this.forwardZ = cosY;
		this.rightX = -cosY;
		this.rightZ = -sinY;
	}
}
