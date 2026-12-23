package dev.ludoista.hydrostat.client.mixin;

import dev.ludoista.hydrostat.client.state.HydrostatRenderStateAccess;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(AvatarRenderState.class)
public final class AvatarRenderStateMixin implements HydrostatRenderStateAccess {
	@Unique
	private boolean hydrostat$worldRender;

	@Override
	public boolean hydrostat$isWorldRender() {
		return this.hydrostat$worldRender;
	}

	@Override
	public void hydrostat$setWorldRender(boolean worldRender) {
		this.hydrostat$worldRender = worldRender;
	}
}
