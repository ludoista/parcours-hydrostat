package dev.ludoista.parcours.state;

/**
 * Compact, zero-allocation per-player state for smooth 90° outer and inner corner turning
 * during Ledge Traverse (4–5 ticks). Owned by {@link CatHangState}.
 */
public final class CornerTurnState {
	public boolean turning;
	public int ticks;
	public int totalTicks;
	public double startHangX;
	public double startHangY;
	public double startHangZ;
	public double midHangX;
	public double midHangY;
	public double midHangZ;
	public double endHangX;
	public double endHangY;
	public double endHangZ;
	public double startAnchorX;
	public double startAnchorY;
	public double startAnchorZ;
	public double endAnchorX;
	public double endAnchorY;
	public double endAnchorZ;
	public float startNormalX;
	public float startNormalZ;
	public float endNormalX;
	public float endNormalZ;
	public float dirSign;

	public void reset() {
		this.turning = false;
		this.ticks = 0;
		this.totalTicks = 0;
		this.startHangX = 0.0;
		this.startHangY = 0.0;
		this.startHangZ = 0.0;
		this.midHangX = 0.0;
		this.midHangY = 0.0;
		this.midHangZ = 0.0;
		this.endHangX = 0.0;
		this.endHangY = 0.0;
		this.endHangZ = 0.0;
		this.startAnchorX = 0.0;
		this.startAnchorY = 0.0;
		this.startAnchorZ = 0.0;
		this.endAnchorX = 0.0;
		this.endAnchorY = 0.0;
		this.endAnchorZ = 0.0;
		this.startNormalX = 0.0f;
		this.startNormalZ = 0.0f;
		this.endNormalX = 0.0f;
		this.endNormalZ = 0.0f;
		this.dirSign = 0.0f;
	}
}
