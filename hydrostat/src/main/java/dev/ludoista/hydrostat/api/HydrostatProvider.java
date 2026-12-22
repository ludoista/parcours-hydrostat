package dev.ludoista.hydrostat.api;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Thread-safe holder for the active {@link HydrostatApi} implementation.
 * Defaults to a safe {@code NO_OP} instance on dedicated servers or prior to client initialization.
 */
public final class HydrostatProvider {
	private static final HydrostatApi NO_OP = new HydrostatApi() {
		@Override
		public boolean isClientActive() {
			return false;
		}

		@Override
		public String apiVersion() {
			return API_VERSION;
		}

		@Override
		public void submitFlowState(int entityId, float flow, boolean compactPosture) {
		}

		@Override
		public void submitStepAbsorption(int entityId, float stepDeltaY) {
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
		}

		@Override
		public void submitWallKick(int entityId, float normalX, float normalZ, int kickLegSide) {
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
		}
	};

	private static final AtomicReference<HydrostatApi> INSTANCE = new AtomicReference<>(NO_OP);

	private HydrostatProvider() {
	}

	/**
	 * Returns the active {@link HydrostatApi} instance, or {@code NO_OP} on dedicated servers.
	 */
	public static HydrostatApi get() {
		return INSTANCE.get();
	}

	/**
	 * Registers the active client implementation. Intended to be called once by {@code HydrostatClient}.
	 */
	public static void register(HydrostatApi implementation) {
		Objects.requireNonNull(implementation, "implementation must not be null");
		INSTANCE.set(implementation);
	}
}
