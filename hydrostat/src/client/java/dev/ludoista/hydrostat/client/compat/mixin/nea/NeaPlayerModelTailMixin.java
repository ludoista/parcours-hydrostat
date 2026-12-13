package dev.ludoista.hydrostat.client.compat.mixin.nea;

import dev.ludoista.hydrostat.client.compat.nea.NeaCompatBridge;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Clears {@link NeaCompatBridge} call-scoped render state at the end of {@code PlayerModel#setupAnim},
 * strictly after NEA (priority 1000) and Hydrostat (priority 2000).
 */
@Mixin(value = PlayerModel.class, priority = 2500)
public abstract class NeaPlayerModelTailMixin {
	@Inject(
		method = "setupAnim(Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;)V",
		at = @At("TAIL")
	)
	private void hydrostat$neaClearRenderState(AvatarRenderState renderState, CallbackInfo ci) {
		NeaCompatBridge.onSetupAnimTail();
	}
}
