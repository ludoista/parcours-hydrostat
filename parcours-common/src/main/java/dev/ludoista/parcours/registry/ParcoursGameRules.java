package dev.ludoista.parcours.registry;

import dev.ludoista.parcours.network.ImpactRuleSyncPayload;
import dev.ludoista.parcours.physics.impact.ImpactRestorationSavedData;
import dev.ludoista.parcours.platform.ParcoursPlatform;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.gamerules.GameRule;

/**
 * Provides access to Parcours GameRules ({@code parcours:open_with_impact}) and synchronizes
 * the active rule state to connected clients on join and on runtime changes.
 */
public final class ParcoursGameRules {
	private static volatile boolean clientImpactEnabled = true;

	private ParcoursGameRules() {
	}

	public static GameRule<Boolean> openWithImpactRule() {
		return ParcoursPlatform.INSTANCE.getOpenWithImpactRule();
	}

	public static void onRuleChanged(MinecraftServer server, boolean enabled) {
		if (server == null) {
			return;
		}
		ImpactRuleSyncPayload payload = new ImpactRuleSyncPayload(enabled);
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			ParcoursPlatform.INSTANCE.sendToPlayer(player, payload);
		}
	}

	public static void onPlayerJoin(ServerPlayer player) {
		boolean enabled = isEnabled(player.level());
		ParcoursPlatform.INSTANCE.sendToPlayer(player, new ImpactRuleSyncPayload(enabled));
	}

	public static void onEndLevelTick(ServerLevel level) {
		ImpactRestorationSavedData.tickWorld(level);
	}

	public static void onServerStopping(MinecraftServer server) {
		ImpactRestorationSavedData.restoreAllOnShutdown(server);
	}

	/**
	 * Returns whether {@code parcours:open_with_impact} is currently enabled for the given level.
	 */
	public static boolean isEnabled(Level level) {
		if (level instanceof ServerLevel serverLevel) {
			return Boolean.TRUE.equals(serverLevel.getGameRules().get(openWithImpactRule()));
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
