package dev.ludoista.parcours.network;

import dev.ludoista.parcours.ParcoursMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * Lightweight C2S event packet for Kong effort extension and Cat Hang / Climb-Up / Release transitions.
 * Server validates all geometry and state transitions authoritatively.
 */
public record ParkourActionPayload(
	byte actionType,
	float dirX,
	float dirZ,
	boolean holdingForward
) implements CustomPacketPayload {
	public static final byte ACTION_KONG_EFFORT = 1;
	public static final byte ACTION_CAT_ENGAGE = 2;
	public static final byte ACTION_CAT_CLIMB = 3;
	public static final byte ACTION_CAT_RELEASE = 4;
	public static final byte ACTION_CAT_TRAVERSE = 5;
	public static final byte ACTION_CAT_TO_CAT = 6;
	public static final byte ACTION_WALL_KICK = 7;
	public static final byte ACTION_SLIDE_START = 8;
	public static final byte ACTION_SLIDE_STOP = 9;
	public static final byte ACTION_ROLL_ARM = 10;
	public static final byte ACTION_UNDER_START = 11;
	public static final byte ACTION_IMPACT_BREACH = 12;
	public static final byte ACTION_BAR_POLE_GRAB = 13;
	public static final byte ACTION_BAR_POLE_INPUT = 14;
	public static final byte ACTION_BAR_POLE_EXIT = 15;
	public static final byte ACTION_BAR_CEILING_GRAB = 16;
	public static final byte ACTION_BAR_CEILING_INPUT = 17;
	public static final byte ACTION_BAR_CEILING_EXIT = 18;
	public static final byte ACTION_WALL_RUN_START = 19;
	public static final byte ACTION_WALL_RUN_JUMP = 20;
	public static final byte ACTION_WALL_RUN_STOP = 21;
	public static final byte ACTION_DIVE_VAULT_START = 22;

	public static final Type<ParkourActionPayload> TYPE = new Type<>(
		Identifier.fromNamespaceAndPath(ParcoursMod.MOD_ID, "parkour_action")
	);

	public static final StreamCodec<RegistryFriendlyByteBuf, ParkourActionPayload> STREAM_CODEC =
		StreamCodec.composite(
			ByteBufCodecs.BYTE, ParkourActionPayload::actionType,
			ByteBufCodecs.FLOAT, ParkourActionPayload::dirX,
			ByteBufCodecs.FLOAT, ParkourActionPayload::dirZ,
			ByteBufCodecs.BOOL, ParkourActionPayload::holdingForward,
			ParkourActionPayload::new
		);

	@Override
	public Type<? extends CustomPacketPayload> type() {
		return TYPE;
	}
}
