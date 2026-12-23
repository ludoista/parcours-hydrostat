package dev.ludoista.parcours;

import dev.ludoista.hydrostat.api.HydrostatApi;
import dev.ludoista.hydrostat.api.HydrostatProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class ParcoursMod {
	public static final String MOD_ID = "parcours";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	public static void initCommon() {
		HydrostatApi hydrostat = HydrostatProvider.get();
		LOGGER.info("[Parcours] Initialized Flow & Speed Vault engine (Hydrostat API contract v{})", hydrostat.apiVersion());
	}
}
