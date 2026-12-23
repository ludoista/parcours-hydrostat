package dev.ludoista.hydrostat.client.platform;

import java.nio.file.Path;
import java.util.ServiceLoader;

public interface HydrostatPlatform {
	HydrostatPlatform INSTANCE = ServiceLoader.load(HydrostatPlatform.class, HydrostatPlatform.class.getClassLoader())
		.findFirst()
		.orElseThrow(() -> new IllegalStateException("No HydrostatPlatform provider found"));

	Path getConfigDir();

	boolean isModLoaded(String modId);

	/** Safe during IMixinConfigPlugin#onLoad before full mod containers exist. Returns null if mod is absent. */
	String getEarlyModVersion(String modId);

	boolean matchesEarlyVersionRange(String modId, String fabricPredicate, String mavenRange);
}
