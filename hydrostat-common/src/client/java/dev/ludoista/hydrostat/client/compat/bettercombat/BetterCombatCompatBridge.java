package dev.ludoista.hydrostat.client.compat.bettercombat;

import dev.ludoista.hydrostat.client.platform.HydrostatPlatform;
import net.minecraft.world.entity.Avatar;

/**
 * Lazy-initialized client facade for Better Combat compatibility.
 * Guarantees {@link BetterCombatCompat#NO_OP} whenever Better Combat is not installed.
 */
public final class BetterCombatCompatBridge {
	private static volatile BetterCombatCompat instance;

	private BetterCombatCompatBridge() {
	}

	public static BetterCombatCompat get() {
		BetterCombatCompat current = instance;
		if (current != null) {
			return current;
		}
		synchronized (BetterCombatCompatBridge.class) {
			current = instance;
			if (current == null) {
				if (HydrostatPlatform.INSTANCE.isModLoaded(BetterCombatCompat.MOD_ID)) {
					current = BetterCombatPalCompat.tryCreate();
				} else {
					current = BetterCombatCompat.NO_OP;
				}
				instance = current;
			}
		}
		return current;
	}

	static void degradeToNoOp() {
		instance = BetterCombatCompat.NO_OP;
	}

	public static void sample(Avatar avatar, boolean enabled, BetterCombatSnapshot out) {
		if (!enabled) {
			out.clear();
			return;
		}
		get().sample(avatar, out);
	}
}
