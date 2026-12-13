package dev.ludoista.hydrostat.client.compat.mixin.nea;

import dev.ludoista.hydrostat.client.compat.nea.NeaCompatBridge;
import dev.tr7zw.notenoughanimations.logic.PlayerTransformer;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Wraps NEA's {@link PlayerTransformer#updateModel} to preserve Hydrostat's exact leg pose
 * and smoothly hand arms over only when an NEA animation genuinely drives them.
 */
@Mixin(value = PlayerTransformer.class, remap = false)
public abstract class NeaPlayerTransformerMixin {
	@Inject(
		method = "updateModel(Lnet/minecraft/client/player/AbstractClientPlayer;Lnet/minecraft/client/model/player/PlayerModel;FLorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;)V",
		at = @At("HEAD")
	)
	private void hydrostat$beforeNeaUpdate(
		AbstractClientPlayer entity,
		PlayerModel model,
		float delta,
		CallbackInfo originalCi,
		CallbackInfo ci
	) {
		NeaCompatBridge.onNeaUpdateHead(entity, model);
	}

	@Inject(
		method = "updateModel(Lnet/minecraft/client/player/AbstractClientPlayer;Lnet/minecraft/client/model/player/PlayerModel;FLorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;)V",
		at = @At(
			value = "INVOKE",
			target = "Ldev/tr7zw/notenoughanimations/logic/AnimationProvider;applyAnimations(Lnet/minecraft/client/player/AbstractClientPlayer;Lnet/minecraft/client/model/player/PlayerModel;FF)V",
			shift = At.Shift.AFTER
		)
	)
	private void hydrostat$afterNeaApplyAnimations(
		AbstractClientPlayer entity,
		PlayerModel model,
		float delta,
		CallbackInfo originalCi,
		CallbackInfo ci
	) {
		NeaCompatBridge.onNeaAnimationsApplied(model);
	}

	@Inject(
		method = "updateModel(Lnet/minecraft/client/player/AbstractClientPlayer;Lnet/minecraft/client/model/player/PlayerModel;FLorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;)V",
		at = @At("RETURN")
	)
	private void hydrostat$afterNeaUpdate(
		AbstractClientPlayer entity,
		PlayerModel model,
		float delta,
		CallbackInfo originalCi,
		CallbackInfo ci
	) {
		NeaCompatBridge.onNeaUpdateReturn(entity, model);
	}
}
