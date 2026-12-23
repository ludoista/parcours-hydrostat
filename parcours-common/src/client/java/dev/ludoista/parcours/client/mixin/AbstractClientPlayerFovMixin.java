package dev.ludoista.parcours.client.mixin;

import dev.ludoista.parcours.client.camera.ParkourCameraController;
import dev.ludoista.parcours.client.compat.FlashbackParcoursCompat;
import dev.ludoista.parcours.state.ParkourActor;
import dev.ludoista.parcours.state.ParkourState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Adds a subtle, progressive FOV boost proportional to Flow momentum.
 * Automatically smoothed by {@code Camera#tickFov()} and scaled by vanilla {@code fovEffectScale}.
 */
@Mixin(AbstractClientPlayer.class)
public abstract class AbstractClientPlayerFovMixin {
	@Inject(method = "getFieldOfViewModifier(ZF)F", at = @At("RETURN"), cancellable = true)
	private void parcours$applyFlowFov(boolean isFirstPerson, float fovEffectScale, CallbackInfoReturnable<Float> cir) {
		if (Minecraft.getInstance().player != (Object) this || FlashbackParcoursCompat.isInReplay()) {
			return;
		}
		float baseFov = cir.getReturnValueF();
		ParkourState state = ((ParkourActor) this).parcours$getState();
		float modified = ParkourCameraController.applyFlowFov(baseFov, state.flow, fovEffectScale);
		if (modified != baseFov) {
			cir.setReturnValue(modified);
		}
	}
}
