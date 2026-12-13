package dev.ludoista.hydrostat.client.mixin;

import dev.ludoista.hydrostat.client.state.HydrostatStateManager;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.extract.LevelExtractor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Brackets real world-frame entity extraction so Hydrostat advances physics once per world frame
 * and strictly ignores GUI/inventory entity extractions.
 */
@Mixin(LevelExtractor.class)
public abstract class LevelExtractorMixin {
	@Inject(
		method = "extract(Lnet/minecraft/client/DeltaTracker;Lnet/minecraft/client/Camera;F)V",
		at = @At("HEAD")
	)
	private void hydrostat$beginWorldExtraction(DeltaTracker deltaTracker, Camera camera, float partialTick, CallbackInfo ci) {
		HydrostatStateManager.beginWorldExtraction(deltaTracker);
	}

	@Inject(
		method = "extract(Lnet/minecraft/client/DeltaTracker;Lnet/minecraft/client/Camera;F)V",
		at = @At("RETURN")
	)
	private void hydrostat$endWorldExtraction(DeltaTracker deltaTracker, Camera camera, float partialTick, CallbackInfo ci) {
		HydrostatStateManager.endWorldExtraction();
	}
}
