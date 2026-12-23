package dev.ludoista.parcours.client;

import dev.ludoista.hydrostat.api.HydrostatApi;
import dev.ludoista.hydrostat.api.HydrostatProvider;
import dev.ludoista.parcours.ParcoursMod;
import dev.ludoista.parcours.client.bridge.HydrostatParkourBridge;
import dev.ludoista.parcours.client.camera.ParkourCameraController;
import dev.ludoista.parcours.client.compat.FlashbackParcoursCompat;
import dev.ludoista.parcours.client.debug.MovementAnalyzer;
import dev.ludoista.parcours.registry.ParcoursGameRules;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import dev.ludoista.parcours.client.input.ParkourClientInputController;

public final class ParcoursClient implements ClientModInitializer {
	@Override
	public void onInitializeClient() {
		HydrostatParkourBridge.registerClientReceivers();
		MovementAnalyzer.register();
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
			MovementAnalyzer.stopOnDisconnect();
			ParkourCameraController.reset();
			ParkourClientInputController.resetTracking();
			FlashbackParcoursCompat.resetRecorderTracking();
			ParcoursGameRules.resetClientDefault();
		});

		if (!verifyHandshake()) {
			// Entrypoint execution order across mods is not guaranteed by Fabric Loader;
			// re-verify once all ClientModInitializers have completed.
			ClientLifecycleEvents.CLIENT_STARTED.register(client -> {
				if (!verifyHandshake()) {
					ParcoursMod.LOGGER.error(
						"[Parcours] Hydrostat client renderer is inactive after startup (API v{})",
						HydrostatProvider.get().apiVersion()
					);
				}
			});
		}
	}

	private static boolean verifyHandshake() {
		HydrostatApi hydrostat = HydrostatProvider.get();
		if (hydrostat.isClientActive()) {
			ParcoursMod.LOGGER.info(
				"[Parcours] Client handshake confirmed with Hydrostat API v{} (clientActive=true)",
				hydrostat.apiVersion()
			);
			return true;
		}
		return false;
	}
}
