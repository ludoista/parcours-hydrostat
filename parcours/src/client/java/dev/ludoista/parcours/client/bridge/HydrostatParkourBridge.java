package dev.ludoista.parcours.client.bridge;

import dev.ludoista.hydrostat.api.HydrostatApi;
import dev.ludoista.hydrostat.api.HydrostatProvider;
import dev.ludoista.parcours.client.camera.ParkourCameraController;
import dev.ludoista.parcours.network.ParkourStateSyncPayload;
import dev.ludoista.parcours.state.CatState;
import dev.ludoista.parcours.state.ParkourActor;
import dev.ludoista.parcours.state.ParkourState;
import dev.ludoista.parcours.state.Posture;
import dev.ludoista.parcours.state.VaultType;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Client-side bridge pushing Parcours live signals (Flow, compact posture, step-up absorption,
 * real {@code VoxelShape} hand anchors, and Cat Hang / Cat Leap / Climb-Up wall contacts) into
 * {@link HydrostatApi} for both local and remote players, plus tactile surface audio.
 */
public final class HydrostatParkourBridge {
	private static final float TRAVERSE_SOUND_STRIDE_BLOCKS = 0.42f;
	private static final BlockPos.MutableBlockPos SOUND_POS = new BlockPos.MutableBlockPos();

	private HydrostatParkourBridge() {
	}

	public static void registerClientReceivers() {
		ClientPlayNetworking.registerGlobalReceiver(ParkourStateSyncPayload.TYPE, (payload, context) -> {
			Minecraft mc = context.client();
			mc.execute(() -> handleRemoteStateSync(mc, payload));
		});
	}

	/**
	 * Clears local parkour visual signals in Hydrostat when the local player is dead or in a bypassed state.
	 */
	public static void onLocalPlayerBypassed(LocalPlayer player, ParkourState state) {
		HydrostatApi api = HydrostatProvider.get();
		int id = player.getId();
		api.submitFlowState(id, 0.0f, false);
		clearWallHang(api, id);
		clearVaultAnchor(api, id, state.handSide);
		state.stepUpEventPending = false;
		state.kongEffortEventPending = false;
		state.kongPushOffEventPending = false;
		state.wallKickEventPending = false;
	}

	/**
	 * Pushes local player's live state into Hydrostat and first-person camera smoothing each tick.
	 */
	public static void onLocalPlayerTick(LocalPlayer player, ParkourState state) {
		HydrostatApi api = HydrostatProvider.get();
		int id = player.getId();

		api.submitFlowState(id, state.flow, state.posture == Posture.COMPACT);

		if (state.stepUpEventPending) {
			float stepY = state.lastStepUpDeltaY;
			state.stepUpEventPending = false;
			api.submitStepAbsorption(id, stepY);
			ParkourCameraController.onStepUp(stepY);
		}

		if (state.kongEffortEventPending) {
			state.kongEffortEventPending = false;
			state.kongPushOffEventPending = false;
			ParkourCameraController.onKongEffortBoost();
		} else if (state.kongPushOffEventPending) {
			state.kongPushOffEventPending = false;
			ParkourCameraController.onKongPushOff();
		}

		if (state.catState != CatState.NONE) {
			float traverseSpeed = state.catState == CatState.HANGING ? state.catTraverseSpeed : 0.0f;
			submitWallHang(
				api, id, state.catState.ordinal(), state.catImpactIntensity,
				state.ledgeAnchorX, state.ledgeAnchorY, state.ledgeAnchorZ,
				state.catWallNormalX, state.catWallNormalZ, traverseSpeed
			);
			clearVaultAnchor(api, id, 0);
			ParkourCameraController.onCatTraverse(traverseSpeed);
			ParkourCameraController.onCatHangCamera(
				state.catState == CatState.HANGING,
				state.catWallNormalX,
				state.catWallNormalZ,
				player.getYRot()
			);

			tryPlayTraverseStrideSound(player.level(), state, traverseSpeed);
		} else {
			clearWallHang(api, id);
			ParkourCameraController.onCatTraverse(0.0f);
			ParkourCameraController.onCatHangCamera(false, 0.0f, 0.0f, 0.0f);
			if (state.vaultActiveTicks > 0 && state.activeVaultType != VaultType.NONE) {
				submitVaultAnchor(
					api, id, state.handSide, state.anchorX, state.anchorY, state.anchorZ,
					state.obstacleTopY, state.passThrough, state.activeVaultType.ordinal(),
					state.faceNormalX, state.faceNormalZ
				);
			} else {
				clearVaultAnchor(api, id, state.handSide);
			}
		}
	}

