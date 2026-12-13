package dev.ludoista.hydrostat.api;

/**
 * Minimal side-safe contract for the Hydrostat post-pose procedural animation engine.
 * Contains zero client-only references and is safe to access on dedicated servers.
 * All hot-path signal methods use primitives only (zero heap allocation).
 */
public interface HydrostatApi {
	String API_VERSION = "0.5.0";

	/**
	 * @return {@code true} when the client procedural renderer is active; {@code false} on dedicated servers.
	 */
	boolean isClientActive();

	/**
	 * @return semantic version of the loaded Hydrostat API contract.
	 */
	String apiVersion();

	/**
	 * Submits live flow momentum ({@code 0.0..1.0}) and physical posture state for a player entity.
	 *
	 * @param entityId       network entity ID ({@code Entity#getId()})
	 * @param flow           normalized momentum factor in {@code [0, 1]}
	 * @param compactPosture {@code true} when the player's physical hitbox is in compact/tucked posture
	 */
	void submitFlowState(int entityId, float flow, boolean compactPosture);

	/**
	 * Notifies Hydrostat that the entity's physical hitbox stepped upward by {@code stepDeltaY} blocks
	 * via {@code maxUpStep}, allowing smooth visual absorption without an instantaneous vertical pop.
	 *
	 * @param entityId   network entity ID
	 * @param stepDeltaY upward step delta in world blocks ({@code > 0})
	 */
	void submitStepAbsorption(int entityId, float stepDeltaY);

	/**
	 * Submits a live world-space hand anchor on a real {@code VoxelShape} surface for reactive IK.
	 *
	 * @param entityId         network entity ID
	 * @param active           {@code true} while the hand anchor is live; {@code false} to release
	 * @param handSide         {@code -1} for left hand, {@code +1} for right hand, {@code 0} for bilateral (Kong)
	 * @param anchorX          world X coordinate of the hand contact point
	 * @param anchorY          world Y coordinate of the hand contact point
	 * @param anchorZ          world Z coordinate of the hand contact point
	 * @param obstacleTopY     world Y coordinate of the obstacle top surface for leg clearance
	 * @param passThrough      {@code true} for thin wall/rail pass-through vaults, {@code false} for step-up platforms
	 * @param vaultTypeOrdinal vault taxonomy ordinal ({@code 0=NONE, 1=STEP, 2=SPEED, 3=LAZY, 4=KONG})
	 * @param faceNormalX      outward obstacle face normal X component
	 * @param faceNormalZ      outward obstacle face normal Z component
	 */
	void submitHandAnchor(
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
	);

	/**
	 * Submits live Cat Hang / Cat Leap / Ledge Traverse / Climb-Up wall-contact state for reactive 3rd-person IK.
	 *
	 * @param entityId        network entity ID
	 * @param catStateOrdinal {@code 0=NONE, 1=HANGING, 2=CLIMBING}
	 * @param impactIntensity normalized Cat Leap impact intensity in {@code [0, 1]}
	 * @param anchorX         world X coordinate of the ledge lip center
	 * @param anchorY         world Y coordinate of the ledge top surface
	 * @param anchorZ         world Z coordinate of the ledge lip center
	 * @param faceNormalX     outward wall face normal X component
	 * @param faceNormalZ     outward wall face normal Z component
	 * @param traverseSpeed   signed lateral shimmy speed in blocks/second along {@code wallRight = (+faceNormalZ, -faceNormalX)}
	 */
	default void submitWallHangState(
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

	/**
	 * Submits a transient airborne Wall Kick (Tic-Tac) impulse so Hydrostat can extend the wall-side leg
	 * against the kicked face, tilt the torso outward, and dissolve smoothly via {@code PoseInertializer}.
	 *
	 * @param entityId    network entity ID
	 * @param normalX     outward wall face normal X component
	 * @param normalZ     outward wall face normal Z component
	 * @param kickLegSide {@code +1} for right leg kicking the wall, {@code -1} for left leg
	 */
	default void submitWallKick(int entityId, float normalX, float normalZ, int kickLegSide) {
	}
}
