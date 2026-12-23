package dev.ludoista.hydrostat.neoforge.client;

import dev.ludoista.hydrostat.client.platform.HydrostatPlatform;
import java.nio.file.Path;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.fml.loading.LoadingModList;
import net.neoforged.fml.loading.moddiscovery.ModFileInfo;
import net.neoforged.neoforgespi.language.IModInfo;
import org.apache.maven.artifact.versioning.InvalidVersionSpecificationException;
import org.apache.maven.artifact.versioning.VersionRange;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class NeoForgeHydrostatPlatform implements HydrostatPlatform {
	private static final Logger LOGGER = LoggerFactory.getLogger("hydrostat");

	@Override
	public Path getConfigDir() {
		return FMLPaths.CONFIGDIR.get();
	}

	@Override
	public boolean isModLoaded(String modId) {
		ModList modList = ModList.get();
		if (modList != null) {
			return modList.isLoaded(modId);
		}
		LoadingModList loadingModList = LoadingModList.get();
		return loadingModList != null && loadingModList.getModFileById(modId) != null;
	}

	@Override
	public String getEarlyModVersion(String modId) {
		IModInfo info = findEarlyModInfo(modId);
		return info != null ? info.getVersion().toString() : null;
	}

	@Override
	public boolean matchesEarlyVersionRange(String modId, String fabricPredicate, String mavenRange) {
		IModInfo info = findEarlyModInfo(modId);
		if (info == null) {
			return false;
		}
		try {
			VersionRange range = VersionRange.createFromVersionSpec(mavenRange);
			return range.containsVersion(info.getVersion());
		} catch (InvalidVersionSpecificationException exception) {
			LOGGER.warn("[Hydrostat] Failed to parse Maven version range '{}' for mod '{}'", mavenRange, modId, exception);
			return false;
		}
	}

	private static IModInfo findEarlyModInfo(String modId) {
		LoadingModList loadingModList = LoadingModList.get();
		if (loadingModList == null) {
			return null;
		}
		ModFileInfo fileInfo = loadingModList.getModFileById(modId);
		if (fileInfo == null) {
			return null;
		}
		for (IModInfo info : fileInfo.getMods()) {
			if (modId.equals(info.getModId())) {
				return info;
			}
		}
		return null;
	}
}