	/**
	 * Immediately forwards a newly triggered local vault to Hydrostat, camera, and audio on the input tick.
	 */
	public static void onLocalVaultTriggered(LocalPlayer player, ParkourState state) {
		HydrostatApi api = HydrostatProvider.get();
		int id = player.getId();
		api.submitFlowState(id, state.flow, state.posture == Posture.COMPACT);
		submitVaultAnchor(
			api, id, state.handSide, state.anchorX, state.anchorY, state.anchorZ,
			state.obstacleTopY, state.passThrough, state.activeVaultType.ordinal(),
			state.faceNormalX, state.faceNormalZ
		);
		ParkourCameraController.onVaultTriggered(state.activeVaultType, state.handSide);
		playVaultContactSound(player.level(), state.anchorX, state.anchorY, state.anchorZ);
	}

	/**
	 * Immediately forwards Long Kong Space-hold effort boost to Hydrostat and camera.
	 */
	public static void onLocalKongEffort(LocalPlayer player, ParkourState state) {
		HydrostatApi api = HydrostatProvider.get();
		int id = player.getId();
		api.submitFlowState(id, state.flow, state.posture == Posture.COMPACT);
		submitVaultAnchor(
			api, id, state.handSide, state.anchorX, state.anchorY, state.anchorZ,
			state.obstacleTopY, state.passThrough, state.activeVaultType.ordinal(),
			state.faceNormalX, state.faceNormalZ
		);
		state.kongEffortEventPending = false;
		ParkourCameraController.onKongEffortBoost();
	}

	/**
	 * Immediately forwards local Cat Hang / Cat Leap engagement to Hydrostat, camera, and dual wall audio.
	 */
	public static void onLocalCatEngaged(LocalPlayer player, ParkourState state) {
		HydrostatApi api = HydrostatProvider.get();
		int id = player.getId();
		float traverseSpeed = state.catState == CatState.HANGING ? state.catTraverseSpeed : 0.0f;
		submitWallHang(
			api, id, state.catState.ordinal(), state.catImpactIntensity,
			state.ledgeAnchorX, state.ledgeAnchorY, state.ledgeAnchorZ,
			state.catWallNormalX, state.catWallNormalZ, traverseSpeed
		);
		clearVaultAnchor(api, id, 0);
		ParkourCameraController.onCatEngage(state.catImpactIntensity);
		playCatContactSound(player.level(), state.ledgeAnchorX, state.ledgeAnchorY, state.ledgeAnchorZ, state.catImpactIntensity);
	}

	/**
	 * Immediately forwards local Cat Climb-Up to Hydrostat, camera, and audio.
	 */
	public static void onLocalCatClimb(LocalPlayer player, ParkourState state) {
		HydrostatApi api = HydrostatProvider.get();
		int id = player.getId();
		api.submitFlowState(id, state.flow, state.posture == Posture.COMPACT);
		submitWallHang(
			api, id, state.catState.ordinal(), 0.0f,
			state.ledgeAnchorX, state.ledgeAnchorY, state.ledgeAnchorZ,
			state.catWallNormalX, state.catWallNormalZ, 0.0f
		);
		clearVaultAnchor(api, id, 0);
		ParkourCameraController.onCatClimbUp();
		playVaultContactSound(player.level(), state.ledgeAnchorX, state.ledgeAnchorY, state.ledgeAnchorZ);
	}

	/**
	 * Immediately forwards local Cat-to-Cat wall kick-off to Hydrostat, camera, and foot-push audio.
	 */
	public static void onLocalCatToCat(LocalPlayer player, ParkourState state) {
		HydrostatApi api = HydrostatProvider.get();
		api.submitFlowState(player.getId(), state.flow, state.posture == Posture.COMPACT);
		clearWallHang(api, player.getId());
		ParkourCameraController.onCatToCat();
		playWallKickSound(player.level(), state.ledgeAnchorX, state.ledgeAnchorY - 1.0, state.ledgeAnchorZ);
	}

	/**
	 * Immediately forwards local airborne Wall Kick (Tic-Tac) to Hydrostat, camera, and block audio.
	 */
	public static void onLocalWallKick(LocalPlayer player, ParkourState state) {
		HydrostatApi api = HydrostatProvider.get();
		int id = player.getId();
		api.submitFlowState(id, state.flow, state.posture == Posture.COMPACT);
		api.submitWallKick(id, state.lastWallKickNormalX, state.lastWallKickNormalZ, state.wallKickLegSide);
		state.wallKickEventPending = false;
		ParkourCameraController.onWallKick(state.wallKickLegSide);
		playWallKickSound(player.level(), state.wallKickContactX, state.wallKickContactY, state.wallKickContactZ);
	}

