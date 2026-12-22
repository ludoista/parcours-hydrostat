package dev.ludoista.parcours.mixin;

import dev.ludoista.parcours.network.ParcoursNetworking;
import dev.ludoista.parcours.physics.FlowMotor;
import dev.ludoista.parcours.state.ParkourActor;
import dev.ludoista.parcours.state.ParkourState;
import dev.ludoista.parcours.state.Posture;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Pose;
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
		if (self.level().isClientSide() && !self.isLocalPlayer()) {
			// Remote players (including Flashback replay actors) are driven strictly by S2C sync packets.
			return;
		}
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

	/**
	 * Disables vanilla sneak edge-clipping ({@code maybeBackOffFromEdge}) exclusively while sliding,
	 * so players can slide smoothly down stairs/slabs or launch off roof edges while keeping normal
	 * sneak-edge protection 100% intact outside slides.
	 */
	@Inject(method = "isStayingOnGroundSurface()Z", at = @At("HEAD"), cancellable = true)
	private void parcours$allowSlideOverEdges(CallbackInfoReturnable<Boolean> cir) {
		if (this.parcours$state.slide.active
			|| this.parcours$state.rollUnder.rollActive
			|| this.parcours$state.rollUnder.underActive
			|| this.parcours$state.dive.active) {
			cir.setReturnValue(false);
		}
	}

	/**
	 * Prevents vanilla Shift-crouch pose ({@link Pose#CROUCHING}) during {@code POLE_HOLD} / Fireman Slide
	 * so the player keeps an athletic upright descent posture while holding Shift on a vertical pole.
	 */
	@Inject(method = "getDesiredPose()Lnet/minecraft/world/entity/Pose;", at = @At("RETURN"), cancellable = true)
	private void parcours$suppressCrouchPoseOnPole(CallbackInfoReturnable<Pose> cir) {
		if (cir.getReturnValue() == Pose.CROUCHING
			&& (this.parcours$state.bar.poleHoldActive || this.parcours$state.bar.poleSpinActive)) {
			cir.setReturnValue(Pose.STANDING);
		}
	}

	/**
	 * Guarantees vanilla {@code updatePlayerPose()} never forces dry-land {@link Pose#SWIMMING}
	 * while the player is held in {@link Posture#COMPACT} under a 1-block ceiling.
	 */
	@Inject(method = "updatePlayerPose()V", at = @At("TAIL"))
	private void parcours$preventDrySwimmingPoseUnderCompact(CallbackInfo ci) {
		Player self = (Player) (Object) this;
		if (this.parcours$state.posture == Posture.COMPACT
			&& self.getPose() == Pose.SWIMMING
			&& !FlowMotor.shouldAllowDrySwimmingPose(self.isInWater(), self.isSwimming())) {
			self.setPose(self.isShiftKeyDown() ? Pose.CROUCHING : Pose.STANDING);
		}
	}
}
