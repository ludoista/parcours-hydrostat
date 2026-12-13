package dev.ludoista.hydrostat.client.compat.bettercombat;

/**
 * Mutable, pre-allocated per-entity snapshot of Better Combat + PlayerAnimationLib (PAL) state.
 * Reused every world frame with zero heap allocations.
 */
public final class BetterCombatSnapshot {
	public static final int HITBOX_NONE = 0;
	public static final int HITBOX_HORIZONTAL = 1;
	public static final int HITBOX_VERTICAL = 2;
	public static final int HITBOX_FORWARD = 3;

	// Per-bone ownership weights in [0.0f, 1.0f]
	public float rightArmWeight;
	public float leftArmWeight;
	public float bodyWeight;
	public float headWeight;
	public float rightLegWeight;
	public float leftLegWeight;

	// High-level regime blends in [0.0f, 1.0f]
	public float twoHandedPoseWeight;
	public float attackingWeight;
	public float fullBodyWeight;

	// Attack physical metadata (zero-allocation primitives)
	public boolean attackActive;
	public boolean inUpswing;
	public boolean attackIsTwoHanded;
	public boolean attackIsOffHand;
	public boolean attackMirrored;
	public int attackHitboxShape;
	public float attackUpswingRate;
	public float attackDurationSeconds;

	public void clear() {
		this.rightArmWeight = 0.0f;
		this.leftArmWeight = 0.0f;
		this.bodyWeight = 0.0f;
		this.headWeight = 0.0f;
		this.rightLegWeight = 0.0f;
		this.leftLegWeight = 0.0f;
		this.twoHandedPoseWeight = 0.0f;
		this.attackingWeight = 0.0f;
		this.fullBodyWeight = 0.0f;
		this.attackActive = false;
		this.inUpswing = false;
		this.attackIsTwoHanded = false;
		this.attackIsOffHand = false;
		this.attackMirrored = false;
		this.attackHitboxShape = HITBOX_NONE;
		this.attackUpswingRate = 0.5f;
		this.attackDurationSeconds = 0.5f;
	}
}