	private static void handleRemoteStateSync(Minecraft mc, ParkourStateSyncPayload p) {
		ClientLevel level = mc.level;
		if (level == null) {
			return;
		}
		VaultType syncedType = VaultType.fromOrdinal(p.vaultTypeOrdinal());
		CatState syncedCat = CatState.fromOrdinal(p.catStateOrdinal());
		Entity entity = level.getEntity(p.entityId());
		if (!(entity instanceof Player remotePlayer) || remotePlayer == mc.player) {
			return;
		}
		ParkourState state = ((ParkourActor) remotePlayer).parcours$getState();
		boolean wasVaulting = state.vaultActiveTicks > 0;
		CatState prevCat = state.catState;
		state.flow = p.flow();
		Posture newPosture = p.compact() ? Posture.COMPACT : Posture.STANDING;
		if (state.posture != newPosture) {
			state.posture = newPosture;
			remotePlayer.refreshDimensions();
		}
		state.catState = syncedCat;
		state.catImpactIntensity = p.catImpactIntensity();
		state.catTraverseSpeed = syncedCat == CatState.HANGING ? p.catTraverseSpeed() : 0.0f;
		state.catTraverseDistance = syncedCat == CatState.HANGING ? p.catTraverseDistance() : 0.0f;
		if (syncedCat != CatState.NONE) {
			state.ledgeAnchorX = p.anchorX();
			state.ledgeAnchorY = p.anchorY();
			state.ledgeAnchorZ = p.anchorZ();
			state.ledgeTopY = p.obstacleTopY();
			state.catWallNormalX = p.faceNormalX();
			state.catWallNormalZ = p.faceNormalZ();
			state.vaultActiveTicks = 0;
			state.activeVaultType = VaultType.NONE;
			if (syncedCat == CatState.HANGING && prevCat != CatState.HANGING) {
				state.catLastSoundDistance = p.catTraverseDistance();
				playCatContactSound(level, p.anchorX(), p.anchorY(), p.anchorZ(), p.catImpactIntensity());
			} else if (syncedCat == CatState.HANGING
				&& Math.abs(p.catTraverseSpeed()) > 0.20f
				&& p.catTraverseDistance() - state.catLastSoundDistance >= TRAVERSE_SOUND_STRIDE_BLOCKS) {
				state.catLastSoundDistance = p.catTraverseDistance();
				state.catTraverseSoundAlt = !state.catTraverseSoundAlt;
				playCatTraverseStepSound(level, p.anchorX(), p.anchorY(), p.anchorZ(), state.catTraverseSoundAlt);
			}
		} else {
			state.vaultActiveTicks = p.vaultActive() ? 7 : 0;
			state.activeVaultType = p.vaultActive() ? syncedType : VaultType.NONE;
			if (p.vaultActive() && syncedType != VaultType.NONE) {
				state.lastVaultType = syncedType;
			}
			state.handSide = p.handSide();
			state.anchorX = p.anchorX();
			state.anchorY = p.anchorY();
			state.anchorZ = p.anchorZ();
			state.obstacleTopY = p.obstacleTopY();
			state.passThrough = p.passThrough();
			state.faceNormalX = p.faceNormalX();
			state.faceNormalZ = p.faceNormalZ();

			if (p.vaultActive() && !wasVaulting) {
				playVaultContactSound(level, p.anchorX(), p.anchorY(), p.anchorZ());
			}
		}

		HydrostatApi api = HydrostatProvider.get();
		api.submitFlowState(p.entityId(), p.flow(), p.compact());
		if (p.stepUpDeltaY() > 0.02f) {
			api.submitStepAbsorption(p.entityId(), p.stepUpDeltaY());
		}
		if (p.wallKickEvent()) {
			api.submitWallKick(p.entityId(), p.faceNormalX(), p.faceNormalZ(), p.wallKickLegSide());
			playWallKickSound(level, p.anchorX(), p.anchorY(), p.anchorZ());
		}
		if (syncedCat != CatState.NONE) {
			submitWallHang(
				api, p.entityId(), syncedCat.ordinal(), p.catImpactIntensity(),
				p.anchorX(), p.anchorY(), p.anchorZ(), p.faceNormalX(), p.faceNormalZ(),
				syncedCat == CatState.HANGING ? p.catTraverseSpeed() : 0.0f
			);
			clearVaultAnchor(api, p.entityId(), 0);
		} else {
			clearWallHang(api, p.entityId());
			if (p.vaultActive()) {
				submitVaultAnchor(
					api, p.entityId(), p.handSide(), p.anchorX(), p.anchorY(), p.anchorZ(),
					p.obstacleTopY(), p.passThrough(), syncedType.ordinal(), p.faceNormalX(), p.faceNormalZ()
				);
			} else {
				clearVaultAnchor(api, p.entityId(), p.handSide());
			}
		}
	}

	private static void submitWallHang(
		HydrostatApi api,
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
		api.submitWallHangState(
			entityId, catStateOrdinal, impactIntensity, anchorX, anchorY, anchorZ, faceNormalX, faceNormalZ, traverseSpeed
		);
	}

