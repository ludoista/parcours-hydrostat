package dev.ludoista.parcours.network;

import dev.ludoista.parcours.ParcoursMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * S2C lightweight state/event sync broadcast to tracking players so 3rd-person
 * Hydrostat animation renders exact vault taxonomy (STEP, SPEED, LAZY, KONG)
 * and Cat Hang / Cat Leap / Climb-Up poses for remote players.
 */
public record ParkourStateSyncPayload(
	int entityId,
	float flow,
	boolean compact,
	boolean vaultActive,
	byte vaultTypeOrdinal,
	byte handSide,
	double anchorX,
	double anchorY,
	double anchorZ,
	double obstacleTopY,
	boolean passThrough,
	float faceNormalX,
	float faceNormalZ,
	float stepUpDeltaY,
	byte catStateOrdinal,
	float catImpactIntensity,
	float catTraverseSpeed,
	float catTraverseDistance,
	boolean wallKickEvent,
	byte wallKickLegSide
) implements CustomPacketPayload {
	private static final int FLAG_COMPACT = 1 << 0;
	private static final int FLAG_VAULT_ACTIVE = 1 << 1;
	private static final int FLAG_PASS_THROUGH = 1 << 2;
	private static final int FLAG_WALL_KICK_EVENT = 1 << 3;

	public static final Type<ParkourStateSyncPayload> TYPE = new Type<>(
		Identifier.fromNamespaceAndPath(ParcoursMod.MOD_ID, "state_sync")
	);

	public static final StreamCodec<RegistryFriendlyByteBuf, ParkourStateSyncPayload> STREAM_CODEC =
		StreamCodec.of(ParkourStateSyncPayload::encode, ParkourStateSyncPayload::decode);

	private static void encode(RegistryFriendlyByteBuf buf, ParkourStateSyncPayload p) {
		int flags = 0;
		if (p.compact) {
			flags |= FLAG_COMPACT;
		}
		if (p.vaultActive) {
			flags |= FLAG_VAULT_ACTIVE;
		}
		if (p.passThrough) {
			flags |= FLAG_PASS_THROUGH;
		}
		if (p.wallKickEvent) {
			flags |= FLAG_WALL_KICK_EVENT;
		}

		buf.writeVarInt(p.entityId);
		buf.writeByte(flags);
		buf.writeFloat(p.flow);
		buf.writeByte(p.vaultTypeOrdinal);
		buf.writeByte(p.handSide);
		buf.writeDouble(p.anchorX);
		buf.writeDouble(p.anchorY);
		buf.writeDouble(p.anchorZ);
		buf.writeDouble(p.obstacleTopY);
		buf.writeFloat(p.faceNormalX);
		buf.writeFloat(p.faceNormalZ);
		buf.writeFloat(p.stepUpDeltaY);
		buf.writeByte(p.catStateOrdinal);
		buf.writeFloat(p.catImpactIntensity);
		buf.writeFloat(p.catTraverseSpeed);
		buf.writeFloat(p.catTraverseDistance);
		buf.writeByte(p.wallKickLegSide);
	}

	private static ParkourStateSyncPayload decode(RegistryFriendlyByteBuf buf) {
		int entityId = buf.readVarInt();
		int flags = buf.readByte() & 0xFF;
		boolean compact = (flags & FLAG_COMPACT) != 0;
		boolean vaultActive = (flags & FLAG_VAULT_ACTIVE) != 0;
		boolean passThrough = (flags & FLAG_PASS_THROUGH) != 0;
		boolean wallKickEvent = (flags & FLAG_WALL_KICK_EVENT) != 0;

		float flow = buf.readFloat();
		byte vaultTypeOrdinal = buf.readByte();
		byte handSide = buf.readByte();
		double anchorX = buf.readDouble();
		double anchorY = buf.readDouble();
		double anchorZ = buf.readDouble();
		double obstacleTopY = buf.readDouble();
		float faceNormalX = buf.readFloat();
		float faceNormalZ = buf.readFloat();
		float stepUpDeltaY = buf.readFloat();
		byte catStateOrdinal = buf.readByte();
		float catImpactIntensity = buf.readFloat();
		float catTraverseSpeed = buf.readFloat();
		float catTraverseDistance = buf.readFloat();
		byte wallKickLegSide = buf.readByte();

		return new ParkourStateSyncPayload(
			entityId,
			flow,
			compact,
			vaultActive,
			vaultTypeOrdinal,
			handSide,
			anchorX,
			anchorY,
			anchorZ,
			obstacleTopY,
			passThrough,
			faceNormalX,
			faceNormalZ,
			stepUpDeltaY,
			catStateOrdinal,
			catImpactIntensity,
			catTraverseSpeed,
			catTraverseDistance,
			wallKickEvent,
			wallKickLegSide
		);
	}

	@Override
	public Type<? extends CustomPacketPayload> type() {
		return TYPE;
	}
}
