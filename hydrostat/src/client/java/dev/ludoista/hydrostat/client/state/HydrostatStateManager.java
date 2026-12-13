package dev.ludoista.hydrostat.client.state;

import dev.ludoista.hydrostat.client.compat.nea.NeaCompatBridge;
import dev.ludoista.hydrostat.client.physics.MuscleJoint;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.world.entity.Avatar;

/**
 * Central singleton-safe registry mapping {@code AvatarRenderState.id} to {@link HydrostatEntityState}.
 * Guards world-frame extraction so each entity advances at most once per real world render frame,
 * uses a high-resolution {@link System#nanoTime()} frame clock (immune to {@code DeltaTracker} 1 ms
 * quantization at &gt;200 FPS) with explicit {@link Minecraft#isPaused()} gating, ignores GUI/inventory
 * previews, evicts inactive entities, and clears completely on disconnect.
 */
public final class HydrostatStateManager {
	private static final long INACTIVE_EVICTION_FRAMES = 200L;
	private static final long EVICTION_CHECK_INTERVAL = 60L;
	private static final float MIN_FRAME_DT = 1.0e-4f;
	private static final float DEFAULT_FIRST_FRAME_DT = 1.0f / 60.0f;
	private static final double NANOS_TO_SECONDS = 1.0e-9;

	private static final Int2ObjectOpenHashMap<HydrostatEntityState> STATES = new Int2ObjectOpenHashMap<>();

	private static long worldFrameId = 0L;
	private static long lastFrameNanos = 0L;
	private static float currentFrameDt = 0.0f;
	private static boolean inWorldExtraction = false;

	private HydrostatStateManager() {
	}

	/**
	 * Called at the start of {@code LevelExtractor#extract} once per real world frame.
	 */
	public static void beginWorldExtraction(DeltaTracker deltaTracker) {
		worldFrameId++;
		long nowNanos = System.nanoTime();
		Minecraft mc = Minecraft.getInstance();
		boolean paused = mc != null && mc.isPaused();

		if (paused) {
			currentFrameDt = 0.0f;
			lastFrameNanos = nowNanos;
		} else if (lastFrameNanos == 0L) {
			currentFrameDt = DEFAULT_FIRST_FRAME_DT;
			lastFrameNanos = nowNanos;
		} else {
			long elapsedNanos = nowNanos - lastFrameNanos;
			lastFrameNanos = nowNanos;
			float rawDt = (float) (elapsedNanos * NANOS_TO_SECONDS);
			if (!Float.isFinite(rawDt) || rawDt < MIN_FRAME_DT) {
				rawDt = MIN_FRAME_DT;
			} else if (rawDt > MuscleJoint.MAX_DT) {
				rawDt = MuscleJoint.MAX_DT;
			}
			currentFrameDt = rawDt;
		}

		inWorldExtraction = true;
	}

	/**
	 * Returns the clamped high-resolution frame delta time (seconds) for the current world frame.
	 */
	public static float getCurrentFrameDt() {
		return currentFrameDt;
	}

	/**
	 * Called at the end of {@code LevelExtractor#extract}.
	 */
	public static void endWorldExtraction() {
		inWorldExtraction = false;
		if ((worldFrameId % EVICTION_CHECK_INTERVAL) == 0L && !STATES.isEmpty()) {
			evictInactive();
		}
	}

	public static boolean isInWorldExtraction() {
		return inWorldExtraction;
	}

	/**
	 * Extracts kinematics and steps physics for a world-rendered avatar at most once per frame.
	 */
	public static void onExtractWorldAvatar(Avatar avatar, AvatarRenderState renderState, float partialTick) {
		if (!inWorldExtraction) {
			return;
		}
		int entityId = renderState.id;
		HydrostatEntityState state = STATES.get(entityId);
		if (state == null) {
			state = new HydrostatEntityState();
			STATES.put(entityId, state);
		}
		state.update(avatar, renderState, worldFrameId, currentFrameDt, partialTick);
	}

	/**
	 * O(1) zero-allocation state lookup for {@code PlayerModelMixin}.
	 */
	public static HydrostatEntityState getState(int entityId) {
		return STATES.get(entityId);
	}

	private static HydrostatEntityState getOrCreateState(int entityId) {
		HydrostatEntityState state = STATES.get(entityId);
		if (state == null) {
			state = new HydrostatEntityState();
			STATES.put(entityId, state);
		}
		return state;
	}

	public static void submitFlowState(int entityId, float flow, boolean compactPosture) {
		getOrCreateState(entityId).submitFlowState(flow, compactPosture);
	}

	public static void submitStepAbsorption(int entityId, float stepDeltaY) {
		getOrCreateState(entityId).submitStepAbsorption(stepDeltaY);
	}

	public static void submitHandAnchor(
		int entityId,
		boolean active,
		int handSide,
		double anchorX,
		double anchorY,
		double anchorZ,
		double obstacleTopY,
		boolean passThrough,
		int vaultTypeOrdinal,
		float faceNormalX,
		float faceNormalZ
	) {
		getOrCreateState(entityId).submitHandAnchor(
			active,
			handSide,
			anchorX,
			anchorY,
			anchorZ,
			obstacleTopY,
			passThrough,
			vaultTypeOrdinal,
			faceNormalX,
			faceNormalZ
		);
	}

	public static void submitWallHangState(
		int entityId,
		int catStateOrdinal,
		float impactIntensity,
		double anchorX,
		double anchorY,
		double anchorZ,
		float faceNormalX,
		float faceNormalZ,
		float traverseSpeed
	) {
		getOrCreateState(entityId).submitWallHangState(
			catStateOrdinal, impactIntensity, anchorX, anchorY, anchorZ, faceNormalX, faceNormalZ, traverseSpeed
		);
	}

	public static void submitWallKick(int entityId, float normalX, float normalZ, int kickLegSide) {
		getOrCreateState(entityId).submitWallKick(normalX, normalZ, kickLegSide);
	}

	/**
	 * Clears all cached entity states (invoked on server disconnect).
	 */
	public static void clearAll() {
		STATES.clear();
		NeaCompatBridge.clearAll();
		inWorldExtraction = false;
		lastFrameNanos = 0L;
		currentFrameDt = 0.0f;
	}

	private static void evictInactive() {
		ObjectIterator<Int2ObjectMap.Entry<HydrostatEntityState>> it = STATES.int2ObjectEntrySet().fastIterator();
		while (it.hasNext()) {
			Int2ObjectMap.Entry<HydrostatEntityState> entry = it.next();
			if (worldFrameId - entry.getValue().lastSimulatedFrame() > INACTIVE_EVICTION_FRAMES) {
				it.remove();
			}
		}
	}
}
