package dev.ludoista.parcours.fabric;

import dev.ludoista.parcours.ParcoursMod;
import dev.ludoista.parcours.platform.ParcoursPlatform;
import net.fabricmc.fabric.api.gamerule.v1.GameRuleBuilder;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.gamerules.GameRule;
import net.minecraft.world.level.gamerules.GameRuleCategory;

public final class FabricParcoursPlatform implements ParcoursPlatform {
	static final GameRule<Boolean> OPEN_WITH_IMPACT = GameRuleBuilder.forBoolean(true)
		.category(GameRuleCategory.PLAYER)
		.buildAndRegister(Identifier.fromNamespaceAndPath(ParcoursMod.MOD_ID, "open_with_impact"));

	@Override
	public boolean isModLoaded(String modId) {
		return FabricLoader.getInstance().isModLoaded(modId);
	}

	@Override
	public GameRule<Boolean> getOpenWithImpactRule() {
		return OPEN_WITH_IMPACT;
	}

	@Override
	public void sendToPlayer(ServerPlayer player, CustomPacketPayload payload) {
		ServerPlayNetworking.send(player, payload);
	}

	@Override
	public void sendToPlayersTrackingOnly(ServerPlayer trackedPlayer, CustomPacketPayload payload) {
		for (ServerPlayer tracker : PlayerLookup.tracking(trackedPlayer)) {
			if (tracker != trackedPlayer) {
				ServerPlayNetworking.send(tracker, payload);
			}
		}
	}
}
