package dev.ludoista.parcours.network;

import dev.ludoista.parcours.physics.CatAction;
import dev.ludoista.parcours.physics.VaultAction;
import dev.ludoista.parcours.physics.WallKickAction;
import dev.ludoista.parcours.state.CatState;
import dev.ludoista.parcours.state.ParkourActor;
import dev.ludoista.parcours.state.ParkourState;
import dev.ludoista.parcours.state.Posture;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.level.ServerPlayer;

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
				if (CatAction.startClimbUp(player, state, payload.holdingForward())) {
					broadcastState(player, state);
				}
			}
			case ParkourActionPayload.ACTION_CAT_RELEASE -> {
				CatAction.releaseCat(player, state, true);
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
			default -> {
			}
		}
	}

	/**
	 * Broadcasts lightweight parkour state to all tracking clients when {@code state.syncDirty} is set.
	 */
	public static void syncIfDirty(ServerPlayer player, ParkourState state) {
		if (!state.syncDirty) {
			return;
		}
		broadcastState(player, state);
	}

	private static void broadcastState(ServerPlayer player, ParkourState state) {
		float stepDelta = state.stepUpEventPending ? state.lastStepUpDeltaY : 0.0f;
		state.stepUpEventPending = false;
		boolean wallKickEvt = state.wallKickEventPending;
		state.wallKickEventPending = false;
		state.syncDirty = false;
		state.lastSyncedFlow = state.flow;
		state.lastSyncedPosture = state.posture;
		state.lastSyncedTraverseSpeed = state.catTraverseSpeed;

		boolean inCat = state.catState != CatState.NONE;
		double syncAnchorX = wallKickEvt ? state.wallKickContactX : (inCat ? state.ledgeAnchorX : state.anchorX);
		double syncAnchorY = wallKickEvt ? state.wallKickContactY : (inCat ? state.ledgeAnchorY : state.anchorY);
		double syncAnchorZ = wallKickEvt ? state.wallKickContactZ : (inCat ? state.ledgeAnchorZ : state.anchorZ);
		double syncTopY = inCat ? state.ledgeTopY : state.obstacleTopY;
		float syncNormalX = wallKickEvt ? state.lastWallKickNormalX : (inCat ? state.catWallNormalX : state.faceNormalX);
		float syncNormalZ = wallKickEvt ? state.lastWallKickNormalZ : (inCat ? state.catWallNormalZ : state.faceNormalZ);

		ParkourStateSyncPayload packet = new ParkourStateSyncPayload(
			player.getId(),
			state.flow,
			state.posture == Posture.COMPACT,
			state.vaultActiveTicks > 0 && !inCat,
			(byte) state.activeVaultType.ordinal(),
			(byte) state.handSide,
			syncAnchorX,
			syncAnchorY,
			syncAnchorZ,
			syncTopY,
			state.passThrough,
			syncNormalX,
			syncNormalZ,
			stepDelta,
			(byte) state.catState.ordinal(),
			state.catImpactIntensity,
			inCat ? state.catTraverseSpeed : 0.0f,
			inCat ? state.catTraverseDistance : 0.0f,
			wallKickEvt,
			(byte) state.wallKickLegSide
		);

		for (ServerPlayer tracker : PlayerLookup.tracking(player)) {
			if (tracker != player) {
				ServerPlayNetworking.send(tracker, packet);
			}
		}
	}
}
