package dev.ludoista.hydrostat.fabric.client;

import dev.ludoista.hydrostat.client.HydrostatClient;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;

public final class HydrostatFabricClient implements ClientModInitializer {
	@Override
	public void onInitializeClient() {
		HydrostatClient.initClient();
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(HydrostatClient::onClientDisconnect));
	}
}
