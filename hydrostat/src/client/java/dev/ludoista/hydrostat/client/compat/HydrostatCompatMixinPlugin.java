package dev.ludoista.hydrostat.client.compat;

import dev.ludoista.hydrostat.client.compat.nea.NeaCompatBridge;
import java.util.List;
import java.util.Set;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.VersionParsingException;
import net.fabricmc.loader.api.metadata.version.VersionPredicate;
import org.objectweb.asm.tree.ClassNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/**
 * Gates optional third-party compatibility mixins so they are only applied when the target mod
 * is present in a verified version range. Without the target mod, none of these mixins load and
 * Hydrostat behaves exactly as standalone.
 */
public final class HydrostatCompatMixinPlugin implements IMixinConfigPlugin {
	private static final Logger LOGGER = LoggerFactory.getLogger("hydrostat");
	private static final String NEA_MIXIN_PACKAGE = "dev.ludoista.hydrostat.client.compat.mixin.nea.";
	/** Bytecode of Not Enough Animations verified against 1.12.7 (mc26.3); hooks are stable across 1.12.x. */
	private static final String NEA_VERIFIED_RANGE = ">=1.12.0 <1.13.0";

	private boolean neaCompatible;

	@Override
	public void onLoad(String mixinPackage) {
		this.neaCompatible = resolveNeaCompatible();
	}

	private static boolean resolveNeaCompatible() {
		ModContainer nea = FabricLoader.getInstance().getModContainer(NeaCompatBridge.MOD_ID).orElse(null);
		if (nea == null) {
			return false;
		}
		try {
			if (VersionPredicate.parse(NEA_VERIFIED_RANGE).test(nea.getMetadata().getVersion())) {
				LOGGER.info("[Hydrostat] Not Enough Animations {} detected: enabling leg-preserving compatibility layer",
					nea.getMetadata().getVersion().getFriendlyString());
				return true;
			}
		} catch (VersionParsingException ex) {
			LOGGER.warn("[Hydrostat] Failed to parse Not Enough Animations version predicate", ex);
			return false;
		}
		LOGGER.warn("[Hydrostat] Not Enough Animations {} is outside the verified range {}: compatibility layer disabled",
			nea.getMetadata().getVersion().getFriendlyString(), NEA_VERIFIED_RANGE);
		return false;
	}

	@Override
	public String getRefMapperConfig() {
		return null;
	}

	@Override
	public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
		if (mixinClassName.startsWith(NEA_MIXIN_PACKAGE)) {
			return this.neaCompatible;
		}
		return true;
	}

	@Override
	public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
	}

	@Override
	public List<String> getMixins() {
		return null;
	}

	@Override
	public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
	}

	@Override
	public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
	}
}
