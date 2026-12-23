package dev.ludoista.parcours.registry;

import dev.ludoista.parcours.ParcoursMod;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.gamerule.v1.GameRuleBuilder;
import net.fabricmc.fabric.api.gamerule.v1.GameRuleEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.gamerules.GameRule;
import net.minecraft.world.level.gamerules.GameRuleCategory;
import dev.ludoista.parcours.physics.impact.ImpactRestorationSavedData;
import dev.ludoista.parcours.network.ImpactRuleSyncPayload;

/**
 * Registers Parcours GameRules ({@code parcours:open_with_impact}) and synchronizes
 * the active rule state to connected clients on join and on runtime changes.
 */
public final class ParcoursGameRules {
	public static final GameRule<Boolean> OPEN_WITH_IMPACT = GameRuleBuilder.forBoolean(true)
		.category(GameRuleCategory.PLAYER)
		.buildAndRegister(Identifier.fromNamespaceAndPath(ParcoursMod.MOD_ID, "open_with_impact"));

	private static volatile boolean clientImpactEnabled = true;

	private ParcoursGameRules() {
	}

	/**
	 * Registers GameRule change listeners, join sync, and non-destructive world restoration hooks.
	 */
	public static void registerCommon() {
		GameRuleEvents.changeCallback(OPEN_WITH_IMPACT).register((value, server) -> {
			boolean enabled = Boolean.TRUE.equals(value);
			if (server == null) {
				return;
			}
			ImpactRuleSyncPayload payload = new ImpactRuleSyncPayload(enabled);
			for (ServerPlayer player : server.getPlayerList().getPlayers()) {
				ServerPlayNetworking.send(player, payload);
			}
		});

		ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
			boolean enabled = isEnabled(handler.player.level());
			sender.sendPacket(new ImpactRuleSyncPayload(enabled));
		});

		ServerTickEvents.END_LEVEL_TICK.register(ImpactRestorationSavedData::tickWorld);
		ServerLifecycleEvents.SERVER_STOPPING.register(ImpactRestorationSavedData::restoreAllOnShutdown);
	}

	/**
	 * Returns whether {@code parcours:open_with_impact} is currently enabled for the given level.
	 */
	public static boolean isEnabled(Level level) {
		if (level instanceof ServerLevel serverLevel) {
			return Boolean.TRUE.equals(serverLevel.getGameRules().get(OPEN_WITH_IMPACT));
		}
		return clientImpactEnabled;
	}

	public static void setClientImpactEnabled(boolean enabled) {
		clientImpactEnabled = enabled;
	}

	public static boolean isClientImpactEnabled() {
		return clientImpactEnabled;
	}

	public static void resetClientDefault() {
		clientImpactEnabled = true;
	}
}
