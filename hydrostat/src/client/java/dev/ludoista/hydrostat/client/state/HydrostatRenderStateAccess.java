package dev.ludoista.hydrostat.client.state;

/**
 * Duck interface mixed into {@code AvatarRenderState} to mark whether a render state
 * originated from world extraction ({@code LevelExtractor}) versus a GUI preview (e.g. inventory screen).
 */
public interface HydrostatRenderStateAccess {
	boolean hydrostat$isWorldRender();

	void hydrostat$setWorldRender(boolean worldRender);
}
