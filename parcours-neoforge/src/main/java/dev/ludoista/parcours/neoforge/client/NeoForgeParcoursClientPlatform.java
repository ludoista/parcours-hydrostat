package dev.ludoista.parcours.neoforge.client;

import dev.ludoista.parcours.client.platform.ParcoursClientPlatform;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;

public final class NeoForgeParcoursClientPlatform implements ParcoursClientPlatform {
	@Override
	public void sendToServer(CustomPacketPayload payload) {
		ClientPacketDistributor.sendToServer(payload);
	}
}
