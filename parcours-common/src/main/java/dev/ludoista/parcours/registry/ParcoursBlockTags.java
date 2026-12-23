package dev.ludoista.parcours.registry;

import dev.ludoista.parcours.ParcoursMod;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;

/**
 * Data-driven block tags for vertical poles ({@code parcours:poles}) and overhead traversable
 * ceiling grids ({@code parcours:ceiling_grips}) in Minecraft 26.3.
 */
public final class ParcoursBlockTags {
	public static final TagKey<Block> POLES = TagKey.create(
		Registries.BLOCK,
		Identifier.fromNamespaceAndPath(ParcoursMod.MOD_ID, "poles")
	);

	public static final TagKey<Block> CEILING_GRIPS = TagKey.create(
		Registries.BLOCK,
		Identifier.fromNamespaceAndPath(ParcoursMod.MOD_ID, "ceiling_grips")
	);

	public static final TagKey<Block> COMMON_GLASS_BLOCKS = TagKey.create(
		Registries.BLOCK,
		Identifier.fromNamespaceAndPath("c", "glass_blocks")
	);

	public static final TagKey<Block> COMMON_GLASS_PANES = TagKey.create(
		Registries.BLOCK,
		Identifier.fromNamespaceAndPath("c", "glass_panes")
	);

	private ParcoursBlockTags() {
	}
}
