package dev.ludoista.parcours.network;

import dev.ludoista.parcours.ParcoursMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * C2S event packet sent exclusively on the tick the client triggers a Vault.
 * The server re-validates geometry via {@code ObstacleProbe} before applying authoritative state.
 */
public record VaultTriggerPayload(
	float dirX,
	float dirZ,
	byte handSide
) implements CustomPacketPayload {
	public static final Type<VaultTriggerPayload> TYPE = new Type<>(
		Identifier.fromNamespaceAndPath(ParcoursMod.MOD_ID, "vault_trigger")
	);

	public static final StreamCodec<RegistryFriendlyByteBuf, VaultTriggerPayload> STREAM_CODEC =
		StreamCodec.composite(
			ByteBufCodecs.FLOAT, VaultTriggerPayload::dirX,
			ByteBufCodecs.FLOAT, VaultTriggerPayload::dirZ,
			ByteBufCodecs.BYTE, VaultTriggerPayload::handSide,
			VaultTriggerPayload::new
		);

	@Override
	public Type<? extends CustomPacketPayload> type() {
		return TYPE;
	}
}
