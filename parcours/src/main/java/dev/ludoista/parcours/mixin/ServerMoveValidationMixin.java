package dev.ludoista.parcours.mixin;

import dev.ludoista.parcours.state.CatState;
import dev.ludoista.parcours.state.ParkourActor;
import dev.ludoista.parcours.state.ParkourState;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Relaxes server-side movement discrepancy ({@code 0.0625D}) and anti-float counters
 * exclusively during a validated Speed Vault or legitimate high-Flow sprint window.
 */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class ServerMoveValidationMixin {
	@Shadow
	public ServerPlayer player;

	@Shadow
	private int aboveGroundTickCount;

	@Shadow
	private boolean clientIsFloating;

	@ModifyConstant(
		method = "handlePlayerPositionChange(DDDFFZZ)V",
		constant = @Constant(doubleValue = 0.0625D)
	)
	private double parcours$relaxMoveThreshold(double vanillaSqThreshold) {
		if (this.player != null) {
			ParkourState state = ((ParkourActor) this.player).parcours$getState();
			if (isActiveMoveRelaxation(state) || state.flow > 0.25f) {
				return 1.50D;
			}
		}
		return vanillaSqThreshold;
	}

	@Inject(method = "handlePlayerPositionChange(DDDFFZZ)V", at = @At("TAIL"))
	private void parcours$relaxAntiFloatDuringVault(
		double x,
		double y,
		double z,
		float yRot,
		float xRot,
		boolean onGround,
		boolean horizontalCollision,
		CallbackInfo ci
	) {
		if (this.player != null) {
			ParkourState state = ((ParkourActor) this.player).parcours$getState();
			if (isActiveMoveRelaxation(state)) {
				this.aboveGroundTickCount = 0;
				this.clientIsFloating = false;
			}
		}
	}

	private static boolean isActiveMoveRelaxation(ParkourState state) {
		return state.moveValidationGraceTicks > 0
			|| state.vaultActiveTicks > 0
			|| state.catState != CatState.NONE;
	}
}
