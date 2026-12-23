package dev.ludoista.parcours.network;

import dev.ludoista.parcours.ParcoursMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * Minimal S2C packet synchronizing the {@code parcours:open_with_impact} GameRule
 * on player join and whenever the rule value changes on the server.
 */
public record ImpactRuleSyncPayload(boolean enabled) implements CustomPacketPayload {
	public static final Type<ImpactRuleSyncPayload> TYPE = new Type<>(
		Identifier.fromNamespaceAndPath(ParcoursMod.MOD_ID, "impact_rule_sync")
	);

	public static final StreamCodec<RegistryFriendlyByteBuf, ImpactRuleSyncPayload> STREAM_CODEC =
		StreamCodec.composite(
			ByteBufCodecs.BOOL, ImpactRuleSyncPayload::enabled,
			ImpactRuleSyncPayload::new
		);

	@Override
	public Type<? extends CustomPacketPayload> type() {
		return TYPE;
	}
}
