package dev.ludoista.hydrostat.fabric.client;

import dev.ludoista.hydrostat.client.platform.HydrostatPlatform;
import java.nio.file.Path;
import java.util.Optional;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.VersionParsingException;
import net.fabricmc.loader.api.metadata.version.VersionPredicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class FabricHydrostatPlatform implements HydrostatPlatform {
	private static final Logger LOGGER = LoggerFactory.getLogger("hydrostat");

	@Override
	public Path getConfigDir() {
		return FabricLoader.getInstance().getConfigDir();
	}

	@Override
	public boolean isModLoaded(String modId) {
		return FabricLoader.getInstance().isModLoaded(modId);
	}

	@Override
	public String getEarlyModVersion(String modId) {
		return FabricLoader.getInstance()
			.getModContainer(modId)
			.map(container -> container.getMetadata().getVersion().getFriendlyString())
			.orElse(null);
	}

	@Override
	public boolean matchesEarlyVersionRange(String modId, String fabricPredicate, String mavenRange) {
		Optional<ModContainer> container = FabricLoader.getInstance().getModContainer(modId);
		if (container.isEmpty()) {
			return false;
		}
		try {
			return VersionPredicate.parse(fabricPredicate).test(container.get().getMetadata().getVersion());
		} catch (VersionParsingException exception) {
			LOGGER.warn("[Hydrostat] Failed to parse Fabric version predicate '{}' for mod '{}'", fabricPredicate, modId, exception);
			return false;
		}
	}
}
