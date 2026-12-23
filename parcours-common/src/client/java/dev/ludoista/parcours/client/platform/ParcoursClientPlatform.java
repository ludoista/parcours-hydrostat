package dev.ludoista.parcours.client.platform;

import java.util.ServiceLoader;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public interface ParcoursClientPlatform {
	ParcoursClientPlatform INSTANCE = ServiceLoader.load(ParcoursClientPlatform.class, ParcoursClientPlatform.class.getClassLoader())
		.findFirst()
		.orElseThrow(() -> new IllegalStateException("No ParcoursClientPlatform provider found"));

	void sendToServer(CustomPacketPayload payload);
}
