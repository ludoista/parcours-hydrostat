package dev.ludoista.parcours.client.compat;

import dev.ludoista.parcours.ParcoursMod;
import dev.ludoista.parcours.network.ParkourManeuverSyncPayload;
import dev.ludoista.parcours.network.ParkourStateSyncPayload;
import dev.ludoista.parcours.physics.vault.DiveVaultAction;
import dev.ludoista.parcours.physics.ground.UnderAction;
import dev.ludoista.parcours.physics.wall.WallRunAction;
import dev.ludoista.parcours.platform.ParcoursPlatform;
import dev.ludoista.parcours.state.CatState;
import dev.ludoista.parcours.state.ParkourMode;
import dev.ludoista.parcours.state.ParkourState;
import dev.ludoista.parcours.state.Posture;
import dev.ludoista.parcours.state.VaultType;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.ConnectionProtocol;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.util.Mth;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * Optional, zero-dependency compatibility bridge for Moulberry's Flashback mod (verified on
 * {@code Flashback-0.50.0-for-MC26.3.jar}):
 * <ul>
 *   <li>Detects active replay playback ({@code Flashback#isInReplay()}) so Parcours bypasses
 *       local camera, FOV, and input hooks on the replay spectator.</li>
 *   <li>Injects local player's {@link ParkourStateSyncPayload} and {@link ParkourManeuverSyncPayload}
 *       directly into {@code Flashback.RECORDER#writePacketAsync(Packet, ConnectionProtocol)} while
 *       recording, so every local parkour move plays back identically inside Flashback replays.</li>
 * </ul>
 */
public final class FlashbackParcoursCompat {
	private static final int PERIODIC_KEYFRAME_TICKS = 40;

	private static final boolean AVAILABLE;
	private static final MethodHandle IS_IN_REPLAY;
	private static final MethodHandle GET_RECORDER;
	private static final MethodHandle RECORDER_IS_PAUSED;
	private static final MethodHandle RECORDER_READY_TO_WRITE;
	private static final MethodHandle RECORDER_WRITE_PACKET_ASYNC;

	private static boolean loggedRuntimeError = false;

	// Recording deduplication state (reset when recorder stops or changes)
	private static Object lastRecorderInstance = null;
	private static int lastRecordedPlayerId = Integer.MIN_VALUE;
	private static int ticksSinceStateWrite = PERIODIC_KEYFRAME_TICKS;
	private static float lastRecordedFlow = -1.0f;
	private static boolean lastRecordedCompact = false;
	private static boolean lastRecordedVaultActive = false;
	private static int lastRecordedVaultType = 0;
	private static int lastRecordedCatState = 0;
	private static float lastRecordedCatTraverseSpeed = 0.0f;
	private static int lastRecordedManeuverMode = 0;

	static {
		boolean available = false;
		MethodHandle isInReplay = null;
		MethodHandle getRecorder = null;
		MethodHandle recorderIsPaused = null;
		MethodHandle recorderReadyToWrite = null;
		MethodHandle recorderWritePacketAsync = null;

		if (ParcoursPlatform.INSTANCE.isModLoaded("flashback")) {
			try {
				MethodHandles.Lookup lookup = MethodHandles.publicLookup();
				Class<?> flashbackClass = Class.forName("com.moulberry.flashback.Flashback");
				Class<?> recorderClass = Class.forName("com.moulberry.flashback.record.Recorder");

				isInReplay = lookup.findStatic(
					flashbackClass, "isInReplay", MethodType.methodType(boolean.class)
				);
				getRecorder = lookup.findStaticGetter(
					flashbackClass, "RECORDER", recorderClass
				).asType(MethodType.methodType(Object.class));
				recorderIsPaused = lookup.findVirtual(
					recorderClass, "isPaused", MethodType.methodType(boolean.class)
				).asType(MethodType.methodType(boolean.class, Object.class));
				recorderReadyToWrite = lookup.findVirtual(
					recorderClass, "readyToWrite", MethodType.methodType(boolean.class)
				).asType(MethodType.methodType(boolean.class, Object.class));
				recorderWritePacketAsync = lookup.findVirtual(
					recorderClass,
					"writePacketAsync",
					MethodType.methodType(void.class, Packet.class, ConnectionProtocol.class)
				).asType(MethodType.methodType(void.class, Object.class, Packet.class, ConnectionProtocol.class));

				available = true;
				ParcoursMod.LOGGER.info("[Parcours] Flashback detected; local replay recording & playback bridge enabled.");
			} catch (Throwable t) {
				ParcoursMod.LOGGER.warn("[Parcours] Flashback detected but compat bridge could not bind: {}", t.toString());
			}
		}

		AVAILABLE = available;
		IS_IN_REPLAY = isInReplay;
		GET_RECORDER = getRecorder;
		RECORDER_IS_PAUSED = recorderIsPaused;
		RECORDER_READY_TO_WRITE = recorderReadyToWrite;
		RECORDER_WRITE_PACKET_ASYNC = recorderWritePacketAsync;
	}

	private FlashbackParcoursCompat() {
	}

	public static boolean isAvailable() {
		return AVAILABLE;
	}

	public static boolean isInReplay() {
		if (!AVAILABLE) {
			return false;
		}
		try {
			return (boolean) IS_IN_REPLAY.invokeExact();
		} catch (Throwable t) {
			logOnce(t);
			return false;
		}
	}

	public static void resetRecorderTracking() {
		lastRecorderInstance = null;
		lastRecordedPlayerId = Integer.MIN_VALUE;
		ticksSinceStateWrite = PERIODIC_KEYFRAME_TICKS;
		lastRecordedFlow = -1.0f;
		lastRecordedCompact = false;
		lastRecordedVaultActive = false;
		lastRecordedVaultType = 0;
		lastRecordedCatState = 0;
		lastRecordedCatTraverseSpeed = 0.0f;
		lastRecordedManeuverMode = 0;
	}

	private static Object getActiveRecorder() {
		if (!AVAILABLE) {
			return null;
		}
		try {
			if ((boolean) IS_IN_REPLAY.invokeExact()) {
				return null;
			}
			Object recorder = GET_RECORDER.invokeExact();
			if (recorder == null) {
				if (lastRecorderInstance != null) {
					resetRecorderTracking();
				}
				return null;
			}
			if ((boolean) RECORDER_IS_PAUSED.invokeExact(recorder)
				|| !(boolean) RECORDER_READY_TO_WRITE.invokeExact(recorder)) {
				return null;
			}
			return recorder;
		} catch (Throwable t) {
			logOnce(t);
			return null;
		}
	}

	private static void writePayload(Object recorder, CustomPacketPayload payload) {
		try {
			Packet<?> packet = new ClientboundCustomPayloadPacket(payload);
			RECORDER_WRITE_PACKET_ASYNC.invokeExact(recorder, packet, ConnectionProtocol.PLAY);
		} catch (Throwable t) {
			logOnce(t);
		}
	}

	/**
	 * Records local player's parkour state & active maneuver into Flashback's packet stream
	 * once per tick when recording is active.
	 */
	public static void recordLocalTick(LocalPlayer player, ParkourState state, float stepUpDeltaY) {
		Object recorder = getActiveRecorder();
		if (recorder == null) {
			return;
		}
		int entityId = player.getId();
		boolean newSession = recorder != lastRecorderInstance || entityId != lastRecordedPlayerId;
		if (newSession) {
			lastRecorderInstance = recorder;
			lastRecordedPlayerId = entityId;
			ticksSinceStateWrite = PERIODIC_KEYFRAME_TICKS;
		}

		int currentMode = resolveActiveManeuverMode(player, state).ordinal();
		if (newSession || currentMode != lastRecordedManeuverMode || currentMode != ParkourMode.NONE.ordinal()) {
			writePayload(recorder, buildManeuverPayload(player, state));
			lastRecordedManeuverMode = currentMode;
		}

		boolean inCat = state.cat.state != CatState.NONE;
		boolean vaultActive = state.vault.vaultActiveTicks > 0 && !inCat && state.vault.activeVaultType != VaultType.NONE;
		int vaultTypeOrd = vaultActive ? state.vault.activeVaultType.ordinal() : 0;
		int catStateOrd = state.cat.state.ordinal();
		boolean compact = state.posture == Posture.COMPACT;
		float traverseSpeed = state.cat.state == CatState.HANGING ? state.cat.traverseSpeed : 0.0f;

		ticksSinceStateWrite++;
		boolean stateChanged = newSession
			|| Math.abs(stepUpDeltaY) > 0.02f
			|| compact != lastRecordedCompact
			|| vaultActive != lastRecordedVaultActive
			|| vaultTypeOrd != lastRecordedVaultType
			|| catStateOrd != lastRecordedCatState
			|| Math.abs(state.flow - lastRecordedFlow) >= 0.04f
			|| (state.flow == 0.0f && lastRecordedFlow > 0.0f)
			|| (inCat && Math.abs(traverseSpeed - lastRecordedCatTraverseSpeed) >= 0.05f)
			|| (inCat && Math.abs(traverseSpeed) > 0.05f)
			|| (vaultActive && ticksSinceStateWrite >= 2)
			|| ticksSinceStateWrite >= PERIODIC_KEYFRAME_TICKS;

		if (stateChanged) {
			writePayload(recorder, buildStatePayload(player, state, stepUpDeltaY, false));
			updateRecordedStateCache(state, compact, vaultActive, vaultTypeOrd, catStateOrd, traverseSpeed);
		}
	}

	/**
	 * Immediately records a local state event (vault trigger, cat engage/climb/release, wall kick)
	 * so 1-tick impulses are never missed by the Flashback recorder.
	 */
	public static void recordLocalStateImmediate(
		LocalPlayer player,
		ParkourState state,
		float stepUpDeltaY,
		boolean wallKickEvent
	) {
		Object recorder = getActiveRecorder();
		if (recorder == null) {
			return;
		}
		lastRecorderInstance = recorder;
		lastRecordedPlayerId = player.getId();
		writePayload(recorder, buildStatePayload(player, state, stepUpDeltaY, wallKickEvent));

		boolean inCat = state.cat.state != CatState.NONE;
		boolean vaultActive = state.vault.vaultActiveTicks > 0 && !inCat && state.vault.activeVaultType != VaultType.NONE;
		updateRecordedStateCache(
			state,
			state.posture == Posture.COMPACT,
			vaultActive,
			vaultActive ? state.vault.activeVaultType.ordinal() : 0,
			state.cat.state.ordinal(),
			state.cat.state == CatState.HANGING ? state.cat.traverseSpeed : 0.0f
		);
	}

	/**
	 * Immediately records a local maneuver start/stop (Slide, Roll, Underbar, Pole, Ceiling, Wall-Run, Dive-Vault).
	 */
	public static void recordLocalManeuverImmediate(LocalPlayer player, ParkourState state) {
		Object recorder = getActiveRecorder();
		if (recorder == null) {
			return;
		}
		lastRecorderInstance = recorder;
		lastRecordedPlayerId = player.getId();
		ParkourManeuverSyncPayload payload = buildManeuverPayload(player, state);
		writePayload(recorder, payload);
		lastRecordedManeuverMode = payload.modeOrdinal() & 0xFF;
	}

	/**
	 * Records a clean cleared state when the local player enters a bypassed or dead state.
	 */
	public static void recordLocalBypassed(LocalPlayer player, ParkourState state) {
		Object recorder = getActiveRecorder();
		if (recorder == null) {
			return;
		}
		if (lastRecordedCompact || lastRecordedVaultActive || lastRecordedCatState != 0
			|| lastRecordedFlow > 0.0f || lastRecordedManeuverMode != ParkourMode.NONE.ordinal()) {
			lastRecorderInstance = recorder;
			lastRecordedPlayerId = player.getId();
			writePayload(recorder, new ParkourManeuverSyncPayload(
				player.getId(), (byte) ParkourMode.NONE.ordinal(), (byte) 0,
				0.0f, 0.0f, 0.0f, 0.0f, 0.0, 0.0, 0.0
			));
			writePayload(recorder, new ParkourStateSyncPayload(
				player.getId(), 0.0f, false, false, (byte) 0, (byte) 0,
				0.0, 0.0, 0.0, 0.0, false, 0.0f, 0.0f, 0.0f,
				(byte) 0, 0.0f, 0.0f, 0.0f, false, (byte) 0
			));
			lastRecordedManeuverMode = ParkourMode.NONE.ordinal();
			updateRecordedStateCache(state, false, false, 0, 0, 0.0f);
			lastRecordedFlow = 0.0f;
		}
	}

	private static void updateRecordedStateCache(
		ParkourState state,
		boolean compact,
		boolean vaultActive,
		int vaultTypeOrd,
		int catStateOrd,
		float traverseSpeed
	) {
		ticksSinceStateWrite = 0;
		lastRecordedFlow = state.flow;
		lastRecordedCompact = compact;
		lastRecordedVaultActive = vaultActive;
		lastRecordedVaultType = vaultTypeOrd;
		lastRecordedCatState = catStateOrd;
		lastRecordedCatTraverseSpeed = traverseSpeed;
	}

	private static ParkourMode resolveActiveManeuverMode(LocalPlayer player, ParkourState state) {
		if (state.bar.poleSpinActive) {
			return ParkourMode.POLE_SPIN;
		}
		if (state.bar.poleHoldActive) {
			return ParkourMode.POLE_HOLD;
		}
		if (state.bar.ceilingGripActive) {
			return ParkourMode.CEILING_GRIP;
		}
		if (state.wallRun.active) {
			return ParkourMode.WALL_RUN;
		}
		if (state.slide.active) {
			return ParkourMode.SLIDE;
		}
		if (state.rollUnder.rollActive) {
			return ParkourMode.ROLL;
		}
		if (state.rollUnder.underActive) {
			return ParkourMode.UNDERBAR;
		}
		if (state.dive.active || (state.dive.diveCommitted && !player.onGround())) {
			return ParkourMode.DIVE_VAULT;
		}
		return ParkourMode.NONE;
	}

	private static ParkourStateSyncPayload buildStatePayload(
		LocalPlayer player,
		ParkourState state,
		float stepDelta,
		boolean wallKickEvt
	) {
		boolean inCat = state.cat.state != CatState.NONE;
		boolean vaultActive = state.vault.vaultActiveTicks > 0 && !inCat && state.vault.activeVaultType != VaultType.NONE;
		double syncAnchorX = wallKickEvt ? state.wallKick.contactX : (inCat ? state.cat.ledgeAnchorX : state.vault.anchorX);
		double syncAnchorY = wallKickEvt ? state.wallKick.contactY : (inCat ? state.cat.ledgeAnchorY : state.vault.anchorY);
		double syncAnchorZ = wallKickEvt ? state.wallKick.contactZ : (inCat ? state.cat.ledgeAnchorZ : state.vault.anchorZ);
		double syncTopY = inCat ? state.cat.ledgeTopY : state.vault.obstacleTopY;
		float syncNormalX = wallKickEvt ? state.wallKick.lastNormalX : (inCat ? state.cat.wallNormalX : state.vault.faceNormalX);
		float syncNormalZ = wallKickEvt ? state.wallKick.lastNormalZ : (inCat ? state.cat.wallNormalZ : state.vault.faceNormalZ);

		return new ParkourStateSyncPayload(
			player.getId(),
			state.flow,
			state.posture == Posture.COMPACT,
			vaultActive,
			(byte) (vaultActive ? state.vault.activeVaultType.ordinal() : 0),
			(byte) state.vault.handSide,
			syncAnchorX,
			syncAnchorY,
			syncAnchorZ,
			syncTopY,
			state.vault.passThrough,
			syncNormalX,
			syncNormalZ,
			stepDelta,
			(byte) state.cat.state.ordinal(),
			state.cat.impactIntensity,
			inCat ? state.cat.traverseSpeed : 0.0f,
			inCat ? state.cat.traverseDistance : 0.0f,
			wallKickEvt,
			(byte) state.wallKick.legSide
		);
	}

	private static ParkourManeuverSyncPayload buildManeuverPayload(LocalPlayer player, ParkourState state) {
		ParkourMode mode = resolveActiveManeuverMode(player, state);
		byte flags = 0;
		float paramA = 0.0f;
		float paramB = 0.0f;
		float dirX = 0.0f;
		float dirZ = 0.0f;
		double anchorX = player.getX();
		double anchorY = player.getY();
		double anchorZ = player.getZ();

		switch (mode) {
			case POLE_SPIN -> {
				if (state.bar.orbitOmega < 0.0) {
					flags |= ParkourManeuverSyncPayload.FLAG_POLE_SPIN_CCW;
				}
				double sign = state.bar.orbitOmega >= 0.0 ? 1.0 : -1.0;
				paramA = (float) state.bar.orbitOmega;
				paramB = Mth.clamp(state.bar.whipCharge, 0.0f, 1.0f);
				dirX = (float) (-Math.sin(state.bar.orbitTheta) * sign);
				dirZ = (float) (Math.cos(state.bar.orbitTheta) * sign);
				anchorX = state.bar.poleX;
				anchorY = player.getY() + 1.35;
				anchorZ = state.bar.poleZ;
			}
			case POLE_HOLD -> {
				if (state.bar.firemanSliding) {
					flags |= ParkourManeuverSyncPayload.FLAG_POLE_FIREMAN_SLIDE;
				}
				paramA = state.bar.climbInput;
				paramB = state.bar.firemanSliding ? 1.0f : 0.0f;
				dirX = (float) (state.bar.poleX - player.getX());
				dirZ = (float) (state.bar.poleZ - player.getZ());
				anchorX = state.bar.poleX;
				anchorY = player.getY() + 1.35;
				anchorZ = state.bar.poleZ;
			}
			case CEILING_GRIP -> {
				int axisMask = state.bar.ceilingRailAxisMask & 0x03;
				flags |= (byte) axisMask;
				paramA = state.bar.ceilingTraverseDist;
				paramB = state.bar.ceilingSpeedBps;
				dirX = state.bar.ceilingMoveX;
				dirZ = state.bar.ceilingMoveZ;
				anchorX = axisMask != 0 ? state.bar.ceilingRailX : player.getX();
				anchorY = state.bar.ceilingGripY;
				anchorZ = axisMask != 0 ? state.bar.ceilingRailZ : player.getZ();
			}
			case WALL_RUN -> {
				if (state.wallRun.wallSide < 0) {
					flags |= ParkourManeuverSyncPayload.FLAG_WALL_RUN_LEFT_WALL;
				}
				paramA = Mth.clamp((float) state.wallRun.ticks / (float) WallRunAction.MAX_WALL_RUN_TICKS, 0.0f, 1.0f);
				paramB = (float) state.wallRun.wallSide;
				dirX = state.wallRun.wallTangentX;
				dirZ = state.wallRun.wallTangentZ;
				anchorX = state.wallRun.contactX;
				anchorY = state.wallRun.contactY;
				anchorZ = state.wallRun.contactZ;
			}
			case SLIDE -> {
				if (state.slide.onDownhillSlope) {
					flags |= ParkourManeuverSyncPayload.FLAG_SLIDE_DOWNHILL;
				}
				if (state.slide.tuckSide < 0) {
					flags |= ParkourManeuverSyncPayload.FLAG_SLIDE_LEFT_TUCK;
				}
				paramA = state.slide.slopePitchRad;
				paramB = (float) state.slide.tuckSide;
				dirX = state.slide.dirX;
				dirZ = state.slide.dirZ;
			}
			case ROLL -> {
				if (state.rollUnder.rollSide < 0) {
					flags |= ParkourManeuverSyncPayload.FLAG_ROLL_LEFT;
				}
				if (state.rollUnder.rollFromDive) {
					flags |= ParkourManeuverSyncPayload.FLAG_ROLL_FROM_DIVE;
				}
				paramA = (float) state.rollUnder.rollSide;
				paramB = (float) state.rollUnder.rollImpactFallDistance;
				dirX = state.rollUnder.rollDirX;
				dirZ = state.rollUnder.rollDirZ;
			}
			case UNDERBAR -> {
				paramA = UnderAction.computeEffectiveGap(player, state.rollUnder);
				paramB = UnderAction.encodeProgressParamB(state.rollUnder);
				dirX = state.rollUnder.underDirX;
				dirZ = state.rollUnder.underDirZ;
				anchorY = state.rollUnder.underLintelBottomY;
			}
			case DIVE_VAULT -> {
				if (!state.dive.active && state.dive.diveCommitted) {
					flags |= ParkourManeuverSyncPayload.FLAG_DIVE_SKIM;
				}
				paramA = state.dive.active
					? Mth.clamp((float) (state.dive.diveTicks + 1) / (float) DiveVaultAction.DIVE_DURATION_TICKS, 0.0f, 1.0f)
					: 1.0f;
				paramB = (float) state.dive.dominantSide;
				dirX = state.dive.dirX;
				dirZ = state.dive.dirZ;
				anchorX = state.dive.anchorX;
				anchorY = state.dive.anchorY;
				anchorZ = state.dive.anchorZ;
			}
			default -> {
				anchorX = 0.0;
				anchorY = 0.0;
				anchorZ = 0.0;
			}
		}

		return new ParkourManeuverSyncPayload(
			player.getId(),
			(byte) mode.ordinal(),
			flags,
			paramA,
			paramB,
			dirX,
			dirZ,
			anchorX,
			anchorY,
			anchorZ
		);
	}

	private static void logOnce(Throwable t) {
		if (!loggedRuntimeError) {
			loggedRuntimeError = true;
			ParcoursMod.LOGGER.warn("[Parcours] Flashback compat bridge call failed: {}", t.toString());
		}
	}
}
