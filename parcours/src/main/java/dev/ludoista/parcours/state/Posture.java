package dev.ludoista.parcours.state;

import net.minecraft.world.entity.EntityDimensions;

/**
 * Decoupled physical hitbox postures owned exclusively by Parcours.
 * Restoration from {@link #COMPACT} to {@link #STANDING} happens silently whenever
 * overhead clearance is available and {@code compactMinTicks == 0}.
 */
public enum Posture {
	STANDING(EntityDimensions.scalable(0.6f, 1.80f).withEyeHeight(1.62f)),
	COMPACT(EntityDimensions.scalable(0.6f, 0.85f).withEyeHeight(0.72f));

	public final EntityDimensions dimensions;

	Posture(EntityDimensions dimensions) {
		this.dimensions = dimensions;
	}
}
