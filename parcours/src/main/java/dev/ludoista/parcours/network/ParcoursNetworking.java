package dev.ludoista.parcours.network;

import dev.ludoista.parcours.physics.bar.CeilingGripAction;
import dev.ludoista.parcours.physics.bar.PoleAction;
import dev.ludoista.parcours.physics.impact.ImpactBreachAction;
import dev.ludoista.parcours.physics.ledge.CatAction;
import dev.ludoista.parcours.physics.vault.DiveVaultAction;
import dev.ludoista.parcours.physics.ground.RollAction;
import dev.ludoista.parcours.physics.ground.SlideAction;
import dev.ludoista.parcours.physics.ground.UnderAction;
import dev.ludoista.parcours.physics.vault.VaultAction;
import dev.ludoista.parcours.physics.wall.WallKickAction;
import dev.ludoista.parcours.physics.wall.WallRunAction;
import dev.ludoista.parcours.state.CatState;
import dev.ludoista.parcours.state.ParkourActor;
import dev.ludoista.parcours.state.ParkourMode;
import dev.ludoista.parcours.state.ParkourState;
import dev.ludoista.parcours.state.Posture;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;

/**
 * Common networking setup for Minecraft 26.3 (Fabric API 0.166.2+26.3).
 * Uses event-driven C2S vault/cat triggers and lightweight S2C state broadcasts to tracking clients.
 */
public final class ParcoursNetworking {
	private ParcoursNetworking() {
	}

	public static void registerCommon() {
		PayloadTypeRegistry.serverboundPlay().register(VaultTriggerPayload.TYPE, VaultTriggerPayload.STREAM_CODEC);
		PayloadTypeRegistry.serverboundPlay().register(ParkourActionPayload.TYPE, ParkourActionPayload.STREAM_CODEC);
		PayloadTypeRegistry.clientboundPlay().register(ParkourStateSyncPayload.TYPE, ParkourStateSyncPayload.STREAM_CODEC);
		PayloadTypeRegistry.clientboundPlay().register(ParkourManeuverSyncPayload.TYPE, ParkourManeuverSyncPayload.STREAM_CODEC);
		PayloadTypeRegistry.clientboundPlay().register(ImpactRuleSyncPayload.TYPE, ImpactRuleSyncPayload.STREAM_CODEC);

		ServerPlayNetworking.registerGlobalReceiver(VaultTriggerPayload.TYPE, (payload, context) -> {
			ServerPlayer player = context.player();
			context.server().execute(() -> handleVaultTriggerC2S(player, payload));
		});

		ServerPlayNetworking.registerGlobalReceiver(ParkourActionPayload.TYPE, (payload, context) -> {
			ServerPlayer player = context.player();
			context.server().execute(() -> handleParkourActionC2S(player, payload));
		});
	}

