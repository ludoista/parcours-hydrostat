package dev.ludoista.hydrostat.client.compat.mixin.nea;

import dev.ludoista.hydrostat.client.compat.nea.NeaCompatBridge;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Captures the active {@link AvatarRenderState} at the start of {@code PlayerModel#setupAnim}
 * so {@link NeaCompatBridge} can distinguish world renders from GUI previews when NEA runs at {@code RETURN}.
 */
@Mixin(value = PlayerModel.class, priority = 900)
public abstract class NeaPlayerModelMixin {
	@Inject(
		method = "setupAnim(Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;)V",
		at = @At("HEAD")
	)
	private void hydrostat$neaCaptureRenderState(AvatarRenderState renderState, CallbackInfo ci) {
		NeaCompatBridge.onSetupAnimHead(renderState);
	}
}
