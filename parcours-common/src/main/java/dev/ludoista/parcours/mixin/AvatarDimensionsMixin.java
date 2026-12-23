package dev.ludoista.parcours.mixin;

import dev.ludoista.parcours.physics.FlowMotor;
import dev.ludoista.parcours.state.ParkourActor;
import dev.ludoista.parcours.state.ParkourState;
import dev.ludoista.parcours.state.Posture;
import net.minecraft.world.entity.Avatar;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Applies {@link Posture#COMPACT} physical dimensions ({@code 0.6 x 0.85}, {@code eyeHeight = 0.72})
 * on {@code Avatar#getDefaultDimensions(Pose)} for Minecraft 26.3.
 */
@Mixin(Avatar.class)
public abstract class AvatarDimensionsMixin {
	@Inject(
		method = "getDefaultDimensions(Lnet/minecraft/world/entity/Pose;)Lnet/minecraft/world/entity/EntityDimensions;",
		at = @At("RETURN"),
		cancellable = true
	)
	private void parcours$applyCompactPosture(Pose pose, CallbackInfoReturnable<EntityDimensions> cir) {
		if (!((Object) this instanceof Player player)) {
			return;
		}
		ParkourState state = ((ParkourActor) player).parcours$getState();
		if (state.posture == Posture.COMPACT && !FlowMotor.isBypassed(player)) {
			cir.setReturnValue(Posture.COMPACT.dimensions);
		}
	}
}
