package dev.ludoista.parcours.state;

/**
 * Compact, zero-allocation per-player state for obstacle vaults ({@code STEP}, {@code SPEED},
 * {@code LAZY}, {@code KONG}) including deterministic Kong push-off and Space-hold effort state.
 * Holds primitives and enum references only.
 */
public final class VaultState {
	// Vault transient state (impulses inside Flow, never rigid rails)
	public VaultType activeVaultType = VaultType.NONE;
	public VaultType lastVaultType = VaultType.NONE;
	public boolean airborneFromVault;
	public int vaultAirTicks;

	public int stepHeightTicks;
	public float tempStepHeight;
	public int suppressJumpTicks;
	public int vaultActiveTicks;
	public int vaultCooldownTicks;
	public boolean vaultStepConsumed;
	/** {@code -1} = left, {@code +1} = right, {@code 0} = bilateral ({@code KONG}). */
	public int handSide = 1;
	public int nextHandSide = 1;
	public double anchorX;
	public double anchorY;
	public double anchorZ;
	public double obstacleTopY;
	public boolean passThrough;
	public float faceNormalX;
	public float faceNormalZ;

	// Deterministic Kong push-off & Space-hold effort state
	public boolean kongPushPending;
	public boolean vaultEffortEligible;
	public boolean vaultEffortApplied;
	public int vaultJumpHoldTicks;
	public float kongObstacleDepth;
	public float kongDirX;
	public float kongDirZ;
	public float kongLaunchFlow;

	public void reset() {
		this.activeVaultType = VaultType.NONE;
		this.lastVaultType = VaultType.NONE;
		this.airborneFromVault = false;
		this.vaultAirTicks = 0;
		this.stepHeightTicks = 0;
		this.tempStepHeight = 0.0f;
		this.suppressJumpTicks = 0;
		this.vaultActiveTicks = 0;
		this.vaultCooldownTicks = 0;
		this.vaultStepConsumed = false;
		this.handSide = 1;
		this.nextHandSide = 1;
		this.anchorX = 0.0;
		this.anchorY = 0.0;
		this.anchorZ = 0.0;
		this.obstacleTopY = 0.0;
		this.passThrough = false;
		this.faceNormalX = 0.0f;
		this.faceNormalZ = 0.0f;
		this.kongPushPending = false;
		this.vaultEffortEligible = false;
		this.vaultEffortApplied = false;
		this.vaultJumpHoldTicks = 0;
		this.kongObstacleDepth = 0.0f;
		this.kongDirX = 0.0f;
		this.kongDirZ = 0.0f;
		this.kongLaunchFlow = 0.0f;
	}
}
