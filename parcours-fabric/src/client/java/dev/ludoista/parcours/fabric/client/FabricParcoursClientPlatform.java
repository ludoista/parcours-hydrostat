package dev.ludoista.parcours.fabric.client;

import dev.ludoista.parcours.client.platform.ParcoursClientPlatform;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public final class FabricParcoursClientPlatform implements ParcoursClientPlatform {
	@Override
	public void sendToServer(CustomPacketPayload payload) {
		ClientPlayNetworking.send(payload);
	}
}
