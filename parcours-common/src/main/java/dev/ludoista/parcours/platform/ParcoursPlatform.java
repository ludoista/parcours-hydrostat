package dev.ludoista.parcours.platform;

import java.util.ServiceLoader;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.gamerules.GameRule;

public interface ParcoursPlatform {
	ParcoursPlatform INSTANCE = ServiceLoader.load(ParcoursPlatform.class, ParcoursPlatform.class.getClassLoader())
		.findFirst()
		.orElseThrow(() -> new IllegalStateException("No ParcoursPlatform provider found"));

	boolean isModLoaded(String modId);

	GameRule<Boolean> getOpenWithImpactRule();

	void sendToPlayer(ServerPlayer player, CustomPacketPayload payload);

	/** Sends payload to all players tracking trackedPlayer, EXCLUDING trackedPlayer itself. */
	void sendToPlayersTrackingOnly(ServerPlayer trackedPlayer, CustomPacketPayload payload);
}
