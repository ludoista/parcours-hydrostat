package dev.ludoista.hydrostat.client.compat.bettercombat;

import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.world.entity.Avatar;

/**
 * Isolated client-side compatibility contract for Better Combat (and its PlayerAnimationLib stacks).
 * Falls back to {@link #NO_OP} whenever Better Combat is absent or disabled in config.
 */
public interface BetterCombatCompat {
	String MOD_ID = "bettercombat";

	BetterCombatCompat NO_OP = new BetterCombatCompat() {
		@Override
		public boolean isAvailable() {
			return false;
		}

		@Override
		public void sample(Avatar avatar, AvatarRenderState renderState, BetterCombatSnapshot out) {
			out.clear();
		}
	};

	boolean isAvailable();

	/**
	 * Populates {@code out} with the entity's current Better Combat bone weights, regime blends,
	 * and attack metadata without allocating on the heap.
	 */
	void sample(Avatar avatar, AvatarRenderState renderState, BetterCombatSnapshot out);
}
