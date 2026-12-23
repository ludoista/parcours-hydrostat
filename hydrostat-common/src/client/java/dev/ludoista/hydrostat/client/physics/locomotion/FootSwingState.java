package dev.ludoista.hydrostat.client.physics.locomotion;

/**
 * Pre-allocated, zero-allocation per-foot state holder used by {@link ProceduralFootStepper}.
 */
public final class FootSwingState {
	public double worldX;
	public double worldY;
	public double worldZ;
	public double startX;
	public double startY;
	public double startZ;
	public double targetX;
	public double targetY;
	public double targetZ;
	public double midObstacleY;
	public float plantedYawDeg;
	public float swingProgress = 1.0f;
	public float swingDuration = 0.20f;
	public boolean swinging;
	public boolean overLedge;
	public boolean justPlanted;
	public float stepDeltaY;

	public void resetPlanted(double x, double y, double z, float bodyRotDeg, boolean overLedge) {
		this.overLedge = overLedge;
		this.worldX = x;
		this.worldY = y;
		this.worldZ = z;
		this.plantedYawDeg = bodyRotDeg;
		this.swinging = false;
		this.swingProgress = 1.0f;
		this.justPlanted = false;
		this.stepDeltaY = 0.0f;
	}

	public void invalidate() {
		this.swinging = false;
		this.justPlanted = false;
		this.stepDeltaY = 0.0f;
	}
}
