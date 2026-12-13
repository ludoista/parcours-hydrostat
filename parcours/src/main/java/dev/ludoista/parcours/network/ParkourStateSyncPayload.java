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
	public static final Type<ParkourStateSyncPayload> TYPE = new Type<>(
		Identifier.fromNamespaceAndPath(ParcoursMod.MOD_ID, "state_sync")
	);

	public static final StreamCodec<RegistryFriendlyByteBuf, ParkourStateSyncPayload> STREAM_CODEC =
		StreamCodec.of(
			(buf, p) -> {
				buf.writeVarInt(p.entityId);
				buf.writeFloat(p.flow);
				buf.writeBoolean(p.compact);
				buf.writeBoolean(p.vaultActive);
				buf.writeByte(p.vaultTypeOrdinal);
				buf.writeByte(p.handSide);
				buf.writeDouble(p.anchorX);
				buf.writeDouble(p.anchorY);
				buf.writeDouble(p.anchorZ);
				buf.writeDouble(p.obstacleTopY);
				buf.writeBoolean(p.passThrough);
				buf.writeFloat(p.faceNormalX);
				buf.writeFloat(p.faceNormalZ);
				buf.writeFloat(p.stepUpDeltaY);
				buf.writeByte(p.catStateOrdinal);
				buf.writeFloat(p.catImpactIntensity);
				buf.writeFloat(p.catTraverseSpeed);
				buf.writeFloat(p.catTraverseDistance);
				buf.writeBoolean(p.wallKickEvent);
				buf.writeByte(p.wallKickLegSide);
			},
			buf -> new ParkourStateSyncPayload(
				buf.readVarInt(),
				buf.readFloat(),
				buf.readBoolean(),
				buf.readBoolean(),
				buf.readByte(),
				buf.readByte(),
				buf.readDouble(),
				buf.readDouble(),
				buf.readDouble(),
				buf.readDouble(),
				buf.readBoolean(),
				buf.readFloat(),
				buf.readFloat(),
				buf.readFloat(),
				buf.readByte(),
				buf.readFloat(),
				buf.readFloat(),
				buf.readFloat(),
				buf.readBoolean(),
				buf.readByte()
			)
		);

	@Override
	public Type<? extends CustomPacketPayload> type() {
		return TYPE;
	}
}
