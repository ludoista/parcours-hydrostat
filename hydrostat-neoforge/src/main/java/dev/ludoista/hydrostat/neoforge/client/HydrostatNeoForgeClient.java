package dev.ludoista.hydrostat.neoforge.client;

import dev.ludoista.hydrostat.client.HydrostatClient;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.common.NeoForge;

@Mod(value = HydrostatClient.MOD_ID, dist = Dist.CLIENT)
public final class HydrostatNeoForgeClient {
	public HydrostatNeoForgeClient(ModContainer container) {
		HydrostatClient.initClient();
		NeoForge.EVENT_BUS.addListener(
			ClientPlayerNetworkEvent.LoggingOut.class,
			event -> Minecraft.getInstance().execute(HydrostatClient::onClientDisconnect)
		);
		if (ModList.get().isLoaded("yet_another_config_lib_v3")) {
			HydrostatNeoForgeYaclHook.register(container);
		}
	}
}
