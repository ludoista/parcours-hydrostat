package dev.ludoista.parcours.state;

/**
 * Duck interface implemented on {@code net.minecraft.world.entity.player.Player}
 * via {@code PlayerParkourMixin} for O(1) zero-allocation access to {@link ParkourState}.
 */
public interface ParkourActor {
	ParkourState parcours$getState();
}
