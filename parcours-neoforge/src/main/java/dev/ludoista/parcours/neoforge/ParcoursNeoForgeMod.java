package dev.ludoista.parcours.neoforge;

import dev.ludoista.parcours.ParcoursMod;
import dev.ludoista.parcours.network.ImpactRuleSyncPayload;
import dev.ludoista.parcours.network.ParcoursNetworking;
import dev.ludoista.parcours.network.ParkourActionPayload;
import dev.ludoista.parcours.network.ParkourManeuverSyncPayload;
import dev.ludoista.parcours.network.ParkourStateSyncPayload;
import dev.ludoista.parcours.network.VaultTriggerPayload;
import dev.ludoista.parcours.registry.ParcoursGameRules;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.GameRuleChangedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

@Mod(ParcoursMod.MOD_ID)
public final class ParcoursNeoForgeMod {
	public ParcoursNeoForgeMod(IEventBus modEventBus) {
		NeoForgeParcoursPlatform.GAME_RULES.register(modEventBus);
		modEventBus.addListener(RegisterPayloadHandlersEvent.class, ParcoursNeoForgeMod::onRegisterPayloads);

		NeoForge.EVENT_BUS.addListener(
			GameRuleChangedEvent.class,
			event -> event.runIfMatching(
				NeoForgeParcoursPlatform.OPEN_WITH_IMPACT.get(),
				value -> ParcoursGameRules.onRuleChanged(event.getServer(), Boolean.TRUE.equals(value))
			)
		);
		NeoForge.EVENT_BUS.addListener(PlayerEvent.PlayerLoggedInEvent.class, event -> {
			if (event.getEntity() instanceof ServerPlayer serverPlayer) {
				ParcoursGameRules.onPlayerJoin(serverPlayer);
			}
		});
		NeoForge.EVENT_BUS.addListener(LevelTickEvent.Post.class, event -> {
			if (event.getLevel() instanceof ServerLevel serverLevel) {
				ParcoursGameRules.onEndLevelTick(serverLevel);
			}
		});
		NeoForge.EVENT_BUS.addListener(
			ServerStoppingEvent.class,
			event -> ParcoursGameRules.onServerStopping(event.getServer())
		);

		ParcoursMod.initCommon();
	}

	private static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
		PayloadRegistrar registrar = event.registrar("1");
		registrar.playToServer(
			VaultTriggerPayload.TYPE,
			VaultTriggerPayload.STREAM_CODEC,
			(payload, ctx) -> ctx.enqueueWork(() -> {
				if (ctx.player() instanceof ServerPlayer serverPlayer) {
					ParcoursNetworking.handleVaultTriggerC2S(serverPlayer, payload);
				}
			})
		);
		registrar.playToServer(
			ParkourActionPayload.TYPE,
			ParkourActionPayload.STREAM_CODEC,
			(payload, ctx) -> ctx.enqueueWork(() -> {
				if (ctx.player() instanceof ServerPlayer serverPlayer) {
					ParcoursNetworking.handleParkourActionC2S(serverPlayer, payload);
				}
			})
		);
		registrar.playToClient(ParkourStateSyncPayload.TYPE, ParkourStateSyncPayload.STREAM_CODEC);
		registrar.playToClient(ParkourManeuverSyncPayload.TYPE, ParkourManeuverSyncPayload.STREAM_CODEC);
		registrar.playToClient(ImpactRuleSyncPayload.TYPE, ImpactRuleSyncPayload.STREAM_CODEC);
	}
}