	private static void clearWallHang(HydrostatApi api, int entityId) {
		api.submitWallHangState(entityId, 0, 0.0f, 0.0, 0.0, 0.0, 0.0f, 0.0f, 0.0f);
	}

	private static void submitVaultAnchor(
		HydrostatApi api,
		int entityId,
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
		api.submitHandAnchor(
			entityId, true, handSide, anchorX, anchorY, anchorZ, obstacleTopY, passThrough, vaultTypeOrdinal, faceNormalX, faceNormalZ
		);
	}

	private static void clearVaultAnchor(HydrostatApi api, int entityId, int handSide) {
		api.submitHandAnchor(entityId, false, handSide, 0.0, 0.0, 0.0, 0.0, false, 0, 0.0f, 0.0f);
	}

	private static void tryPlayTraverseStrideSound(Level level, ParkourState state, float traverseSpeed) {
		if (state.catState == CatState.HANGING
			&& Math.abs(traverseSpeed) > 0.20f
			&& state.catTraverseDistance - state.catLastSoundDistance >= TRAVERSE_SOUND_STRIDE_BLOCKS) {
			state.catLastSoundDistance = state.catTraverseDistance;
			state.catTraverseSoundAlt = !state.catTraverseSoundAlt;
			playCatTraverseStepSound(
				level, state.ledgeAnchorX, state.ledgeAnchorY, state.ledgeAnchorZ, state.catTraverseSoundAlt
			);
		}
	}

	/**
	 * Plays a short tactile hand-plant sound using the real {@link SoundType} of the obstacle block.
	 */
	public static void playVaultContactSound(Level level, double anchorX, double anchorY, double anchorZ) {
		playBlockSound(level, anchorX, anchorY - 0.06, anchorZ, anchorX, anchorY, anchorZ, false, 0.55f, 1.18f);
	}

	/**
	 * Plays dual tactile audio on Cat Leap: hand-grab at the ledge lip + heavier foot-brace impact against the wall below.
	 */
	public static void playCatContactSound(
		Level level,
		double anchorX,
		double anchorY,
		double anchorZ,
		float impactIntensity
	) {
		playBlockSound(
			level, anchorX, anchorY - 0.06, anchorZ, anchorX, anchorY, anchorZ,
			false, 0.48f + 0.22f * impactIntensity, 1.15f
		);
		if (impactIntensity > 0.15f) {
			playBlockSound(
				level, anchorX, anchorY - 1.05, anchorZ, anchorX, anchorY - 1.0, anchorZ,
				true, 0.45f + 0.35f * impactIntensity, 0.88f + 0.10f * impactIntensity
			);
		}
	}

	/**
	 * Plays a short, subtle tactile grip/scrape sound synced with each lateral shimmy stride along the ledge.
	 */
	public static void playCatTraverseStepSound(
		Level level,
		double anchorX,
		double anchorY,
		double anchorZ,
		boolean alternateHand
	) {
		playBlockSound(
			level, anchorX, anchorY - 0.06, anchorZ, anchorX, anchorY, anchorZ,
			false, 0.30f, alternateHand ? 1.18f : 1.04f
		);
	}

	/**
	 * Plays a crisp athletic foot-push sound using the real {@link SoundType} of the kicked wall block.
	 */
	public static void playWallKickSound(Level level, double contactX, double contactY, double contactZ) {
		playBlockSound(level, contactX, contactY, contactZ, contactX, contactY, contactZ, true, 0.62f, 1.12f);
	}

	private static void playBlockSound(
		Level level,
		double sampleX,
		double sampleY,
		double sampleZ,
		double soundX,
		double soundY,
		double soundZ,
		boolean fallSound,
		float volumeScale,
		float pitchScale
	) {
		if (level == null) {
			return;
		}
		SoundType soundType = sampleSoundType(level, sampleX, sampleY, sampleZ);
		level.playLocalSound(
			soundX,
			soundY,
			soundZ,
			fallSound ? soundType.getFallSound() : soundType.getStepSound(),
			SoundSource.PLAYERS,
			volumeScale * soundType.getVolume(),
			pitchScale * soundType.getPitch(),
			false
		);
	}

	private static SoundType sampleSoundType(Level level, double wx, double wy, double wz) {
		SOUND_POS.set(Mth.floor(wx), Mth.floor(wy), Mth.floor(wz));
		BlockState blockState = level.getBlockState(SOUND_POS);
		if (blockState.isAir()) {
			SOUND_POS.set(Mth.floor(wx), Mth.floor(wy - 0.5), Mth.floor(wz));
			blockState = level.getBlockState(SOUND_POS);
		}
		return blockState.getSoundType();
	}
}
