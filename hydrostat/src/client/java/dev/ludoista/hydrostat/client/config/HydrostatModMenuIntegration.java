package dev.ludoista.hydrostat.client.config;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;
import net.fabricmc.loader.api.FabricLoader;

/**
 * Optional Mod Menu integration. Guards YACL classloading behind {@code FabricLoader#isModLoaded}
 * so Hydrostat runs safely even when YACL is not installed.
 */
public final class HydrostatModMenuIntegration implements ModMenuApi {
	private static final String YACL_MOD_ID = "yet_another_config_lib_v3";

	@Override
	public ConfigScreenFactory<?> getModConfigScreenFactory() {
		if (!FabricLoader.getInstance().isModLoaded(YACL_MOD_ID)) {
			return parent -> null;
		}
		return HydrostatYaclScreenFactory::create;
	}
}
