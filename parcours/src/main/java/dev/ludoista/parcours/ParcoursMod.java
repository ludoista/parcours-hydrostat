package dev.ludoista.parcours;

import dev.ludoista.hydrostat.api.HydrostatApi;
import dev.ludoista.hydrostat.api.HydrostatProvider;
import dev.ludoista.parcours.registry.ParcoursGameRules;
import dev.ludoista.parcours.network.ParcoursNetworking;
import net.fabricmc.api.ModInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class ParcoursMod implements ModInitializer {
	public static final String MOD_ID = "parcours";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	@Override
	public void onInitialize() {
		ParcoursNetworking.registerCommon();
		ParcoursGameRules.registerCommon();
		HydrostatApi hydrostat = HydrostatProvider.get();
		LOGGER.info("[Parcours] Initialized Flow & Speed Vault engine (Hydrostat API contract v{})", hydrostat.apiVersion());
	}
}