	private static void handleVaultTriggerC2S(ServerPlayer player, VaultTriggerPayload payload) {
		if (player == null || player.isRemoved()) {
			return;
		}
		float dirX = payload.dirX();
		float dirZ = payload.dirZ();
		if (!Float.isFinite(dirX) || !Float.isFinite(dirZ)) {
			return;
		}
		ParkourState state = ((ParkourActor) player).parcours$getState();
		if (VaultAction.tryTriggerVault(player, state, dirX, dirZ, payload.handSide())) {
			broadcastState(player, state);
		} else {
			state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 4);
		}
	}

	private static void handleParkourActionC2S(ServerPlayer player, ParkourActionPayload payload) {
		if (player == null || player.isRemoved()) {
			return;
		}
		float dirX = payload.dirX();
		float dirZ = payload.dirZ();
		if (!Float.isFinite(dirX) || !Float.isFinite(dirZ)) {
			return;
		}
		ParkourState state = ((ParkourActor) player).parcours$getState();
		switch (payload.actionType()) {
			case ParkourActionPayload.ACTION_KONG_EFFORT -> {
				if (VaultAction.applyKongLongEffort(player, state)) {
					broadcastState(player, state);
				} else {
					state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 6);
				}
			}
			case ParkourActionPayload.ACTION_CAT_ENGAGE -> {
				if (CatAction.tryEngageCat(player, state, dirX, dirZ)) {
					broadcastState(player, state);
				} else {
					state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 4);
				}
			}
			case ParkourActionPayload.ACTION_CAT_CLIMB -> {
				if (CatAction.tryClimbUpOrDyno(player, state, payload.holdingForward()) != CatAction.CLIMB_RESULT_NONE) {
					broadcastState(player, state);
				}
			}
			case ParkourActionPayload.ACTION_CAT_RELEASE -> {
				CatAction.releaseCat(player, state, payload.holdingForward());
				broadcastState(player, state);
			}
			case ParkourActionPayload.ACTION_CAT_TRAVERSE -> {
				CatAction.setTraverseInput(state, dirX);
				state.syncDirty = true;
			}
			case ParkourActionPayload.ACTION_CAT_TO_CAT -> {
				if (CatAction.performCatToCat(player, state, dirX, dirZ)) {
					broadcastState(player, state);
				} else {
					state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 6);
				}
			}
			case ParkourActionPayload.ACTION_WALL_KICK -> {
				if (WallKickAction.tryWallKick(player, state, dirX, dirZ)) {
					broadcastState(player, state);
				} else {
					state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 6);
				}
			}
			case ParkourActionPayload.ACTION_SLIDE_START -> {
				int prefTuck = payload.holdingForward() ? -1 : 1;
				if (SlideAction.tryStartSlide(player, state, dirX, dirZ, prefTuck, true)) {
					broadcastManeuver(player, state);
					broadcastState(player, state);
				} else {
					state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 6);
				}
			}
			case ParkourActionPayload.ACTION_SLIDE_STOP -> {
				if (dirX > 0.5f) {
					SlideAction.trySlideJump(player, state);
				} else {
					SlideAction.stopSlide(player, state, payload.holdingForward());
				}
				broadcastManeuver(player, state);
				broadcastState(player, state);
			}
			case ParkourActionPayload.ACTION_ROLL_ARM -> {
				RollAction.armRoll(state);
				state.rollUnder.rollArmHoldingForward = payload.holdingForward();
				state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 8);
			}
			case ParkourActionPayload.ACTION_UNDER_START -> {
				if (UnderAction.tryStartUnder(player, state, dirX, dirZ, payload.holdingForward(), true)) {
					broadcastManeuver(player, state);
					broadcastState(player, state);
				} else {
					state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 14);
				}
			}
			case ParkourActionPayload.ACTION_IMPACT_BREACH -> {
				ImpactBreachAction.tryBreachOnServer(player, state, dirX, dirZ);
			}
			case ParkourActionPayload.ACTION_BAR_POLE_GRAB -> {
				boolean grabbed = state.bar.ceilingGripActive
					? CeilingGripAction.tryTransitionToPole(player, state, true, true, dirX, dirZ)
					: PoleAction.tryGrabPole(player, state, dirX, dirZ, payload.holdingForward());
				if (grabbed) {
					broadcastManeuver(player, state);
					broadcastState(player, state);
				} else {
					state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 6);
				}
			}
			case ParkourActionPayload.ACTION_BAR_POLE_INPUT -> {
				if (state.bar.poleSpinActive) {
					state.bar.spinBoostInput = payload.holdingForward();
				} else {
					state.bar.climbInput = Mth.clamp(dirX, -1.0f, 1.0f);
					state.bar.holdTurnInput = Mth.clamp(dirZ, -1.0f, 1.0f);
					state.bar.firemanSliding = payload.holdingForward();
				}
				state.maneuverSyncDirty = true;
			}
			case ParkourActionPayload.ACTION_BAR_POLE_EXIT -> {
				if (payload.holdingForward()) {
					PoleAction.ejectOrJump(player, state, dirX, dirZ);
				} else {
					PoleAction.stopPole(player, state);
				}
				broadcastManeuver(player, state);
				broadcastState(player, state);
			}
			case ParkourActionPayload.ACTION_BAR_CEILING_GRAB -> {
				boolean grabbed = state.bar.poleHoldActive
					? PoleAction.tryTransitionToCeiling(player, state, dirX, dirZ)
					: CeilingGripAction.tryGrabCeiling(player, state);
				if (grabbed) {
					broadcastManeuver(player, state);
					broadcastState(player, state);
				} else {
					state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 6);
				}
			}
			case ParkourActionPayload.ACTION_BAR_CEILING_INPUT -> {
				CeilingGripAction.setMoveInput(state, dirX, dirZ);
				state.maneuverSyncDirty = true;
			}
			case ParkourActionPayload.ACTION_BAR_CEILING_EXIT -> {
				if (payload.holdingForward()) {
					CeilingGripAction.performLacheExit(player, state, dirX, dirZ);
				} else {
					CeilingGripAction.releaseCeiling(player, state);
				}
				broadcastManeuver(player, state);
				broadcastState(player, state);
			}
			case ParkourActionPayload.ACTION_WALL_RUN_START -> {
				if (WallRunAction.tryStartWallRun(player, state, dirX, dirZ)) {
					broadcastManeuver(player, state);
					broadcastState(player, state);
				} else {
					state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 8);
				}
			}
			case ParkourActionPayload.ACTION_WALL_RUN_JUMP -> {
				if (WallRunAction.performKickOff(player, state, dirX, dirZ)) {
					broadcastManeuver(player, state);
					broadcastState(player, state);
				} else {
					state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 8);
				}
			}
			case ParkourActionPayload.ACTION_WALL_RUN_STOP -> {
				WallRunAction.stopWallRun(player, state);
				broadcastManeuver(player, state);
				broadcastState(player, state);
			}
			case ParkourActionPayload.ACTION_DIVE_VAULT_START -> {
				DiveVaultAction.AttemptOutcome outcome = DiveVaultAction.tryTriggerConfinedWindow(player, state, dirX, dirZ, true);
				if (outcome == DiveVaultAction.AttemptOutcome.PRECISION_DIVE) {
					broadcastManeuver(player, state);
					broadcastState(player, state);
				} else if (outcome == DiveVaultAction.AttemptOutcome.CONTAINED_CROUCH_STEP) {
					broadcastState(player, state);
				} else {
					state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 14);
				}
			}
			default -> {
			}
		}
	}

	/**
	 * Broadcasts lightweight parkour state and modular maneuver payloads to all tracking clients when dirty.
	 */
	public static void syncIfDirty(ServerPlayer player, ParkourState state) {
		if (state.maneuverSyncDirty) {
			broadcastManeuver(player, state);
		}
		if (state.syncDirty) {
			broadcastState(player, state);
		}
	}

	private static void broadcastManeuver(ServerPlayer player, ParkourState state) {
		state.maneuverSyncDirty = false;
		byte modeOrdinal = (byte) state.activeMode.ordinal();
		byte flags = 0;
		float paramA = 0.0f;
		float paramB = 0.0f;
		float dirX = 0.0f;
		float dirZ = 0.0f;
		double anchorX = player.getX();
		double anchorY = player.getY();
		double anchorZ = player.getZ();
		if (state.activeMode == ParkourMode.SLIDE && state.slide.active) {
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
		} else if (state.activeMode == ParkourMode.ROLL && state.rollUnder.rollActive) {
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
		} else if (state.activeMode == ParkourMode.UNDERBAR && state.rollUnder.underActive) {
			paramA = UnderAction.computeEffectiveGap(player, state.rollUnder);
			paramB = UnderAction.encodeProgressParamB(state.rollUnder);
			dirX = state.rollUnder.underDirX;
			dirZ = state.rollUnder.underDirZ;
		} else if (state.activeMode == ParkourMode.POLE_SPIN && state.bar.poleSpinActive) {
			if (state.bar.orbitOmega < 0.0) {
				flags |= ParkourManeuverSyncPayload.FLAG_POLE_SPIN_CCW;
			}
			paramA = (float) state.bar.orbitOmega;
			paramB = (float) state.bar.orbitTheta;
			double sign = state.bar.orbitOmega >= 0.0 ? 1.0 : -1.0;
			dirX = (float) (-Math.sin(state.bar.orbitTheta) * sign);
			dirZ = (float) (Math.cos(state.bar.orbitTheta) * sign);
			anchorX = state.bar.poleX;
			anchorY = player.getY() + 1.35;
			anchorZ = state.bar.poleZ;
		} else if (state.activeMode == ParkourMode.POLE_HOLD && state.bar.poleHoldActive) {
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
		} else if (state.activeMode == ParkourMode.CEILING_GRIP && state.bar.ceilingGripActive) {
			flags |= (byte) (state.bar.ceilingRailAxisMask & 0x03);
			paramA = state.bar.ceilingTraverseDist;
			paramB = state.bar.ceilingSpeedBps;
			dirX = state.bar.ceilingMoveX;
			dirZ = state.bar.ceilingMoveZ;
			anchorX = state.bar.ceilingRailX;
			anchorY = state.bar.ceilingGripY;
			anchorZ = state.bar.ceilingRailZ;
		} else if (state.activeMode == ParkourMode.WALL_RUN && state.wallRun.active) {
			if (state.wallRun.wallSide < 0) {
				flags |= ParkourManeuverSyncPayload.FLAG_WALL_RUN_LEFT_WALL;
			}
			paramA = (float) state.wallRun.ticks / (float) WallRunAction.MAX_WALL_RUN_TICKS;
			paramB = (float) state.wallRun.wallSide;
			dirX = state.wallRun.wallTangentX;
			dirZ = state.wallRun.wallTangentZ;
			anchorX = state.wallRun.contactX;
			anchorY = state.wallRun.contactY;
			anchorZ = state.wallRun.contactZ;
		} else if (state.activeMode == ParkourMode.DIVE_VAULT && state.dive.active) {
			if (state.dive.diveCommitted && !state.dive.active) {
				flags |= ParkourManeuverSyncPayload.FLAG_DIVE_SKIM;
			}
			paramA = (float) state.dive.diveTicks / (float) DiveVaultAction.DIVE_DURATION_TICKS;
			paramB = (float) state.dive.dominantSide;
			dirX = state.dive.dirX;
			dirZ = state.dive.dirZ;
			anchorX = state.dive.anchorX;
			anchorY = state.dive.anchorY;
			anchorZ = state.dive.anchorZ;
		}
		ParkourManeuverSyncPayload packet = new ParkourManeuverSyncPayload(
			player.getId(),
			modeOrdinal,
			flags,
			paramA,
			paramB,
			dirX,
			dirZ,
			anchorX,
			anchorY,
			anchorZ
		);
		for (ServerPlayer tracker : PlayerLookup.tracking(player)) {
			if (tracker != player) {
				ServerPlayNetworking.send(tracker, packet);
			}
		}
	}

	private static void broadcastState(ServerPlayer player, ParkourState state) {
		float stepDelta = state.stepUpEventPending ? state.lastStepUpDeltaY : 0.0f;
		state.stepUpEventPending = false;
		boolean wallKickEvt = state.wallKick.eventPending;
		state.wallKick.eventPending = false;
		state.syncDirty = false;
		state.lastSyncedFlow = state.flow;
		state.lastSyncedPosture = state.posture;
		state.cat.lastSyncedTraverseSpeed = state.cat.traverseSpeed;

		boolean inCat = state.cat.state != CatState.NONE;
		double syncAnchorX = wallKickEvt ? state.wallKick.contactX : (inCat ? state.cat.ledgeAnchorX : state.vault.anchorX);
		double syncAnchorY = wallKickEvt ? state.wallKick.contactY : (inCat ? state.cat.ledgeAnchorY : state.vault.anchorY);
		double syncAnchorZ = wallKickEvt ? state.wallKick.contactZ : (inCat ? state.cat.ledgeAnchorZ : state.vault.anchorZ);
		double syncTopY = inCat ? state.cat.ledgeTopY : state.vault.obstacleTopY;
		float syncNormalX = wallKickEvt ? state.wallKick.lastNormalX : (inCat ? state.cat.wallNormalX : state.vault.faceNormalX);
		float syncNormalZ = wallKickEvt ? state.wallKick.lastNormalZ : (inCat ? state.cat.wallNormalZ : state.vault.faceNormalZ);

		ParkourStateSyncPayload packet = new ParkourStateSyncPayload(
			player.getId(),
			state.flow,
			state.posture == Posture.COMPACT,
			state.vault.vaultActiveTicks > 0 && !inCat,
			(byte) state.vault.activeVaultType.ordinal(),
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

		for (ServerPlayer tracker : PlayerLookup.tracking(player)) {
			if (tracker != player) {
				ServerPlayNetworking.send(tracker, packet);
			}
		}
	}
}
