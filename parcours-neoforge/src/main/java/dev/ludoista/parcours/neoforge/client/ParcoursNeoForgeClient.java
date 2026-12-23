package dev.ludoista.parcours.neoforge.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.ludoista.parcours.ParcoursMod;
import dev.ludoista.parcours.client.ParcoursClient;
import dev.ludoista.parcours.client.bridge.HydrostatParkourBridge;
import dev.ludoista.parcours.client.debug.MovementAnalyzer;
import dev.ludoista.parcours.network.ImpactRuleSyncPayload;
import dev.ludoista.parcours.network.ParkourManeuverSyncPayload;
import dev.ludoista.parcours.network.ParkourStateSyncPayload;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.network.event.RegisterClientPayloadHandlersEvent;
import net.neoforged.neoforge.common.NeoForge;

@Mod(value = ParcoursMod.MOD_ID, dist = Dist.CLIENT)
public final class ParcoursNeoForgeClient {
	public ParcoursNeoForgeClient(IEventBus modEventBus) {
		modEventBus.addListener(RegisterClientPayloadHandlersEvent.class, event -> {
			event.register(ParkourStateSyncPayload.TYPE, (payload, ctx) ->
				ctx.enqueueWork(() -> HydrostatParkourBridge.onRemoteStateSync(Minecraft.getInstance(), payload))
			);
			event.register(ParkourManeuverSyncPayload.TYPE, (payload, ctx) ->
				ctx.enqueueWork(() -> HydrostatParkourBridge.onRemoteManeuverSync(Minecraft.getInstance(), payload))
			);
			event.register(ImpactRuleSyncPayload.TYPE, (payload, ctx) ->
				ctx.enqueueWork(() -> HydrostatParkourBridge.onImpactRuleSync(payload))
			);
		});

		if (!FMLEnvironment.isProduction()) {
			modEventBus.addListener(RegisterKeyMappingsEvent.class, event -> {
				KeyMapping.Category category = new KeyMapping.Category(MovementAnalyzer.CATEGORY_ID);
				event.registerCategory(category);
				KeyMapping key = new KeyMapping(
					MovementAnalyzer.KEY_TRANSLATION_KEY,
					InputConstants.Type.KEYBOARD,
					InputConstants.KEY_F8,
					category
				);
				event.register(key);
				MovementAnalyzer.initKeyMapping(key);
			});

			modEventBus.addListener(
				RegisterGuiLayersEvent.class,
				event -> event.registerAboveAll(MovementAnalyzer.HUD_ID, MovementAnalyzer::renderHud)
			);

			NeoForge.EVENT_BUS.addListener(
				ClientTickEvent.Post.class,
				event -> MovementAnalyzer.onEndClientTick(Minecraft.getInstance())
			);
		}
		NeoForge.EVENT_BUS.addListener(
			ClientPlayerNetworkEvent.LoggingOut.class,
			event -> ParcoursClient.onClientDisconnect()
		);

		if (!ParcoursClient.initAndVerifyHandshake()) {
			modEventBus.addListener(
				FMLClientSetupEvent.class,
				event -> event.enqueueWork(ParcoursClient::onClientStarted)
			);
		}
	}
}
