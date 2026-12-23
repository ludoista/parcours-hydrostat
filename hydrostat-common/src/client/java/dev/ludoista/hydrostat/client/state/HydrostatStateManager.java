package dev.ludoista.hydrostat.client.state;

import dev.ludoista.hydrostat.client.HydrostatClient;
import dev.ludoista.hydrostat.client.compat.flashback.FlashbackHydrostatCompat;
import dev.ludoista.hydrostat.client.physics.math.MuscleJoint;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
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
	private static final double TICKS_TO_SECONDS = 0.05;
	private static final double REPLAY_JUMP_RESET_TICKS = 20.0;

	private static final Int2ObjectOpenHashMap<HydrostatEntityState> STATES = new Int2ObjectOpenHashMap<>();

	private static long worldFrameId = 0L;
	private static long lastFrameNanos = 0L;
	private static float currentFrameDt = 0.0f;
	private static boolean inWorldExtraction = false;
	private static boolean loggedOffThreadAccess = false;
	private static boolean wasInFlashbackReplay = false;
	private static boolean hasLastReplayTick = false;
	private static double lastReplayTick = 0.0;

	private HydrostatStateManager() {
	}

	private static boolean ensureClientThread() {
		Minecraft mc = Minecraft.getInstance();
		if (mc != null && !mc.isSameThread()) {
			if (!loggedOffThreadAccess) {
				loggedOffThreadAccess = true;
				HydrostatClient.LOGGER.error(
					"[Hydrostat] Ignoring off-thread access to HydrostatStateManager from thread '{}'",
					Thread.currentThread().getName()
				);
			}
			return false;
		}
		return true;
	}

	/**
	 * Called at the start of {@code LevelExtractor#extract} once per real world frame.
	 */
	public static void beginWorldExtraction() {
		if (!ensureClientThread()) {
			return;
		}
		worldFrameId++;
		long nowNanos = System.nanoTime();
		if (FlashbackHydrostatCompat.isInReplay()) {
			if (!wasInFlashbackReplay) {
				STATES.clear();
				wasInFlashbackReplay = true;
				hasLastReplayTick = false;
			}
			lastFrameNanos = nowNanos;
			double replayTick = FlashbackHydrostatCompat.getReplayTickDouble();
			if (!Double.isFinite(replayTick)) {
				currentFrameDt = 0.0f;
			} else if (!hasLastReplayTick) {
				lastReplayTick = replayTick;
				hasLastReplayTick = true;
				currentFrameDt = 0.0f;
			} else {
				double deltaTicks = replayTick - lastReplayTick;
				lastReplayTick = replayTick;
				if (deltaTicks < -1.0e-4 || deltaTicks > REPLAY_JUMP_RESET_TICKS) {
					// Timeline rewind or scrub jump: clear spring & foot-lock history to avoid stretching
					STATES.clear();
					currentFrameDt = 0.0f;
				} else if (FlashbackHydrostatCompat.isReplayPaused() || deltaTicks <= 1.0e-6) {
					currentFrameDt = 0.0f;
				} else {
					float rawDt = (float) (deltaTicks * TICKS_TO_SECONDS);
					if (!Float.isFinite(rawDt) || rawDt < MIN_FRAME_DT) {
						rawDt = MIN_FRAME_DT;
					} else if (rawDt > MuscleJoint.MAX_DT) {
						rawDt = MuscleJoint.MAX_DT;
					}
					currentFrameDt = rawDt;
				}
			}
			inWorldExtraction = true;
			return;
		}
		if (wasInFlashbackReplay) {
			wasInFlashbackReplay = false;
			hasLastReplayTick = false;
			lastReplayTick = 0.0;
			STATES.clear();
			lastFrameNanos = 0L;
		}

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
		if (!ensureClientThread()) {
			return;
		}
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
		if (!inWorldExtraction || !ensureClientThread()) {
			return;
		}
		Minecraft mc = Minecraft.getInstance();
		boolean isLocalPlayer = mc != null && avatar == mc.player;
		HydrostatEntityState state = getOrCreateState(renderState.id);
		state.update(avatar, renderState, worldFrameId, currentFrameDt, partialTick, isLocalPlayer, isLocalPlayer ? mc.hitResult : null);
	}

	/**
	 * O(1) zero-allocation state lookup for {@code PlayerModelMixin}.
	 */
	public static HydrostatEntityState getState(int entityId) {
		if (!ensureClientThread()) {
			return null;
		}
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
		if (!ensureClientThread()) {
			return;
		}
		getOrCreateState(entityId).submitFlowState(flow, compactPosture);
	}

	public static void submitStepAbsorption(int entityId, float stepDeltaY) {
		if (!ensureClientThread()) {
			return;
		}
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
		if (!ensureClientThread()) {
			return;
		}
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
		if (!ensureClientThread()) {
			return;
		}
		getOrCreateState(entityId).submitWallHangState(
			catStateOrdinal, impactIntensity, anchorX, anchorY, anchorZ, faceNormalX, faceNormalZ, traverseSpeed
		);
	}

	public static void submitWallKick(int entityId, float normalX, float normalZ, int kickLegSide) {
		if (!ensureClientThread()) {
			return;
		}
		getOrCreateState(entityId).submitWallKick(normalX, normalZ, kickLegSide);
	}

	public static void submitParkourManeuver(
		int entityId,
		int modeOrdinal,
		int flags,
		float paramA,
		float paramB,
		float dirX,
		float dirZ,
		double anchorX,
		double anchorY,
		double anchorZ
	) {
		if (!ensureClientThread()) {
			return;
		}
		getOrCreateState(entityId).submitParkourManeuver(
			modeOrdinal, flags, paramA, paramB, dirX, dirZ, anchorX, anchorY, anchorZ
		);
	}

	public static boolean copyDebugPoseSnapshot(int entityId, float[] out48) {
		if (!ensureClientThread() || out48 == null || out48.length < 48) {
			return false;
		}
		HydrostatEntityState state = STATES.get(entityId);
		return state != null && state.copyDebugPoseSnapshot(out48);
	}

	/**
	 * Clears all cached entity states (invoked on server disconnect).
	 */
	public static void clearAll() {
		if (!ensureClientThread()) {
			return;
		}
		STATES.clear();
		inWorldExtraction = false;
		lastFrameNanos = 0L;
		currentFrameDt = 0.0f;
		wasInFlashbackReplay = false;
		hasLastReplayTick = false;
		lastReplayTick = 0.0;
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
