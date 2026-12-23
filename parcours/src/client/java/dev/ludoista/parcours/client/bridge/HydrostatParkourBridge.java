package dev.ludoista.parcours.client.bridge;

import dev.ludoista.hydrostat.api.HydrostatApi;
import dev.ludoista.hydrostat.api.HydrostatProvider;
import dev.ludoista.parcours.client.camera.ParkourCameraController;
import dev.ludoista.parcours.client.compat.FlashbackParcoursCompat;
import dev.ludoista.parcours.network.ImpactRuleSyncPayload;
import dev.ludoista.parcours.registry.ParcoursGameRules;
import dev.ludoista.parcours.network.ParkourActionPayload;
import dev.ludoista.parcours.network.ParkourManeuverSyncPayload;
import dev.ludoista.parcours.network.ParkourStateSyncPayload;
import dev.ludoista.parcours.physics.vault.DiveVaultAction;
import dev.ludoista.parcours.physics.FlowMotor;
import dev.ludoista.parcours.physics.ground.UnderAction;
import dev.ludoista.parcours.physics.wall.WallRunAction;
import dev.ludoista.parcours.state.CatState;
import dev.ludoista.parcours.state.ParkourActor;
import dev.ludoista.parcours.state.ParkourMode;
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
		ClientPlayNetworking.registerGlobalReceiver(ParkourManeuverSyncPayload.TYPE, (payload, context) -> {
			Minecraft mc = context.client();
			mc.execute(() -> handleRemoteManeuverSync(mc, payload));
		});
		ClientPlayNetworking.registerGlobalReceiver(ImpactRuleSyncPayload.TYPE, (payload, context) -> {
			ParcoursGameRules.setClientImpactEnabled(payload.enabled());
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
		clearVaultAnchor(api, id, state.vault.handSide);
		clearManeuver(api, id);
		ParkourCameraController.onSlideState(false, 1, 0.0f);
		ParkourCameraController.onPoleSpinState(false, 0.0f);
		ParkourCameraController.onCeilingGripState(false, 0.0f, 0.0f);
		ParkourCameraController.onWallRunState(false, 1);
		state.stepUpEventPending = false;
		state.kongEffortEventPending = false;
		state.kongPushOffEventPending = false;
		state.wallKick.eventPending = false;
		state.rollUnder.rollStartEventPending = false;
		state.rollUnder.underStartEventPending = false;
		state.dive.diveStartEventPending = false;
		state.dive.stumbleEventPending = false;
		state.impactBreachEventPending = false;
		state.impactBreachSyncPending = false;
		FlashbackParcoursCompat.recordLocalBypassed(player, state);
	}

	/**
	 * Pushes local player's live state into Hydrostat and first-person camera smoothing each tick.
	 */
	public static void onLocalPlayerTick(LocalPlayer player, ParkourState state) {
		HydrostatApi api = HydrostatProvider.get();
		int id = player.getId();

		api.submitFlowState(id, state.flow, state.posture == Posture.COMPACT);

		float recordedStepY = 0.0f;
		if (state.stepUpEventPending) {
			float stepY = state.lastStepUpDeltaY;
			state.stepUpEventPending = false;
			recordedStepY = stepY;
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

		if (state.rollUnder.rollStartEventPending) {
			state.rollUnder.rollStartEventPending = false;
			ParkourCameraController.onRollTriggered(state.rollUnder.rollSide);
			playSlideStartSound(player.level(), player.getX(), player.getY(), player.getZ());
		}
		if (state.rollUnder.underStartEventPending) {
			state.rollUnder.underStartEventPending = false;
			ParkourCameraController.onUnderTriggered();
		}
		if (state.dive.stumbleEventPending) {
			state.dive.stumbleEventPending = false;
			recordedStepY = 0.42f;
			api.submitStepAbsorption(id, 0.42f);
			ParkourCameraController.onDiveStumbleLanding();
			playBlockSound(player.level(), player.getX(), player.getY() - 0.1, player.getZ(), player.getX(), player.getY(), player.getZ(), false, 0.72f, 0.78f);
		}
		if (state.impactBreachEventPending) {
			boolean wasGlass = state.impactBreachWasGlass;
			state.impactBreachEventPending = false;
			ParkourCameraController.onImpactBreach(wasGlass);
		}
		if (state.impactBreachSyncPending) {
			state.impactBreachSyncPending = false;
			ClientPlayNetworking.send(new ParkourActionPayload(
				ParkourActionPayload.ACTION_IMPACT_BREACH,
				state.impactBreachDirX,
				state.impactBreachDirZ,
				state.impactBreachWasGlass
			));
		}

		if (state.bar.poleSpinActive) {
			submitPoleSpinManeuver(api, id, player, state);
			ParkourCameraController.onSlideState(false, state.slide.tuckSide, 0.0f);
			ParkourCameraController.onPoleSpinState(true, (float) state.bar.orbitOmega);
			ParkourCameraController.onCeilingGripState(false, 0.0f, 0.0f);
			ParkourCameraController.onWallRunState(false, 1);
		} else if (state.bar.poleHoldActive) {
			submitPoleHoldManeuver(api, id, player, state);
			ParkourCameraController.onSlideState(false, state.slide.tuckSide, 0.0f);
			ParkourCameraController.onPoleSpinState(false, 0.0f);
			ParkourCameraController.onCeilingGripState(false, 0.0f, 0.0f);
			ParkourCameraController.onWallRunState(false, 1);
			if (state.bar.firemanSliding && state.bar.firemanSlideDist - state.bar.lastFiremanSoundDist >= 0.85) {
				state.bar.lastFiremanSoundDist = state.bar.firemanSlideDist;
				playBlockSound(
					player.level(), state.bar.poleX, player.getY() + 1.0, state.bar.poleZ,
					state.bar.poleX, player.getY() + 1.0, state.bar.poleZ, false, 0.24f, 1.32f
				);
			}
		} else if (state.bar.ceilingGripActive) {
			submitCeilingGripManeuver(api, id, player, state);
			ParkourCameraController.onSlideState(false, state.slide.tuckSide, 0.0f);
			ParkourCameraController.onPoleSpinState(false, 0.0f);
			ParkourCameraController.onCeilingGripState(true, state.bar.ceilingTraverseDist, state.bar.ceilingSpeedBps);
			ParkourCameraController.onWallRunState(false, 1);
			if (state.bar.ceilingSpeedBps > 0.25f
				&& state.bar.ceilingTraverseDist - state.bar.ceilingLastSoundDist >= 0.45f) {
				state.bar.ceilingLastSoundDist = state.bar.ceilingTraverseDist;
				state.bar.ceilingSoundAlt = !state.bar.ceilingSoundAlt;
				playCatTraverseStepSound(
					player.level(), player.getX(), state.bar.ceilingGripY + 0.05, player.getZ(), state.bar.ceilingSoundAlt
				);
			}
		} else if (state.wallRun.active) {
			submitWallRunManeuver(api, id, state);
			ParkourCameraController.onSlideState(false, state.slide.tuckSide, 0.0f);
			ParkourCameraController.onPoleSpinState(false, 0.0f);
			ParkourCameraController.onCeilingGripState(false, 0.0f, 0.0f);
			ParkourCameraController.onWallRunState(true, state.wallRun.wallSide);
			if (state.wallRun.stepPulsePending) {
				int stepIdx = state.wallRun.lastStepPulseIndex;
				state.wallRun.stepPulsePending = false;
				ParkourCameraController.onWallRunStep(stepIdx);
				playWallRunStepSound(
					player.level(), state.wallRun.contactX, state.wallRun.contactY, state.wallRun.contactZ, stepIdx
				);
			}
		} else if (state.slide.active) {
			submitSlideManeuver(api, id, player, state);
			ParkourCameraController.onSlideState(true, state.slide.tuckSide, state.slide.slopePitchRad);
			ParkourCameraController.onPoleSpinState(false, 0.0f);
			ParkourCameraController.onCeilingGripState(false, 0.0f, 0.0f);
			ParkourCameraController.onWallRunState(false, 1);
		} else if (state.rollUnder.rollActive) {
			submitRollManeuver(api, id, player, state);
			ParkourCameraController.onSlideState(false, state.slide.tuckSide, 0.0f);
			ParkourCameraController.onPoleSpinState(false, 0.0f);
			ParkourCameraController.onCeilingGripState(false, 0.0f, 0.0f);
			ParkourCameraController.onWallRunState(false, 1);
		} else if (state.rollUnder.underActive) {
			submitUnderManeuver(api, id, player, state);
			ParkourCameraController.onSlideState(false, state.slide.tuckSide, 0.0f);
			ParkourCameraController.onPoleSpinState(false, 0.0f);
			ParkourCameraController.onCeilingGripState(false, 0.0f, 0.0f);
			ParkourCameraController.onWallRunState(false, 1);
		} else if (state.dive.active || (state.dive.diveCommitted && !player.onGround())) {
			submitDiveVaultManeuver(api, id, state);
			ParkourCameraController.onSlideState(false, state.slide.tuckSide, 0.0f);
			ParkourCameraController.onPoleSpinState(false, 0.0f);
			ParkourCameraController.onCeilingGripState(false, 0.0f, 0.0f);
			ParkourCameraController.onWallRunState(false, 1);
		} else {
			clearManeuver(api, id);
			ParkourCameraController.onSlideState(false, state.slide.tuckSide, 0.0f);
			ParkourCameraController.onPoleSpinState(false, 0.0f);
			ParkourCameraController.onCeilingGripState(false, 0.0f, 0.0f);
			ParkourCameraController.onWallRunState(false, 1);
		}

		if (state.cat.state != CatState.NONE) {
			float traverseSpeed = state.cat.state == CatState.HANGING ? state.cat.traverseSpeed : 0.0f;
			submitWallHang(
				api, id, state.cat.state.ordinal(), state.cat.impactIntensity,
				state.cat.ledgeAnchorX, state.cat.ledgeAnchorY, state.cat.ledgeAnchorZ,
				state.cat.wallNormalX, state.cat.wallNormalZ, traverseSpeed
			);
			clearVaultAnchor(api, id, 0);
			ParkourCameraController.onCatTraverse(traverseSpeed);
			ParkourCameraController.onCatHangCamera(
				state.cat.state == CatState.HANGING,
				state.cat.wallNormalX,
				state.cat.wallNormalZ,
				player.getYRot()
			);

			tryPlayTraverseStrideSound(player.level(), state, traverseSpeed);
		} else {
			clearWallHang(api, id);
			ParkourCameraController.onCatTraverse(0.0f);
			ParkourCameraController.onCatHangCamera(false, 0.0f, 0.0f, 0.0f);
			if (state.vault.vaultActiveTicks > 0 && state.vault.activeVaultType != VaultType.NONE) {
				submitVaultAnchor(
					api, id, state.vault.handSide, state.vault.anchorX, state.vault.anchorY, state.vault.anchorZ,
					state.vault.obstacleTopY, state.vault.passThrough, state.vault.activeVaultType.ordinal(),
					state.vault.faceNormalX, state.vault.faceNormalZ
				);
			} else {
				clearVaultAnchor(api, id, state.vault.handSide);
			}
		}

		FlashbackParcoursCompat.recordLocalTick(player, state, recordedStepY);
	}

	/**
	 * Immediately forwards a newly triggered local vault to Hydrostat, camera, and audio on the input tick.
	 */
	public static void onLocalVaultTriggered(LocalPlayer player, ParkourState state) {
		HydrostatApi api = HydrostatProvider.get();
		int id = player.getId();
		api.submitFlowState(id, state.flow, state.posture == Posture.COMPACT);
		submitVaultAnchor(
			api, id, state.vault.handSide, state.vault.anchorX, state.vault.anchorY, state.vault.anchorZ,
			state.vault.obstacleTopY, state.vault.passThrough, state.vault.activeVaultType.ordinal(),
			state.vault.faceNormalX, state.vault.faceNormalZ
		);
		ParkourCameraController.onVaultTriggered(state.vault.activeVaultType, state.vault.handSide);
		playVaultContactSound(player.level(), state.vault.anchorX, state.vault.anchorY, state.vault.anchorZ);
		FlashbackParcoursCompat.recordLocalStateImmediate(player, state, 0.0f, false);
	}

	/**
	 * Immediately forwards Long Kong Space-hold effort boost to Hydrostat and camera.
	 */
	public static void onLocalKongEffort(LocalPlayer player, ParkourState state) {
		HydrostatApi api = HydrostatProvider.get();
		int id = player.getId();
		api.submitFlowState(id, state.flow, state.posture == Posture.COMPACT);
		submitVaultAnchor(
			api, id, state.vault.handSide, state.vault.anchorX, state.vault.anchorY, state.vault.anchorZ,
			state.vault.obstacleTopY, state.vault.passThrough, state.vault.activeVaultType.ordinal(),
			state.vault.faceNormalX, state.vault.faceNormalZ
		);
		state.kongEffortEventPending = false;
		ParkourCameraController.onKongEffortBoost();
		FlashbackParcoursCompat.recordLocalStateImmediate(player, state, 0.0f, false);
	}

	/**
	 * Immediately forwards local Cat Hang / Cat Leap engagement to Hydrostat, camera, and dual wall audio.
	 */
	public static void onLocalCatEngaged(LocalPlayer player, ParkourState state) {
		HydrostatApi api = HydrostatProvider.get();
		int id = player.getId();
		float traverseSpeed = state.cat.state == CatState.HANGING ? state.cat.traverseSpeed : 0.0f;
		submitWallHang(
			api, id, state.cat.state.ordinal(), state.cat.impactIntensity,
			state.cat.ledgeAnchorX, state.cat.ledgeAnchorY, state.cat.ledgeAnchorZ,
			state.cat.wallNormalX, state.cat.wallNormalZ, traverseSpeed
		);
		clearVaultAnchor(api, id, 0);
		ParkourCameraController.onCatEngage(state.cat.impactIntensity);
		playCatContactSound(player.level(), state.cat.ledgeAnchorX, state.cat.ledgeAnchorY, state.cat.ledgeAnchorZ, state.cat.impactIntensity);
		FlashbackParcoursCompat.recordLocalStateImmediate(player, state, 0.0f, false);
	}

	/**
	 * Immediately forwards local Cat Climb-Up to Hydrostat, camera, and audio.
	 */
	public static void onLocalCatClimb(LocalPlayer player, ParkourState state) {
		HydrostatApi api = HydrostatProvider.get();
		int id = player.getId();
		api.submitFlowState(id, state.flow, state.posture == Posture.COMPACT);
		submitWallHang(
			api, id, state.cat.state.ordinal(), 0.0f,
			state.cat.ledgeAnchorX, state.cat.ledgeAnchorY, state.cat.ledgeAnchorZ,
			state.cat.wallNormalX, state.cat.wallNormalZ, 0.0f
		);
		clearVaultAnchor(api, id, 0);
		ParkourCameraController.onCatClimbUp();
		playVaultContactSound(player.level(), state.cat.ledgeAnchorX, state.cat.ledgeAnchorY, state.cat.ledgeAnchorZ);
		FlashbackParcoursCompat.recordLocalStateImmediate(player, state, 0.0f, false);
	}

	/**
	 * Immediately forwards local vertical Wall-Run / Dyno hop from Cat Hang to Hydrostat, camera, and audio.
	 */
	public static void onLocalCatDyno(LocalPlayer player, ParkourState state) {
		HydrostatApi api = HydrostatProvider.get();
		api.submitFlowState(player.getId(), state.flow, state.posture == Posture.COMPACT);
		clearWallHang(api, player.getId());
		ParkourCameraController.onCatDyno();
		playWallKickSound(player.level(), state.cat.ledgeAnchorX, state.cat.ledgeAnchorY - 1.0, state.cat.ledgeAnchorZ);
		FlashbackParcoursCompat.recordLocalStateImmediate(player, state, 0.0f, false);
	}

	/**
	 * Immediately forwards local Cat-to-Cat wall kick-off to Hydrostat, camera, and foot-push audio.
	 */
	public static void onLocalCatToCat(LocalPlayer player, ParkourState state) {
		HydrostatApi api = HydrostatProvider.get();
		api.submitFlowState(player.getId(), state.flow, state.posture == Posture.COMPACT);
		clearWallHang(api, player.getId());
		ParkourCameraController.onCatToCat();
		playWallKickSound(player.level(), state.cat.ledgeAnchorX, state.cat.ledgeAnchorY - 1.0, state.cat.ledgeAnchorZ);
		FlashbackParcoursCompat.recordLocalStateImmediate(player, state, 0.0f, false);
	}

	/**
	 * Immediately forwards local Slide start to Hydrostat, first-person camera, and ground scrape audio.
	 */
	public static void onLocalSlideStarted(LocalPlayer player, ParkourState state) {
		HydrostatApi api = HydrostatProvider.get();
		int id = player.getId();
		api.submitFlowState(id, state.flow, state.posture == Posture.COMPACT);
		submitSlideManeuver(api, id, player, state);
		ParkourCameraController.onSlideState(true, state.slide.tuckSide, state.slide.slopePitchRad);
		playSlideStartSound(player.level(), player.getX(), player.getY(), player.getZ());
		FlashbackParcoursCompat.recordLocalManeuverImmediate(player, state);
		FlashbackParcoursCompat.recordLocalStateImmediate(player, state, 0.0f, false);
	}

	/**
	 * Immediately forwards local Slide stop / Slide-Jump to Hydrostat and first-person camera.
	 */
	public static void onLocalSlideStopped(LocalPlayer player, ParkourState state) {
		HydrostatApi api = HydrostatProvider.get();
		int id = player.getId();
		api.submitFlowState(id, state.flow, state.posture == Posture.COMPACT);
		clearManeuver(api, id);
		ParkourCameraController.onSlideState(false, state.slide.tuckSide, 0.0f);
		FlashbackParcoursCompat.recordLocalManeuverImmediate(player, state);
		FlashbackParcoursCompat.recordLocalStateImmediate(player, state, 0.0f, false);
	}

	/**
	 * Immediately forwards local Under-bar engagement to Hydrostat and first-person camera duck.
	 */
	public static void onLocalUnderStarted(LocalPlayer player, ParkourState state) {
		HydrostatApi api = HydrostatProvider.get();
		int id = player.getId();
		api.submitFlowState(id, state.flow, state.posture == Posture.COMPACT);
		submitUnderManeuver(api, id, player, state);
		state.rollUnder.underStartEventPending = false;
		ParkourCameraController.onUnderTriggered();
		FlashbackParcoursCompat.recordLocalManeuverImmediate(player, state);
		FlashbackParcoursCompat.recordLocalStateImmediate(player, state, 0.0f, false);
	}

	/**
	 * Immediately forwards local precision 1-block window Dive-Vault to Hydrostat, camera, and audio.
	 */
	public static void onLocalDiveVaultTriggered(LocalPlayer player, ParkourState state) {
		HydrostatApi api = HydrostatProvider.get();
		int id = player.getId();
		state.dive.diveStartEventPending = false;
		api.submitFlowState(id, state.flow, state.posture == Posture.COMPACT);
		submitDiveVaultManeuver(api, id, state);
		ParkourCameraController.onDiveVaultTriggered(state.dive.dominantSide);
		playVaultContactSound(player.level(), state.dive.anchorX, state.dive.anchorY, state.dive.anchorZ);
		FlashbackParcoursCompat.recordLocalManeuverImmediate(player, state);
		FlashbackParcoursCompat.recordLocalStateImmediate(player, state, 0.0f, false);
	}

	/**
	 * Immediately forwards local Pole Spin / Pole Hold / Ceiling Grip engagement to Hydrostat and audio.
	 */
	public static void onLocalBarGrabbed(LocalPlayer player, ParkourState state) {
		HydrostatApi api = HydrostatProvider.get();
		int id = player.getId();
		api.submitFlowState(id, state.flow, state.posture == Posture.COMPACT);
		if (state.bar.poleSpinActive) {
			submitPoleSpinManeuver(api, id, player, state);
			ParkourCameraController.onPoleSpinState(true, (float) state.bar.orbitOmega);
			playVaultContactSound(player.level(), state.bar.poleX, player.getY() + 1.2, state.bar.poleZ);
		} else if (state.bar.poleHoldActive) {
			submitPoleHoldManeuver(api, id, player, state);
			playVaultContactSound(player.level(), state.bar.poleX, player.getY() + 1.2, state.bar.poleZ);
		} else if (state.bar.ceilingGripActive) {
			submitCeilingGripManeuver(api, id, player, state);
			playVaultContactSound(player.level(), player.getX(), state.bar.ceilingGripY + 0.06, player.getZ());
		}
		FlashbackParcoursCompat.recordLocalManeuverImmediate(player, state);
		FlashbackParcoursCompat.recordLocalStateImmediate(player, state, 0.0f, false);
	}

	/**
	 * Immediately forwards local Pole Spin ejection or Pole Jump to Hydrostat, camera, and audio.
	 */
	public static void onLocalPoleEjected(LocalPlayer player, ParkourState state) {
		HydrostatApi api = HydrostatProvider.get();
		int id = player.getId();
		boolean fromSpin = state.bar.poleSpinEjectEventPending;
		state.bar.poleSpinEjectEventPending = false;
		api.submitFlowState(id, state.flow, state.posture == Posture.COMPACT);
		clearManeuver(api, id);
		ParkourCameraController.onPoleEject(fromSpin);
		playWallKickSound(player.level(), state.bar.poleX, player.getY() + 1.0, state.bar.poleZ);
		FlashbackParcoursCompat.recordLocalManeuverImmediate(player, state);
		FlashbackParcoursCompat.recordLocalStateImmediate(player, state, 0.0f, false);
	}

	/**
	 * Immediately forwards local Ceiling Grip Lache jump to Hydrostat, camera, and audio.
	 */
	public static void onLocalCeilingLache(LocalPlayer player, ParkourState state) {
		HydrostatApi api = HydrostatProvider.get();
		int id = player.getId();
		state.bar.ceilingLacheEventPending = false;
		api.submitFlowState(id, state.flow, state.posture == Posture.COMPACT);
		clearManeuver(api, id);
		ParkourCameraController.onCeilingLache();
		playVaultContactSound(player.level(), player.getX(), state.bar.ceilingGripY + 0.06, player.getZ());
		FlashbackParcoursCompat.recordLocalManeuverImmediate(player, state);
		FlashbackParcoursCompat.recordLocalStateImmediate(player, state, 0.0f, false);
	}

	/**
	 * Immediately forwards local airborne Wall Kick (Tic-Tac) to Hydrostat, camera, and block audio.
	 */
	public static void onLocalWallKick(LocalPlayer player, ParkourState state) {
		HydrostatApi api = HydrostatProvider.get();
		int id = player.getId();
		api.submitFlowState(id, state.flow, state.posture == Posture.COMPACT);
		api.submitWallKick(id, state.wallKick.lastNormalX, state.wallKick.lastNormalZ, state.wallKick.legSide);
		state.wallKick.eventPending = false;
		ParkourCameraController.onWallKick(state.wallKick.legSide);
		playWallKickSound(player.level(), state.wallKick.contactX, state.wallKick.contactY, state.wallKick.contactZ);
		FlashbackParcoursCompat.recordLocalStateImmediate(player, state, 0.0f, true);
	}

	/**
	 * Immediately forwards local Horizontal Wall-Run entry to Hydrostat and first-person camera tilt.
	 */
	public static void onLocalWallRunStarted(LocalPlayer player, ParkourState state) {
		HydrostatApi api = HydrostatProvider.get();
		int id = player.getId();
		api.submitFlowState(id, state.flow, state.posture == Posture.COMPACT);
		submitWallRunManeuver(api, id, state);
		ParkourCameraController.onWallRunState(true, state.wallRun.wallSide);
		FlashbackParcoursCompat.recordLocalManeuverImmediate(player, state);
		FlashbackParcoursCompat.recordLocalStateImmediate(player, state, 0.0f, false);
	}

	/**
	 * Immediately forwards local Wall-Run Kick-Off to Hydrostat, camera, and wall kick audio.
	 */
	public static void onLocalWallRunKickOff(LocalPlayer player, ParkourState state) {
		HydrostatApi api = HydrostatProvider.get();
		int id = player.getId();
		state.wallRun.kickOffEventPending = false;
		state.wallKick.eventPending = false;
		api.submitFlowState(id, state.flow, state.posture == Posture.COMPACT);
		clearManeuver(api, id);
		api.submitWallKick(id, state.wallKick.lastNormalX, state.wallKick.lastNormalZ, state.wallKick.legSide);
		ParkourCameraController.onWallRunKickOff(state.wallRun.wallSide);
		playWallKickSound(player.level(), state.wallKick.contactX, state.wallKick.contactY, state.wallKick.contactZ);
		FlashbackParcoursCompat.recordLocalManeuverImmediate(player, state);
		FlashbackParcoursCompat.recordLocalStateImmediate(player, state, 0.0f, true);
	}

	/**
	 * Immediately forwards smooth Horizontal Wall-Run exit to Hydrostat and camera.
	 */
	public static void onLocalWallRunStopped(LocalPlayer player, ParkourState state) {
		HydrostatApi api = HydrostatProvider.get();
		int id = player.getId();
		api.submitFlowState(id, state.flow, state.posture == Posture.COMPACT);
		clearManeuver(api, id);
		ParkourCameraController.onWallRunState(false, 1);
		FlashbackParcoursCompat.recordLocalManeuverImmediate(player, state);
		FlashbackParcoursCompat.recordLocalStateImmediate(player, state, 0.0f, false);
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
		boolean wasVaulting = state.vault.vaultActiveTicks > 0;
		CatState prevCat = state.cat.state;
		state.flow = p.flow();
		Posture newPosture = p.compact() ? Posture.COMPACT : Posture.STANDING;
		if (state.posture != newPosture) {
			state.posture = newPosture;
			remotePlayer.refreshDimensions();
		}
		state.cat.state = syncedCat;
		state.cat.impactIntensity = p.catImpactIntensity();
		state.cat.traverseSpeed = syncedCat == CatState.HANGING ? p.catTraverseSpeed() : 0.0f;
		state.cat.traverseDistance = syncedCat == CatState.HANGING ? p.catTraverseDistance() : 0.0f;
		if (syncedCat != CatState.NONE) {
			state.cat.ledgeAnchorX = p.anchorX();
			state.cat.ledgeAnchorY = p.anchorY();
			state.cat.ledgeAnchorZ = p.anchorZ();
			state.cat.ledgeTopY = p.obstacleTopY();
			state.cat.wallNormalX = p.faceNormalX();
			state.cat.wallNormalZ = p.faceNormalZ();
			state.vault.vaultActiveTicks = 0;
			state.vault.activeVaultType = VaultType.NONE;
			if (syncedCat == CatState.HANGING && prevCat != CatState.HANGING) {
				state.cat.lastSoundDistance = p.catTraverseDistance();
				playCatContactSound(level, p.anchorX(), p.anchorY(), p.anchorZ(), p.catImpactIntensity());
			} else if (syncedCat == CatState.HANGING
				&& Math.abs(p.catTraverseSpeed()) > 0.20f
				&& p.catTraverseDistance() - state.cat.lastSoundDistance >= TRAVERSE_SOUND_STRIDE_BLOCKS) {
				state.cat.lastSoundDistance = p.catTraverseDistance();
				state.cat.traverseSoundAlt = !state.cat.traverseSoundAlt;
				playCatTraverseStepSound(level, p.anchorX(), p.anchorY(), p.anchorZ(), state.cat.traverseSoundAlt);
			}
		} else {
			state.vault.vaultActiveTicks = p.vaultActive() ? 7 : 0;
			state.vault.activeVaultType = p.vaultActive() ? syncedType : VaultType.NONE;
			if (p.vaultActive() && syncedType != VaultType.NONE) {
				state.vault.lastVaultType = syncedType;
			}
			state.vault.handSide = p.handSide();
			state.vault.anchorX = p.anchorX();
			state.vault.anchorY = p.anchorY();
			state.vault.anchorZ = p.anchorZ();
			state.vault.obstacleTopY = p.obstacleTopY();
			state.vault.passThrough = p.passThrough();
			state.vault.faceNormalX = p.faceNormalX();
			state.vault.faceNormalZ = p.faceNormalZ();

			if (p.vaultActive() && !wasVaulting) {
				playVaultContactSound(level, p.anchorX(), p.anchorY(), p.anchorZ());
			}
		}

		HydrostatApi api = HydrostatProvider.get();
		api.submitFlowState(p.entityId(), p.flow(), p.compact());
		if (Math.abs(p.stepUpDeltaY()) > 0.02f) {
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

	private static void handleRemoteManeuverSync(Minecraft mc, ParkourManeuverSyncPayload p) {
		ClientLevel level = mc.level;
		if (level == null) {
			return;
		}
		Entity entity = level.getEntity(p.entityId());
		if (!(entity instanceof Player remotePlayer) || remotePlayer == mc.player) {
			return;
		}
		ParkourState state = ((ParkourActor) remotePlayer).parcours$getState();
		ParkourMode mode = ParkourMode.fromOrdinal(p.modeOrdinal());
		boolean wasSliding = state.slide.active;
		boolean wasRolling = state.rollUnder.rollActive;
		state.activeMode = mode;
		if (mode == ParkourMode.SLIDE) {
			state.slide.active = true;
			state.rollUnder.rollActive = false;
			state.rollUnder.underActive = false;
			state.slide.onDownhillSlope = (p.flags() & ParkourManeuverSyncPayload.FLAG_SLIDE_DOWNHILL) != 0;
			state.slide.tuckSide = (p.flags() & ParkourManeuverSyncPayload.FLAG_SLIDE_LEFT_TUCK) != 0 ? -1 : 1;
			state.slide.slopePitchRad = p.paramA();
			state.slide.dirX = p.dirX();
			state.slide.dirZ = p.dirZ();
			if (!wasSliding) {
				playSlideStartSound(level, p.anchorX(), p.anchorY(), p.anchorZ());
			}
		} else if (mode == ParkourMode.ROLL) {
			state.slide.active = false;
			state.rollUnder.rollActive = true;
			state.rollUnder.underActive = false;
			state.rollUnder.rollSide = (p.flags() & ParkourManeuverSyncPayload.FLAG_ROLL_LEFT) != 0 ? -1 : 1;
			state.rollUnder.rollFromDive = (p.flags() & ParkourManeuverSyncPayload.FLAG_ROLL_FROM_DIVE) != 0;
			state.dive.active = false;
			state.rollUnder.rollDirX = p.dirX();
			state.rollUnder.rollDirZ = p.dirZ();
			if (!wasRolling) {
				playSlideStartSound(level, p.anchorX(), p.anchorY(), p.anchorZ());
			}
		} else if (mode == ParkourMode.UNDERBAR) {
			state.slide.active = false;
			state.rollUnder.rollActive = false;
			state.rollUnder.underActive = true;
			state.bar.poleSpinActive = false;
			state.bar.poleHoldActive = false;
			state.bar.ceilingGripActive = false;
			state.rollUnder.underDirX = p.dirX();
			state.rollUnder.underDirZ = p.dirZ();
		} else if (mode == ParkourMode.POLE_SPIN) {
			state.slide.active = false;
			state.rollUnder.rollActive = false;
			state.rollUnder.underActive = false;
			state.bar.poleSpinActive = true;
			state.bar.poleHoldActive = false;
			state.bar.ceilingGripActive = false;
			state.bar.orbitOmega = p.paramA();
			state.bar.whipCharge = Mth.clamp(p.paramB(), 0.0f, 1.0f);
			state.bar.poleX = p.anchorX();
			state.bar.poleZ = p.anchorZ();
		} else if (mode == ParkourMode.POLE_HOLD) {
			state.slide.active = false;
			state.rollUnder.rollActive = false;
			state.rollUnder.underActive = false;
			state.bar.poleSpinActive = false;
			state.bar.poleHoldActive = true;
			state.bar.ceilingGripActive = false;
			state.bar.firemanSliding = (p.flags() & ParkourManeuverSyncPayload.FLAG_POLE_FIREMAN_SLIDE) != 0;
			state.bar.climbInput = p.paramA();
			state.bar.poleX = p.anchorX();
			state.bar.poleZ = p.anchorZ();
		} else if (mode == ParkourMode.CEILING_GRIP) {
			state.slide.active = false;
			state.rollUnder.rollActive = false;
			state.rollUnder.underActive = false;
			state.bar.poleSpinActive = false;
			state.bar.poleHoldActive = false;
			state.bar.ceilingGripActive = true;
			state.wallRun.active = false;
			state.bar.ceilingRailAxisMask = (byte) (p.flags() & 0x03);
			state.bar.ceilingTraverseDist = p.paramA();
			state.bar.ceilingSpeedBps = p.paramB();
			state.bar.ceilingRailX = p.anchorX();
			state.bar.ceilingGripY = p.anchorY();
			state.bar.ceilingRailZ = p.anchorZ();
		} else if (mode == ParkourMode.WALL_RUN) {
			state.slide.active = false;
			state.rollUnder.rollActive = false;
			state.rollUnder.underActive = false;
			state.bar.poleSpinActive = false;
			state.bar.poleHoldActive = false;
			state.bar.ceilingGripActive = false;
			state.wallRun.active = true;
			state.wallRun.wallSide = (p.flags() & ParkourManeuverSyncPayload.FLAG_WALL_RUN_LEFT_WALL) != 0 ? -1 : 1;
			state.wallRun.wallTangentX = p.dirX();
			state.wallRun.wallTangentZ = p.dirZ();
			state.wallRun.contactX = p.anchorX();
			state.wallRun.contactY = p.anchorY();
			state.wallRun.contactZ = p.anchorZ();
		} else if (mode == ParkourMode.DIVE_VAULT) {
			state.slide.active = false;
			state.rollUnder.rollActive = false;
			state.rollUnder.underActive = false;
			state.bar.poleSpinActive = false;
			state.bar.poleHoldActive = false;
			state.bar.ceilingGripActive = false;
			state.wallRun.active = false;
			state.dive.active = true;
			state.dive.dominantSide = p.paramB() < 0.0f ? -1 : 1;
			state.dive.dirX = p.dirX();
			state.dive.dirZ = p.dirZ();
			state.dive.anchorX = p.anchorX();
			state.dive.anchorY = p.anchorY();
			state.dive.anchorZ = p.anchorZ();
		} else {
			state.slide.active = false;
			state.slide.onDownhillSlope = false;
			state.slide.slopePitchRad = 0.0f;
			state.rollUnder.rollActive = false;
			state.rollUnder.underActive = false;
			state.bar.poleSpinActive = false;
			state.bar.poleHoldActive = false;
			state.bar.ceilingGripActive = false;
			state.wallRun.active = false;
			state.dive.active = false;
		}
		HydrostatProvider.get().submitParkourManeuver(
			p.entityId(),
			mode.ordinal(),
			p.flags() & 0xFF,
			p.paramA(),
			p.paramB(),
			p.dirX(),
			p.dirZ(),
			p.anchorX(),
			p.anchorY(),
			p.anchorZ()
		);
	}

	private static void submitSlideManeuver(HydrostatApi api, int entityId, Player player, ParkourState state) {
		int flags = 0;
		if (state.slide.onDownhillSlope) {
			flags |= ParkourManeuverSyncPayload.FLAG_SLIDE_DOWNHILL;
		}
		if (state.slide.tuckSide < 0) {
			flags |= ParkourManeuverSyncPayload.FLAG_SLIDE_LEFT_TUCK;
		}
		api.submitParkourManeuver(
			entityId,
			ParkourMode.SLIDE.ordinal(),
			flags,
			state.slide.slopePitchRad,
			(float) state.slide.tuckSide,
			state.slide.dirX,
			state.slide.dirZ,
			player.getX(),
			player.getY(),
			player.getZ()
		);
	}

	private static void submitRollManeuver(HydrostatApi api, int entityId, Player player, ParkourState state) {
		int flags = state.rollUnder.rollSide < 0 ? ParkourManeuverSyncPayload.FLAG_ROLL_LEFT : 0;
		if (state.rollUnder.rollFromDive) {
			flags |= ParkourManeuverSyncPayload.FLAG_ROLL_FROM_DIVE;
		}
		api.submitParkourManeuver(
			entityId,
			ParkourMode.ROLL.ordinal(),
			flags,
			(float) state.rollUnder.rollSide,
			(float) state.rollUnder.rollImpactFallDistance,
			state.rollUnder.rollDirX,
			state.rollUnder.rollDirZ,
			player.getX(),
			player.getY(),
			player.getZ()
		);
	}

	private static void submitUnderManeuver(HydrostatApi api, int entityId, Player player, ParkourState state) {
		api.submitParkourManeuver(
			entityId,
			ParkourMode.UNDERBAR.ordinal(),
			0,
			UnderAction.computeEffectiveGap(player, state.rollUnder),
			UnderAction.encodeProgressParamB(state.rollUnder),
			state.rollUnder.underDirX,
			state.rollUnder.underDirZ,
			player.getX(),
			state.rollUnder.underLintelBottomY,
			player.getZ()
		);
	}

	private static void submitPoleSpinManeuver(HydrostatApi api, int entityId, Player player, ParkourState state) {
		int flags = state.bar.orbitOmega < 0.0 ? ParkourManeuverSyncPayload.FLAG_POLE_SPIN_CCW : 0;
		double sign = state.bar.orbitOmega >= 0.0 ? 1.0 : -1.0;
		float tx = (float) (-Math.sin(state.bar.orbitTheta) * sign);
		float tz = (float) (Math.cos(state.bar.orbitTheta) * sign);
		api.submitParkourManeuver(
			entityId,
			ParkourMode.POLE_SPIN.ordinal(),
			flags,
			(float) state.bar.orbitOmega,
			Mth.clamp(state.bar.whipCharge, 0.0f, 1.0f),
			tx,
			tz,
			state.bar.poleX,
			player.getY() + 1.35,
			state.bar.poleZ
		);
	}

	private static void submitPoleHoldManeuver(HydrostatApi api, int entityId, Player player, ParkourState state) {
		int flags = state.bar.firemanSliding ? ParkourManeuverSyncPayload.FLAG_POLE_FIREMAN_SLIDE : 0;
		api.submitParkourManeuver(
			entityId,
			ParkourMode.POLE_HOLD.ordinal(),
			flags,
			state.bar.climbInput,
			state.bar.firemanSliding ? 1.0f : 0.0f,
			(float) (state.bar.poleX - player.getX()),
			(float) (state.bar.poleZ - player.getZ()),
			state.bar.poleX,
			player.getY() + 1.35,
			state.bar.poleZ
		);
	}

	private static void submitCeilingGripManeuver(HydrostatApi api, int entityId, Player player, ParkourState state) {
		int axisMask = state.bar.ceilingRailAxisMask & 0x03;
		double railX = axisMask != 0 ? state.bar.ceilingRailX : player.getX();
		double railZ = axisMask != 0 ? state.bar.ceilingRailZ : player.getZ();
		api.submitParkourManeuver(
			entityId,
			ParkourMode.CEILING_GRIP.ordinal(),
			axisMask,
			state.bar.ceilingTraverseDist,
			state.bar.ceilingSpeedBps,
			state.bar.ceilingMoveX,
			state.bar.ceilingMoveZ,
			railX,
			state.bar.ceilingGripY,
			railZ
		);
	}

	private static void submitWallRunManeuver(HydrostatApi api, int entityId, ParkourState state) {
		int flags = state.wallRun.wallSide < 0 ? ParkourManeuverSyncPayload.FLAG_WALL_RUN_LEFT_WALL : 0;
		float progress = Mth.clamp((float) state.wallRun.ticks / (float) WallRunAction.MAX_WALL_RUN_TICKS, 0.0f, 1.0f);
		api.submitParkourManeuver(
			entityId,
			ParkourMode.WALL_RUN.ordinal(),
			flags,
			progress,
			(float) state.wallRun.wallSide,
			state.wallRun.wallTangentX,
			state.wallRun.wallTangentZ,
			state.wallRun.contactX,
			state.wallRun.contactY,
			state.wallRun.contactZ
		);
	}

	private static void submitDiveVaultManeuver(HydrostatApi api, int entityId, ParkourState state) {
		int flags = (!state.dive.active && state.dive.diveCommitted) ? ParkourManeuverSyncPayload.FLAG_DIVE_SKIM : 0;
		float progress = state.dive.active
			? Mth.clamp((float) (state.dive.diveTicks + 1) / (float) DiveVaultAction.DIVE_DURATION_TICKS, 0.0f, 1.0f)
			: 1.0f;
		api.submitParkourManeuver(
			entityId,
			ParkourMode.DIVE_VAULT.ordinal(),
			flags,
			progress,
			(float) state.dive.dominantSide,
			state.dive.dirX,
			state.dive.dirZ,
			state.dive.anchorX,
			state.dive.anchorY,
			state.dive.anchorZ
		);
	}

	private static void clearManeuver(HydrostatApi api, int entityId) {
		api.submitParkourManeuver(entityId, ParkourMode.NONE.ordinal(), 0, 0.0f, 0.0f, 0.0f, 0.0f, 0.0, 0.0, 0.0);
	}

	public static void playSlideStartSound(Level level, double x, double y, double z) {
		playBlockSound(level, x, y - 0.08, z, x, y, z, false, 0.50f, 0.85f);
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
		if (state.cat.state == CatState.HANGING
			&& Math.abs(traverseSpeed) > 0.20f
			&& state.cat.traverseDistance - state.cat.lastSoundDistance >= TRAVERSE_SOUND_STRIDE_BLOCKS) {
			state.cat.lastSoundDistance = state.cat.traverseDistance;
			state.cat.traverseSoundAlt = !state.cat.traverseSoundAlt;
			playCatTraverseStepSound(
				level, state.cat.ledgeAnchorX, state.cat.ledgeAnchorY, state.cat.ledgeAnchorZ, state.cat.traverseSoundAlt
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
		playWallKickSound(level, contactX, contactY, contactZ, 0.62f, 1.12f);
	}

	/**
	 * Plays a cadenced wall-foot contact sound using the real {@link SoundType} of the wall block.
	 */
	public static void playWallKickSound(
		Level level,
		double contactX,
		double contactY,
		double contactZ,
		float volumeScale,
		float pitchScale
	) {
		playBlockSound(level, contactX, contactY, contactZ, contactX, contactY, contactZ, true, volumeScale, pitchScale);
	}

	/**
	 * Plays one of the 3 rhythmic Horizontal Wall-Run foot strikes (ticks 1, 5, 9) using the wall block's {@link SoundType}.
	 */
	public static void playWallRunStepSound(Level level, double contactX, double contactY, double contactZ, int stepIndex) {
		float vol = stepIndex == 2 ? 0.56f : (stepIndex == 3 ? 0.46f : 0.50f);
		float pitch = stepIndex == 1 ? 1.06f : (stepIndex == 2 ? 1.16f : 1.00f);
		playWallKickSound(level, contactX, contactY, contactZ, vol, pitch);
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
