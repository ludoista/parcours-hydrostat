package dev.ludoista.parcours.fabric.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.ludoista.parcours.client.ParcoursClient;
import dev.ludoista.parcours.client.bridge.HydrostatParkourBridge;
import dev.ludoista.parcours.client.debug.MovementAnalyzer;
import dev.ludoista.parcours.network.ImpactRuleSyncPayload;
import dev.ludoista.parcours.network.ParkourManeuverSyncPayload;
import dev.ludoista.parcours.network.ParkourStateSyncPayload;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;

public final class ParcoursFabricClient implements ClientModInitializer {
	@Override
	public void onInitializeClient() {
		ClientPlayNetworking.registerGlobalReceiver(ParkourStateSyncPayload.TYPE, (payload, context) -> {
			Minecraft mc = context.client();
			mc.execute(() -> HydrostatParkourBridge.onRemoteStateSync(mc, payload));
		});
		ClientPlayNetworking.registerGlobalReceiver(ParkourManeuverSyncPayload.TYPE, (payload, context) -> {
			Minecraft mc = context.client();
			mc.execute(() -> HydrostatParkourBridge.onRemoteManeuverSync(mc, payload));
		});
		ClientPlayNetworking.registerGlobalReceiver(ImpactRuleSyncPayload.TYPE, (payload, context) ->
			HydrostatParkourBridge.onImpactRuleSync(payload)
		);

		if (FabricLoader.getInstance().isDevelopmentEnvironment()) {
			KeyMapping.Category category = KeyMapping.Category.register(MovementAnalyzer.CATEGORY_ID);
			KeyMapping key = KeyMappingHelper.registerKeyMapping(new KeyMapping(
				MovementAnalyzer.KEY_TRANSLATION_KEY,
				InputConstants.Type.KEYBOARD,
				InputConstants.KEY_F8,
				category
			));
			MovementAnalyzer.initKeyMapping(key);

			ClientTickEvents.END_CLIENT_TICK.register(MovementAnalyzer::onEndClientTick);
			HudElementRegistry.addLast(MovementAnalyzer.HUD_ID, MovementAnalyzer::renderHud);
		}
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> ParcoursClient.onClientDisconnect());

		if (!ParcoursClient.initAndVerifyHandshake()) {
			ClientLifecycleEvents.CLIENT_STARTED.register(client -> ParcoursClient.onClientStarted());
		}
	}
}
