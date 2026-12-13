package dev.ludoista.parcours.mixin;

import dev.ludoista.parcours.network.ParcoursNetworking;
import dev.ludoista.parcours.physics.FlowMotor;
import dev.ludoista.parcours.state.ParkourActor;
import dev.ludoista.parcours.state.ParkourState;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Attaches {@link ParkourState} to every {@link Player}, ticks {@link FlowMotor},
 * and scales sprint ground/air speed cleanly by Flow momentum.
 */
@Mixin(Player.class)
public abstract class PlayerParkourMixin implements ParkourActor {
	@Unique
	private final ParkourState parcours$state = new ParkourState();

	@Override
	public ParkourState parcours$getState() {
		return this.parcours$state;
	}

	@Inject(method = "tick()V", at = @At("TAIL"))
	private void parcours$afterTick(CallbackInfo ci) {
		Player self = (Player) (Object) this;
		FlowMotor.tickPlayer(self, this.parcours$state);
		if (self instanceof ServerPlayer serverPlayer) {
			ParcoursNetworking.syncIfDirty(serverPlayer, this.parcours$state);
		}
	}

	@Inject(method = "getSpeed()F", at = @At("RETURN"), cancellable = true)
	private void parcours$scaleSprintSpeed(CallbackInfoReturnable<Float> cir) {
		Player self = (Player) (Object) this;
		float mult = FlowMotor.getSpeedMultiplier(self, this.parcours$state);
		if (mult != 1.0f) {
			cir.setReturnValue(cir.getReturnValueF() * mult);
		}
	}

	@Inject(method = "getFlyingSpeed()F", at = @At("RETURN"), cancellable = true)
	private void parcours$scaleAirSprintSpeed(CallbackInfoReturnable<Float> cir) {
		Player self = (Player) (Object) this;
		if (!self.getAbilities().flying && self.isSprinting()) {
			float mult = FlowMotor.getSpeedMultiplier(self, this.parcours$state);
			if (mult != 1.0f) {
				cir.setReturnValue(cir.getReturnValueF() * mult);
			}
		}
	}
}
