package dev.ludoista.hydrostat.neoforge.client;

import dev.ludoista.hydrostat.client.config.HydrostatYaclScreenFactory;
import net.neoforged.fml.ModContainer;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;

/**
 * Isolated YACL config screen registration helper. Only classloaded when {@code yet_another_config_lib_v3} is present.
 */
final class HydrostatNeoForgeYaclHook {
	private HydrostatNeoForgeYaclHook() {
	}

	static void register(ModContainer container) {
		container.registerExtensionPoint(
			IConfigScreenFactory.class,
			(modContainer, parent) -> HydrostatYaclScreenFactory.create(parent)
		);
	}
}
