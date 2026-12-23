package dev.ludoista.parcours.client;

import dev.ludoista.hydrostat.api.HydrostatApi;
import dev.ludoista.hydrostat.api.HydrostatProvider;
import dev.ludoista.parcours.ParcoursMod;
import dev.ludoista.parcours.client.camera.ParkourCameraController;
import dev.ludoista.parcours.client.compat.FlashbackParcoursCompat;
import dev.ludoista.parcours.client.debug.MovementAnalyzer;
import dev.ludoista.parcours.client.input.ParkourClientInputController;
import dev.ludoista.parcours.registry.ParcoursGameRules;

public final class ParcoursClient {
	public static boolean initAndVerifyHandshake() {
		return verifyHandshake();
	}

	public static void onClientStarted() {
		if (!verifyHandshake()) {
			ParcoursMod.LOGGER.error(
				"[Parcours] Hydrostat client renderer is inactive after startup (API v{})",
				HydrostatProvider.get().apiVersion()
			);
		}
	}

	public static void onClientDisconnect() {
		MovementAnalyzer.stopOnDisconnect();
		ParkourCameraController.reset();
		ParkourClientInputController.resetTracking();
		FlashbackParcoursCompat.resetRecorderTracking();
		ParcoursGameRules.resetClientDefault();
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
