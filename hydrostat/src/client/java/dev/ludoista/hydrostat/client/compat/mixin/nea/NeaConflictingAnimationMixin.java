package dev.ludoista.hydrostat.client.compat.mixin.nea;

import dev.ludoista.hydrostat.client.compat.nea.NeaCompatBridge;
import dev.tr7zw.notenoughanimations.access.PlayerData;
import dev.tr7zw.notenoughanimations.animations.fullbody.CrawlingAnimation;
import dev.tr7zw.notenoughanimations.animations.fullbody.FallingAnimation;
import dev.tr7zw.notenoughanimations.animations.fullbody.LadderAnimation;
import dev.tr7zw.notenoughanimations.animations.hands.BoatAnimation;
import dev.tr7zw.notenoughanimations.animations.hands.NarutoRunningAnimation;
import dev.tr7zw.notenoughanimations.animations.vanilla.ElytraAnimation;
import dev.tr7zw.notenoughanimations.animations.vanilla.SwimAnimation;
import net.minecraft.client.player.AbstractClientPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Yields NEA locomotion animations that duplicate Hydrostat's own procedural choreography
 * (climbing, boat rowing, elytra flight, swimming, crawling, falling, and sprint arm overrides)
 * while keeping NEA's item/interaction animations (eating, maps, compass/clock, reins, pets, etc.) active.
 */
@Mixin(
	value = {
		LadderAnimation.class,
		BoatAnimation.class,
		ElytraAnimation.class,
		SwimAnimation.class,
		CrawlingAnimation.class,
		FallingAnimation.class,
		NarutoRunningAnimation.class
	},
	remap = false
)
public abstract class NeaConflictingAnimationMixin {
	@Inject(
		method = "isValid(Lnet/minecraft/client/player/AbstractClientPlayer;Ldev/tr7zw/notenoughanimations/access/PlayerData;)Z",
		at = @At("HEAD"),
		cancellable = true
	)
	private void hydrostat$yieldToHydrostatLocomotion(
		AbstractClientPlayer entity,
		PlayerData data,
		CallbackInfoReturnable<Boolean> cir
	) {
		if (entity != null && NeaCompatBridge.isHydrostatDriving(entity.getId())) {
			cir.setReturnValue(false);
		}
	}
}
