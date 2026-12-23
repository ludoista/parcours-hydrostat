package dev.ludoista.parcours.fabric;

import dev.ludoista.parcours.ParcoursMod;
import dev.ludoista.parcours.network.ImpactRuleSyncPayload;
import dev.ludoista.parcours.network.ParcoursNetworking;
import dev.ludoista.parcours.network.ParkourActionPayload;
import dev.ludoista.parcours.network.ParkourManeuverSyncPayload;
import dev.ludoista.parcours.network.ParkourStateSyncPayload;
import dev.ludoista.parcours.network.VaultTriggerPayload;
import dev.ludoista.parcours.registry.ParcoursGameRules;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.gamerule.v1.GameRuleEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.level.ServerPlayer;

public final class ParcoursFabricMod implements ModInitializer {
	@Override
	public void onInitialize() {
		PayloadTypeRegistry.serverboundPlay().register(VaultTriggerPayload.TYPE, VaultTriggerPayload.STREAM_CODEC);
		PayloadTypeRegistry.serverboundPlay().register(ParkourActionPayload.TYPE, ParkourActionPayload.STREAM_CODEC);
		PayloadTypeRegistry.clientboundPlay().register(ParkourStateSyncPayload.TYPE, ParkourStateSyncPayload.STREAM_CODEC);
		PayloadTypeRegistry.clientboundPlay().register(ParkourManeuverSyncPayload.TYPE, ParkourManeuverSyncPayload.STREAM_CODEC);
		PayloadTypeRegistry.clientboundPlay().register(ImpactRuleSyncPayload.TYPE, ImpactRuleSyncPayload.STREAM_CODEC);

		ServerPlayNetworking.registerGlobalReceiver(VaultTriggerPayload.TYPE, (payload, context) -> {
			ServerPlayer player = context.player();
			context.server().execute(() -> ParcoursNetworking.handleVaultTriggerC2S(player, payload));
		});
		ServerPlayNetworking.registerGlobalReceiver(ParkourActionPayload.TYPE, (payload, context) -> {
			ServerPlayer player = context.player();
			context.server().execute(() -> ParcoursNetworking.handleParkourActionC2S(player, payload));
		});

		GameRuleEvents.changeCallback(FabricParcoursPlatform.OPEN_WITH_IMPACT)
			.register((value, server) -> ParcoursGameRules.onRuleChanged(server, Boolean.TRUE.equals(value)));
		ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> ParcoursGameRules.onPlayerJoin(handler.player));
		ServerTickEvents.END_LEVEL_TICK.register(ParcoursGameRules::onEndLevelTick);
		ServerLifecycleEvents.SERVER_STOPPING.register(ParcoursGameRules::onServerStopping);

		ParcoursMod.initCommon();
	}
}
