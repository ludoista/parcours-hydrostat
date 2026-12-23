package dev.ludoista.parcours.network;

import dev.ludoista.parcours.ParcoursMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * Reusable S2C maneuver sync payload for modular parkour modes (Slide, Roll, Underbar, Pole, Ceiling, Wall Run).
 * Dispatched only when {@code state.maneuverSyncDirty} is set, avoiding bloat on {@link ParkourStateSyncPayload}.
 */
public record ParkourManeuverSyncPayload(
	int entityId,
	byte modeOrdinal,
	byte flags,
	float paramA,
	float paramB,
	float dirX,
	float dirZ,
	double anchorX,
	double anchorY,
	double anchorZ
) implements CustomPacketPayload {
	public static final byte FLAG_SLIDE_DOWNHILL = 1 << 0;
	public static final byte FLAG_SLIDE_LEFT_TUCK = 1 << 1;
	public static final byte FLAG_ROLL_LEFT = 1 << 2;
	public static final byte FLAG_POLE_FIREMAN_SLIDE = 1 << 3;
	public static final byte FLAG_POLE_SPIN_CCW = 1 << 4;
	public static final byte FLAG_WALL_RUN_LEFT_WALL = 1 << 5;
	// Mode-scoped flags for ROLL and DIVE_VAULT (do not conflict with POLE_HOLD / POLE_SPIN)
	public static final byte FLAG_ROLL_FROM_DIVE = 1 << 3;
	public static final byte FLAG_DIVE_SKIM = 1 << 4;

	public static final Type<ParkourManeuverSyncPayload> TYPE = new Type<>(
		Identifier.fromNamespaceAndPath(ParcoursMod.MOD_ID, "maneuver_sync")
	);

	public static final StreamCodec<RegistryFriendlyByteBuf, ParkourManeuverSyncPayload> STREAM_CODEC =
		StreamCodec.of(ParkourManeuverSyncPayload::encode, ParkourManeuverSyncPayload::decode);

	private static void encode(RegistryFriendlyByteBuf buf, ParkourManeuverSyncPayload p) {
		buf.writeVarInt(p.entityId);
		buf.writeByte(p.modeOrdinal);
		buf.writeByte(p.flags);
		buf.writeFloat(p.paramA);
		buf.writeFloat(p.paramB);
		buf.writeFloat(p.dirX);
		buf.writeFloat(p.dirZ);
		buf.writeDouble(p.anchorX);
		buf.writeDouble(p.anchorY);
		buf.writeDouble(p.anchorZ);
	}

	private static ParkourManeuverSyncPayload decode(RegistryFriendlyByteBuf buf) {
		int entityId = buf.readVarInt();
		byte modeOrdinal = buf.readByte();
		byte flags = buf.readByte();
		float paramA = buf.readFloat();
		float paramB = buf.readFloat();
		float dirX = buf.readFloat();
		float dirZ = buf.readFloat();
		double anchorX = buf.readDouble();
		double anchorY = buf.readDouble();
		double anchorZ = buf.readDouble();
		return new ParkourManeuverSyncPayload(
			entityId, modeOrdinal, flags, paramA, paramB, dirX, dirZ, anchorX, anchorY, anchorZ
		);
	}

	@Override
	public Type<? extends CustomPacketPayload> type() {
		return TYPE;
	}
}
