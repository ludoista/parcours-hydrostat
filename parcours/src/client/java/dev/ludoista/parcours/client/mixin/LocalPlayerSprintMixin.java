package dev.ludoista.parcours.client.mixin;

import dev.ludoista.parcours.client.ParkourClientInputController;
import dev.ludoista.parcours.state.CatState;
import dev.ludoista.parcours.state.ParkourActor;
import dev.ludoista.parcours.state.ParkourState;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Thin client-side input & sprint-protection hooks on {@link LocalPlayer}.
 * Delegates action routing to {@link ParkourClientInputController}.
 */
@Mixin(LocalPlayer.class)
public abstract class LocalPlayerSprintMixin {
	@Shadow
	public ClientInput input;

	@Shadow
	protected abstract boolean isSprintingPossible(boolean isFlying);

	@Unique
	private boolean parcours$wasJumpDown;

	@Inject(
		method = "aiStep()V",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/player/AbstractClientPlayer;aiStep()V")
	)
	private void parcours$onBeforeSuperAiStep(CallbackInfo ci) {
		LocalPlayer self = (LocalPlayer) (Object) this;
		boolean jumpNow = this.input.keyPresses.jump();
		boolean jumpEdge = jumpNow && !this.parcours$wasJumpDown;
		this.parcours$wasJumpDown = jumpNow;
		ParkourClientInputController.onBeforeSuperAiStep(
			self, this.input, ((ParkourActor) self).parcours$getState(), jumpNow, jumpEdge
		);
	}

	@Inject(method = "aiStep()V", at = @At("TAIL"))
	private void parcours$afterAiStep(CallbackInfo ci) {
		LocalPlayer self = (LocalPlayer) (Object) this;
		ParkourClientInputController.onAfterAiStep(self, ((ParkourActor) self).parcours$getState());
	}

	@Inject(method = "shouldStopRunSprinting()Z", at = @At("RETURN"), cancellable = true)
	private void parcours$protectSprintDuringVault(CallbackInfoReturnable<Boolean> cir) {
		if (!cir.getReturnValueZ()) {
			return;
		}
		LocalPlayer self = (LocalPlayer) (Object) this;
		ParkourState state = ((ParkourActor) self).parcours$getState();
		if ((state.vaultActiveTicks > 0 || state.stepHeightTicks > 0 || state.catState == CatState.CLIMBING)
			&& this.isSprintingPossible(self.getAbilities().flying)
			&& this.input.hasForwardImpulse()) {
			cir.setReturnValue(false);
		}
	}

	@Inject(method = "isHorizontalCollisionMinor(Lnet/minecraft/world/phys/Vec3;)Z", at = @At("RETURN"), cancellable = true)
	private void parcours$widenMinorCollisionGraze(Vec3 movement, CallbackInfoReturnable<Boolean> cir) {
		if (cir.getReturnValueZ()) {
			return;
		}
		LocalPlayer self = (LocalPlayer) (Object) this;
		ParkourState state = ((ParkourActor) self).parcours$getState();
		if (ParkourClientInputController.isMinorWallGraze(self, state, movement)) {
			cir.setReturnValue(true);
		}
	}
}
