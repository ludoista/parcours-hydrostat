package dev.ludoista.hydrostat.client;

import dev.ludoista.hydrostat.api.HydrostatApi;
import dev.ludoista.hydrostat.api.HydrostatProvider;
import dev.ludoista.hydrostat.client.compat.nea.NeaCompatBridge;
import dev.ludoista.hydrostat.client.config.HydrostatConfig;
import dev.ludoista.hydrostat.client.state.HydrostatStateManager;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class HydrostatClient implements ClientModInitializer {
	public static final String MOD_ID = "hydrostat";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	private static final HydrostatApi CLIENT_API = new HydrostatApi() {
		@Override
		public boolean isClientActive() {
			return true;
		}

		@Override
		public String apiVersion() {
			return API_VERSION;
		}

		@Override
		public void submitFlowState(int entityId, float flow, boolean compactPosture) {
			HydrostatStateManager.submitFlowState(entityId, flow, compactPosture);
		}

		@Override
		public void submitStepAbsorption(int entityId, float stepDeltaY) {
			HydrostatStateManager.submitStepAbsorption(entityId, stepDeltaY);
		}

		@Override
		public void submitHandAnchor(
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
			HydrostatStateManager.submitHandAnchor(
				entityId,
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

		@Override
		public void submitWallHangState(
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
			HydrostatStateManager.submitWallHangState(
				entityId,
				catStateOrdinal,
				impactIntensity,
				anchorX,
				anchorY,
				anchorZ,
				faceNormalX,
				faceNormalZ,
				traverseSpeed
			);
		}

		@Override
		public void submitWallKick(int entityId, float normalX, float normalZ, int kickLegSide) {
			HydrostatStateManager.submitWallKick(entityId, normalX, normalZ, kickLegSide);
		}

		@Override
		public void submitParkourManeuver(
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
			HydrostatStateManager.submitParkourManeuver(
				entityId, modeOrdinal, flags, paramA, paramB, dirX, dirZ, anchorX, anchorY, anchorZ
			);
		}

		@Override
		public boolean copyDebugPoseSnapshot(int entityId, float[] out48) {
			return HydrostatStateManager.copyDebugPoseSnapshot(entityId, out48);
		}
	};

	@Override
	public void onInitializeClient() {
		HydrostatConfig.load();
		HydrostatProvider.register(CLIENT_API);
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(() -> {
			HydrostatStateManager.clearAll();
			NeaCompatBridge.clearAll();
		}));
		LOGGER.info("[Hydrostat] v{} initialized (client procedural muscle solver)", HydrostatApi.API_VERSION);
	}
}
