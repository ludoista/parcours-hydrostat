package dev.ludoista.parcours.network;

import dev.ludoista.parcours.ParcoursMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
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
	byte handSide,
	byte vaultTypeOrdinal,
	float faceNormalX,
	float faceNormalZ
) implements CustomPacketPayload {
	public static final Type<VaultTriggerPayload> TYPE = new Type<>(
		Identifier.fromNamespaceAndPath(ParcoursMod.MOD_ID, "vault_trigger")
	);

	public static final StreamCodec<RegistryFriendlyByteBuf, VaultTriggerPayload> STREAM_CODEC =
		StreamCodec.of(
			(buf, payload) -> {
				buf.writeFloat(payload.dirX);
				buf.writeFloat(payload.dirZ);
				buf.writeByte(payload.handSide);
				buf.writeByte(payload.vaultTypeOrdinal);
				buf.writeFloat(payload.faceNormalX);
				buf.writeFloat(payload.faceNormalZ);
			},
			buf -> new VaultTriggerPayload(
				buf.readFloat(),
				buf.readFloat(),
				buf.readByte(),
				buf.readByte(),
				buf.readFloat(),
				buf.readFloat()
			)
		);

	@Override
	public Type<? extends CustomPacketPayload> type() {
		return TYPE;
	}
}
