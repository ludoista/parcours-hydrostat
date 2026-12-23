package dev.ludoista.parcours.neoforge;

import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.serialization.Codec;
import dev.ludoista.parcours.ParcoursMod;
import dev.ludoista.parcours.platform.ParcoursPlatform;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.level.gamerules.GameRule;
import net.minecraft.world.level.gamerules.GameRuleCategory;
import net.minecraft.world.level.gamerules.GameRuleType;
import net.minecraft.world.level.gamerules.GameRuleTypeVisitor;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.LoadingModList;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class NeoForgeParcoursPlatform implements ParcoursPlatform {
	public static final DeferredRegister<GameRule<?>> GAME_RULES = DeferredRegister.create(
		Registries.GAME_RULE,
		ParcoursMod.MOD_ID
	);

	public static final DeferredHolder<GameRule<?>, GameRule<Boolean>> OPEN_WITH_IMPACT = GAME_RULES.register(
		"open_with_impact",
		() -> new GameRule<>(
			GameRuleCategory.PLAYER,
			GameRuleType.BOOL,
			BoolArgumentType.bool(),
			GameRuleTypeVisitor::visitBoolean,
			Codec.BOOL,
			value -> value ? 1 : 0,
			Boolean.TRUE,
			FeatureFlagSet.of()
		)
	);

	@Override
	public boolean isModLoaded(String modId) {
		ModList modList = ModList.get();
		if (modList != null) {
			return modList.isLoaded(modId);
		}
		LoadingModList loadingModList = LoadingModList.get();
		return loadingModList != null && loadingModList.getModFileById(modId) != null;
	}

	@Override
	public GameRule<Boolean> getOpenWithImpactRule() {
		return OPEN_WITH_IMPACT.get();
	}

	@Override
	public void sendToPlayer(ServerPlayer player, CustomPacketPayload payload) {
		PacketDistributor.sendToPlayer(player, payload);
	}

	@Override
	public void sendToPlayersTrackingOnly(ServerPlayer trackedPlayer, CustomPacketPayload payload) {
		PacketDistributor.sendToPlayersTrackingEntity(trackedPlayer, payload);
	}
}
